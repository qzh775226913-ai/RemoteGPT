package app.remotessh;

import java.util.*;
import org.json.*;

/** Optional discovery must not make an older server unusable for chat. */
final class ModelSettings {
  String model = "", managedModel = "", tier = "", cwd = "", status = "";
  boolean configKnown, explicitCatalog, globalFeaturesKnown, fastEnabled = true, globalFastEnabled = true;
  boolean independentSpeed, requirementsKnown, ultraEnabled = true, globalUltraEnabled = true;
  boolean allowed(String tier, String project) {
    if (tier.isEmpty() || tier.equals(ServiceTierOptions.STANDARD)) return true;
    if (!independentSpeed || ServiceTierOptions.isFast(tier)) return cwd.equals(project) ? fastEnabled : globalFastEnabled;
    if ("ultrafast".equals(tier)) return cwd.equals(project) ? ultraEnabled : globalUltraEnabled;
    return true;
  }
  void retainMissing(ModelSettings previous) {
    if (!requirementsKnown) independentSpeed = previous.independentSpeed;
    if (!globalFeaturesKnown || !requirementsKnown) {
      globalUltraEnabled &= previous.globalUltraEnabled;
      globalFastEnabled &= previous.globalFastEnabled;
      ultraEnabled &= globalUltraEnabled;
      fastEnabled &= globalFastEnabled;
      globalFeaturesKnown |= previous.globalFeaturesKnown;
    }
    if (!configKnown && previous.configKnown && previous.cwd.equals(cwd)) {
      model = previous.model; managedModel = previous.managedModel;
      explicitCatalog = previous.explicitCatalog; tier = previous.tier; configKnown = true;
      developerInstructions = previous.developerInstructions;
      questionToolAllowed &= previous.questionToolAllowed;
      fastEnabled &= previous.fastEnabled;
      ultraEnabled &= previous.ultraEnabled;
      globalFastEnabled &= previous.globalFastEnabled;
      globalUltraEnabled &= previous.globalUltraEnabled;
    }
  }
  boolean questionToolSupported, questionToolAllowed = true;
  String developerInstructions = "";

  void applyQuestionSupport(JSONObject params) {
    if (!configKnown || !questionToolSupported || !questionToolAllowed) return;
    try {
      JSONObject overrides=params.optJSONObject("config");
      if(overrides==null) {overrides=new JSONObject();params.put("config",overrides);}
      overrides.put("features.default_mode_request_user_input",true);
      params.put("developerInstructions", developerInstructions + "\n"
          + "This client supports structured user questions with clickable choices. When a user decision is required before dependent work, use the blocking request_user_input tool and wait for the answer; do not merely ask in prose and proceed, and do not use an asynchronous question for a required decision. Optional questions may remain non-blocking. Put commands, configuration, and other content intended for direct copying in fenced code blocks.");
    } catch(JSONException ignored) {}
  }
  static ModelSettings load(ModelCatalog.PageSource source, String cwd) {
    ModelSettings settings = new ModelSettings(); settings.cwd = cwd;
    try {
      JSONObject params = Json.obj("includeLayers", false);
      if (!cwd.isEmpty()) params.put("cwd", cwd);
      JSONObject config = source.read(Json.obj("method", "config/read", "params", params)).optJSONObject("config");
      if (config == null) throw new IllegalStateException("远端未返回有效配置");
      settings.model = config.isNull("model") ? "" : config.optString("model");
      settings.tier = config.isNull("service_tier") ? "" : config.optString("service_tier");
      settings.explicitCatalog = !ProviderCatalog.id(config, "model_catalog_json").isEmpty();
      settings.configKnown = true;
      settings.developerInstructions = config.isNull("developer_instructions") ? "" : config.optString("developer_instructions");
      JSONObject features = config.optJSONObject("features");
      if (features != null && !features.isNull("ultrafast_mode")) settings.ultraEnabled = features.optBoolean("ultrafast_mode");
      if (features != null && features.has("fast_mode") && !features.isNull("fast_mode"))
        settings.fastEnabled = features.optBoolean("fast_mode");
    } catch (Exception e) { settings.status = "远端默认配置暂不可用"; }
    try {
      JSONObject response = source.read(Json.obj("method", "configRequirements/read", "params", new JSONObject()));
      settings.requirementsKnown = true;
      settings.independentSpeed = response.optBoolean("supportsIndependentSpeedModes");
      JSONObject requirements = response.optJSONObject("requirements");
      if (requirements != null) {
        JSONObject features = requirements.optJSONObject("featureRequirements");
        if (features != null && features.has("default_mode_request_user_input") && !features.isNull("default_mode_request_user_input"))
          settings.questionToolAllowed=features.optBoolean("default_mode_request_user_input");
        if (features != null && features.has("fast_mode") && !features.isNull("fast_mode")) {
          settings.globalFeaturesKnown = true;
          settings.globalFastEnabled &= features.optBoolean("fast_mode");
          settings.fastEnabled &= settings.globalFastEnabled;
        }
        if (features != null && !features.isNull("ultrafast_mode")) {
          settings.globalUltraEnabled = features.optBoolean("ultrafast_mode");
          settings.ultraEnabled &= settings.globalUltraEnabled;
        }
        JSONObject defaults = Json.object(Json.object(requirements, "models"), "newThread");
        if (!defaults.isNull("model")) settings.managedModel = defaults.optString("model");
        if (!defaults.isNull("serviceTier")) settings.tier = defaults.optString("serviceTier");
      }
    } catch (Exception ignored) { /* Older servers do not expose managed defaults. */ }
    try {
      Set<String> seen = new HashSet<>(); String cursor = "";
      boolean enabled = settings.globalFastEnabled, ultra = settings.globalUltraEnabled;
      boolean questionToolSupported = false;
      do {
        JSONObject params = Json.obj("limit", 100);
        if (!cursor.isEmpty()) params.put("cursor", cursor);
        JSONObject page = source.read(Json.obj("method", "experimentalFeature/list", "params", params));
        JSONArray data = page.optJSONArray("data");
        if (data == null) throw new IllegalStateException("远端功能列表缺少 data");
        for (int i = 0; i < data.length(); i++) {
          JSONObject feature = data.optJSONObject(i);
          if (feature != null && feature.optString("name").equals("ultrafast_mode") && feature.has("enabled"))
            ultra &= feature.optBoolean("enabled");
          if (feature != null && feature.optString("name").equals("fast_mode") && feature.has("enabled"))
            enabled = enabled && feature.optBoolean("enabled");
          if (feature != null && feature.optString("name").equals("default_mode_request_user_input")
              && !feature.optString("stage").equals("removed")) questionToolSupported=true;
        }
        cursor = page.isNull("nextCursor") ? "" : page.optString("nextCursor");
        if (!cursor.isEmpty() && (!seen.add(cursor) || seen.size() > 1000)) throw new IllegalStateException("功能分页异常");
      } while (!cursor.isEmpty());
      settings.globalUltraEnabled = ultra; settings.ultraEnabled &= ultra;
      settings.globalFastEnabled = enabled;
      settings.globalFeaturesKnown = true;
      settings.questionToolSupported=questionToolSupported;
      settings.fastEnabled &= enabled;
    } catch (Exception ignored) { /* Positive model metadata remains useful without this optional endpoint. */ }
    return settings;
  }
}
