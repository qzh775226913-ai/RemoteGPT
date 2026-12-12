package app.remotessh;

import android.widget.*;
import java.util.*;
import org.json.*;

/** A user-selected subset of the exact requested permissions, with explicit lifetime. */
final class PermissionGrantForm {
  final LinearLayout view;
  private final List<CheckBox> boxes = new ArrayList<>();
  private final List<String> groups = new ArrayList<>();
  private final List<Object> values = new ArrayList<>();
  private final JSONObject requested;
  private final CheckBox session;

  PermissionGrantForm(DialogUi ui, JSONObject requested) {
    this.requested = requested;
    view = ui.column();
    view.addView(ui.text(UiText.get(R.string.ui_permission_subset), 14, ui.muted));
    JSONObject fs = requested.optJSONObject("fileSystem");
    if (fs != null) for (String group : new String[]{"read", "write", "entries"}) {
      JSONArray rows = fs.optJSONArray(group);
      if (rows == null) continue;
      for (int i = 0; i < rows.length(); i++) {
        Object value = rows.opt(i);
        String label = group + ": " + value;
        if (value instanceof JSONObject) {
          JSONObject entry = (JSONObject) value;
          label = entry.optString("access") + ": " + entry.opt("path");
        }
        add(ui, group, value, label);
      }
    }
    if (Json.object(requested, "network").optBoolean("enabled"))
      add(ui, "network", true, UiText.get(R.string.ui_network_access));
    session = new CheckBox(ui.activity);
    session.setText(UiText.get(R.string.ui_grant_session)); session.setTextColor(ui.fg);
    view.addView(session);
  }

  private void add(DialogUi ui, String group, Object value, String label) {
    CheckBox box = new CheckBox(ui.activity); box.setText(label); box.setTextColor(ui.fg);
    if (value instanceof JSONObject && "deny".equals(((JSONObject) value).optString("access"))) { box.setChecked(true); box.setEnabled(false); }
    boxes.add(box); groups.add(group); values.add(value); view.addView(box);
  }

  JSONObject result() {
    JSONObject granted = new JSONObject(), fs = new JSONObject();
    try {
      for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isChecked()) {
        String group = groups.get(i);
        if (group.equals("network")) granted.put("network", Json.obj("enabled", true));
        else {
          JSONArray entries = fs.optJSONArray(group);
          if (entries == null) { entries = new JSONArray(); fs.put(group, entries); }
          entries.put(values.get(i));
        }
      }
      if (fs.length() > 0) {
        JSONObject original = Json.object(requested, "fileSystem");
        if (!original.isNull("globScanMaxDepth")) fs.put("globScanMaxDepth", original.opt("globScanMaxDepth"));
        granted.put("fileSystem", fs);
      }
    } catch (JSONException error) { throw new IllegalStateException(error); }
    return ServerInteraction.permissionResult(granted, session.isChecked());
  }
}
