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

  @Test public void providerSaveUsesNativePatchAndStaleDiscoveryCannotHideTheSavedProvider() throws Exception {
    app.providers.discover();
    reply(request(0), "result", Json.obj("defaultProviderId", "openai", "data", new JSONArray()));
    waitFor(() -> app.providers.supported);
    app.providers.discover();
    JSONObject stale = request(1);
    JSONObject patch = Json.obj("type", "customGateway", "name", "Team", "baseUrl", "https://gateway.invalid/v1",
        "envKey", "GATEWAY_API_KEY");
    app.providers.save(patch, saved -> {}, error -> fail(error));
    JSONObject write = request(2);
    assertEquals("modelProvider/config/write", write.getString("method"));
    assertEquals(patch.toString(), write.getJSONObject("params").getJSONObject("settings").toString());
    assertFalse(write.getJSONObject("params").getJSONObject("settings").has("providerId"));
    reply(write, "result", Json.obj("provider", Json.obj("id", "team", "name", "Team", "canEdit", true,
        "settings", Json.obj("type", "customGateway"))));
    JSONObject models = request(3);
    assertEquals("team", models.getJSONObject("params").getString("modelProvider"));
    reply(stale, "result", Json.obj("defaultProviderId", "stale", "data", new JSONArray()));
    reply(models, "error", Json.obj("code", -32600, "message", "Provider is not loaded",
        "data", Json.obj("type", "modelProviderNotConfigured", "modelProvider", "team")));
    waitFor(() -> app.providers.models("team").catalogPending);
    assertEquals("openai", app.providers.defaultId);
    assertEquals("Team", app.providers.name("team"));
    assertTrue(app.providers.models("team").saved);
    assertFalse(app.providers.models("team").ready);
    assertFalse(app.providers.models("team").activationRequired);
    app.providers.refresh("team");
    reply(request(4), "result", Json.obj("data", new JSONArray()));
    waitFor(() -> !app.providers.models("team").loading);
    assertFalse(app.providers.models("team").ready);
    assertEquals("", app.providers.models("team").status);
  }

  @Test public void providerWriteFailureStaysInTheFormScopeDuringThreadLoading() throws Exception {
    app.providers.discover();
    reply(request(0), "result", Json.obj("data", new JSONArray()));
    waitFor(() -> app.providers.supported);
    app.threadId = app.loadingThread = "recovering";
    String[] message = {""};
    app.providers.save(Json.obj("type", "customGateway"), saved -> fail(), error -> message[0] = error);
    reply(request(1), "error", Json.obj("code", -32601, "message", "Unsupported"));
    waitFor(() -> app.providers.writeUnsupported);
    assertEquals("RpcException: Unsupported", message[0]);
    assertEquals("recovering", app.loadingThread);
    assertTrue(app.error.isEmpty());
  }

  @Test public void editingProviderSendsOnlyChangedFieldsAndPreservesServerManagedAuthentication() throws Exception {
    var owner = Robolectric.buildActivity(android.app.Activity.class).setup();
    ProviderSettingsDialog manager = new ProviderSettingsDialog(app, new RemoteScreens(owner.get(), false));
    try {
      manager.show();
      JSONObject provider = Json.obj("id", "team", "name", "Team", "canEdit", true, "baseUrl", JSONObject.NULL,
          "settings", Json.obj("type", "customGateway", "auth", Json.obj("mode", "externallyConfigured")));
      reply(request(0), "result", Json.obj("defaultProviderId", "team", "data", new JSONArray().put(provider)));
      waitFor(() -> app.providers.supported);
      android.view.View directory = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
      assertNotNull(findControl(directory, UiText.get(R.string.ui_server_default_provider, "Team"), false));
      assertTrue(findControl(directory, UiText.get(R.string.ui_edit_provider), false).performClick());
      android.app.AlertDialog form = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      android.view.View content = form.getWindow().getDecorView();
      assertNull(findControl(content, UiText.get(R.string.ui_provider_env_key), true));
      android.widget.EditText name = (android.widget.EditText)
          findControl(content, UiText.get(R.string.ui_provider_name), true);
      name.setText("Team renamed");
      form.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
      JSONObject patch = request(1).getJSONObject("params").getJSONObject("settings");
      assertEquals(3, patch.length());
      assertEquals("customGateway", patch.getString("type"));
      assertEquals("team", patch.getString("providerId"));
      assertEquals("Team renamed", patch.getString("name"));
    } finally {
      manager.dismiss();
      owner.pause().stop().destroy();
    }
  }

  private static android.view.View findControl(android.view.View view, String label, boolean description) {
    if (description && label.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription()))
      return view;
    if (!description && view instanceof android.widget.TextView
        && label.contentEquals(((android.widget.TextView) view).getText())) return view;
    if (view instanceof android.view.ViewGroup) {
      android.view.ViewGroup group = (android.view.ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        android.view.View found = findControl(group.getChildAt(i), label, description);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test public void historyFilterUsesRemoteCursorAndDropsPreviousSelection() throws Exception {
    app.providers.supported = true;
    app.threadDirectory.showProviderFilters();
    app.threadDirectory.showProviderFilters();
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
    reply(create, "result", Json.obj("model", "same", "thread", Json.obj("id", "thread", "modelProvider", "alpha")));
    JSONObject turn = request(1);
    assertEquals("turn/start", turn.getString("method"));
    assertFalse(turn.getJSONObject("params").has("modelProvider"));
    app.inConversation("other", () -> {
      assertEquals("", app.modelProvider);
      app.modelProvider = "beta";
    });
    assertEquals("alpha", app.modelProvider);
    app.inConversation("other", () -> assertEquals("beta", app.modelProvider));
  }

  @Test public void confirmedRouteMustMatchBeforeSendingAnyUserContent() throws Exception {
    app.profile = new Profile();
    app.modelProvider = "alpha";
    app.model = "wanted";
    app.draftImages.add("/draft.png");
    assertTrue(app.send("draft"));
    JSONObject create = request(0);
    assertFalse(create.getJSONObject("params").has("input"));
    reply(create, "result", Json.obj("model", "other-model", "thread", Json.obj("id", "other", "modelProvider", "alpha")));
    assertEquals("thread/unsubscribe", request(1).optString("method"));
    assertEquals("", app.threadId);
    assertEquals("alpha", app.modelProvider);
    assertEquals("draft", app.draftText);
    assertEquals(java.util.List.of("/draft.png"), app.draftImages);
  }

  @Test public void uncertainAddReadsNativeDirectoryWithoutSubmittingDuplicate() throws Exception {
    app.providers.supported = true;
    JSONObject patch = Json.obj("type", "customGateway", "name", "DeepSeek",
        "baseUrl", ProviderModels.DEEPSEEK_URL, "envKey", ProviderModels.DEEPSEEK_KEY);
    String[] confirmed = {""};
    app.providers.save(patch, entry -> confirmed[0] = entry.id, error -> fail(error));
    reply(request(0), "result", Json.obj());
    JSONObject refresh = request(1);
    assertEquals("modelProvider/list", refresh.optString("method"));
    reply(refresh, "result", Json.obj("data", new JSONArray().put(deepSeekRow())));
    waitFor(() -> confirmed[0].equals("deepseek"));
    assertEquals("model/list", request(2).optString("method"));
  }

  @Test public void deepSeekPresetSavesAndPreparesExistingDraftWithoutWaitingForCatalog() throws Exception {
    var owner = Robolectric.buildActivity(android.app.Activity.class).setup();
    app.profile = new Profile();
    app.draftText = "keep this";
    ProviderSettingsDialog manager = new ProviderSettingsDialog(app, new RemoteScreens(owner.get(), false));
    try {
      manager.show();
      reply(request(0), "result", Json.obj("defaultProviderId", "openai", "data", new JSONArray()));
      waitFor(() -> app.providers.supported);
      android.view.View directory = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
      assertTrue(findControl(directory, UiText.get(R.string.ui_add_provider), false).performClick());
      org.robolectric.shadows.ShadowAlertDialog chooser = Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog());
      chooser.clickOnItem(0);
      android.app.AlertDialog preset = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      assertEquals(UiText.get(R.string.ui_provider_save_and_use), preset.getButton(android.app.AlertDialog.BUTTON_POSITIVE).getText());
      preset.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
      JSONObject write = request(1);
      JSONObject settings = write.getJSONObject("params").getJSONObject("settings");
      assertEquals("modelProvider/config/write", write.optString("method"));
      assertEquals(ProviderModels.DEEPSEEK_URL, settings.optString("baseUrl"));
      assertEquals(ProviderModels.DEEPSEEK_KEY, settings.optString("envKey"));
      assertFalse(settings.has("model"));
      reply(write, "result", Json.obj("provider", deepSeekRow()));
      waitFor(() -> app.modelProvider.equals("deepseek"));
      assertEquals(ProviderModels.DEEPSEEK_DEFAULT, app.model);
      assertEquals("keep this", app.draftText);
      assertFalse(app.providers.models("deepseek").verified);
      assertEquals("model/list", request(2).optString("method"));
    } finally {
      manager.dismiss();
      owner.pause().stop().destroy();
    }
  }

  @Test public void earlyGatewayFailureRestoresFirstPayloadInItsOwnConversation() throws Exception {
    app.profile = new Profile();
    app.providers.supported = true;
    app.providers.entries.put("deepseek", new ProviderCatalog.Entry(deepSeekRow()));
    app.modelProvider = "deepseek";
    app.draftImages.add("/draft.png");
    FileAttachment file = new FileAttachment("draft", "/draft", 42);
    app.draftFiles.add(file);
    assertTrue(app.send("retry me"));
    JSONObject start = request(0);
    assertEquals(ProviderModels.DEEPSEEK_DEFAULT, start.getJSONObject("params").optString("model"));
    reply(start, "result", Json.obj("model", ProviderModels.DEEPSEEK_DEFAULT,
        "thread", Json.obj("id", "new", "modelProvider", "deepseek")));
    JSONObject turn = request(1);
    app.conversationStore.select("other");
    event("turn/started", Json.obj("threadId", "new", "turn", Json.obj("id", "first")));
    event("turn/completed", Json.obj("threadId", "new", "turn", Json.obj("id", "first", "status", "failed",
        "error", Json.obj("message", "Missing environment variable: DEEPSEEK_API_KEY"))));
    reply(turn, "result", Json.obj("turn", Json.obj("id", "first")));
    waitFor(() -> app.providers.models("deepseek").missingKey.equals(ProviderModels.DEEPSEEK_KEY));
    assertFalse(app.providers.models("deepseek").verified);
    assertEquals("other", app.threadId);
    assertTrue(app.draftImages.isEmpty());
    assertTrue(app.draftText.isEmpty());
    app.inConversation("new", () -> {
      assertEquals("retry me", app.draftText);
      assertEquals(java.util.List.of("/draft.png"), app.draftImages);
      assertEquals(java.util.List.of(file), app.draftFiles);
      assertNull(app.providerAttempt);
    });
  }

  @Test public void gatewayChoicesDoNotPresentFallbackGptAsDeepSeek() throws Exception {
    JSONArray fallback = new JSONArray().put(Json.obj("model", "gpt-6.2-sol"));
    JSONArray choices = ProviderModels.choices(new ProviderCatalog.Entry(deepSeekRow()), fallback, fallback);
    assertEquals(2, choices.length());
    assertEquals(ProviderModels.DEEPSEEK_DEFAULT, ModelOptions.id(choices.getJSONObject(0)));
    assertEquals("deepseek-v4-pro", ModelOptions.id(choices.getJSONObject(1)));
    assertEquals(0, ProviderModels.choices(new ProviderCatalog.Entry(Json.obj("id", "generic",
        "settings", Json.obj("type", "customGateway"))), new JSONArray(fallback.toString()), fallback).length());
  }

  @Test public void onlyLiveTurnConfirmsGateway() throws Exception {
    app.profile = new Profile();
    app.providers.supported = true;
    app.providers.entries.put("deepseek", new ProviderCatalog.Entry(deepSeekRow()));
    assertTrue(app.providers.selectForNewConversation("deepseek", ProviderModels.DEEPSEEK_DEFAULT));
    assertTrue(app.send("hello"));
    reply(request(0), "result", Json.obj("model", ProviderModels.DEEPSEEK_DEFAULT,
        "thread", Json.obj("id", "new", "modelProvider", "deepseek")));
    reply(request(1), "result", Json.obj("turn", Json.obj("id", "first")));
    waitFor(() -> app.providerAttempt != null && app.providerAttempt.accepted);
    JSONObject completion = Json.obj("threadId", "new", "turn", Json.obj("id", "first", "status", "completed"));
    app.replaying = true;
    event("turn/completed", completion);
    assertFalse(app.providers.models("deepseek").verified);
    assertNotNull(app.providerAttempt);
    app.replaying = false;
    event("turn/completed", completion);
    assertTrue(app.providers.models("deepseek").verified);
    assertNull(app.providerAttempt);
  }

  @Test public void reconnectRestoresExplicitUnstartedRouteWithItsDraft() {
    app.modelProvider = "deepseek";
    app.model = "deepseek-v4-pro";
    app.draftText = "draft from original connection";
    app.checkpoint();
    ConversationState draft = app.conversationStore.get("");
    app.disconnect();
    app.modelProvider = app.model = app.draftText = "";
    app.conversationStore.restoreDraftAfterReconnect("", draft);
    assertEquals("deepseek", app.modelProvider);
    assertEquals("deepseek-v4-pro", app.model);
    assertEquals("draft from original connection", app.draftText);
    app.conversationStore.select("other");
    assertEquals("", app.modelProvider);
    assertEquals("", app.model);
  }

  @Test public void earlierTurnCannotVerifyAnEditedProvider() throws Exception {
    app.profile = new Profile();
    app.providers.supported = true;
    app.providers.entries.put("deepseek", new ProviderCatalog.Entry(deepSeekRow()));
    ProviderCatalog.Models original = app.providers.models("deepseek");
    app.providers.save(Json.obj("type", "customGateway", "providerId", "deepseek",
        "baseUrl", "https://gateway.example"), entry -> {}, error -> fail(error));
    JSONObject edited = deepSeekRow().put("baseUrl", "https://gateway.example");
    reply(request(0), "result", Json.obj("provider", edited));
    waitFor(() -> app.providers.models("deepseek") != original);
    app.providers.noteTurnResult("deepseek", original, "completed", "");
    assertFalse(app.providers.models("deepseek").verified);
  }

  private JSONObject deepSeekRow() {
    return Json.obj("id", "deepseek", "name", "DeepSeek", "canEdit", true, "baseUrl", ProviderModels.DEEPSEEK_URL,
        "settings", Json.obj("type", "customGateway", "auth", Json.obj("mode", "environmentVariable",
            "envKey", ProviderModels.DEEPSEEK_KEY)));
  }

  private void event(String method, JSONObject params) throws Exception {
    Method receive = RemoteApp.class.getDeclaredMethod("event", JSONObject.class);
    receive.setAccessible(true);
    receive.invoke(app, Json.obj("method", method, "params", params));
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
