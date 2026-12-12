package app.remotessh;

import java.util.*;
import org.json.*;

/** Cursor and in-flight request identity travel with the conversation snapshot. */
final class ConversationHistory {
  static final class State {
    String cursor = "";
    boolean loading, retryFirst;
    final Set<String> visited = new HashSet<>();
  }

  private final RemoteApp app;
  ConversationHistory(RemoteApp app) { this.app = app; }

  boolean supported() {
    return RemoteVersion.newer(app.remoteVersion.running, "0.169.0");
  }

  void apply(JSONObject response) {
    State state = new State();
    if (response.optBoolean("historyPaged")) state.cursor = ProviderCatalog.id(response, "historyPageCursor");
    app.historyState = state;
  }

  void refresh(JSONObject response, String id) {
    State previous = app.historyState;
    List<ChatItem> retained = new ArrayList<>(app.items);
    if (!previous.visited.isEmpty() && response.optBoolean("historyPaged")) {
      Set<String> incoming = new HashSet<>();
      JSONArray turns = Json.object(response,"thread").optJSONArray("turns");
      if (turns != null) for (int i=0;i<turns.length();i++) incoming.add(ProviderCatalog.id(turns.optJSONObject(i),"id"));
      int overlap = 0;
      while (overlap < retained.size() && !incoming.contains(retained.get(overlap).turnId)) overlap++;
      if (overlap == retained.size()) retained.clear();
      else retained.subList(overlap,retained.size()).clear();
    }
    app.applyThread(response, id, true);
    if (response.optBoolean("historyPaged") && !previous.visited.isEmpty() && !retained.isEmpty()) {
      Set<String> seen = new HashSet<>();
      for (ChatItem item : app.items) seen.add(item.turnId + "\n" + item.id);
      retained.removeIf(item -> seen.contains(item.turnId + "\n" + item.id));
      app.items.addAll(0, retained);
      app.historyState = previous;
      app.changed();
    }
  }

  void detail(ChatItem item, java.util.function.Consumer<ChatItem> show) {
    State state = app.historyState;
    String thread = app.threadId;
    JSONObject params = Json.obj("threadId",thread,"turnId",item.turnId,"itemIds",new JSONArray().put(item.id));
    app.requestQuiet("thread/items/read",params,response -> {
      if (app.conversationStore.isScoped() || state != app.historyState || !thread.equals(app.threadId)) return;
      JSONArray rows = response.optJSONArray("data");
      JSONObject row = rows == null ? null : rows.optJSONObject(0);
      JSONObject result = row == null ? null : row.optJSONObject("item");
      if (result == null || !item.id.equals(result.optString("id")) || !item.type.equals(result.optString("type"))
          || !item.turnId.equals(row.optString("turnId")) || row.optBoolean("outputDeferred")) {
        app.error = UiText.get(R.string.ui_history_page_failed); app.changed(); return;
      }
      ChatItem loaded = ChatItem.from(result); loaded.turnId = item.turnId;
      for (int i = 0; i < app.items.size(); i++) {
        ChatItem existing = app.items.get(i);
        if (existing.deferred && existing.id.equals(item.id) && existing.turnId.equals(item.turnId)) {
          app.items.set(i, loaded);
          item.detail = loaded.detail; item.deferred = false;
          show.accept(loaded); app.changed(); return;
        }
      }
    }, failure -> {
      if (app.historyState == state) { app.error = UiText.get(R.string.ui_history_page_failed); app.changed(); }
    });
  }

  boolean hasMore() { return app.historyState.retryFirst || !app.historyState.cursor.isEmpty(); }

  void more(Runnable rendered) {
    State state = app.historyState;
    if (!app.connected || state.loading || !hasMore()) return;
    state.loading = true;
    String cursor = state.cursor;
    JSONObject params = HistoryProtocol.pageParams();
    try { params.put("threadId", app.threadId); if (!cursor.isEmpty()) params.put("cursor", cursor); }
    catch (JSONException ignored) {}
    app.requestQuiet("thread/turns/list", params, response -> {
      if (app.historyState != state) return;
      state.loading = false;
      JSONArray data = response.optJSONArray("data");
      if (data == null) { app.error = UiText.get(R.string.ui_history_page_failed); app.changed(); return; }
      String next = ProviderCatalog.id(response, "nextCursor");
      if (!next.isEmpty() && (next.equals(cursor) || state.visited.contains(next))) {
        app.error = UiText.get(R.string.ui_history_page_failed); app.changed(); return;
      }
      List<ChatItem> older = new ArrayList<>();
      Set<String> seen = new HashSet<>();
      for (ChatItem item : app.items) seen.add(item.turnId + "\n" + item.id);
      for (int t = data.length() - 1; t >= 0; t--) {
        JSONObject turn = data.optJSONObject(t);
        if (turn == null) continue;
        JSONArray items = turn.optJSONArray("items");
        if (items == null) continue;
        for (int i = 0; i < items.length(); i++) {
          JSONObject raw = items.optJSONObject(i);
          if (raw == null) continue;
          ChatItem item = ChatItem.from(raw);
          item.turnId = turn.optString("id");
          if (seen.add(item.turnId + "\n" + item.id)) older.add(item);
        }
      }
      app.items.addAll(0, older);
      state.retryFirst = false;
      if (!cursor.isEmpty()) state.visited.add(cursor);
      state.cursor = next;
      if (app.threadId.equals(params.optString("threadId")) && !app.conversationStore.isScoped()) rendered.run();
      app.changed();
    }, failure -> {
      if (app.historyState != state) return;
      state.loading = false;
      app.error = UiText.get(R.string.ui_history_page_failed);
      app.changed();
    });
    app.changed();
  }
}
