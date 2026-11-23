package app.remotessh;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Model choices for gateways whose catalog can fall back to the server's built-in models. */
final class ProviderModels {
  static final String DEEPSEEK_URL = "https://api.deepseek.com";
  static final String DEEPSEEK_KEY = "DEEPSEEK_API_KEY";
  static final String DEEPSEEK_DEFAULT = "deepseek-flash";
  private static final String DEEPSEEK_PRO = "deepseek-v4-pro";

  private ProviderModels() {}

  static boolean isDeepSeekModel(String id) { return DEEPSEEK_DEFAULT.equals(id) || DEEPSEEK_PRO.equals(id); }

  static boolean isDeepSeek(String address) {
    try {
      URI url = URI.create(address);
      return "https".equalsIgnoreCase(url.getScheme()) && "api.deepseek.com".equalsIgnoreCase(url.getHost())
          && (url.getPort() == -1 || url.getPort() == 443) && url.getRawUserInfo() == null
          && url.getRawQuery() == null && url.getRawFragment() == null
          && ("".equals(url.getRawPath()) || "/".equals(url.getRawPath()));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  static JSONArray choices(ProviderCatalog.Entry entry, JSONArray scoped, JSONArray unscoped) {
    if (entry == null || !entry.isGateway()) return scoped;
    if (!isDeepSeek(entry.baseUrl)) {
      // Equal catalogs provide no evidence that the gateway offers these models.
      return unscoped.length() == 0 || ids(scoped).equals(ids(unscoped)) ? new JSONArray() : scoped;
    }
    JSONArray choices = new JSONArray();
    Set<String> included = new HashSet<>();
    for (int i = 0; i < scoped.length(); i++) {
      JSONObject row = scoped.optJSONObject(i);
      if (row == null) continue;
      String id = ModelOptions.id(row);
      if (isDeepSeekModel(id)) {
        choices.put(row);
        included.add(id);
      }
    }
    for (String id : new String[] {DEEPSEEK_DEFAULT, DEEPSEEK_PRO})
      if (!included.contains(id)) choices.put(Json.obj("model", id, "displayName", id));
    return choices;
  }

  private static Set<String> ids(JSONArray rows) {
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.optJSONObject(i);
      if (row == null) continue;
      String id = ModelOptions.id(row);
      if (!id.isEmpty()) ids.add(id);
    }
    return ids;
  }
}
