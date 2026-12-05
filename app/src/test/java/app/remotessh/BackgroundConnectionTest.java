package app.remotessh;
import static org.junit.Assert.*;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import org.robolectric.shadows.ShadowNetwork;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNetworkCapabilities;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BackgroundConnectionTest {
  @Test public void readOnlyPollingRefreshesContentWithoutClaimingWriter() throws Exception {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile(); app.connected = true; app.readOnly = true; app.threadId = "external";
    java.io.PipedOutputStream server = new java.io.PipedOutputStream();
    java.io.ByteArrayOutputStream sent = new java.io.ByteArrayOutputStream();
    RpcClient client = new RpcClient(new java.io.PipedInputStream(server), sent, new RpcClient.Events() {
      public void onEvent(org.json.JSONObject e) {} public void onClosed(Exception e) {}
    });
    java.lang.reflect.Field field = RemoteApp.class.getDeclaredField("rpc"); field.setAccessible(true); field.set(app, client);
    client.start();
    try {
      app.pollReadOnly(); app.pollReadOnly();
      waitFor(() -> sent.size() > 0);
      org.json.JSONObject request = new org.json.JSONObject(sent.toString("UTF-8").trim());
      assertEquals("thread/read", request.getString("method"));
      server.write((Json.obj("id", request.get("id"), "result", Json.obj("thread", Json.obj("id", "external",
          "status", Json.obj("type", "active"), "turns", new org.json.JSONArray().put(Json.obj("id", "t", "status", "inProgress",
          "items", new org.json.JSONArray().put(Json.obj("id", "m", "type", "agentMessage", "text", "更新后的输出"))))))) + "\n").getBytes("UTF-8"));
      server.flush(); waitFor(() -> !app.items.isEmpty());
      assertEquals("更新后的输出", app.items.get(0).text);
      assertTrue(app.readOnly); assertTrue(app.remoteRunning); assertFalse(app.busy);
      assertEquals(1, sent.toString().trim().split("\n").length);
    } finally { client.close(); server.close(); field.set(app, null); }
  }
  private void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5);
    }
    assertTrue(condition.getAsBoolean());
  }

  @Test public void foregroundServiceReleasesWakeLockWhenStopped() throws Exception {
    org.robolectric.android.controller.ServiceController<ConnectionService> service = Robolectric.buildService(ConnectionService.class).create();
    java.lang.reflect.Field field = ConnectionService.class.getDeclaredField("wakeLock"); field.setAccessible(true);
    android.os.PowerManager.WakeLock lock = (android.os.PowerManager.WakeLock) field.get(service.get());
    var callbacks = Shadows.shadowOf(service.get().getSystemService(ConnectivityManager.class));
    assertEquals(1, callbacks.getNetworkCallbacks().size());
    assertTrue(lock.isHeld()); service.destroy(); assertFalse(lock.isHeld());
    assertTrue(callbacks.getNetworkCallbacks().isEmpty());
  }

  @Test @Config(sdk = 26) public void androidEightResumesFromTheNetworkAvailableCallback() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    var owner = Robolectric.buildService(ConnectionService.class).create();
    var manager = owner.get().getSystemService(ConnectivityManager.class);
    var callback = Shadows.shadowOf(manager).getNetworkCallbacks().iterator().next();
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    try {
      var network = ShadowNetwork.newInstance(124);
      callback.onAvailable(network);
      callback.onLost(network);
      app.connected = true;
      app.connectionRecovery.lost(true);
      int generation = app.connectionGeneration();
      clock.idleFor(java.time.Duration.ofSeconds(20));
      assertEquals(generation, app.connectionGeneration());
      callback.onAvailable(ShadowNetwork.newInstance(125));
      // A synthetic invalid profile fails validation after the scheduled attempt begins.
      clock.idle();
      assertTrue(app.connectionGeneration() > generation);
    } finally {
      app.disconnect();
      owner.destroy();
    }
  }
  @Test public void backgroundingDoesNotDisconnectOrDiscardActiveTurn() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.connected = true; app.busy = true; app.threadId = "active"; app.turnId = "turn";
    app.setForeground(true);
    app.setForeground(false);
    assertTrue(app.connected); assertTrue(app.busy); assertEquals("turn", app.turnId);
    app.setForeground(true);
    Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    assertTrue(app.connected); assertTrue(app.busy); assertEquals("turn", app.turnId);
    assertTrue(app.threadRunning(Json.obj("id", "active")));
    assertTrue(app.threadRunning(Json.obj("id", "other", "status", Json.obj("type", "active"))));
    assertFalse(app.threadRunning(Json.obj("id", "idle", "status", Json.obj("type", "idle"))));
    app.disconnect();
    assertFalse(app.threadRunning(Json.obj("id", "other", "status", Json.obj("type", "active"))));
  }

  @Test public void consecutiveFailuresAreBoundedAndManualDisconnectCancelsRetry() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    int[] attempted = {0};
    ConnectionRecovery recovery = new ConnectionRecovery(app, () -> {
      attempted[0]++;
      app.connecting = true;
    });
    recovery.setForeground(true);
    app.connected = true;
    recovery.connected();
    for (int attempt = 1; attempt <= 3; attempt++) {
      recovery.lost(true);
      clock.idleFor(java.time.Duration.ofMillis(2000L * attempt - 1));
      assertEquals(attempt - 1, attempted[0]);
      clock.idleFor(java.time.Duration.ofMillis(1));
      assertEquals(attempt, attempted[0]);
    }
    recovery.lost(true);
    clock.idleFor(java.time.Duration.ofSeconds(15));
    assertEquals(3, attempted[0]);
    recovery.cancel();
    app.connected = true;
    recovery.connected();
    recovery.lost(true);
    recovery.cancel();
    recovery.setForeground(true);
    clock.idleFor(java.time.Duration.ofSeconds(10));
    assertEquals(3, attempted[0]);
  }

  @Test public void stableIdleConnectionsGetAFreshRetryBudget() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    int[] attempted = {0};
    ConnectionRecovery recovery = new ConnectionRecovery(app, () -> {
      attempted[0]++;
      app.connecting = true;
    });
    recovery.setForeground(true);
    for (int attempt = 1; attempt <= 4; attempt++) {
      app.connecting = false;
      app.connected = true;
      recovery.connected();
      clock.idleFor(java.time.Duration.ofMillis(SshTransport.KEEPALIVE_INTERVAL_MS));
      recovery.lost(true);
      clock.idleFor(java.time.Duration.ofSeconds(2));
      assertEquals(attempt, attempted[0]);
    }
    recovery.cancel();
  }

  @Test public void backgroundReconnectWithoutServiceWaitsForTheAppAndForbiddenFailureDoesNotRetry() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    int[] attempted = {0};
    ConnectionRecovery recovery = new ConnectionRecovery(app, () -> {
      attempted[0]++;
      app.connecting = true;
    });
    app.connected = true;
    recovery.connected();
    recovery.lost(true);
    clock.idleFor(java.time.Duration.ofSeconds(10));
    assertEquals(0, attempted[0]);
    recovery.setForeground(true);
    clock.idle();
    assertEquals(1, attempted[0]);
    recovery.lost(false);
    clock.idleFor(java.time.Duration.ofSeconds(10));
    assertEquals(1, attempted[0]);
    recovery.cancel();
  }

  @Test public void backgroundRetryLimitLeavesOneBoundedForegroundRecovery() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    int[] attempted = {0};
    ConnectionRecovery recovery = new ConnectionRecovery(app, () -> {
      attempted[0]++;
      app.connecting = true;
    });
    recovery.serviceStarted(Robolectric.buildService(ConnectionService.class).get());
    app.connected = true;
    recovery.connected();
    for (int attempt = 1; attempt <= 3; attempt++) {
      recovery.lost(true);
      clock.idleFor(java.time.Duration.ofMillis(2000L * attempt - 1));
      assertEquals(attempt - 1, attempted[0]);
      clock.idleFor(java.time.Duration.ofMillis(1));
      assertEquals(attempt, attempted[0]);
    }
    recovery.lost(true);
    clock.idleFor(java.time.Duration.ofSeconds(15));
    assertEquals(3, attempted[0]);
    recovery.setForeground(true);
    clock.idle();
    assertEquals(4, attempted[0]);
    recovery.lost(true);
    clock.idleFor(java.time.Duration.ofSeconds(4));
    recovery.lost(true);
    clock.idleFor(java.time.Duration.ofSeconds(6));
    assertEquals(6, attempted[0]);
    recovery.setForeground(false);
    recovery.lost(true);
    recovery.setForeground(true);
    clock.idleFor(java.time.Duration.ofSeconds(15));
    assertEquals(6, attempted[0]);
  }

  @Test public void usableRouteChangesAdvanceOnePendingRetryWithoutReplacingAHealthyConnection() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    int[] attempts = {0};
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    ConnectionRecovery recovery = new ConnectionRecovery(app, () -> {
      attempts[0]++;
      app.connecting = true;
    });
    ConnectionService service = Robolectric.buildService(ConnectionService.class).get();
    recovery.serviceStarted(service);
    try (var monitor = new ConnectionNetwork(app.getSystemService(ConnectivityManager.class), app.main,
        (access, routeChanged) -> recovery.networkChanged(service, access, routeChanged))) {
      var network = ShadowNetwork.newInstance(123);
      var wifi = Shadows.shadowOf(ShadowNetworkCapabilities.newInstance()).addTransportType(NetworkCapabilities.TRANSPORT_WIFI);
      var vpn = Shadows.shadowOf(ShadowNetworkCapabilities.newInstance()).addTransportType(NetworkCapabilities.TRANSPORT_VPN);
      monitor.onAvailable(network);
      monitor.onCapabilitiesChanged(network, wifi);
      monitor.onBlockedStatusChanged(network, false);
      app.connected = true;
      recovery.connected();
      monitor.onCapabilitiesChanged(network, vpn);
      clock.idle();
      assertTrue(app.connected);
      assertEquals(0, attempts[0]);

      recovery.lost(true);
      monitor.onBlockedStatusChanged(network, false);
      clock.idle();
      assertEquals(0, attempts[0]);
      monitor.onCapabilitiesChanged(network, wifi);
      clock.idle();
      assertEquals(1, attempts[0]);

      recovery.lost(true);
      var replacement = ShadowNetwork.newInstance(124);
      monitor.onAvailable(replacement);
      monitor.onBlockedStatusChanged(network, false);
      clock.idle();
      assertEquals(1, attempts[0]);
      monitor.onBlockedStatusChanged(replacement, false);
      clock.idle();
      assertEquals(2, attempts[0]);

      recovery.lost(true);
      var firstAddresses = new LinkProperties();
      firstAddresses.setLinkAddresses(java.util.List.of(org.robolectric.util.ReflectionHelpers.callConstructor(
          LinkAddress.class, org.robolectric.util.ReflectionHelpers.ClassParameter.from(String.class, "192.0.2.1/24"))));
      monitor.onLinkPropertiesChanged(replacement, firstAddresses);
      monitor.onLinkPropertiesChanged(replacement, firstAddresses);
      clock.idle();
      assertEquals(2, attempts[0]);
      var changedAddresses = new LinkProperties();
      changedAddresses.setLinkAddresses(java.util.List.of(org.robolectric.util.ReflectionHelpers.callConstructor(
          LinkAddress.class, org.robolectric.util.ReflectionHelpers.ClassParameter.from(String.class, "198.51.100.1/24"))));
      monitor.onLinkPropertiesChanged(replacement, changedAddresses);
      clock.idle();
      assertEquals(3, attempts[0]);
    } finally {
      recovery.cancel();
    }
  }

  private Profile fixtureProfile() {
    Profile profile = new Profile();
    profile.persistent = false;
    profile.host = "127.0.0.1";
    profile.port = 22228;
    profile.user = "fixture";
    profile.password = "test-only";
    profile.command = "fixture-server";
    return profile;
  }

  private void trustFixture(RemoteApp app) throws Exception {
    // Collect only the loopback fixture's pin in memory, since Robolectric has no Android Keystore.
    try (SshTransport probe = new SshTransport()) {
      probe.connect(fixtureProfile(), new HostPins() {
        public String getPin(String target) { return null; }
        public void rememberPin(String target, String fingerprint) { app.vault.pins.put(target, fingerprint); }
      }, (target, fingerprint) -> true, new RpcClient.Events() {
        public void onEvent(org.json.JSONObject event) {}
        public void onClosed(Exception failure) {}
      }).close();
    }
  }

  @Test public void droppedSshWaitsForNetworkAccessThenRecoversInTheExistingBackgroundService() throws Exception {
    org.junit.Assume.assumeTrue(Boolean.getBoolean("remote.ssh.fixture"));
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    trustFixture(app);
    Profile profile = fixtureProfile();
    var appShadow = Shadows.shadowOf(app);
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    app.setForeground(true);
    app.connect(profile);
    assertNotNull(appShadow.getNextStartedService());
    appShadow.getNextStoppedService();
    var service = Robolectric.buildService(ConnectionService.class).create();
    try {
      waitFor(() -> app.connected);
      var manager = service.get().getSystemService(ConnectivityManager.class);
      var callback = Shadows.shadowOf(manager).getNetworkCallbacks().iterator().next();
      var firstNetwork = ShadowNetwork.newInstance(123);
      callback.onAvailable(firstNetwork);
      callback.onBlockedStatusChanged(firstNetwork, false);
      app.draftText = "Unsent draft";
      app.setForeground(false);
      java.lang.reflect.Field field = RemoteApp.class.getDeclaredField("rpc");
      field.setAccessible(true);
      RpcClient first = (RpcClient) field.get(app);
      callback.onBlockedStatusChanged(firstNetwork, true);
      assertTrue(app.connected);
      assertSame(first, field.get(app));
      first.request("fixture/drop-transport", Json.obj());
      waitFor(() -> !app.connected);
      assertTrue(app.lastError.contains("Android 报告本应用的网络访问受限"));
      clock.idleFor(java.time.Duration.ofSeconds(30));
      assertFalse(app.connected);
      assertFalse(app.connecting);
      assertNull(appShadow.getNextStoppedService());
      var nextNetwork = ShadowNetwork.newInstance(124);
      callback.onAvailable(nextNetwork);
      callback.onLost(firstNetwork);
      callback.onBlockedStatusChanged(firstNetwork, false);
      clock.idle();
      assertFalse(app.connecting);
      callback.onBlockedStatusChanged(nextNetwork, false);
      waitFor(() -> app.connected);
      assertNotSame(first, field.get(app));
      assertEquals("Unsent draft", app.draftText);
      assertNull(appShadow.getNextStartedService());
      assertNull(appShadow.getNextStoppedService());
      app.setForeground(true);
      clock.idle();
      assertTrue(app.connected);
      assertNull(appShadow.getNextStartedService());
    } finally {
      app.disconnect();
      service.destroy();
    }
  }

  @Test public void ordinaryActivityReturnKeepsTheTransportAndATcpResetRecoversTheOpenConversation() throws Exception {
    org.junit.Assume.assumeTrue(Boolean.getBoolean("remote.ssh.fixture"));
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    trustFixture(app);
    Profile profile = fixtureProfile();
    profile.persistent = true;
    profile.command = "python3 \"$HOME/fake_server.py\" background-recovery";
    var owner = Robolectric.buildActivity(MainActivity.class).setup();
    app.connect(profile);
    var service = Robolectric.buildService(ConnectionService.class).create();
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    var appShadow = Shadows.shadowOf(app);
    try {
      waitFor(() -> !app.hostedSessionFolder().isEmpty());
      assertNotNull(appShadow.getNextStartedService());
      appShadow.getNextStoppedService();
      String thread = "idle-writer";
      app.resume(thread);
      waitFor(() -> app.loadedThreads.contains(thread) && !app.recoveryInProgress());
      assertFalse(app.busy);
      app.threadTitle = "Original conversation";
      app.items.add(new ChatItem("existing", "agentMessage", "Existing reply"));
      app.draftText = "Existing draft";
      SshTransport first = app.currentTransport();
      int generation = app.connectionGeneration();

      owner.pause().stop();
      clock.idleFor(java.time.Duration.ofSeconds(5));
      owner.start().resume();
      assertSame(first, app.currentTransport());
      assertEquals(generation, app.connectionGeneration());
      assertNull(appShadow.getNextStartedService());
      assertFalse(app.readOnly);

      owner.pause().stop();
      boolean[] sawConnecting = {false};
      Runnable observeReconnect = () -> {
        if (app.connecting) {
          assertEquals(thread, app.threadId);
          assertEquals("Original conversation", app.threadTitle);
          assertEquals("Existing reply", app.items.get(0).text);
          assertEquals("Existing draft", app.draftText);
          assertFalse(app.canSwitchConversation());
          assertTrue(app.error.isEmpty());
          assertTrue(app.lastError, app.lastError.contains("TCP 连接被重置或中止"));
          sawConnecting[0] = true;
        }
      };
      app.stateListeners.add(observeReconnect);
      try {
        RpcClient current = org.robolectric.util.ReflectionHelpers.getField(app, "rpc");
        current.request("fixture/reset-transport", Json.obj());
        waitFor(() -> app.currentTransport() != first && app.rpcAvailable()
            && app.loadedThreads.contains(thread) && !app.recoveryInProgress());
      } finally {
        app.stateListeners.remove(observeReconnect);
      }
      assertTrue(sawConnecting[0]);
      assertEquals(ConnectionFailure.StreamEnd.SSH_RESET, first.streamEnd(first.exitStatus()));
      SshTransport recovered = app.currentTransport();
      assertNotSame(first, recovered);
      assertEquals(thread, app.threadId);
      assertEquals("Existing draft", app.draftText);
      assertFalse(app.busy);
      assertFalse(app.readOnly);
      assertNull(appShadow.getNextStartedService());
      assertNull(appShadow.getNextStoppedService());

      owner.start().resume();
      assertSame(recovered, app.currentTransport());
      assertFalse(app.readOnly);
    } finally {
      owner.pause().stop().destroy();
      app.disconnect();
      service.destroy();
    }
  }

  @Test public void returningWithAHealthyRpcRestoresOnlyTheMissingForegroundService() throws Exception {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    var appShadow = Shadows.shadowOf(app);
    var service = Robolectric.buildService(ConnectionService.class).create();
    RpcClient live = new RpcClient(new java.io.ByteArrayInputStream(new byte[0]), new java.io.ByteArrayOutputStream(),
        new RpcClient.Events() {
          public void onEvent(org.json.JSONObject event) {}
          public void onClosed(Exception error) {}
        });
    org.robolectric.util.ReflectionHelpers.setField(app, "rpc", live);
    app.connected = true;
    app.threadId = "selected";
    int generation = app.connectionGeneration();
    try {
      app.setForeground(true);
      assertNull(appShadow.getNextStartedService());
      app.setForeground(false);
      service.destroy();
      assertNull(appShadow.getNextStartedService());
      app.setForeground(true);
      assertEquals(ConnectionService.class.getName(), appShadow.getNextStartedService().getComponent().getClassName());
      assertSame(live, org.robolectric.util.ReflectionHelpers.getField(app, "rpc"));
      assertEquals(generation, app.connectionGeneration());
      assertEquals("selected", app.threadId);
    } finally {
      app.disconnect();
    }
  }

  @Test public void idleWriterRecoveryRequiresThePreviousTargetAndALiveBaseline() {
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.profile = new Profile();
    org.json.JSONArray writers = new org.json.JSONArray().put("selected").put("other");
    org.json.JSONObject previousHost = Json.obj("sessionFolder", "previous", "threads", writers);

    loseHostedConversation(app, false);
    assertFalse(app.connectionRecovery.reattachHeldWriter("other", previousHost));
    loseHostedConversation(app, false);
    assertFalse(app.connectionRecovery.reattachHeldWriter(
        "selected", Json.obj("sessionFolder", "different", "threads", writers)));
    loseHostedConversation(app, false);
    assertFalse(app.connectionRecovery.reattachHeldWriter(
        "selected", Json.obj("sessionFolder", "previous", "threads", new org.json.JSONArray().put("other"))));
    loseHostedConversation(app, true);
    assertFalse(app.connectionRecovery.reattachHeldWriter("selected", previousHost));
    loseHostedConversation(app, false);
    app.disconnect();
    assertFalse(app.connectionRecovery.reattachHeldWriter("selected", previousHost));
  }

  private void loseHostedConversation(RemoteApp app, boolean readOnly) {
    app.connected = true;
    app.threadId = "selected";
    app.readOnly = readOnly;
    if (!readOnly) app.loadedThreads.add(app.threadId);
    org.robolectric.util.ReflectionHelpers.setField(app, "remoteSessionFolder", "previous");
    app.connectionRecovery.lost(true);
  }
}
