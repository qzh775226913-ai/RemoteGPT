package app.remotessh;

import android.app.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Explicit server queue management. Reads are paginated and never start a turn. */
final class ServerQueueDialog {
  private final ConversationWindow window;
  private final RemoteApp app;
  private final ServerQueue queue;
  private final List<JSONObject> rows = new ArrayList<>();
  private final Set<String> cursors = new HashSet<>(), ids = new HashSet<>();
  private int revision;
  private boolean loading;

  ServerQueueDialog(Activity activity, RemoteApp app) {
    window = new ConversationWindow(activity, app, R.string.ui_server_queue);
    this.app = app; queue = app.runtime.serverQueue;
    window.observe = () -> {
      if (!loading && !queue.pending && revision != app.runtime.queueRevision && !app.replaying) reload();
    };
    reload();
  }

  private void reload() {
    if (loading || !window.active()) return;
    loading=true;
    revision=app.runtime.queueRevision;
    rows.clear(); cursors.clear(); ids.clear();
    window.body.removeAllViews(); window.text(UiText.get(R.string.ui_loading));
    page("");
  }

  private void page(String cursor) {
    JSONObject params=Json.obj("threadId",window.thread,"limit",50);
    if (!cursor.isEmpty()) try { params.put("cursor",cursor); } catch (JSONException ignored) {}
    window.read("thread/queue/list",params,result -> {
      if (revision != app.runtime.queueRevision) { loading=false; reload(); return; }
      JSONArray data=result.optJSONArray("data");
      if (data==null) { failed(); return; }
      for (int i=0; i<data.length(); i++) {
        JSONObject row=data.optJSONObject(i);
        String id=ProviderCatalog.id(row,"id");
        if (id.isEmpty() || !ids.add(id)) { failed(); return; }
        rows.add(row);
      }
      String next=ProviderCatalog.id(result,"nextCursor");
      if (!next.isEmpty()) {
        if (!cursors.add(next)) { failed(); return; }
        page(next); return;
      }
      queue.count=rows.size(); queue.uncertain=false;
      loading=false;
      render();
    },this::failed);
  }

  private void failed() {
    loading=false; window.body.removeAllViews();
    window.text(UiText.get(R.string.ui_queue_failed) + "\n" + UiText.get(R.string.ui_queue_local));
    window.button(R.string.ui_refresh,this::reload);
  }

  private void render() {
    window.body.removeAllViews();
    window.text(UiText.get(R.string.ui_queue_hint));
    if (!window.writable()) window.text(UiText.get(R.string.ui_read_only_try_resuming));
    else if (!app.queuedMessage().isEmpty()) window.text(UiText.get(R.string.ui_a_message_is_already_queued_send_or_cancel_it_first));
    else {
      if (!app.draftText.isEmpty() || !app.draftImages.isEmpty() || !app.draftFiles.isEmpty())
        window.button(R.string.ui_queue_add, () -> {
          if (!queue.add(app, () -> {
            if (!window.active()) return;
            if (queue.uncertain) failed(); else reload();
          })) window.text(UiText.get(R.string.ui_wait_idle));
        });
    }
    if (rows.isEmpty()) window.text(UiText.get(R.string.ui_queue_empty));
    for (JSONObject row : rows) window.button(ServerQueue.preview(row), () -> actions(row));
    window.button(R.string.ui_refresh,this::reload);
  }

  private void actions(JSONObject row) {
    if (!window.writable() || queue.pending || loading || !rows.contains(row)) return;
    String id=row.optString("id");
    Map<Integer,Runnable> actions=new LinkedHashMap<>();
    if (!app.busy && !app.remoteRunning && app.queuedMessage().isEmpty())
      actions.put(R.string.ui_send_queued_message, () -> mutate("start",row,Json.obj("queuedSubmissionId",id)));
    if (row!=rows.get(0)) actions.put(R.string.ui_queue_move, () ->
        mutate("reorder",row,Json.obj("queuedSubmissionIds",ServerQueue.front(rows,id))));
    JSONArray input=row.optJSONArray("input");
    if (input != null && input.length()==1 && input.optJSONObject(0)!=null && "text".equals(input.optJSONObject(0).optString("type")))
      actions.put(R.string.ui_edit, () -> edit(row));
    actions.put(R.string.ui_cancel_queued_message, () -> mutate("delete",row,Json.obj("queuedSubmissionId",id)));
    List<Runnable> handles=new ArrayList<>(actions.values());
    new AlertDialog.Builder(window.activity).setTitle(UiText.get(R.string.ui_server_queue))
        .setItems(actions.keySet().stream().map(k->UiText.get(k)).toArray(String[]::new),(d,n)->handles.get(n).run()).show();
  }

  private void edit(JSONObject row) {
    EditText text=new EditText(window.activity); text.setText(ServerQueue.preview(row));
    new AlertDialog.Builder(window.activity).setTitle(UiText.get(R.string.ui_edit)).setView(text)
        .setNegativeButton(UiText.get(R.string.ui_cancel),null)
        .setPositiveButton(UiText.get(R.string.ui_save),(d,w)-> {
          String value=text.getText().toString();
          if (!value.trim().isEmpty()) mutate("update",row,Json.obj("queuedSubmissionId",row.optString("id"),
              "input",new JSONArray().put(Json.obj("type","text","text",value))));
        }).show();
  }

  private void mutate(String action,JSONObject row,JSONObject params) {
    if (!window.writable() || queue.pending || loading || revision!=app.runtime.queueRevision || !rows.contains(row)) return;
    if (action.equals("start") && (app.busy || app.remoteRunning || !app.queuedMessage().isEmpty())) return;
    try { params.put("threadId",window.thread); } catch (JSONException ignored) {}
    queue.pending=true; app.changed();
    app.requestQuiet("thread/queue/"+action,params,result -> {
      queue.pending=false;
      JSONObject turn=result.optJSONObject("turn");
      if (turn!=null && !turn.isNull("id") && "inProgress".equals(turn.optString("status"))
          && app.turnId.isEmpty() && !app.runtime.completedTurns.contains(turn.optString("id"))) {
        app.turnId=turn.optString("id"); app.busy=app.remoteRunning=true;
        app.runtime.activity.begin(app.turnId);
      }
      if (window.active()) reload();
      app.changed();
    },error -> {
      queue.pending=false;
      if (window.active()) failed();
      app.changed();
    });
  }
}
