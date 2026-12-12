package app.remotessh;

import org.json.*;

/** Supported server requests and the boundaries of automatic permission grants. */
final class ServerInteraction {
  static JSONObject capabilities() { return Json.obj("experimentalApi", true, "requiredHumanApproval", true); }
  static boolean human(JSONObject request) {
    return request.optString("method").equals("item/commandExecution/requestApproval")
        && Json.object(request, "params").optString("kind").equals("humanCommand");
  }
  static boolean automatic(JSONObject request) { return LiveStatusNotifications.isApproval(request) && !human(request) && decisionAllowed(request, "accept"); }
  static boolean permissions(JSONObject request) { return request.optString("method").equals("item/permissions/requestApproval"); }
  static boolean elicitation(JSONObject request) { return request.optString("method").equals("mcpServer/elicitation/request"); }
  static boolean standalone(JSONObject request) {
    return elicitation(request) && Json.object(request, "params").isNull("turnId");
  }
  static boolean supported(JSONObject request) {
    if (LiveStatusNotifications.isApproval(request) || permissions(request)
        || request.optString("method").equals("item/tool/requestUserInput")) return true;
    if (!elicitation(request)) return false;
    String mode = Json.object(request, "params").optString("mode", "form");
    return mode.equals("url") || mode.equals("form") || mode.equals("openai/form") || mode.equals("openaiForm");
  }
  static boolean decisionAllowed(JSONObject request, String decision) {
    if (human(request) && !decision.equals("accept") && !decision.equals("decline") && !decision.equals("cancel")) return false;
    JSONArray choices = Json.object(request, "params").optJSONArray("availableDecisions");
    if (choices == null) return true;
    for (int i = 0; i < choices.length(); i++) if (decision.equals(choices.opt(i))) return true;
    return false;
  }
  static JSONObject permissionResult(JSONObject permissions, boolean session) {
    return Json.obj("permissions", permissions, "scope", session ? "session" : "turn");
  }
  static JSONObject elicitationResult(String action, JSONObject content) {
    return Json.obj("action", action, "content", content == null ? JSONObject.NULL : content);
  }
}
