package app.remotessh;

import android.app.*;
import java.util.*;
import org.json.*;

/** Non-destructive thread management. A fork owns its own snapshot, writer and draft. */
final class ThreadActions {
  final Activity activity;
  final RemoteApp app;
  final String source;
  final int generation;
  private final Set<String> seen = new HashSet<>();

  ThreadActions(Activity activity, RemoteApp app) {
    this.activity=activity; this.app=app; source=app.threadId; generation=app.connectionGeneration();
  }

  boolean current() {
    return app.connected && !activity.isDestroyed() && generation == app.connectionGeneration()
        && source.equals(app.threadId) && !app.conversationStore.isScoped();
  }
  boolean idle() {
    return current() && app.canSwitchConversation() && !app.busy && !app.remoteRunning
        && !app.runtime.serverQueue.pending && app.approvals.isEmpty() && app.queuedMessage().isEmpty() && !app.runtime.changingThread;
  }
  private void waitIdle() {
    new AlertDialog.Builder(activity).setMessage(UiText.get(R.string.ui_wait_idle))
        .setPositiveButton(UiText.get(R.string.ui_close),null).show();
  }
  void archive() {
    if (!idle()) { waitIdle(); return; }
    new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_archive))
        .setMessage(app.threadTitle + "\n" + source)
        .setNegativeButton(UiText.get(R.string.ui_cancel),null)
        .setPositiveButton(UiText.get(R.string.ui_archive),(d,w) -> {
          if (!idle()) return;
          app.runtime.changingThread = true; app.changed();
          app.request("thread/archive",Json.obj("threadId",source), result -> {
            app.runtime.changingThread = false;
            archived(app, true);
            if (current()) app.newChat();
            app.refreshThreads(false);
          }, e -> app.runtime.changingThread = false);
        }).show();
  }

  static void archived(RemoteApp app, boolean archived) {
    app.runtime.archived = archived;
    if (archived) {
      app.loadedThreads.remove(app.threadId);
      app.readOnly = true;
    }
    app.changed();
  }

  void archives() {
    ConversationWindow window = new ConversationWindow(activity,app,R.string.ui_archives);
    list(window,"");
  }
  private void list(ConversationWindow window,String cursor) {
    JSONObject params = Json.obj("archived",true,"limit",40,"modelProviders",new JSONArray());
    if (!cursor.isEmpty()) try { params.put("cursor",cursor); } catch (JSONException ignored) {}
    window.read("thread/list",params,result -> {
      JSONArray rows = result.optJSONArray("data");
      if (rows == null) { window.failure(); return; }
      window.body.removeAllViews();
      for (int i=0; i<rows.length(); i++) {
        JSONObject row = rows.optJSONObject(i);
        String id = ProviderCatalog.id(row,"id");
        if (id.isEmpty()) continue;
        String title = app.restoredTitle(row,id,id);
        window.button(title + "\n" + ProviderCatalog.id(row,"cwd"), () ->
          new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_unarchive))
            .setMessage(title + "\n" + id).setNegativeButton(UiText.get(R.string.ui_cancel),null)
            .setPositiveButton(UiText.get(R.string.ui_unarchive),(d,w) -> {
              if (!window.active()) return;
              window.dialog.dismiss();
              app.request("thread/unarchive",Json.obj("threadId",id), ok -> {
                archived(app,false);
                app.refreshThreads(false);
              });
            }).show());
      }
      String next = ProviderCatalog.id(result,"nextCursor");
      if (!next.isEmpty() && seen.add(next)) window.button(R.string.ui_load_older_messages, () -> list(window,next));
      if (window.body.getChildCount()==0) window.text(UiText.get(R.string.ui_no_conversations));
    },window::failure);
  }

  void fork() {
    if (app.runtime.changingThread || !app.canSwitchConversation()) { waitIdle(); return; }
    ConversationWindow window = new ConversationWindow(activity,app,R.string.ui_fork);
    drawTurns(window);
  }
  private void drawTurns(ConversationWindow window) {
    window.body.removeAllViews();
    Map<String,String> turns = new LinkedHashMap<>();
    for (ChatItem item : app.items) {
      if (item.turnId.isEmpty()) continue;
      turns.putIfAbsent(item.turnId, item.turnId);
      if (item.user() && !item.text.isEmpty()) turns.put(item.turnId, item.text);
    }
    List<String> ids = new ArrayList<>(turns.keySet());
    Collections.reverse(ids);
    for (String id : ids) {
      String name = turns.get(id);
      window.button(name.length()>160 ? name.substring(0,160)+"…" : name, () -> {
        AlertDialog.Builder choice = new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_fork))
            .setMessage(name).setNegativeButton(UiText.get(R.string.ui_cancel),null)
            .setNeutralButton(UiText.get(R.string.ui_fork_before), (d,w) -> forkAt(window,id,false));
        if (!id.equals(app.turnId)) choice.setPositiveButton(UiText.get(R.string.ui_fork_after), (d,w) -> forkAt(window,id,true));
        choice.show();
      });
    }
    if (app.history.hasMore()) window.button(R.string.ui_load_older_messages, () ->
        app.history.more(() -> { if (window.active()) drawTurns(window); }));
    if (window.body.getChildCount()==0) window.text(UiText.get(R.string.ui_no_conversations));
  }

  static JSONObject forkParams(RemoteApp app, String id, boolean inclusive) {
    JSONObject p = Json.obj("threadId",app.threadId,inclusive ? "lastTurnId" : "beforeTurnId",id,"deferGoalContinuation",true);
    try {
      if (!app.modelProvider.isEmpty()) p.put("modelProvider",app.modelProvider);
      if (!app.effectiveModel.isEmpty()) p.put("model",app.effectiveModel);
    } catch (JSONException ignored) {}
    return p;
  }
  private void forkAt(ConversationWindow window,String id,boolean inclusive) {
    if (!window.active() || !app.canSwitchConversation() || app.runtime.changingThread || inclusive && id.equals(app.turnId)) return;
    window.dialog.dismiss();
    app.runtime.changingThread = true; app.changed();
    app.request("thread/fork",forkParams(app,id,inclusive), result -> {
      app.runtime.changingThread = false;
      String created = ProviderCatalog.id(result.optJSONObject("thread"),"id");
      if (created.isEmpty() || created.equals(source)) { app.error=UiText.get(R.string.ui_history_page_failed); app.changed(); return; }
      if (current() && app.canSwitchConversation()) app.select(created);
      app.inConversation(created, () -> {
        app.applyThread(result,created,false);
        if (result.optBoolean("historyPageFailed")) { app.error=UiText.get(R.string.ui_history_page_failed); app.historyState.retryFirst=true; }
      });
      app.refreshThreads(false); app.changed();
    }, e -> app.runtime.changingThread = false);
  }
}
