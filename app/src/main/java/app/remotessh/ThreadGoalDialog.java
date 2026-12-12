package app.remotessh;

import android.app.*;
import android.text.InputType;
import android.widget.*;
import org.json.*;

/** Only explicit button actions issue goal mutations with user origin. */
final class ThreadGoalDialog {
  private final ConversationWindow window;
  private final ConversationRuntime runtime;
  private final TextView status;
  private final EditText objective, budget;
  private boolean writing;
  private int shown = -1;

  ThreadGoalDialog(Activity activity, RemoteApp app) {
    window = new ConversationWindow(activity, app, R.string.ui_goal);
    runtime = app.runtime;
    status = window.text(UiText.get(R.string.ui_loading));
    objective = new EditText(activity); objective.setHint(UiText.get(R.string.ui_goal));
    budget = new EditText(activity); budget.setInputType(InputType.TYPE_CLASS_NUMBER);
    budget.setHint(UiText.get(R.string.ui_token_budget));
    int revision = runtime.goalRevision;
    window.observe = () -> {
      if (shown >= 0 && shown != runtime.goalRevision) display(false);
    };
    window.read("thread/goal/get", Json.obj("threadId",window.thread), result -> {
      if (revision == runtime.goalRevision) runtime.goal = result.optJSONObject("goal");
      display(true);
      if (!window.writable()) { window.text(UiText.get(R.string.ui_read_only_try_resuming)); return; }
      window.body.addView(objective); window.body.addView(budget);
      window.text(UiText.get(R.string.ui_goal_hint));
      window.button(R.string.ui_goal_edit, () -> edit(false));
      window.button(R.string.ui_goal_run, () -> edit(true));
      window.button(R.string.ui_goal_pause, () -> status("paused"));
      window.button(R.string.ui_goal_finish, () -> status("complete"));
      window.button(R.string.ui_goal_clear, () -> {
        if (runtime.goal == null || !window.writable()) return;
        new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_goal_clear))
            .setMessage(runtime.goal.optString("objective")).setNegativeButton(UiText.get(R.string.ui_cancel),null)
            .setPositiveButton(UiText.get(R.string.ui_goal_clear), (d,w) -> write("clear", base())).show();
      });
    }, () -> status.setText(UiText.get(R.string.ui_remote_list_failed)));
  }

  private void display(boolean fill) {
    shown = runtime.goalRevision;
    JSONObject goal = runtime.goal;
    status.setText(goal == null ? "—" : describe(goal));
    if (!fill) return;
    objective.setText(ProviderCatalog.id(goal, "objective"));
    budget.setText(ProviderCatalog.id(goal, "tokenBudget"));
  }
  static String describe(JSONObject goal) {
    String name = goal.optString("status");
    switch (name) {
      case "active": name=UiText.get(R.string.ui_goal_active); break;
      case "paused": name=UiText.get(R.string.ui_goal_paused); break;
      case "complete": name=UiText.get(R.string.ui_completed); break;
      case "blocked": name=UiText.get(R.string.ui_goal_blocked); break;
      case "usageLimited": name=UiText.get(R.string.ui_usage_limited); break;
      case "budgetLimited": name=UiText.get(R.string.ui_goal_budget); break;
    }
    long time = goal.optLong("timeUsedSeconds");
    return name + " · " + goal.optLong("tokensUsed") + " / " + (goal.isNull("tokenBudget") ? "∞" : goal.optLong("tokenBudget"))
        + " tokens · " + String.format(java.util.Locale.ROOT,"%d:%02d:%02d",time/3600,time/60%60,time%60)
        + "\n" + goal.optString("objective");
  }
  private JSONObject base() { return Json.obj("threadId",window.thread,"origin","user"); }
  private void status(String value) {
    if (runtime.goal == null) return;
    write("set", Json.obj("threadId",window.thread,"origin","user","status",value));
  }
  private void edit(boolean run) {
    String text = objective.getText().toString().trim(), limit = budget.getText().toString().trim();
    if (text.isEmpty()) { objective.setError(UiText.get(R.string.ui_form_invalid)); return; }
    JSONObject params = base();
    try {
      if (!limit.isEmpty() && Long.parseLong(limit) < 1) throw new NumberFormatException();
      params.put("objective",text);
      params.put("tokenBudget",limit.isEmpty() ? JSONObject.NULL : Long.parseLong(limit));
      if (run || runtime.goal == null) params.put("status",run ? "active" : "paused");
    } catch (JSONException | NumberFormatException e) { budget.setError(UiText.get(R.string.ui_form_invalid)); return; }
    write("set",params);
  }
  private void write(String action, JSONObject params) {
    if (writing || !window.writable()) return;
    writing = true;
    int revision = runtime.goalRevision;
    window.app.requestQuiet("thread/goal/" + action, params, result -> {
      writing = false;
      if (revision == runtime.goalRevision) {
        runtime.goal = result.optJSONObject("goal"); runtime.goalRevision++;
      }
      if (window.active()) display(true);
      window.app.changed();
    }, error -> {
      writing = false;
      if (window.active()) status.setText(ConnectionFailure.reason(error));
    });
  }
}
