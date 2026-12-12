package app.remotessh;

import android.app.*;
import org.json.*;

/** Shared short status and live detail for one thread. */
final class ActivityDetails {
  static String stage(RemoteApp app) {
    ThreadActivity state = app.runtime.activity;
    if (app.stopping) return UiText.get(R.string.ui_stopping);
    if (state.buffering != null) return UiText.get(R.string.ui_buffering);
    for (JSONObject p : state.reviews.values())
      if ("inProgress".equals(Json.object(p, "review").optString("status"))) return UiText.get(R.string.ui_auto_review_status);
    if (state.plan != null) {
      JSONArray plan = state.plan.optJSONArray("plan");
      if (plan != null && plan.length() > 0) {
        int done = 0;
        for (int i=0; i<plan.length(); i++)
          if (plan.optJSONObject(i) != null && "completed".equals(plan.optJSONObject(i).optString("status"))) done++;
        return UiText.get(R.string.ui_plan) + " · " + done + "/" + plan.length();
      }
    }
    if (!state.route.isEmpty()) return state.route;
    return UiText.get(R.string.ui_processing);
  }

  static String describe(RemoteApp app) {
    ThreadActivity state = app.runtime.activity;
    StringBuilder out = new StringBuilder(UiText.get(R.string.ui_effective_settings));
    String provider = state.provider.isEmpty() ? app.modelProvider : state.provider;
    out.append("\n").append(UiText.get(R.string.ui_detail_model,
        (provider.isEmpty() ? "" : provider + " · ") + (app.effectiveModel.isEmpty() ? UiText.get(R.string.ui_unknown) : app.effectiveModel)));
    if (!state.effort.isEmpty()) out.append("\n").append(UiText.get(R.string.ui_detail_effort, ModelOptions.label(state.effort)));
    if (!app.effectiveServiceTier.isEmpty()) out.append("\n").append(UiText.get(R.string.ui_detail_speed,
        ServiceTierOptions.label(app.effectiveServiceTier, app.selectedModel(app.effectiveModel))));
    String profile = state.profile.isEmpty() ? UiPresentation.permission(app.effectivePermissionMode) : state.profile;
    out.append("\n").append(UiText.get(R.string.ui_detail_permission, profile));
    if (!state.reviewer.isEmpty()) out.append(" · ").append(state.reviewer);
    if (!state.route.isEmpty()) out.append("\n\n").append(state.route);
    if (state.buffering != null) {
      out.append("\n\n").append(UiText.get(R.string.ui_buffering));
      for (String field : new String[]{"model","reasons","useCases","fasterModel"})
        if (!state.buffering.isNull(field)) out.append("\n").append(state.buffering.opt(field));
    }
    if (state.plan != null) {
      out.append("\n\n").append(UiText.get(R.string.ui_plan)).append("\n").append(ProviderCatalog.id(state.plan,"explanation"));
      JSONArray plan = state.plan.optJSONArray("plan");
      if (plan != null) for (int i=0; i<plan.length(); i++) {
        JSONObject step = plan.optJSONObject(i); if (step == null) continue;
        String status = step.optString("status");
        out.append("\n").append(status.equals("completed") ? "✓ " : status.equals("inProgress") ? "▶ " : "○ ").append(step.optString("step"));
      }
    }
    for (JSONObject p : state.reviews.values()) {
      JSONObject review = Json.object(p,"review");
      out.append("\n\n").append(UiText.get(R.string.ui_auto_review_status)).append(" · ").append(review.optString("status"));
      for (String field : new String[]{"riskLevel","userAuthorization","rationale"})
        if (!review.isNull(field)) out.append("\n").append(review.opt(field));
      if (!p.isNull("targetItemId")) out.append("\n").append(p.optString("targetItemId"));
    }
    return out.toString();
  }

  static void show(Activity activity, RemoteApp app) {
    String thread = app.threadId;
    int generation = app.connectionGeneration();
    AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_activity_details))
        .setMessage(describe(app)).setPositiveButton(UiText.get(R.string.ui_close), null).show();
    Runnable listener = () -> {
      if (activity.isDestroyed() || !thread.equals(app.threadId) || generation != app.connectionGeneration()) dialog.dismiss();
      else dialog.setMessage(describe(app));
    };
    app.stateListeners.add(listener);
    dialog.setOnDismissListener(d -> app.stateListeners.remove(listener));
  }
}
