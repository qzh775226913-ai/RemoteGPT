package app.remotessh;

import android.app.*;
import android.widget.*;
import java.util.function.Consumer;
import org.json.*;

/** Binds a dialog and its asynchronous reads to one visible thread and connection. */
final class ConversationWindow {
  final Activity activity;
  final RemoteApp app;
  final String thread;
  final int generation;
  final LinearLayout body;
  final AlertDialog dialog;
  private final Runnable listener = this::refresh;
  Runnable observe;

  ConversationWindow(Activity activity, RemoteApp app, int title) {
    this.activity = activity; this.app = app;
    thread = app.threadId; generation = app.connectionGeneration();
    body = new LinearLayout(activity); body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(activity.getResources().getDisplayMetrics().density * 18);
    body.setPadding(pad, pad/2, pad, pad/2);
    ScrollView scroll = new ScrollView(activity); scroll.addView(body);
    dialog = new AlertDialog.Builder(activity).setTitle(UiText.get(title)).setView(scroll)
        .setNegativeButton(UiText.get(R.string.ui_close), null).show();
    app.stateListeners.add(listener);
    dialog.setOnDismissListener(d -> app.stateListeners.remove(listener));
  }

  boolean active() {
    return dialog.isShowing() && !activity.isDestroyed() && !activity.isFinishing()
        && generation == app.connectionGeneration() && thread.equals(app.threadId)
        && !app.conversationStore.isScoped() && app.connected;
  }
  boolean writable() {
    return active() && !thread.isEmpty() && !app.readOnly && !app.replaying && !app.recoveryInProgress()
        && !app.isRestartingRemote() && !app.runtime.changingThread && !app.runtime.archived && app.runtime.activity.directInput;
  }
  private void refresh() {
    if (!active()) dialog.dismiss();
    else if (observe != null) observe.run();
  }
  TextView text(String value) {
    TextView label = new TextView(activity); label.setText(value);
    label.setTextSize(15); label.setTextIsSelectable(true);
    body.addView(label); return label;
  }
  Button button(int id, Runnable action) { return button(UiText.get(id), action); }
  Button button(String label, Runnable action) {
    Button button = new Button(activity); button.setText(label); button.setAllCaps(false);
    button.setOnClickListener(v -> { if (active()) action.run(); });
    body.addView(button); return button;
  }
  void read(String method, JSONObject params, Consumer<JSONObject> done, Runnable failed) {
    app.requestQuiet(method, params,
        result -> app.main.post(() -> { if (active()) done.accept(result); }),
        error -> app.main.post(() -> { if (active()) failed.run(); }));
  }
  void failure() { text(UiText.get(R.string.ui_remote_list_failed)); }
}
