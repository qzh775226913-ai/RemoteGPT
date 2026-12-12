package app.remotessh;

import android.app.*;
import java.util.*;
import org.json.*;

/** Read the active project's marketplace and insert only installed, enabled plugin IDs. */
final class PluginDirectory {
  private final Activity activity;
  private final RemoteApp app;
  private final String cwd, thread;
  private final int generation;
  private final CapabilityDirectoryDialog directory;

  PluginDirectory(Activity activity, RemoteApp app) {
    this.activity = activity; this.app = app;
    cwd = app.currentProject(); thread = app.threadId; generation = app.connectionGeneration();
    directory = new CapabilityDirectoryDialog(activity,UiText.get(R.string.ui_plugins),UiText.get(R.string.ui_no_matching_entries));
    JSONObject params = cwd.isEmpty() ? Json.obj() : Json.obj("cwds",new JSONArray().put(cwd));
    app.requestQuiet("plugin/list",params,result -> {
      if (!active()) return;
      JSONArray markets = result.optJSONArray("marketplaces");
      if (markets == null) { directory.showError(); return; }
      List<CapabilityDirectoryDialog.Entry> rows = new ArrayList<>();
      for (int i=0; i<markets.length(); i++) {
        JSONObject market = markets.optJSONObject(i);
        if (market == null) continue;
        JSONArray plugins = market.optJSONArray("plugins");
        if (plugins == null) continue;
        for (int j=0; j<plugins.length(); j++) {
          JSONObject plugin = plugins.optJSONObject(j);
          if (plugin == null || ProviderCatalog.id(plugin,"name").isEmpty()) continue;
          String name = ProviderCatalog.id(plugin.optJSONObject("interface"),"displayName");
          String title = name.isEmpty() ? plugin.optString("name") : name;
          rows.add(new CapabilityDirectoryDialog.Entry(title,market.optString("name"),"",()->detail(market,plugin,title)));
        }
      }
      if (rows.isEmpty() && result.optJSONArray("marketplaceLoadErrors") != null && result.optJSONArray("marketplaceLoadErrors").length()>0)
        directory.showError();
      else directory.showEntries(rows);
    }, e -> directory.showError());
  }
  private boolean active() {
    return directory.isShowing() && app.connected && generation == app.connectionGeneration()
        && thread.equals(app.threadId) && cwd.equals(app.currentProject());
  }
  private void detail(JSONObject market, JSONObject plugin, String title) {
    if (!active()) return;
    String id = ProviderCatalog.id(plugin,"id");
    boolean usable = plugin.optBoolean("installed") && plugin.optBoolean("enabled") && !id.isEmpty()
        && "AVAILABLE".equals(plugin.optString("availability","AVAILABLE"));
    String description = id + "\n" + UiText.get(usable ? R.string.ui_enabled : R.string.ui_disabled) + "\n"
        + ProviderCatalog.id(plugin.optJSONObject("interface"),"shortDescription");
    AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(title).setMessage(description)
        .setNegativeButton(UiText.get(R.string.ui_close),null);
    if (usable) builder.setPositiveButton(UiText.get(R.string.ui_mention_add),(d,w)-> {
      if (!active()) return;
      insert(app,"mention",plugin.optString("name"),"plugin://" + id); directory.dismiss();
    });
    AlertDialog dialog = builder.show();
    JSONObject params = Json.obj("pluginName",plugin.optString("name"),market.isNull("path") ? "remoteMarketplaceName" : "marketplacePath",
        market.isNull("path") ? market.optString("name") : market.optString("path"));
    app.requestQuiet("plugin/read",params,result -> {
      if (!active() || !dialog.isShowing()) return;
      JSONObject detail = Json.object(result,"plugin");
      StringBuilder content = new StringBuilder(description);
      if (!detail.isNull("description")) content.append("\n\n").append(detail.optString("description"));
      for (String field : new String[]{"skills","mcpServers","apps"}) {
        JSONArray items = detail.optJSONArray(field);
        if (items == null || items.length()==0) continue;
        content.append("\n\n").append(field);
        for (int i=0; i<items.length(); i++) {
          JSONObject item = items.optJSONObject(i);
          content.append("\n• ").append(item == null ? items.optString(i) : item.optString("name",item.optString("id")));
        }
      }
      dialog.setMessage(content.toString());
    }, ignored -> {});
  }

  static void insert(RemoteApp app, String type, String name, String path) {
    app.draftText = app.runtime.mentions.insert(app.draftText,type,name,path);
    app.changed();
  }
}
