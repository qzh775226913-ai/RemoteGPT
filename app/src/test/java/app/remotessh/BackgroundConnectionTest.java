package app.remotessh;
import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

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
    assertTrue(lock.isHeld()); service.destroy(); assertFalse(lock.isHeld());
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

  @Test public void droppedSshRecoversWhileBackgroundedUsingTheExistingService() throws Exception {
    org.junit.Assume.assumeTrue(Boolean.getBoolean("remote.ssh.fixture"));
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    Profile profile = new Profile();
    profile.persistent = false;
    profile.host = "127.0.0.1";
    profile.port = 22228;
    profile.user = "fixture";
    profile.password = "test-only";
    profile.command = "fixture-server";
    // Collect only the loopback fixture's pin in memory, since Robolectric has no Android Keystore.
    try (SshTransport probe = new SshTransport()) {
      probe.connect(profile, new HostPins() {
        public String getPin(String target) { return null; }
        public void rememberPin(String target, String fingerprint) { app.vault.pins.put(target, fingerprint); }
      }, (target, fingerprint) -> true, new RpcClient.Events() {
        public void onEvent(org.json.JSONObject event) {}
        public void onClosed(Exception failure) {}
      }).close();
    }
    var appShadow = Shadows.shadowOf(app);
    var clock = Shadows.shadowOf(android.os.Looper.getMainLooper());
    app.setForeground(true);
    app.connect(profile);
    assertNotNull(appShadow.getNextStartedService());
    appShadow.getNextStoppedService();
    var service = Robolectric.buildService(ConnectionService.class).create();
    try {
      waitFor(() -> app.connected);
      app.draftText = "Unsent draft";
      app.setForeground(false);
      java.lang.reflect.Field field = RemoteApp.class.getDeclaredField("rpc");
      field.setAccessible(true);
      RpcClient first = (RpcClient) field.get(app);
      first.request("fixture/drop-transport", Json.obj());
      waitFor(() -> !app.connected);
      clock.idleFor(java.time.Duration.ofSeconds(2));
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
}
