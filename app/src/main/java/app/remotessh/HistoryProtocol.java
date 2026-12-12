package app.remotessh;

import java.util.function.BiConsumer;
import org.json.*;

/** Normalizes the bounded history protocol before the existing snapshot callback. */
final class HistoryProtocol {
  static final int PAGE_SIZE = 8;

  static void request(RpcClient rpc, String method, JSONObject params, boolean paging,
      BiConsumer<JSONObject, Throwable> callback) {
    if (paging && method.equals("thread/turns/list") && params.has("cursor")) {
      new OlderTurns(rpc, params, callback).load();
      return;
    }
    boolean read = method.equals("thread/read") && params.optBoolean("includeTurns");
    boolean resume = method.equals("thread/resume") || method.equals("thread/fork");
    if (!paging || !read && !resume) { rpc.request(method, params, callback); return; }
    JSONObject wire = copy(params);
    try {
      if (read) wire.put("includeTurns", false);
      else {
        wire.put("excludeTurns", true);
        if (method.equals("thread/resume")) wire.put("initialTurnsPage", pageParams());
      }
    } catch (JSONException error) { callback.accept(null, error); return; }
    rpc.request(method, wire, (response, failure) -> {
      if (failure != null) { callback.accept(null, failure); return; }
      JSONObject initial = response.optJSONObject("initialTurnsPage");
      if (initial != null) { normalize(response, initial, callback); return; }
      JSONArray existing = Json.object(response, "thread").optJSONArray("turns");
      // A running older host may return its saved complete baseline.
      if (response.optBoolean("remoteReplay") && !response.optBoolean("remoteNeedsPage") || !read && existing != null && existing.length() > 0) {
        callback.accept(response, null); return;
      }
      String id = ProviderCatalog.id(response.optJSONObject("thread"), "id");
      if (id.isEmpty()) { callback.accept(null, new JSONException("Missing thread id")); return; }
      JSONObject page = pageParams();
      try { page.put("threadId", id); } catch (JSONException ignored) {}
      rpc.request("thread/turns/list", page, (history, error) -> {
        if (method.equals("thread/fork") && (error != null || history.optJSONArray("data") == null)) {
          // The fork already exists. A failed page must never repeat the mutation.
          try { response.put("historyPageFailed", true); } catch (JSONException ignored) {}
          callback.accept(response, null);
        } else if (error == null) normalize(response, history, callback);
        else if (ProviderCatalog.methodMissing(error)) rpc.request(method, params, callback);
        else callback.accept(null, error);
      });
    });
  }

  static JSONObject pageParams() {
    return Json.obj("limit", PAGE_SIZE, "sortDirection", "desc", "itemsView", "full");
  }

  static JSONObject copy(JSONObject value) {
    try { return new JSONObject(value.toString()); }
    catch (JSONException error) { throw new IllegalArgumentException(error); }
  }

  static void normalize(JSONObject response, JSONObject page, BiConsumer<JSONObject, Throwable> callback) {
    try {
      JSONArray rows = page.getJSONArray("data"), chronological = new JSONArray();
      for (int i = rows.length() - 1; i >= 0; i--) chronological.put(rows.get(i));
      Json.object(response, "thread").put("turns", chronological);
      response.put("historyPageCursor", page.opt("nextCursor"));
      response.put("historyPaged", true);
    } catch (JSONException error) { callback.accept(null, error); return; }
    callback.accept(response, null);
  }
}
