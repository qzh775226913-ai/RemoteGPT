package app.remotessh;

import android.content.res.AssetManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Model choices for gateways whose catalog can fall back to the server's built-in models. */
final class ProviderModels {
  static final String DEEPSEEK_URL = "https://api.deepseek.com";
  static final String DEEPSEEK_KEY = "DEEPSEEK_API_KEY";
  static final String DEEPSEEK_DEFAULT = "deepseek-flash";
  static final String DEEPSEEK_PRO = "deepseek-v4-pro";
  private static Bundled bundle;

  static final class Bundled {
    final byte[] content;
    final JSONArray choices;

    Bundled(byte[] content, JSONArray choices) {
      this.content = content;
      this.choices = choices;
    }
  }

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

  static JSONArray nativeChoices(ProviderCatalog.Entry entry, JSONArray scoped, JSONArray unscoped,
      boolean explicitCatalog) {
    if (entry == null || !entry.isGateway()) return scoped;
    if (!isDeepSeek(entry.baseUrl)) {
      // Equal catalogs provide no evidence that the gateway offers these models.
      return !explicitCatalog && (unscoped.length() == 0 || ids(scoped).equals(ids(unscoped)))
          ? new JSONArray() : scoped;
    }
    JSONArray choices = new JSONArray();
    for (int i = 0; i < scoped.length(); i++) {
      JSONObject row = scoped.optJSONObject(i);
      if (row != null && ModelOptions.id(row).startsWith("deepseek-")) choices.put(row);
    }
    return choices;
  }

  static JSONArray withDeepSeekFallback(JSONArray nativeChoices, AssetManager assets) {
    JSONArray choices = new JSONArray();
    for (int i = 0; i < nativeChoices.length(); i++) choices.put(nativeChoices.optJSONObject(i));
    Set<String> included = ids(choices);
    try {
      JSONArray bundled = bundled(assets).choices;
      for (int i = 0; i < bundled.length(); i++) {
        JSONObject row = bundled.getJSONObject(i);
        if (!included.contains(ModelOptions.id(row))) choices.put(row);
      }
    } catch (IOException | JSONException ignored) { /* Native rows remain usable. */ }
    return choices;
  }

  static synchronized Bundled bundled(AssetManager assets) throws IOException {
    if (bundle != null) return bundle;
    try (InputStream input = assets.open("deepseek-models.json")) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      MediaFiles.copy(input, bytes, 65536);
      byte[] content = bytes.toByteArray();
      JSONArray models = new JSONObject(new String(content, StandardCharsets.UTF_8)).getJSONArray("models");
      JSONArray choices = new JSONArray();
      for (int i = 0; i < models.length(); i++) {
        JSONObject model = models.getJSONObject(i);
        JSONArray efforts = new JSONArray(), levels = model.getJSONArray("supported_reasoning_levels");
        for (int n = 0; n < levels.length(); n++) efforts.put(levels.getJSONObject(n).getString("effort"));
        choices.put(Json.obj("model", model.getString("slug"), "displayName", model.getString("display_name"),
            "defaultReasoningEffort", model.getString("default_reasoning_level"), "supportedReasoningEfforts", efforts));
      }
      bundle = new Bundled(content, choices);
      return bundle;
    } catch (JSONException invalid) {
      throw new IOException("Invalid bundled DeepSeek catalog", invalid);
    }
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
