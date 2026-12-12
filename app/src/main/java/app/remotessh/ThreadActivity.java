package app.remotessh;

import java.util.*;
import org.json.*;

/** Last server-reported settings and the current turn's public progress. */
final class ThreadActivity {
  String turn = "", effort = "", profile = "", reviewer = "", route = "", provider = "";
  JSONObject plan, buffering;
  final Map<String, JSONObject> reviews = new LinkedHashMap<>();
  boolean directInput = true;
  int settingsRevision;

  void begin(String id) {
    if (turn.equals(id)) return;
    turn = id;
    plan = buffering = null; route = ""; reviews.clear();
  }

  void end() {
    buffering = null;
    reviews.values().removeIf(p -> "inProgress".equals(Json.object(p, "review").optString("status")));
  }

  void snapshot(JSONObject response) {
    JSONObject thread = Json.object(response, "thread");
    if (!thread.isNull("canAcceptDirectInput")) directInput = thread.optBoolean("canAcceptDirectInput");
    if (response.has("activePermissionProfile")) profile = ProviderCatalog.id(Json.object(response, "activePermissionProfile"), "id");
    if (response.has("reasoningEffort")) effort = ProviderCatalog.id(response, "reasoningEffort");
    if (response.has("approvalsReviewer")) reviewer = ProviderCatalog.id(response, "approvalsReviewer");
  }

  boolean event(RemoteApp app, String method, JSONObject p) {
    if ("thread/settings/updated".equals(method)) {
      JSONObject s = p.optJSONObject("threadSettings");
      if (s == null) return true;
      settingsRevision++;
      snapshot(s);
      if (s.has("effort")) effort = ProviderCatalog.id(s, "effort");
      if (!s.isNull("modelProvider")) provider = s.optString("modelProvider");
      if (!s.isNull("model")) app.effectiveModel = s.optString("model");
      if (s.has("serviceTier")) {
        app.noteServiceTierProtocol();
        app.effectiveServiceTier = s.isNull("serviceTier") ? ServiceTierOptions.STANDARD : s.optString("serviceTier");
      }
      if (s.has("sandboxPolicy")) {
        PermissionMode mode = PermissionMode.fromRemote(s.opt("approvalPolicy"), s.optJSONObject("sandboxPolicy"), reviewer);
        app.effectivePermissionMode = mode == null ? PermissionMode.INHERIT : mode;
      }
      if (s.optString("cwd").startsWith("/")) app.threadCwd = s.optString("cwd");
      return true;
    }
    String id = ProviderCatalog.id(p, "turnId");
    switch (method) {
      case "turn/plan/updated":
      case "model/safetyBuffering/updated":
      case "model/rerouted":
      case "item/autoApprovalReview/started":
      case "item/autoApprovalReview/completed":
        if (!id.isEmpty() && ((!app.turnId.isEmpty() && !app.turnId.equals(id)) || app.runtime.completedTurns.contains(id))) return true;
        if (!id.isEmpty()) begin(id);
        break;
      default: return false;
    }
    switch (method) {
      case "turn/plan/updated": plan = p; break;
      case "model/safetyBuffering/updated": buffering = p.optBoolean("showBufferingUi") ? p : null; break;
      case "model/rerouted": route = p.optString("fromModel") + " → " + p.optString("toModel"); break;
      default:
        String key = ProviderCatalog.id(p, "reviewId");
        if (key.isEmpty()) key = ProviderCatalog.id(p, "targetItemId");
        reviews.put(key, p);
        if (reviews.size() > 100) reviews.remove(reviews.keySet().iterator().next());
    }
    return true;
  }
}
