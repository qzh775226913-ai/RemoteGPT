package app.remotessh;

import static org.junit.Assert.*;
import java.lang.reflect.Method;
import java.util.concurrent.*;
import java.io.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 35)
public class Protocol177HistoryTest {
  @Test public void resumeConsumesAtomicPageBeforeForwardingLaterEvents() throws Exception {
    PipedOutputStream server = new PipedOutputStream();
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    BlockingQueue<String> order = new LinkedBlockingQueue<>();
    RpcClient rpc = new RpcClient(new PipedInputStream(server), sent, new RpcClient.Events() {
      public void onEvent(JSONObject value) { order.add("event"); }
      public void onClosed(Exception error) {}
    });
    rpc.start();
    try {
      HistoryProtocol.request(rpc, "thread/resume", Json.obj("threadId", "thread"), true, (value, error) -> {
        assertNull(error);
        JSONArray turns = Json.object(value, "thread").optJSONArray("turns");
        assertEquals("older", turns.optJSONObject(0).optString("id"));
        assertEquals("newer", turns.optJSONObject(1).optString("id"));
        assertEquals("next", value.optString("historyPageCursor"));
        order.add("snapshot");
      });
      JSONObject request = new JSONObject(sent.toString("UTF-8").trim());
      assertTrue(request.getJSONObject("params").getBoolean("excludeTurns"));
      assertEquals("desc", request.getJSONObject("params").getJSONObject("initialTurnsPage").getString("sortDirection"));
      JSONObject result = Json.obj("thread", Json.obj("id", "thread"), "initialTurnsPage",
          Json.obj("data", new JSONArray().put(Json.obj("id", "newer")).put(Json.obj("id", "older")), "nextCursor", "next"));
      server.write((Json.obj("id", request.get("id"), "result", result) + "\n" +
          Json.obj("method", "item/agentMessage/delta", "params", Json.obj("delta", "tail")) + "\n").getBytes("UTF-8"));
      server.flush();
      assertEquals("snapshot", order.poll(3, TimeUnit.SECONDS));
      assertEquals("event", order.poll(3, TimeUnit.SECONDS));
      assertEquals(1, sent.toString("UTF-8").trim().split("\n").length);
    } finally { rpc.close(); }
  }

  @Test public void lateOrRepeatedCompletionCannotFinishNewTurnOrClearRequests() throws Exception {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.threadId = "thread"; app.turnId = "new"; app.busy = true;
    JSONObject approval = Json.obj("id", "request"); app.approvals.add(approval);
    Method event = RemoteApp.class.getDeclaredMethod("event", JSONObject.class); event.setAccessible(true);
    event.invoke(app, Json.obj("method", "turn/completed", "params", Json.obj("threadId", "thread", "turn", Json.obj("id", "old", "status", "completed"))));
    assertTrue(app.busy); assertEquals("new", app.turnId); assertTrue(app.approvals.contains(approval));
    assertFalse(app.runtime.ignoreCompletion("new", Json.obj("id", "new")));
    assertTrue(app.runtime.ignoreCompletion("", Json.obj("id", "new")));
    ConversationState state = new ConversationState();
    app.historyState.cursor = "page"; state.capture(app);
    new ConversationState().apply(app);
    assertEquals("", app.historyState.cursor); assertTrue(app.runtime.completedTurns.isEmpty());
    state.apply(app);
    assertEquals("page", app.historyState.cursor); assertTrue(app.runtime.completedTurns.contains("new"));
  }

  @Test public void equalTextEchoMergesOnlyMatchingClientIdentity() throws Exception {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication(); app.threadId = "thread";
    ChatItem first = new ChatItem("local-1", "userMessage", "same"); first.clientId = "one";
    ChatItem second = new ChatItem("local-2", "userMessage", "same"); second.clientId = "two";
    app.items.add(first); app.items.add(second);
    Method event = RemoteApp.class.getDeclaredMethod("event", JSONObject.class); event.setAccessible(true);
    event.invoke(app, Json.obj("method", "item/started", "params", Json.obj("threadId", "thread", "item",
        Json.obj("id", "server", "type", "userMessage", "clientId", "two", "content", new JSONArray().put(Json.obj("type", "text", "text", "same"))))));
    assertEquals(2, app.items.size()); assertSame(first, app.items.get(0)); assertEquals("server", app.items.get(1).id);
  }

  @Test public void olderPageWaitsForAllItemCursorsAndRetainsDeferredIdentity() throws Exception {
    PipedOutputStream server = new PipedOutputStream();
    PipedInputStream incoming = new PipedInputStream();
    BlockingQueue<JSONObject> requests = new LinkedBlockingQueue<>();
    RpcClient rpc = new RpcClient(new PipedInputStream(server),new PipedOutputStream(incoming),new RpcClient.Events(){
      public void onEvent(JSONObject event) {}
      public void onClosed(Exception error) {}
    });
    Thread reader = new Thread(() -> {
      try (BufferedReader input = new BufferedReader(new InputStreamReader(incoming))) {
        String line;
        while ((line=input.readLine())!=null) requests.add(new JSONObject(line));
      } catch (Exception ignored) {}
    });
    reader.setDaemon(true); reader.start(); rpc.start();
    try {
      CompletableFuture<JSONObject> page = new CompletableFuture<>();
      HistoryProtocol.request(rpc,"thread/turns/list",Json.obj("threadId","t","cursor","older","itemsView","full"),true,
          (value,failure) -> { if(failure!=null) page.completeExceptionally(failure); else page.complete(value); });
      JSONObject turnRequest=requests.poll(3,TimeUnit.SECONDS);
      assertEquals("notLoaded",turnRequest.getJSONObject("params").getString("itemsView"));
      respond(server,turnRequest,Json.obj("data",new JSONArray().put(Json.obj("id","turn")),"nextCursor","even-older"));
      JSONObject part=requests.poll(3,TimeUnit.SECONDS);
      assertEquals("thread/items/list",part.getString("method"));
      assertTrue(part.getJSONObject("params").getJSONObject("deferOutput").getBoolean("commandExecution"));
      respond(server,part,Json.obj("data",new JSONArray().put(Json.obj("turnId","turn","item",
          Json.obj("id","a","type","commandExecution","command","ls"),"outputDeferred",true)),"nextCursor","more"));
      JSONObject tail=requests.poll(3,TimeUnit.SECONDS);
      assertFalse(page.isDone()); assertEquals("more",tail.getJSONObject("params").getString("cursor"));
      respond(server,tail,Json.obj("data",new JSONArray().put(Json.obj("turnId","turn","item",
          Json.obj("id","b","type","agentMessage","text","done")))));
      JSONObject result=page.get(3,TimeUnit.SECONDS);
      JSONArray items=result.getJSONArray("data").getJSONObject(0).getJSONArray("items");
      assertTrue(ChatItem.from(items.getJSONObject(0)).deferred);
      assertEquals("b",items.getJSONObject(1).getString("id"));
      assertEquals("even-older",result.getString("nextCursor"));
    } finally { rpc.close(); incoming.close(); }
  }

  private static void respond(OutputStream server, JSONObject request, JSONObject result) throws Exception {
    server.write((Json.obj("id",request.get("id"),"result",result)+"\n").getBytes("UTF-8")); server.flush();
  }
}
