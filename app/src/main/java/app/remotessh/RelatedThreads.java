package app.remotessh;

import android.app.*;
import android.widget.Button;
import java.util.*;
import org.json.*;

/** Browse descendants without acquiring a writer or changing the parent selection. */
final class RelatedThreads {
  final ConversationWindow window;
  private final Set<String> seen = new HashSet<>(), cursors = new HashSet<>();

  RelatedThreads(Activity activity, RemoteApp app) {
    window = new ConversationWindow(activity, app, R.string.ui_agent_threads);
    page("");
  }

  private void page(String cursor) {
    JSONArray kinds = new JSONArray();
    for (String kind : new String[]{"subAgent","subAgentReview","subAgentCompact","subAgentThreadSpawn","subAgentOther"}) kinds.put(kind);
    JSONObject params = Json.obj("ancestorThreadId", window.thread, "sourceKinds", kinds, "modelProviders", new JSONArray(), "limit", 40);
    if (!cursor.isEmpty()) try { params.put("cursor",cursor); } catch (JSONException ignored) {}
    window.read("thread/list", params, result -> {
      JSONArray threads = result.optJSONArray("data");
      if (threads == null) { window.failure(); return; }
      for (int i=0; i<threads.length(); i++) {
        JSONObject thread = threads.optJSONObject(i);
        if (thread == null) continue;
        String id = ProviderCatalog.id(thread,"id");
        if (id.isEmpty() || id.equals(window.thread) || !seen.add(id)) continue;
        String name = window.app.restoredTitle(thread,id,ProviderCatalog.id(thread,"agentNickname"));
        String status = Json.object(thread,"status").optString("type");
        window.button((name.isEmpty() ? id : name) + " · " + status, () -> {
          ConversationWindow child = new ConversationWindow(window.activity, window.app, R.string.ui_agent_read_only);
          items(child, id, "", new HashSet<>());
        });
      }
      String next = ProviderCatalog.id(result,"nextCursor");
      if (!next.isEmpty() && cursors.add(next)) page(next);
      else if (seen.isEmpty()) window.text(UiText.get(R.string.ui_no_conversations));
    }, window::failure);
  }

  private void items(ConversationWindow child, String id, String cursor, Set<String> cursors) {
    JSONObject params = Json.obj("threadId",id,"sortDirection","desc","limit",25);
    if (!cursor.isEmpty()) try { params.put("cursor",cursor); } catch (JSONException ignored) {}
    child.read("thread/items/list",params, result -> {
      JSONArray rows = result.optJSONArray("data");
      if (rows == null) { child.failure(); return; }
      child.body.removeAllViews();
      String next = ProviderCatalog.id(result,"nextCursor");
      if (!next.isEmpty() && cursors.add(next))
        child.button(R.string.ui_load_older_messages, () -> items(child,id,next,cursors));
      if (rows.length() == 0) child.text(UiText.get(R.string.ui_no_conversations));
      for (int i=rows.length()-1; i>=0; i--) {
        JSONObject row = rows.optJSONObject(i);
        if (row == null || row.optJSONObject("item") == null) continue;
        ChatItem item = ChatItem.from(row.optJSONObject("item"));
        child.text(item.text + (item.detail.isEmpty() ? "" : "\n" + item.detail) + "\n");
      }
      child.button(R.string.ui_refresh, () -> items(child,id,"",new HashSet<>()));
    }, child::failure);
  }
}
