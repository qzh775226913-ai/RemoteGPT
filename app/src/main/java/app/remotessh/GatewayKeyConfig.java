package app.remotessh;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

/** Owns the two native auth fields the user explicitly changes for a custom gateway. */
final class GatewayKeyConfig {
  private static final String PROVIDERS = "model_providers";
  private static final String COMMAND = "/bin/sh";
  private static final String MARKER = "remote-gpt-gateway-key";
  private static final String READER = "if [ -f \"$1\" ]; then exec cat < \"$1\"; fi; "
      + "if [ -n \"$2\" ]; then exec printenv \"$2\"; fi; exit 1";

  final String provider, file, version, envKey, configuredPath, slot;

  private GatewayKeyConfig(String provider, String baseUrl, String file, String version,
      String envKey, String configuredPath) {
    this.provider = provider;
    this.file = file;
    this.version = version;
    this.envKey = envKey;
    this.configuredPath = configuredPath;
    slot = hash(file + "\n" + provider + "\n" + baseUrl);
  }

  private static JSONObject provider(JSONObject response, String id) {
    return Json.object(Json.object(Json.object(response, "config"), PROVIDERS), id);
  }

  static boolean ownsAuth(JSONObject response, String id) {
    JSONObject auth = Json.object(provider(response, id), "auth");
    JSONArray args = auth.optJSONArray("args");
    return COMMAND.equals(auth.optString("command")) && args != null && args.length() == 5
        && "-c".equals(args.optString(0)) && READER.equals(args.optString(1)) && MARKER.equals(args.optString(2));
  }

  static GatewayKeyConfig read(JSONObject response, ProviderCatalog.Entry entry) {
    JSONObject provider = provider(response, entry.id);
    if (!safeEndpoint(entry.baseUrl) || !entry.baseUrl.equals(ProviderCatalog.id(provider, "base_url"))) return null;
    JSONObject origins = Json.object(response, "origins");
    String prefix = PROVIDERS + "." + entry.id + ".";
    JSONObject base = Json.object(origins, prefix + "base_url");
    JSONObject layer = Json.object(base, "name");
    String version = ProviderCatalog.id(base, "version"), file = ProviderCatalog.id(layer, "file");
    if (!"user".equals(layer.optString("type")) || !layer.isNull("profile") || file.isEmpty() || version.isEmpty()) return null;

    String priorEnv = ProviderCatalog.id(provider, "env_key"), configuredPath = "";
    if (ownsAuth(response, entry.id)) {
      if (!priorEnv.isEmpty() || !sameOrigin(base, Json.object(origins, prefix + "auth.command"))) return null;
      JSONObject auth = Json.object(provider, "auth");
      JSONArray args = auth.optJSONArray("args");
      if (!sameOrigin(base, Json.object(origins, prefix + "auth.args")))
        for (int i = 0; i < args.length(); i++)
          if (!sameOrigin(base, Json.object(origins, prefix + "auth.args." + i))) return null;
      if (auth.optInt("refresh_interval_ms") != 1
          || !sameOrigin(base, Json.object(origins, prefix + "auth.refresh_interval_ms"))) return null;
      configuredPath = args.optString(3);
      priorEnv = args.optString(4);
      if (configuredPath.isEmpty()) return null;
    } else if (!provider.isNull("auth") || !provider.isNull("gateway_oauth") || !provider.isNull("experimental_bearer_token")
        || !provider.isNull("aws") || Json.object(provider, "http_headers").length() > 0
        || Json.object(provider, "env_http_headers").length() > 0 || Json.object(provider, "query_params").length() > 0
        || provider.optBoolean("requires_openai_auth")
        || !priorEnv.isEmpty() && !sameOrigin(base, Json.object(origins, prefix + "env_key"))) return null;
    if (!priorEnv.isEmpty() && !priorEnv.matches("[A-Za-z_][A-Za-z0-9_]*")) return null;
    return new GatewayKeyConfig(entry.id, entry.baseUrl, file, version, priorEnv, configuredPath);
  }

  boolean enrolled() { return !configuredPath.isEmpty(); }

  JSONObject change(String path, boolean enroll) {
    Object env = enroll || envKey.isEmpty() ? JSONObject.NULL : envKey;
    Object auth = enroll ? Json.obj("command", COMMAND,
        "args", new JSONArray().put("-c").put(READER).put(MARKER).put(path).put(envKey),
        "refresh_interval_ms", 1) : JSONObject.NULL;
    String providerPath = PROVIDERS + "." + JSONObject.quote(provider) + ".";
    return Json.obj("filePath", file, "expectedVersion", version, "reloadUserConfig", false, "edits", new JSONArray()
        .put(edit(providerPath + "env_key", env)).put(edit(providerPath + "auth", auth)));
  }

  private static JSONObject edit(String path, Object value) {
    return Json.obj("keyPath", path, "mergeStrategy", "replace", "value", value);
  }

  private static boolean sameOrigin(JSONObject first, JSONObject second) {
    JSONObject left = Json.object(first, "name"), right = Json.object(second, "name");
    return first.optString("version").equals(second.optString("version")) && "user".equals(right.optString("type"))
        && right.isNull("profile") && left.optString("file").equals(right.optString("file"));
  }

  private static boolean safeEndpoint(String endpoint) {
    try {
      URI url = URI.create(endpoint);
      return ("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))
          && url.getHost() != null && url.getRawUserInfo() == null && url.getRawQuery() == null && url.getRawFragment() == null;
    } catch (IllegalArgumentException invalid) { return false; }
  }

  private static String hash(String value) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }
}
