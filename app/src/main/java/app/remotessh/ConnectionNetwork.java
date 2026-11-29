package app.remotessh;

import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import java.util.function.Consumer;

/** Observes only the default network Android makes available to this app. */
final class ConnectionNetwork extends ConnectivityManager.NetworkCallback implements AutoCloseable {
  enum Access {
    UNKNOWN, AVAILABLE, LOST, BLOCKED;

    boolean waiting() { return this == LOST || this == BLOCKED; }
  }

  private final ConnectivityManager manager;
  private final Consumer<Access> changed;
  private Network current;
  private boolean registered;

  ConnectionNetwork(ConnectivityManager manager, Handler main, Consumer<Access> changed) {
    this.manager = manager;
    this.changed = changed;
    if (manager != null) {
      manager.registerDefaultNetworkCallback(this, main);
      registered = true;
    }
  }

  @Override public void onAvailable(Network network) {
    if (!registered) return;
    current = network;
    // Android 10 and later report the app's access after announcing the network.
    if (Build.VERSION.SDK_INT < 29) changed.accept(Access.AVAILABLE);
  }

  @Override public void onLost(Network network) {
    if (!registered || !network.equals(current)) return;
    current = null;
    changed.accept(Access.LOST);
  }

  @Override public void onBlockedStatusChanged(Network network, boolean blocked) {
    if (registered && network.equals(current))
      changed.accept(blocked ? Access.BLOCKED : Access.AVAILABLE);
  }

  @Override public void close() {
    if (!registered) return;
    registered = false;
    manager.unregisterNetworkCallback(this);
    current = null;
  }
}
