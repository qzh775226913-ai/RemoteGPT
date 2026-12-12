package app.remotessh;

import static org.junit.Assert.*;
import android.os.Looper;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class Protocol177QueueTest {
  @Test public void transferIsExclusiveAndAnAcknowledgmentCannotDeleteNewDraft() throws Exception {
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.connected=true; app.busy=true; app.profile=new Profile(); app.threadId="A"; app.turnId="run";
    PipedOutputStream server=new PipedOutputStream(); ByteArrayOutputStream sent=new ByteArrayOutputStream();
    RpcClient rpc=new RpcClient(new PipedInputStream(server),sent,new RpcClient.Events() {
      public void onEvent(JSONObject value) {} public void onClosed(Exception e) {}
    });
    Field field=RemoteApp.class.getDeclaredField("rpc"); field.setAccessible(true);field.set(app,rpc);rpc.start();
    try {
      PluginDirectory.insert(app,"mention","charts","plugin://charts@store");
      app.draftImages.add("/remote/a.png");
      ServerQueue queue=app.runtime.serverQueue;
      assertTrue(queue.add(app,()->{})); assertFalse(queue.add(app,()->{}));
      assertFalse(app.queueMessage(app.draftText,true)); assertFalse(app.steer(app.draftText));
      long until=System.currentTimeMillis()+3000;
      while (!sent.toString("UTF-8").contains("\n") && System.currentTimeMillis()<until) Thread.sleep(5);
      JSONObject request=new JSONObject(sent.toString("UTF-8"));
      assertEquals("thread/queue/add",request.getString("method"));
      JSONObject params=request.getJSONObject("params");
      assertEquals("plugin://charts@store",params.getJSONArray("input").getJSONObject(1).getString("path"));
      app.draftText="new"; app.conversationStore.select("B"); app.draftText="other";
      JSONObject row=Json.obj("id","submission","clientUserMessageId",params.get("clientUserMessageId"));
      server.write((Json.obj("id",request.get("id"),"result",Json.obj("queuedSubmission",row))+"\n").getBytes("UTF-8"));
      server.flush();
      while (queue.pending && System.currentTimeMillis()<until) { Shadows.shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5); }
      assertFalse(queue.pending); assertEquals(1,queue.count); assertEquals("other",app.draftText);
      app.inConversation("A",()->{
        assertTrue(app.draftImages.isEmpty()); assertEquals("new",app.draftText);
        assertTrue(app.queuedMessage().isEmpty());
      });
      assertEquals(1,sent.toString("UTF-8").trim().split("\n").length);
    } finally { rpc.close(); }
  }

  @Test public void localQueueIsRetainedWhileDirectInputIsBlockedOrReplaying() {
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.connected=true; app.busy=true; app.profile=new Profile(); app.threadId="A"; app.turnId="run";
    assertTrue(app.queueMessage("later"));
    app.runtime.activity.directInput=false;
    assertFalse(app.canSteer());
    app.busy=false;
    app.sendQueuedMessage();
    assertEquals("later",app.queuedMessage());
    app.runtime.activity.directInput=true; app.replaying=true;
    app.sendQueuedMessage();
    assertEquals("later",app.queuedMessage());
    app.replaying=false; app.runtime.archived=true;
    app.sendQueuedMessage();
    assertEquals("later",app.queuedMessage());
    assertFalse(app.busy);
  }

  @Test public void editedOutReferencesDisappearAndForkBoundariesAreExclusive() {
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication(); app.threadId="source";
    PluginDirectory.insert(app,"skill","report","/project/report/SKILL.md");
    ServerQueue.Submission typed=new ServerQueue.Submission(app);
    assertEquals(2,typed.params.optJSONArray("input").length());
    app.draftText="plain";
    assertEquals(1,new ServerQueue.Submission(app).params.optJSONArray("input").length());
    JSONObject before=ThreadActions.forkParams(app,"turn",false);
    assertTrue(before.has("beforeTurnId")); assertFalse(before.has("lastTurnId"));
    JSONObject after=ThreadActions.forkParams(app,"turn",true);
    assertFalse(after.has("beforeTurnId")); assertTrue(after.has("lastTurnId"));
    assertTrue(after.optBoolean("deferGoalContinuation"));
    assertEquals("[\"C\",\"A\",\"B\"]",ServerQueue.front(Arrays.asList(Json.obj("id","A"),Json.obj("id","B"),Json.obj("id","C")),"C").toString());
  }
}
