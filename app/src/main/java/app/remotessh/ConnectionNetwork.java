package app.remotessh;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import java.util.HashSet;
import java.util.Set;

/** Observes only the default network Android makes available to this app. */
final class ConnectionNetwork extends ConnectivityManager.NetworkCallback implements AutoCloseable {
  enum Access {
    UNKNOWN, AVAILABLE, LOST, BLOCKED;

    boolean waiting() { return this == LOST || this == BLOCKED; }
  }

  interface Listener {
    void changed(Access access, boolean routeChanged);
  }

  private static final int[] ROUTE_TRANSPORTS = {NetworkCapabilities.TRANSPORT_WIFI,
      NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_ETHERNET,
      NetworkCapabilities.TRANSPORT_VPN};
  private final ConnectivityManager manager;
  private final Listener listener;
  private Network current;
  private Set<LinkAddress> addresses;
  private int transportMask = -1;
  private boolean registered, available, pendingRouteChange;

  ConnectionNetwork(ConnectivityManager manager, Handler main, Listener listener) {
    this.manager = manager;
    this.listener = listener;
    if (manager != null) {
      manager.registerDefaultNetworkCallback(this, main);
      registered = true;
    }
  }

  @Override public void onAvailable(Network network) {
    if (!registered || network.equals(current)) return;
    pendingRouteChange = current != null;
    current = network;
    addresses = null;
    transportMask = -1;
    available = false;
    // Android 10 and later report the app's access after announcing the network.
    if (Build.VERSION.SDK_INT < 29) report(Access.AVAILABLE);
  }

  @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
    if (!registered || !network.equals(current)) return;
    int mask = 0;
    for (int transport : ROUTE_TRANSPORTS) {
      if (capabilities.hasTransport(transport)) mask |= 1 << transport;
    }
    pendingRouteChange |= transportMask >= 0 && mask != transportMask;
    transportMask = mask;
    if (available && pendingRouteChange) report(Access.AVAILABLE);
  }

  @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
    if (!registered || !network.equals(current)) return;
    Set<LinkAddress> next = new HashSet<>(properties.getLinkAddresses());
    pendingRouteChange |= addresses != null && !addresses.equals(next);
    addresses = next;
    if (available && pendingRouteChange) report(Access.AVAILABLE);
  }

  @Override public void onLost(Network network) {
    if (!registered || !network.equals(current)) return;
    current = null;
    pendingRouteChange = false;
    report(Access.LOST);
  }

  @Override public void onBlockedStatusChanged(Network network, boolean blocked) {
    if (registered && network.equals(current))
      report(blocked ? Access.BLOCKED : Access.AVAILABLE);
  }

  private void report(Access access) {
    available = access == Access.AVAILABLE;
    boolean changed = available && pendingRouteChange;
    if (available) pendingRouteChange = false;
    listener.changed(access, changed);
  }

  @Override public void close() {
    if (!registered) return;
    registered = false;
    manager.unregisterNetworkCallback(this);
    current = null;
  }
}
