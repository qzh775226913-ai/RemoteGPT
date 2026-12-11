package app.remotessh;

import java.util.*;
import org.json.*;

/** Cursor and in-flight request identity travel with the conversation snapshot. */
final class ConversationHistory {
  static final class State {
    String cursor = "";
    boolean loading;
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
    app.applyThread(response, id, true);
    if (response.optBoolean("historyPaged") && !previous.visited.isEmpty()) {
      Set<String> seen = new HashSet<>();
      for (ChatItem item : app.items) seen.add(item.turnId + "\n" + item.id);
      retained.removeIf(item -> seen.contains(item.turnId + "\n" + item.id));
      app.items.addAll(0, retained);
      app.historyState = previous;
      app.changed();
    }
  }

  boolean hasMore() { return !app.historyState.cursor.isEmpty(); }

  void more(Runnable rendered) {
    State state = app.historyState;
    if (!app.connected || state.loading || state.cursor.isEmpty()) return;
    state.loading = true;
    String cursor = state.cursor;
    JSONObject params = HistoryProtocol.pageParams();
    try { params.put("threadId", app.threadId); params.put("cursor", cursor); }
    catch (JSONException ignored) {}
    app.requestQuiet("thread/turns/list", params, response -> {
      if (app.historyState != state) return;
      state.loading = false;
      JSONArray data = response.optJSONArray("data");
      if (data == null) { app.error = UiText.get(R.string.ui_history_page_failed); app.changed(); return; }
      String next = ProviderCatalog.id(response, "nextCursor");
      if (next.equals(cursor) || state.visited.contains(next)) {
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
      state.visited.add(cursor);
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
