package app.remotessh;

import android.content.SharedPreferences;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.json.JSONArray;
import org.json.JSONObject;

/** App Server provider settings and model directories for the current SSH connection. */
final class ProviderCatalog {
  static final class Entry {
    final String id, name, baseUrl, type;
    final boolean canEdit;
    final JSONObject settings;

    Entry(JSONObject row) {
      id = id(row, "id");
      String label = id(row, "name");
      name = label.isEmpty() ? id : label;
      baseUrl = id(row, "baseUrl");
      settings = Json.object(row, "settings");
      type = id(settings, "type");
      canEdit = row.optBoolean("canEdit") && ("customGateway".equals(type)
          || "bedrock".equals(type) || "gcp".equals(type));
    }

    boolean isGateway() { return "customGateway".equals(type); }
    boolean isDeepSeek() { return isGateway() && ProviderModels.isDeepSeek(baseUrl); }
    String envKey() { return id(Json.object(settings, "auth"), "envKey"); }
    boolean sameRoute(Entry other) {
      return other != null && baseUrl.equals(other.baseUrl) && settings.toString().equals(other.settings.toString());
    }
  }

  static final class Models {
    JSONArray data = new JSONArray();
    String status = "";
    String missingKey = "";
    boolean loading, ready, saved, catalogPending, activationRequired, verified;
  }

  private static final class PendingAdd {
    final JSONObject patch;
    final Set<String> existing;

    PendingAdd(JSONObject patch, Set<String> existing) {
      this.patch = patch;
      this.existing = existing;
    }

    boolean matches(Entry entry) {
      return entry.isGateway() && entry.name.equals(id(patch, "name"))
          && sameAddress(entry.baseUrl, id(patch, "baseUrl")) && entry.envKey().equals(id(patch, "envKey"))
          && !"externallyConfigured".equals(id(Json.object(entry.settings, "auth"), "mode"));
    }

    private static boolean sameAddress(String first, String second) {
      return first.equals(second) || (first + "/").equals(second) || first.equals(second + "/");
    }
  }

  private final RemoteApp app;
  final Map<String, Entry> entries = new LinkedHashMap<>();
  private final Map<String, Models> catalogs = new LinkedHashMap<>();
  String defaultId = "", listError = "";
  boolean supported, loading, unsupported, saving, writeUnsupported;
  private PendingAdd pendingAdd;
  private int listRevision;
  int presentationRevision;

  ProviderCatalog(RemoteApp app) { this.app = app; }

  void clear() {
    entries.clear();
    catalogs.clear();
    defaultId = listError = "";
    supported = loading = unsupported = saving = writeUnsupported = false;
    pendingAdd = null;
    listRevision++;
  }

  void discover() {
    if (!app.rpcAvailable() || loading || unsupported || saving) return;
    loading = true;
    int revision = ++listRevision;
    app.request("modelProvider/list", Json.obj(), result -> {
      if (revision != listRevision) return;
      loading = false;
      JSONArray data = result.optJSONArray("data");
      if (data == null) {
        listError = UiText.get(R.string.ui_provider_list_invalid);
        publish();
        return;
      }
      replaceEntries(result, data);
      ensure(app.modelProvider);
      publish();
    }, failure -> {
      if (revision != listRevision) return;
      loading = false;
      unsupported = methodMissing(failure);
      listError = unsupported ? "" : ConnectionFailure.reason(failure);
      publish();
    });
    publish();
  }

  private void replaceEntries(JSONObject result, JSONArray data) {
    Map<String, Entry> previous = new LinkedHashMap<>(entries);
    entries.clear();
    for (int i = 0; i < data.length(); i++) {
      JSONObject row = data.optJSONObject(i);
      if (row == null) continue;
      Entry entry = put(row);
      Entry old = previous.get(entry.id);
      if (old != null && !entry.sameRoute(old)) catalogs.remove(entry.id);
    }
    catalogs.keySet().retainAll(entries.keySet());
    defaultId = id(result, "defaultProviderId");
    listError = "";
    supported = true;
  }

  private Entry put(JSONObject row) {
    Entry entry = new Entry(row);
    if (!entry.id.isEmpty()) entries.put(entry.id, entry);
    return entry;
  }

  String name(String id) {
    Entry entry = entries.get(id);
    return entry == null ? id : entry.name;
  }

  String effectiveId(String id) { return id.isEmpty() ? defaultId : id; }

  boolean isOpenAi(String id) {
    Entry entry = entries.get(id);
    return "openai".equals(id) || entry != null && "openai".equals(entry.type);
  }

  String openAiId() {
    if (isOpenAi(defaultId)) return defaultId;
    for (String id : entries.keySet()) if (isOpenAi(id)) return id;
    return "";
  }

  List<String> otherIds() {
    List<String> ids = new ArrayList<>();
    for (String id : entries.keySet()) if (!isOpenAi(id)) ids.add(id);
    return ids;
  }

  Models models(String id) { return catalogs.computeIfAbsent(id, key -> new Models()); }

  boolean canWrite() { return app.rpcAvailable() && supported && !writeUnsupported && !saving; }

  boolean needsModel(String provider) {
    Entry entry = entries.get(provider);
    return entry != null && entry.isGateway();
  }

  String defaultModel(String provider) {
    Entry entry = entries.get(provider);
    String stored = modelPreferences().getString(preferenceKey(provider) + "/model", "");
    if (!stored.isEmpty()) return stored;
    return entry != null && entry.isDeepSeek() ? ProviderModels.DEEPSEEK_DEFAULT : "";
  }

  String catalogPath(String provider) {
    return modelPreferences().getString(preferenceKey(provider) + "/catalog", "");
  }

  void saveModelPreferences(String provider, String model, String catalog) {
    if (app.profile == null || !needsModel(provider)) return;
    String key = preferenceKey(provider);
    modelPreferences().edit().putString(key + "/model", model).putString(key + "/catalog", catalog).apply();
    publish();
  }

  private SharedPreferences modelPreferences() { return app.getSharedPreferences("gateway_models", 0); }

  private String preferenceKey(String provider) { return (app.profile == null ? "" : app.profile.id) + "/" + provider; }

  private JSONArray scopedModels(String provider) {
    Models catalog = catalogs.get(provider);
    return catalog == null ? new JSONArray() : catalog.data;
  }

  JSONArray choices(String provider) {
    Entry entry = entries.get(effectiveId(provider));
    JSONArray choices = ProviderModels.nativeChoices(entry, app.modelsFor(provider), app.models,
        app.modelSettings.explicitCatalog && app.modelSettings.cwd.equals(app.currentProject()));
    return entry != null && entry.isDeepSeek() ? ProviderModels.withDeepSeekFallback(choices, app.getAssets()) : choices;
  }

  ProviderThreadCatalog threadCatalog(String method, JSONObject params, SshTransport transport) {
    boolean starting = method.equals("thread/start");
    if (transport == null || !starting && !method.equals("thread/resume") && !method.equals("thread/fork")) return null;
    String thread = id(params, "threadId");
    String provider = starting ? id(params, "modelProvider") : app.modelProvider;
    String model = starting ? id(params, "model") : app.effectiveModel;
    if (!starting) {
      // Existing hosted writers already have a catalog, even when SFTP is unavailable.
      if (app.connectionRecovery.reattachingHeldWriter(thread)) return null;
      if (thread.equals(app.threadId)) {
        if (app.remoteRunning) return null;
      } else {
        ConversationState target = app.conversationStore.get(thread);
        if (target == null || target.remoteRunning) return null;
        provider = target.modelProvider;
        model = target.effectiveModel;
      }
    }
    Entry entry = entries.get(provider);
    if (provider.isEmpty() || isOpenAi(provider) || entry != null && !entry.isGateway()
        || entry == null && (supported || unsupported)) return null;
    boolean explicitCatalog = app.modelSettings.explicitCatalog && app.modelSettings.cwd.equals(app.currentProject());
    return new ProviderThreadCatalog(transport, app.getAssets(), entry, provider, model, catalogPath(provider),
        starting, explicitCatalog, scopedModels(provider), app.models);
  }

  boolean selectForNewConversation(String provider, String model) {
    if (!app.canSwitchConversation() || !entries.containsKey(provider)) return false;
    if (!app.threadId.isEmpty()) app.newChat();
    app.modelProvider = provider;
    app.model = model;
    app.reasoningEffort = "";
    app.inheritedServiceTier = app.effectiveServiceTier = "";
    app.inheritedTierKnown = app.tierOverrideApplied = false;
    app.chooseServiceTier("");
    return true;
  }

  void save(JSONObject patch, Consumer<Entry> success, Consumer<String> failure) {
    if (!canWrite()) return;
    String target = id(patch, "providerId");
    Entry entry = entries.get(target);
    if (!target.isEmpty() && (entry == null || !entry.canEdit)) return;
    saving = true;
    loading = false;
    listRevision++;
    if (target.isEmpty()) {
      PendingAdd add = new PendingAdd(patch, new HashSet<>(entries.keySet()));
      if (pendingAdd != null && pendingAdd.patch.toString().equals(patch.toString())) {
        reconcile(pendingAdd, success, failure, true);
        return;
      }
      List<Entry> identical = entries.values().stream().filter(add::matches).collect(Collectors.toList());
      if (identical.size() == 1) {
        saving = false;
        success.accept(identical.get(0));
        publish();
        return;
      }
      write(patch, add, success, failure);
    } else if (entry.isGateway() && patch.has("baseUrl")) {
      app.gatewayKeys.allowEndpointChange(target, () -> write(patch, null, success, failure), error -> failSave(failure, error));
    } else write(patch, null, success, failure);
    publish();
  }

  private void write(JSONObject patch, PendingAdd add, Consumer<Entry> success, Consumer<String> failure) {
    String target = id(patch, "providerId");
    app.request("modelProvider/config/write", Json.obj("settings", patch), result -> {
      JSONObject row = Json.object(result, "provider");
      String savedId = id(row, "id");
      if (savedId.isEmpty() || (!target.isEmpty() && !target.equals(savedId))) {
        if (add != null) reconcile(add, success, failure, false);
        else failSave(failure, "");
        return;
      }
      Entry entry = new Entry(row);
      if (!entry.sameRoute(entries.put(entry.id, entry))) catalogs.remove(entry.id);
      saved(entry, success);
    }, error -> {
      writeUnsupported = methodMissing(error);
      Throwable cause = ConnectionFailure.unwrap(error);
      if (add != null && cause instanceof IOException && !(cause instanceof RpcException))
        reconcile(add, success, failure, false);
      else failSave(failure, ConnectionFailure.reason(error));
    });
  }

  private void reconcile(PendingAdd add, Consumer<Entry> success, Consumer<String> failure, boolean retry) {
    pendingAdd = add;
    app.request("modelProvider/list", Json.obj(), result -> {
      JSONArray data = result.optJSONArray("data");
      if (data == null) {
        failSave(failure, UiText.get(R.string.ui_provider_save_unconfirmed));
        return;
      }
      replaceEntries(result, data);
      List<Entry> matches = entries.values().stream()
          .filter(entry -> !add.existing.contains(entry.id) && add.matches(entry)).collect(Collectors.toList());
      if (matches.size() == 1) saved(matches.get(0), success);
      else if (matches.isEmpty()) {
        pendingAdd = null;
        if (retry) write(add.patch, new PendingAdd(add.patch, new HashSet<>(entries.keySet())), success, failure);
        else failSave(failure, UiText.get(R.string.ui_provider_save_retry));
      } else failSave(failure, UiText.get(R.string.ui_provider_save_unconfirmed));
    }, error -> failSave(failure, UiText.get(R.string.ui_provider_save_unconfirmed)));
    publish();
  }

  private void saved(Entry entry, Consumer<Entry> success) {
    saving = false;
    if (pendingAdd != null && pendingAdd.matches(entry)) pendingAdd = null;
    models(entry.id).saved = true;
    success.accept(entry);
    refresh(entry.id);
    if (entry.id.equals(defaultId)) app.refreshModels();
    publish();
  }

  private void failSave(Consumer<String> failure, String message) {
    saving = false;
    failure.accept(message);
    publish();
  }

  void ensure(String id) {
    if (supported && !id.isEmpty() && !models(id).ready) refresh(id);
  }

  void refresh(String id) {
    if (id.isEmpty() || !app.rpcAvailable() || !supported) return;
    Models catalog = models(id);
    if (catalog.loading) return;
    catalog.loading = true;
    catalog.status = "正在刷新模型…";
    app.loadModelCatalog(id, (data, failure) -> {
      if (catalogs.get(id) != catalog) return;
      catalog.loading = false;
      if (failure == null) {
        catalog.data = data;
        catalog.ready = data.length() > 0;
        catalog.catalogPending = false;
        catalog.status = "已同步远端模型";
        if (!catalog.ready) catalog.status = needsModel(id) ? "" : "远端未返回可选模型，可使用远端默认";
      } else {
        catalog.status = "刷新失败，保留上次列表：" + ConnectionFailure.reason(failure);
        catalog.catalogPending = entries.containsKey(id) && notConfigured(failure);
      }
      publish();
    });
  }

  void noteStartFailure(String provider, Models snapshot, Throwable error) {
    if (snapshot != null && catalogs.get(provider) == snapshot && notConfigured(error)) {
      snapshot.activationRequired = true;
      presentationRevision++;
    }
  }

  void noteTurnResult(String provider, Models snapshot, String status, String message) {
    if (catalogs.get(provider) != snapshot) return;
    Entry entry = entries.get(provider);
    String variable = entry == null ? "" : entry.envKey();
    String error = message.toLowerCase(Locale.ROOT);
    if ("completed".equals(status)) {
      snapshot.verified = true;
      snapshot.missingKey = "";
      snapshot.activationRequired = false;
    } else if (!variable.isEmpty() && message.contains(variable) && error.contains("environment variable")) {
      snapshot.verified = false;
      snapshot.missingKey = variable;
    }
    presentationRevision++;
  }

  void credentialsChanged(String provider) {
    Models previous = catalogs.remove(provider);
    Models current = models(provider);
    current.saved = true;
    if (previous != null) { current.data = previous.data; current.ready = previous.ready; }
    loading = false;
    listRevision++;
    publish();
    discover();
  }

  private static boolean notConfigured(Throwable failure) {
    Throwable cause = ConnectionFailure.unwrap(failure);
    return cause instanceof RpcException && ((RpcException) cause).data instanceof JSONObject
        && "modelProviderNotConfigured".equals(id((JSONObject) ((RpcException) cause).data, "type"));
  }

  private void publish() {
    presentationRevision++;
    app.changed();
  }

  static boolean methodMissing(Throwable failure) {
    Throwable cause = ConnectionFailure.unwrap(failure);
    return cause instanceof RpcException && ((RpcException) cause).code == -32601;
  }

  static String id(JSONObject json, String field) {
    return json == null || json.isNull(field) ? "" : json.optString(field);
  }

  static String threadProvider(JSONObject response) {
    String id = id(Json.object(response, "thread"), "modelProvider");
    return id.isEmpty() ? id(response, "modelProvider") : id;
  }
}
