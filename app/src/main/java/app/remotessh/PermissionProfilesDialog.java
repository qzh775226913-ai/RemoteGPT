package app.remotessh;

import android.app.Dialog;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Discovers permission profiles without changing the current turn. */
final class PermissionProfilesDialog {
  private final RemoteApp app;
  private final DialogUi ui;
  private final String thread, cwd;
  private final int generation;
  private final LinearLayout body;
  private final Set<String> cursors = new HashSet<>();
  private final List<JSONObject> profiles = new ArrayList<>();
  private Dialog dialog;
  private final Runnable listener = this::check;
  PermissionProfilesDialog(RemoteApp app, DialogUi ui, boolean wide) {
    this.app = app; this.ui = ui; thread = app.threadId; cwd = app.currentProject(); generation = app.connectionGeneration();
    body = ui.column(); body.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
    body.addView(ui.text(UiText.get(R.string.ui_loading), 14, ui.muted));
    ScrollView scroll = new ScrollView(ui.activity); scroll.addView(body);
    dialog = ui.sheet(UiText.get(R.string.ui_permission_profiles), scroll, wide);
    app.stateListeners.add(listener);
    dialog.setOnDismissListener(d -> app.stateListeners.remove(listener));
    page("");
  }
  private boolean active() { return dialog != null && dialog.isShowing() && app.connected && generation == app.connectionGeneration() && thread.equals(app.threadId) && cwd.equals(app.currentProject()); }
  private void check() { if (!active()) dialog.dismiss(); }
  private void page(String cursor) {
    JSONObject params = Json.obj("cwd", cwd, "limit", 50);
    try { if (!cursor.isEmpty()) params.put("cursor", cursor); } catch (JSONException ignored) {}
    app.requestQuiet("permissionProfile/list", params, result -> {
      if (!active()) return;
      JSONArray rows = result.optJSONArray("data");
      if (rows == null) { failed(); return; }
      for (int i = 0; i < rows.length(); i++) if (rows.optJSONObject(i) != null) profiles.add(rows.optJSONObject(i));
      String next = ProviderCatalog.id(result, "nextCursor");
      if (!next.isEmpty()) {
        if (!cursors.add(next) || cursors.size() > 100) { failed(); return; }
        page(next); return;
      }
      body.removeAllViews();
      for (JSONObject profile : profiles) {
        String id = ProviderCatalog.id(profile, "id"); if (id.isEmpty()) continue;
        Button choice = new Button(ui.activity);
        choice.setAllCaps(false);
        choice.setText(id);
        if (id.equals(app.runtime.permissionProfile)) choice.append(" ✓");
        String description = ProviderCatalog.id(profile, "description");
        if (!description.isEmpty()) {
          choice.append("\n");
          choice.append(description);
        }
        choice.setEnabled(profile.optBoolean("allowed")); body.addView(choice);
        choice.setOnClickListener(v -> {
          if (!active()) return;
          app.choosePermission(PermissionMode.INHERIT);
          app.runtime.permissionProfile = id;
          app.forcedApprovals.selectionChanged();
          app.changed(); dialog.dismiss();
        });
      }
      if (body.getChildCount() == 0) failed();
    }, error -> { if (active()) failed(); });
  }
  private void failed() { body.removeAllViews(); body.addView(ui.text(UiText.get(R.string.ui_permission_profiles_unavailable), 14, ui.muted)); }

}
