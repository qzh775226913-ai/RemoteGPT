package app.remotessh;

import android.content.Intent;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded automatic reattachment for the currently selected connection. */
final class ConnectionRecovery {
  private static final int MAX_ATTEMPTS = 3;
  private final RemoteApp app;
  private final Runnable reconnect;
  private final Runnable retry = this::retry;
  private ConnectionService service;
  private boolean foreground, eligible, retryOnReturn, usedReturnBudget;
  private int attempts;
  private long connectedAt = -1;
  private String heldWriter = "", heldSessionFolder = "";
  private boolean reattachingWriter;

  ConnectionRecovery(RemoteApp app, Runnable reconnect) {
    this.app = app;
    this.reconnect = reconnect;
  }

  void setForeground(boolean visible) {
    if (foreground == visible) return;
    foreground = visible;
    if (visible) {
      if (app.rpcAvailable()) ensureService();
      if (retryOnReturn) {
        attempts = 0;
        usedReturnBudget = true;
      }
      retryOnReturn = false;
      schedule(0);
    } else if (service == null) {
      app.main.removeCallbacks(retry);
    }
  }

  void ensureService() {
    if (service == null) app.startForegroundService(new Intent(app, ConnectionService.class));
  }

  void serviceStarted(ConnectionService active) {
    if (service == active) return;
    service = active;
    if (!foreground) schedule(backoff());
  }

  void serviceStopped(ConnectionService stopped) {
    if (service != stopped) return;
    service = null;
    if (!foreground) app.main.removeCallbacks(retry);
  }

  void stopService() {
    service = null;
    app.stopService(new Intent(app, ConnectionService.class));
  }

  void connected() { connectedAt = SystemClock.elapsedRealtime(); }

  void resetBudget() {
    attempts = 0;
    usedReturnBudget = false;
  }

  void lost(boolean retryable) {
    eligible = retryable && app.profile != null && (app.connected || attempts > 0);
    reattachingWriter = false;
    if (!eligible) {
      clearHeldWriter();
    } else if (app.connected && app.profile.persistent && !app.readOnly
        && app.loadedThreads.contains(app.threadId) && !app.hostedSessionFolder().isEmpty()) {
      heldWriter = app.threadId;
      heldSessionFolder = app.hostedSessionFolder();
    }
    boolean stable = app.connected && connectedAt >= 0
        && SystemClock.elapsedRealtime() - connectedAt >= SshTransport.KEEPALIVE_INTERVAL_MS;
    if (stable || !eligible) resetBudget();
    connectedAt = -1;
    retryOnReturn = eligible && !foreground && !usedReturnBudget && attempts >= MAX_ATTEMPTS;
    app.clearConnection();
    if (!eligible || attempts >= MAX_ATTEMPTS) stopService();
    schedule(backoff());
  }

  void cancel() {
    app.main.removeCallbacks(retry);
    eligible = false;
    retryOnReturn = false;
    resetBudget();
    connectedAt = -1;
    clearHeldWriter();
  }

  boolean reattachHeldWriter(String thread, JSONObject session) {
    if (!heldWriter.isEmpty() && heldWriter.equals(thread)
        && heldSessionFolder.equals(session.optString("sessionFolder"))) {
      // The host reports a live replay baseline for each writer it still holds.
      JSONArray threads = session.optJSONArray("threads");
      if (threads != null) for (int i = 0; i < threads.length(); i++) {
        if (thread.equals(threads.optString(i))) {
          reattachingWriter = true;
          return true;
        }
      }
    }
    clearHeldWriter();
    return false;
  }

  boolean reattachingHeldWriter(String thread) {
    return reattachingWriter && heldWriter.equals(thread);
  }

  void clearHeldWriter() {
    heldWriter = heldSessionFolder = "";
    reattachingWriter = false;
  }

  private boolean canRetry() {
    return (foreground || service != null) && eligible && !app.connected && !app.connecting
        && attempts < MAX_ATTEMPTS;
  }

  private long backoff() { return 2000L * (attempts + 1); }

  private void schedule(long delay) {
    app.main.removeCallbacks(retry);
    if (canRetry()) app.main.postDelayed(retry, delay);
  }

  private void retry() {
    if (!canRetry()) return;
    attempts++;
    reconnect.run();
  }
}
