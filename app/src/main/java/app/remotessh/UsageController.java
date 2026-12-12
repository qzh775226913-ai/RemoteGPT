package app.remotessh;

import org.json.*;

/** Thread-specific quotas must never fall back to another provider's account. */
final class UsageController {
  private final RemoteApp app;
  int revision;
  UsageController(RemoteApp app) { this.app = app; }

  boolean scoped() { return !app.threadId.isEmpty() && app.history.supported(); }

  UsageLimits current() {
    if (!scoped() && (app.modelProvider.isEmpty() || !app.threadId.isEmpty() || !app.history.supported())) return app.usage;
    if (!app.runtime.limits.loading && (app.threadId.isEmpty() || app.readOnly)) app.runtime.limits.unavailable = true;
    return app.runtime.limits;
  }

  void refresh() {
    UsageLimits target = current();
    if (!app.rpcAvailable() || target.loading) return;
    boolean specific = target != app.usage;
    if (specific && (app.threadId.isEmpty() || !app.loadedThreads.contains(app.threadId) || app.readOnly)) {
      target.clear(); target.unavailable = true; app.changed(); return;
    }
    int owner = revision;
    target.loading = true;
    app.changed();
    JSONObject params = specific ? Json.obj("threadId", app.threadId) : new JSONObject();
    app.requestQuiet("account/rateLimits/read", params, result -> {
      if (owner != revision) return;
      target.loading = false; target.update(result, true); app.changed();
    }, error -> {
      if (owner != revision) return;
      target.loading = false;
      if (specific) { target.clear(); target.unavailable = true; }
      else target.status = "用量暂不可用：" + ConnectionFailure.reason(error);
      app.changed();
    });
  }

  void accountChanged() {
    revision++;
    app.usage.clear();
    app.checkpoint();
    for (ConversationState state : app.conversationStore.values()) state.runtime.limits.clear();
    app.requestQuiet("account/read", Json.obj("refreshToken", false), ignored -> {}, ignored -> {});
    app.providers.discover();
    app.refreshModelSettings();
    app.refreshModels();
    refresh();
  }
}
