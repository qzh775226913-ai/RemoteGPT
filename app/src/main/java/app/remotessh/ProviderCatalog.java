package app.remotessh;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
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
  }

  static final class Models {
    JSONArray data = new JSONArray();
    String status = "";
    boolean loading, ready, saved, restartRequired;
  }

  private final RemoteApp app;
  final Map<String, Entry> entries = new LinkedHashMap<>();
  private final Map<String, Models> catalogs = new LinkedHashMap<>();
  String defaultId = "", listError = "";
  boolean supported, loading, unsupported, saving, writeUnsupported;
  private int listRevision;
  int presentationRevision;

  ProviderCatalog(RemoteApp app) { this.app = app; }

  void clear() {
    entries.clear();
    catalogs.clear();
    defaultId = listError = "";
    supported = loading = unsupported = saving = writeUnsupported = false;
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
      entries.clear();
      for (int i = 0; i < data.length(); i++) {
        JSONObject row = data.optJSONObject(i);
        if (row != null) put(row);
      }
      defaultId = id(result, "defaultProviderId");
      listError = "";
      supported = true;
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

  boolean requiresRestart(String id) {
    Models catalog = catalogs.get(id.isEmpty() ? defaultId : id);
    return catalog != null && catalog.restartRequired;
  }

  void save(JSONObject patch, Runnable success, Consumer<String> failure) {
    if (!canWrite()) return;
    String target = id(patch, "providerId");
    if (!target.isEmpty() && (!entries.containsKey(target) || !entries.get(target).canEdit)) return;
    saving = true;
    loading = false;
    listRevision++;
    app.request("modelProvider/config/write", Json.obj("settings", patch), result -> {
      saving = false;
      JSONObject row = Json.object(result, "provider");
      String savedId = id(row, "id");
      if (savedId.isEmpty() || (!target.isEmpty() && !target.equals(savedId))) {
        failure.accept("");
        publish();
        return;
      }
      put(row);
      Models synced = new Models();
      synced.saved = true;
      // An existing provider's startup definition may still answer model/list.
      synced.restartRequired = requiresRestart(savedId) || (!target.isEmpty()
          && patch.length() > (patch.has("name") ? 3 : 2));
      catalogs.put(savedId, synced);
      success.run();
      refresh(savedId);
      if (savedId.equals(defaultId)) app.refreshModels();
      publish();
    }, error -> {
      saving = false;
      writeUnsupported = methodMissing(error);
      failure.accept(ConnectionFailure.reason(error));
      publish();
    });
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
        catalog.ready = true;
        catalog.status = data.length() == 0 ? "远端未返回可选模型，可使用远端默认" : "已同步远端模型";
      } else {
        catalog.status = "刷新失败，保留上次列表：" + ConnectionFailure.reason(failure);
        Throwable cause = ConnectionFailure.unwrap(failure);
        if (entries.containsKey(id) && cause instanceof RpcException
            && ((RpcException) cause).data instanceof JSONObject && "modelProviderNotConfigured".equals(
                id((JSONObject) ((RpcException) cause).data, "type"))) catalog.restartRequired = true;
      }
      publish();
    });
  }

  private void publish() {
    presentationRevision++;
    app.changed();
  }

  private static boolean methodMissing(Throwable failure) {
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
