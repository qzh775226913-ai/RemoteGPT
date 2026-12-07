package app.remotessh;

import static org.junit.Assert.*;
import android.os.Looper;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class RecoveryPerformanceTest {
  private void await(java.util.function.BooleanSupplier condition) throws Exception {
    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
    while(!condition.getAsBoolean() && System.nanoTime()<end){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.sleep(5);}
    assertTrue(condition.getAsBoolean());
  }
  private Field rpcField() throws Exception {Field f=RemoteApp.class.getDeclaredField("rpc");f.setAccessible(true);return f;}
  private JSONObject outgoing(ByteArrayOutputStream sent,int index) throws Exception {
    await(()->sent.toString().split("\n").length>index && sent.toString().endsWith("\n"));
    return new JSONObject(sent.toString("UTF-8").split("\n")[index]);
  }
  private void reply(PipedOutputStream server,JSONObject request,JSONObject result) throws Exception {
    server.write((Json.obj("id",request.opt("id"),"result",result)+"\n").getBytes(StandardCharsets.UTF_8));server.flush();
  }
  private void reject(PipedOutputStream server, JSONObject request, String message) throws Exception {
    server.write((Json.obj("id", request.getLong("id"), "error", Json.obj("code", -32600, "message", message))
        + "\n").getBytes(StandardCharsets.UTF_8));
    server.flush();
  }
  private RemoteApp app() {RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();app.profile=new Profile();app.connected=true;return app;}

  @Test public void largeBaselineIsAppliedBeforeFollowingLiveDelta() throws Exception {
    RemoteApp app=app();PipedOutputStream server=new PipedOutputStream();ByteArrayOutputStream sent=new ByteArrayOutputStream();
    Method event=RemoteApp.class.getDeclaredMethod("event",JSONObject.class);event.setAccessible(true);
    RpcClient rpc=new RpcClient(new PipedInputStream(server,65536),sent,new RpcClient.Events(){
      public void onEvent(JSONObject e){app.main.post(()->{try{event.invoke(app,e);}catch(Exception failure){throw new AssertionError(failure);}});}public void onClosed(Exception e){}
    });Field field=rpcField();field.set(app,rpc);rpc.start();
    try {
      app.resume("thread");JSONObject request=outgoing(sent,0);JSONArray items=new JSONArray();
      for(int i=0;i<2000;i++)items.put(Json.obj("id","m"+i,"type","agentMessage","text","baseline "+i));
      reply(server,request,Json.obj("thread",Json.obj("id","thread","status",Json.obj("type","active"),"turns",new JSONArray().put(Json.obj("id","turn","status","inProgress","items",items)))));
      server.write((Json.obj("method","item/agentMessage/delta","params",Json.obj("threadId","thread","itemId","m0","delta"," live"))+"\n").getBytes(StandardCharsets.UTF_8));server.flush();
      await(()->app.items.size()==2000 && app.items.get(0).text.endsWith(" live"));
      assertEquals("baseline 0 live",app.items.get(0).text);assertEquals("baseline 1999",app.items.get(1999).text);assertFalse(app.readOnly);assertFalse(app.recoveryInProgress());
    }finally{rpc.close();server.close();field.set(app,null);}
  }

  @Test public void writerConflictSwitchesTheProgressBackToReadingHistory() throws Exception {
    RemoteApp app=app();PipedOutputStream server=new PipedOutputStream();ByteArrayOutputStream sent=new ByteArrayOutputStream();
    RpcClient rpc=new RpcClient(new PipedInputStream(server,65536),sent,new RpcClient.Events(){public void onEvent(JSONObject e){}public void onClosed(Exception e){}});
    Field field=rpcField();field.set(app,rpc);rpc.start();
    try{
      app.resume("conflict");assertTrue(app.resumingCurrentThread());JSONObject resume=outgoing(sent,0);
      reject(server, resume, "already has an active writer");
      JSONObject read=outgoing(sent,1);assertEquals("thread/read",read.optString("method"));
      assertFalse("falling back to history is no longer resuming",app.resumingCurrentThread());assertTrue(app.recoveryInProgress());
      assertTrue(app.readOnly);assertFalse(app.canResumeCurrentThread());
      reply(server,read,Json.obj("thread",Json.obj("id","conflict","status",Json.obj("type","idle"),"turns",new JSONArray())));
      await(()->!app.recoveryInProgress());assertTrue(app.readOnly);
    }finally{rpc.close();server.close();field.set(app,null);}
  }

  @Test public void failedFallbackPreservesDraftAndPublishesRetryableReadOnlyState() throws Exception {
    RemoteApp app = app();
    app.threadId = "conflict";
    app.draftText = "pending draft";
    app.items.add(new ChatItem("cached", "agentMessage", "cached history"));
    PipedOutputStream server = new PipedOutputStream();
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    RpcClient rpc = new RpcClient(new PipedInputStream(server), sent, new RpcClient.Events() {
      public void onEvent(JSONObject event) {}
      public void onClosed(Exception error) {}
    });
    Field field = rpcField();
    field.set(app, rpc);
    rpc.start();
    try {
      app.resume("conflict");
      reject(server, outgoing(sent, 0), "thread conflict already has an active writer");
      JSONObject read = outgoing(sent, 1);
      assertEquals("thread/read", read.getString("method"));
      app.stateListeners.add(() -> {
        if (app.error.contains("history unavailable")) assertFalse(app.recoveryInProgress());
      });
      reject(server, read, "history unavailable");
      await(() -> app.error.contains("history unavailable"));
      assertTrue(app.readOnly);
      assertFalse(app.busy);
      assertEquals("pending draft", app.draftText);
      assertEquals("cached history", app.items.get(0).text);
      app.send("blocked message");
      app.resume("conflict");
      JSONObject retry = outgoing(sent, 2);
      assertEquals("thread/resume", retry.getString("method"));
      reply(server, retry, Json.obj("thread", Json.obj("id", "conflict", "status", Json.obj("type", "idle"), "turns", new JSONArray())));
      await(() -> !app.recoveryInProgress());
      assertFalse(app.readOnly);
      assertEquals("pending draft", app.draftText);
    } finally {
      rpc.close();
      server.close();
      field.set(app, null);
    }
  }

  @Test public void missingRpcClientClearsTheResumeOperation(){
    RemoteApp app=app();app.resume("unavailable");
    assertFalse(app.resumingCurrentThread());assertFalse(app.recoveryInProgress());
    assertFalse(app.busy);assertEquals("请先连接 SSH 主机",app.error);
  }

  @Test public void backgroundWriterConflictDoesNotChangeSelectedResumeProgress() throws Exception {
    RemoteApp app=app();app.threadId="selected";app.loadingThread="selected";
    org.robolectric.util.ReflectionHelpers.setField(app,"loadingResuming",true);
    PipedOutputStream server=new PipedOutputStream();ByteArrayOutputStream sent=new ByteArrayOutputStream();
    RpcClient rpc=new RpcClient(new PipedInputStream(server,65536),sent,new RpcClient.Events(){public void onEvent(JSONObject e){}public void onClosed(Exception e){}});
    Field field=rpcField();field.set(app,rpc);rpc.start();
    try{
      app.inConversation("background",()->app.request("thread/resume",Json.obj("threadId","background"),response->{}));
      JSONObject resume=outgoing(sent,0);
      server.write((Json.obj("id",resume.getLong("id"),"error",Json.obj("code",-32600,"message","already has an active writer"))+"\n").getBytes(StandardCharsets.UTF_8));server.flush();
      JSONObject read=outgoing(sent,1);assertEquals("thread/read",read.optString("method"));
      assertEquals("selected",app.threadId);assertTrue("another conversation must not change this resume",app.resumingCurrentThread());
      reply(server,read,Json.obj("thread",Json.obj("id","background","status",Json.obj("type","idle"),"turns",new JSONArray())));
      for(int i=0;i<30;i++){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.sleep(5);}
      assertTrue(app.resumingCurrentThread());assertEquals("selected",app.threadId);
    }finally{app.loadingThread="";org.robolectric.util.ReflectionHelpers.setField(app,"loadingResuming",false);rpc.close();server.close();field.set(app,null);}
  }

  @Test public void idleRecoveryLoadsHistoryWithoutClaimingWriter() throws Exception {
    RemoteApp app=app();PipedOutputStream server=new PipedOutputStream();ByteArrayOutputStream sent=new ByteArrayOutputStream();
    RpcClient rpc=new RpcClient(new PipedInputStream(server),sent,new RpcClient.Events(){public void onEvent(JSONObject e){}public void onClosed(Exception e){}});
    Field field=rpcField();field.set(app,rpc);rpc.start();
    try {
      app.restoreSession(Json.obj("lastThread","idle","multiSession",true,"threads",new JSONArray().put("idle")),"idle");
      JSONObject status=outgoing(sent,0);assertEquals("thread/read",status.optString("method"));assertFalse(Json.object(status,"params").getBoolean("includeTurns"));
      reply(server,status,Json.obj("thread",Json.obj("id","idle","status",Json.obj("type","idle"))));
      JSONObject history=outgoing(sent,1);assertEquals("thread/read",history.optString("method"));assertTrue(Json.object(history,"params").getBoolean("includeTurns"));
      reply(server,history,Json.obj("thread",Json.obj("id","idle","status",Json.obj("type","idle"),"turns",new JSONArray().put(Json.obj("id","turn","items",new JSONArray().put(Json.obj("id","m","type","agentMessage","text","空闲对话历史")))))));
      await(()->!app.items.isEmpty() && !app.recoveryInProgress());assertTrue(app.readOnly);assertEquals("空闲对话历史",app.items.get(0).text);
      assertFalse(sent.toString().replace("\\/","/").contains("thread/resume"));
    }finally{rpc.close();server.close();field.set(app,null);}
  }

  @Test public void explicitReconnectResumesTargetAndRecoversOtherIdleThreadsReadOnly() throws Exception {
    RemoteApp app = app();
    org.robolectric.util.ReflectionHelpers.setField(app, "resumeAfterReconnect", true);
    PipedOutputStream server = new PipedOutputStream();
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    RpcClient rpc = new RpcClient(new PipedInputStream(server), sent, new RpcClient.Events() {
      public void onEvent(JSONObject event) {}
      public void onClosed(Exception error) {}
    });
    Field field = rpcField();
    field.set(app, rpc);
    rpc.start();
    try {
      app.restoreSession(Json.obj("lastThread", "other", "threads", new JSONArray().put("other")), "target");
      JSONObject resume = outgoing(sent, 0);
      assertEquals("thread/resume", resume.getString("method"));
      assertEquals("target", Json.object(resume, "params").getString("threadId"));
      reply(server, resume, Json.obj("thread", Json.obj("id", "target", "status", Json.obj("type", "idle"), "turns", new JSONArray())));
      JSONObject status = outgoing(sent, 1);
      assertEquals("thread/read", status.getString("method"));
      assertEquals("other", Json.object(status, "params").getString("threadId"));
      reply(server, status, Json.obj("thread", Json.obj("id", "other", "status", Json.obj("type", "idle"))));
      JSONObject history = outgoing(sent, 2);
      assertEquals("thread/read", history.getString("method"));
      assertTrue(Json.object(history, "params").getBoolean("includeTurns"));
      reply(server, history, Json.obj("thread", Json.obj("id", "other", "status", Json.obj("type", "idle"), "turns", new JSONArray())));
      await(() -> !app.recoveryInProgress());
      assertEquals("target", app.threadId);
      assertFalse(app.readOnly);
      assertTrue(app.conversationStore.get("other").readOnly);
    } finally {
      rpc.close();
      server.close();
      field.set(app, null);
    }
  }

  @Test public void resumeCanReplaceTheSelectedStatusReadDuringRecovery() throws Exception {
    RemoteApp app = app();
    PipedOutputStream server = new PipedOutputStream();
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
    RpcClient rpc = new RpcClient(new PipedInputStream(server, 65536), sent, new RpcClient.Events() {
      public void onEvent(JSONObject event) { app.main.post(() -> delivered.set(true)); }
      public void onClosed(Exception error) {}
    });
    Field field = rpcField();
    field.set(app, rpc);
    rpc.start();
    try {
      app.restoreSession(Json.obj("lastThread", "selected", "multiSession", true,
          "threads", new JSONArray().put("other")), "selected");
      JSONObject selectedRead = outgoing(sent, 0);
      assertEquals("thread/read", selectedRead.getString("method"));
      assertFalse(Json.object(selectedRead, "params").getBoolean("includeTurns"));
      assertTrue(app.canResumeCurrentThread());
      app.resume("selected");
      JSONObject resume = outgoing(sent, 1);
      assertEquals("thread/resume", resume.getString("method"));
      reject(server, selectedRead, "late status failure");
      server.write((Json.obj("method", "test/repliesDelivered") + "\n").getBytes(StandardCharsets.UTF_8));
      server.flush();
      await(delivered::get);
      assertTrue(app.resumingCurrentThread());
      assertEquals("", app.error);

      reply(server, resume, Json.obj("thread", Json.obj("id", "selected",
          "status", Json.obj("type", "idle"), "turns", new JSONArray())));
      JSONObject otherStatus = outgoing(sent, 2);
      assertEquals("other", Json.object(otherStatus, "params").getString("threadId"));
      reply(server, otherStatus, Json.obj("thread", Json.obj("id", "other", "status", Json.obj("type", "idle"))));
      JSONObject otherHistory = outgoing(sent, 3);
      reply(server, otherHistory, Json.obj("thread", Json.obj("id", "other",
          "status", Json.obj("type", "idle"), "turns", new JSONArray())));
      await(() -> !app.recoveryInProgress());
      assertEquals("selected", app.threadId);
      assertFalse(app.readOnly);
      assertTrue(app.conversationStore.get("other").readOnly);
    } finally {
      rpc.close();
      server.close();
      field.set(app, null);
    }
  }

  @Test public void failedReconnectKeepsDraftOnOriginalConversationForRetry() throws Exception {
    RemoteApp app = app();
    app.connected = false;
    app.threadId = "target";
    app.draftText = "pending draft";
    app.draftImages.add("/fixture/photo.png");
    FileAttachment attachment = new FileAttachment("notes.txt", "/fixture/notes.txt", 12);
    app.draftFiles.add(attachment);
    // The invalid synthetic profile fails validation before any network connection.
    app.profile.persistent = false;
    app.reconnectAndResume();
    assertTrue(app.connecting);
    assertEquals("正在连接…", app.state);
    await(() -> !app.connecting);
    assertTrue(app.error.contains("SSH 主机地址"));
    assertEquals("target", app.threadId);
    assertEquals("pending draft", app.draftText);
    assertEquals(java.util.List.of("/fixture/photo.png"), app.draftImages);
    assertEquals(java.util.List.of(attachment), app.draftFiles);
    app.inConversation("other", () -> {
      assertTrue(app.draftText.isEmpty());
      assertTrue(app.draftImages.isEmpty());
      assertTrue(app.draftFiles.isEmpty());
    });
  }
}
