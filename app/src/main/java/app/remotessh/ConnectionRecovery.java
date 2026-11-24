package app.remotessh;

import android.os.SystemClock;

/** Bounded automatic reattachment for the currently selected connection. */
final class ConnectionRecovery {
  private static final int MAX_ATTEMPTS = 3;
  private final RemoteApp app;
  private final Runnable reconnect;
  private final Runnable retry = this::retry;
  private boolean foreground, eligible;
  private int attempts;
  private long connectedAt = -1;

  ConnectionRecovery(RemoteApp app, Runnable reconnect) {
    this.app = app;
    this.reconnect = reconnect;
  }

  void setForeground(boolean visible) {
    foreground = visible;
    app.main.removeCallbacks(retry);
    if (canRetry()) app.main.post(retry);
  }

  void connected() { connectedAt = SystemClock.elapsedRealtime(); }

  void liveTurnCompleted() { attempts = 0; }

  void lost(boolean retryable) {
    boolean retryThisConnection = retryable && (app.connected || attempts > 0);
    boolean stable = app.connected && connectedAt >= 0
        && SystemClock.elapsedRealtime() - connectedAt >= SshTransport.KEEPALIVE_INTERVAL_MS;
    int previousAttempts = stable ? 0 : attempts;
    app.disconnect();
    eligible = retryThisConnection;
    attempts = previousAttempts;
    if (canRetry()) app.main.postDelayed(retry, 2000L * (attempts + 1));
  }

  void cancel() {
    app.main.removeCallbacks(retry);
    eligible = false;
    attempts = 0;
    connectedAt = -1;
  }

  private boolean canRetry() {
    return foreground && eligible && !app.connected && !app.connecting && app.profile != null
        && attempts < MAX_ATTEMPTS;
  }

  private void retry() {
    if (!canRetry()) return;
    int next = attempts + 1;
    reconnect.run(); // Opening the new transport cancels timers from the old generation.
    attempts = next;
  }
}
