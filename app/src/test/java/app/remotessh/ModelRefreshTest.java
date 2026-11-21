package app.remotessh;

import static org.junit.Assert.*;
import android.os.Looper;
import java.io.*;
import java.lang.reflect.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class ModelRefreshTest {
  RemoteApp app;
  RpcClient rpc;
  ByteArrayOutputStream output;
  @Before public void setup() throws Exception {
    app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.connected = true;
    output = new ByteArrayOutputStream();
    rpc = new RpcClient(new ByteArrayInputStream(new byte[0]), output, new RpcClient.Events() {
      public void onEvent(JSONObject e) {} public void onClosed(Exception e) {}
    });
    Field field = RemoteApp.class.getDeclaredField("rpc"); field.setAccessible(true); field.set(app, rpc);
    app.models = new JSONArray().put(Json.obj("model", "old"));
  }
  @After public void close() { app.modelRefresh.stop(); rpc.close(); }
  void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + 3_000_000_000L;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5);
    }
    assertTrue(condition.getAsBoolean());
  }
  JSONObject request(int index) throws Exception {
    waitFor(() -> output.toString().split("\n").length > index && output.toString().endsWith("\n"));
    return new JSONObject(output.toString("UTF-8").split("\n")[index]);
  }
  void reply(JSONObject request, String type, JSONObject value) throws Exception {
    Method receive = RpcClient.class.getDeclaredMethod("receive", JSONObject.class); receive.setAccessible(true);
    receive.invoke(rpc, Json.obj("id", request.get("id"), type, value));
  }
  @Test public void providerCatalogKeepsSameModelIdSeparateAndPagesWithinProvider() throws Exception {
    app.providers.discover();
    JSONObject discovery = request(0);
    assertEquals("modelProvider/list", discovery.getString("method"));
    reply(discovery, "result", Json.obj("data", new JSONArray()
        .put(Json.obj("id", "alpha", "name", "Alpha"))
        .put(Json.obj("id", "beta", "name", "Beta"))));
    waitFor(() -> app.providers.supported);
    app.providers.refresh("alpha");
    JSONObject alpha = request(1);
    assertEquals("alpha", alpha.getJSONObject("params").getString("modelProvider"));
    reply(alpha, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "same", "displayName", "Alpha Model")),
        "nextCursor", "more-alpha"));
    JSONObject next = request(2);
    assertEquals("alpha", next.getJSONObject("params").getString("modelProvider"));
    assertEquals("more-alpha", next.getJSONObject("params").getString("cursor"));
    app.providers.refresh("beta");
    JSONObject beta = request(3);
    assertEquals("beta", beta.getJSONObject("params").getString("modelProvider"));
    reply(beta, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "same", "displayName", "Beta Model"))));
    reply(next, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "extra"))));
    waitFor(() -> app.modelsFor("alpha").length() == 2 && app.modelsFor("beta").length() == 1);
    assertEquals("Alpha Model", app.selectedModel("same", "alpha").getString("displayName"));
    assertEquals("Beta Model", app.selectedModel("same", "beta").getString("displayName"));
    assertEquals("old", ModelOptions.id(app.models.getJSONObject(0)));
  }

  @Test public void unsupportedDirectoryLeavesLegacyCatalogUsable() throws Exception {
    app.providers.discover();
    reply(request(0), "error", Json.obj("code", -32601, "message", "unknown method"));
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    assertFalse(app.providers.supported);
    assertTrue(app.error.isEmpty());
    assertSame(app.models, app.modelsFor("legacy-thread-provider"));
    app.providers.discover();
    app.refreshModels();
    assertEquals("model/list", request(1).getString("method"));
  }

  @Test public void historyFilterUsesRemoteCursorAndDropsPreviousSelection() throws Exception {
    app.threadDirectory.filterProvider("");
    JSONObject all = request(0);
    assertEquals(0, all.getJSONObject("params").getJSONArray("modelProviders").length());
    app.threadDirectory.filterProvider("beta");
    JSONObject beta = request(1);
    reply(all, "result", Json.obj("data", new JSONArray().put(Json.obj("id", "discard")), "nextCursor", "wrong"));
    reply(beta, "result", Json.obj("data", new JSONArray().put(Json.obj("id", "keep")), "nextCursor", "beta-cursor"));
    waitFor(() -> app.nextCursor.equals("beta-cursor"));
    assertEquals(1, app.threads.length());
    assertEquals("keep", app.threads.getJSONObject(0).getString("id"));
    app.refreshThreads(true);
    JSONObject page = request(2).getJSONObject("params");
    assertEquals("beta", page.getJSONArray("modelProviders").getString(0));
    assertEquals("beta-cursor", page.getString("cursor"));
  }

  @Test public void newThreadUsesChosenProviderAndTurnUsesServerConfirmedThread() throws Exception {
    app.profile = new Profile();
    app.modelProvider = "alpha";
    app.model = "same";
    app.send("hello");
    JSONObject create = request(0);
    assertEquals("thread/start", create.getString("method"));
    assertEquals("alpha", create.getJSONObject("params").getString("modelProvider"));
    assertEquals("same", create.getJSONObject("params").getString("model"));
    reply(create, "result", Json.obj("thread", Json.obj("id", "thread", "modelProvider", "confirmed")));
    JSONObject turn = request(1);
    assertEquals("turn/start", turn.getString("method"));
    assertFalse(turn.getJSONObject("params").has("modelProvider"));
    app.inConversation("other", () -> {
      assertEquals("", app.modelProvider);
      app.modelProvider = "beta";
    });
    assertEquals("confirmed", app.modelProvider);
    app.inConversation("other", () -> assertEquals("beta", app.modelProvider));
  }

  @Test public void automaticRefreshRunsEveryThirtySecondsWithoutPickerOrDuplicateTimers() throws Exception {
    app.modelRefresh.start(); app.modelRefresh.start();
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29));
    assertEquals(0, output.size());
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
    JSONObject a = request(0), b = request(1);
    java.util.Set<String> methods = new java.util.HashSet<>();
    methods.add(a.getString("method")); methods.add(b.getString("method"));
    assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("model/list", "config/read")), methods);
    JSONObject catalog = a.getString("method").equals("model/list") ? a : b;
    // A slow config request stays in flight; the next tick must not duplicate it.
    reply(catalog, "error", Json.obj("code", -1, "message", "offline"));
    waitFor(() -> !app.modelsLoading);
    assertEquals("old", ModelOptions.id(app.models.getJSONObject(0)));
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30));
    JSONObject retry = request(2); assertEquals("model/list", retry.getString("method"));
    assertEquals(3, output.toString("UTF-8").trim().split("\n").length);
    reply(retry, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "automatic-new"))));
    waitFor(() -> !app.modelsLoading);
    assertEquals("automatic-new", ModelOptions.id(app.models.getJSONObject(0)));
    assertEquals("已同步远端模型", app.modelsStatus);
  }
  @Test public void disconnectCancelsAutomaticRefresh() {
    app.modelRefresh.start(); app.disconnect();
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(90));
    assertEquals(0, output.size());
  }
  @Test public void oldConnectionTimerCannotRefreshANewGeneration() throws Exception {
    app.modelRefresh.start();
    Field g = RemoteApp.class.getDeclaredField("generation"); g.setAccessible(true); g.setInt(app, g.getInt(app) + 1);
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(90));
    assertEquals(0, output.size());
    app.modelRefresh.start();
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30));
    request(1);
    assertEquals(2, output.toString("UTF-8").trim().split("\n").length);
  }
  @Test public void refreshIsAtomicAndCanDiscoverNewModelsWithoutReconnect() throws Exception {
    app.refreshModels(); app.refreshModels();
    JSONObject first = request(0);
    assertEquals("model/list", first.getString("method"));
    reply(first, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "new")), "nextCursor", "next"));
    JSONObject second = request(1);
    assertEquals("next", second.getJSONObject("params").getString("cursor"));
    assertEquals("old", ModelOptions.id(app.models.getJSONObject(0)));
    reply(second, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "future"))));
    waitFor(() -> !app.modelsLoading);
    assertEquals(2, app.models.length());
    app.refreshModels();
    reply(request(2), "result", Json.obj("data", new JSONArray().put(Json.obj("model", "gpt-6.1-sol"))));
    waitFor(() -> !app.modelsLoading);
    assertEquals("gpt-6.1-sol", ModelOptions.id(app.models.getJSONObject(0)));
  }
  @Test public void errorKeepsPreviousCatalogAndAllowsRetry() throws Exception {
    app.refreshModels();
    reply(request(0), "error", Json.obj("code", -1, "message", "unavailable"));
    waitFor(() -> !app.modelsLoading);
    assertEquals("old", ModelOptions.id(app.models.getJSONObject(0)));
    assertTrue(app.modelsStatus.contains("刷新失败"));
    app.refreshModels();
    reply(request(1), "result", Json.obj("data", new JSONArray()));
    waitFor(() -> !app.modelsLoading);
    assertEquals(0, app.models.length());
  }
  @Test public void staleResponseCannotReplaceAnotherConnectionsCatalog() throws Exception {
    app.refreshModels(); JSONObject pending = request(0);
    Field g = RemoteApp.class.getDeclaredField("generation"); g.setAccessible(true); g.setInt(app, g.getInt(app) + 1);
    reply(pending, "result", Json.obj("data", new JSONArray().put(Json.obj("model", "stale"))));
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
    assertEquals("old", ModelOptions.id(app.models.getJSONObject(0)));
  }
}
