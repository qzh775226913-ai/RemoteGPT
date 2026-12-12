package app.remotessh;

import android.app.*;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import org.json.*;

/** The external browser can open a URL, but only the server confirms OAuth success. */
final class McpLoginDialog {
  private final RemoteApp app;
  private final Activity activity;
  private final String name, thread;
  private String login = "";
  private final int generation;
  private final AlertDialog dialog;
  private final Runnable listener = this::refresh;

  McpLoginDialog(Activity activity, RemoteApp app, JSONObject server) {
    this.activity = activity; this.app = app; name = server.optString("name");
    thread = app.threadId; generation = app.connectionGeneration();
    dialog = new AlertDialog.Builder(activity).setTitle(name).setMessage(UiText.get(R.string.ui_loading))
        .setNegativeButton(UiText.get(R.string.ui_close), null)
        .setPositiveButton(UiText.get(R.string.ui_open_browser), null).create();
    app.stateListeners.add(listener);
    dialog.setOnDismissListener(d -> app.stateListeners.remove(listener));
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    JSONObject params = Json.obj("name", name);
    try {
      if (!thread.isEmpty() && app.loadedThreads.contains(thread)) params.put("threadId", thread);
      if (!server.isNull("environmentId")) params.put("environmentId", server.opt("environmentId"));
    } catch (JSONException ignored) {}
    app.requestQuiet("mcpServer/oauth/login", params, result -> {
      if (!active()) return;
      login = ProviderCatalog.id(result, "loginId");
      String address = result.optString("authorizationUrl");
      if (!ServerRequestDialog.browserUrl(address)) { failed(); return; }
      dialog.setMessage(address);
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
        if (!active()) return;
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address))); }
        catch (RuntimeException error) { Toast.makeText(activity, UiText.get(R.string.ui_browser_unavailable), Toast.LENGTH_SHORT).show(); }
      });
      refresh();
    }, e -> failed());
  }
  private boolean active() {
    return dialog.isShowing() && !activity.isDestroyed() && app.connected && app.connectionGeneration() == generation
        && thread.equals(app.threadId) && !app.conversationStore.isScoped();
  }
  private void failed() {
    if (active()) dialog.setMessage(UiText.get(R.string.ui_remote_list_failed));
  }
  private void refresh() {
    if (!active()) { dialog.dismiss(); return; }
    JSONObject p = app.lastMcpLogin;
    if (login.isEmpty() || p == null || !login.equals(p.optString("loginId")) || !name.equals(p.optString("name"))) return;
    dialog.setMessage(UiText.get(p.optBoolean("success") ? R.string.ui_connected_419 : R.string.ui_remote_list_failed));
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
  }
}
