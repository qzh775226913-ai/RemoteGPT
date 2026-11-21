package app.remotessh;

import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only App Server directory, scoped to the current SSH connection. */
final class ProviderCatalog {
  static final class Models {
    JSONArray data = new JSONArray();
    String status = "";
    boolean loading, ready;
  }

  private final RemoteApp app;
  final Map<String, String> names = new LinkedHashMap<>();
  private final Map<String, Models> catalogs = new LinkedHashMap<>();
  boolean supported;
  private boolean loading, unsupported;

  ProviderCatalog(RemoteApp app) { this.app = app; }

  void clear() {
    names.clear();
    catalogs.clear();
    supported = loading = unsupported = false;
  }

  void discover() {
    if (!app.rpcAvailable() || loading || unsupported) return;
    loading = true;
    app.request("modelProvider/list", Json.obj(), result -> {
      loading = false;
      JSONArray data = result.optJSONArray("data");
      if (data == null) return;
      names.clear();
      for (int i = 0; i < data.length(); i++) {
        JSONObject row = data.optJSONObject(i);
        String id = id(row, "id");
        if (!id.isEmpty()) names.put(id, id(row, "name"));
      }
      supported = true;
      ensure(app.modelProvider);
      app.changed();
    }, failure -> {
      loading = false;
      if (failure instanceof RpcException && ((RpcException) failure).code == -32601) unsupported = true;
      else app.reportFailure("modelProvider/list", Json.obj(), failure);
      app.changed();
    });
  }

  String name(String id) {
    String name = names.get(id);
    return name == null || name.isEmpty() ? id : name;
  }

  Models models(String id) { return catalogs.computeIfAbsent(id, key -> new Models()); }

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
      catalog.loading = false;
      if (failure == null) {
        catalog.data = data;
        catalog.ready = true;
        catalog.status = data.length() == 0 ? "远端未返回可选模型，可使用远端默认" : "已同步远端模型";
      } else {
        catalog.status = "刷新失败，保留上次列表：" + ConnectionFailure.reason(failure);
      }
      app.changed();
    });
  }

  static String id(JSONObject json, String field) {
    return json == null || json.isNull(field) ? "" : json.optString(field);
  }

  static String threadProvider(JSONObject response) {
    String id = id(Json.object(response, "thread"), "modelProvider");
    return id.isEmpty() ? id(response, "modelProvider") : id;
  }
}
