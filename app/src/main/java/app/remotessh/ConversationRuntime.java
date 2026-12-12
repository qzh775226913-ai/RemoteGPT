package app.remotessh;

import java.util.LinkedHashSet;
import org.json.JSONObject;

/** Server-confirmed state belonging to one conversation. */
final class ConversationRuntime {
  final ServerQueue serverQueue = new ServerQueue();
  final InputMentions mentions = new InputMentions();
  final ThreadActivity activity = new ThreadActivity();
  final UsageLimits limits = new UsageLimits();
  JSONObject goal;
  int goalRevision, queueRevision;
  boolean changingThread, archived;
  boolean update(String method, JSONObject p) {
    switch (method) {
      case "thread/goal/updated": goal = p.optJSONObject("goal"); goalRevision++; return true;
      case "thread/goal/cleared": goal = null; goalRevision++; return true;
      case "thread/queue/changed": queueRevision++; return true;
      default: return false;
    }
  }
  String permissionProfile = "";
  final java.util.Map<String, JSONObject> elicitationDrafts = new java.util.HashMap<>();
  final LinkedHashSet<String> completedTurns = new LinkedHashSet<>();

  boolean rememberCompleted(String id) {
    if (id.isEmpty() || !completedTurns.add(id)) return false;
    if (completedTurns.size() > 256) completedTurns.remove(completedTurns.iterator().next());
    return true;
  }

  boolean ignoreCompletion(String current, JSONObject turn) {
    String id = turn.optString("id");
    return !id.isEmpty() && (!rememberCompleted(id) || !current.isEmpty() && !current.equals(id));
  }
}
