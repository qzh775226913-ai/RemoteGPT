package app.remotessh;

import static org.junit.Assert.*;
import android.os.Looper;
import com.jcraft.jsch.ChannelSftp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 35)
public class GatewayKeyManagerTest {
  private static final String URL = "https://fixture.invalid/v1", ENV = "FIXTURE_GATEWAY_KEY";
  private final ByteArrayOutputStream outgoing = new ByteArrayOutputStream();
  private final RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();

  @Test public void gatewayKeyCanBeSavedRotatedAndRemovedWithoutPuttingValuesOnRpc() throws Exception {
    Assume.assumeTrue(Boolean.getBoolean("remote.ssh.fixture"));
    Profile profile = new Profile();
    profile.host = "127.0.0.1";
    profile.port = 22228;
    profile.user = "fixture";
    profile.password = "test-only";
    profile.command = "fixture-server";
    profile.persistent = false;
    HostPins pins = new HostPins() {
      public String getPin(String target) { return null; }
      public void rememberPin(String target, String fingerprint) {}
    };
    RpcClient.Events events = new RpcClient.Events() {
      public void onEvent(JSONObject event) {}
      public void onClosed(Exception error) {}
    };
    ProviderCatalog.Entry entry = entry("fixture-gateway", "environmentVariable");
    try (RpcClient rpc = new RpcClient(new ByteArrayInputStream(new byte[0]), outgoing, events);
        SshTransport ssh = new SshTransport(); RpcClient fixture = ssh.connect(profile, pins, (h, p) -> true, events)) {
      field("rpc", rpc); field("transport", ssh);
      app.profile = profile;
      app.connected = true;
      app.providers.supported = true;
      app.providers.entries.put(entry.id, entry);
      GatewayKeyManager.State original = inspect(rpc, 0, entry, config(entry, ENV, null, "v1"));
      assertFalse(original.hasKey);
      assertFalse(original.canRemove());

      int[] result = {-1};
      byte[] first = "synthetic-first-key\n".getBytes(StandardCharsets.US_ASCII);
      app.gatewayKeys.change(original, true, first, code -> result[0] = code);
      JSONObject write = request(1, "config/batchWrite"), params = write.getJSONObject("params");
      assertEquals("v1", params.getString("expectedVersion"));
      assertFalse(params.getBoolean("reloadUserConfig"));
      JSONArray edits = params.getJSONArray("edits");
      assertEquals(2, edits.length());
      assertTrue(edits.getJSONObject(0).isNull("value"));
      assertEquals("model_providers.\"fixture-gateway\".env_key", edits.getJSONObject(0).getString("keyPath"));
      assertEquals("model_providers.\"fixture-gateway\".auth", edits.getJSONObject(1).getString("keyPath"));
      JSONObject auth = edits.getJSONObject(1).getJSONObject("value");
      String path = auth.getJSONArray("args").getString(3);
      assertEquals(ENV, auth.getJSONArray("args").getString(4));
      assertFile(ssh, path, "synthetic-first-key\n");
      assertArrayEquals(new byte[first.length], first);
      reply(rpc, write, "error", Json.obj("code", -32600, "message", "Configuration was modified"));
      waitFor(() -> result[0] == R.string.ui_gateway_key_activation_pending);
      reply(rpc, request(2, "modelProvider/list"), "result", directory(entry.id, "environmentVariable"));

      GatewayKeyManager.State pending = inspect(rpc, 3, entry, config(entry, ENV, null, "v2"));
      assertTrue(pending.hasKey);
      assertFalse(pending.config.enrolled());
      result[0] = -1;
      app.gatewayKeys.change(pending, true, null, code -> result[0] = code);
      JSONObject activate = request(4, "config/batchWrite");
      assertEquals("v2", activate.getJSONObject("params").getString("expectedVersion"));
      reply(rpc, activate, "result", Json.obj("status", "ok"));
      waitFor(() -> result[0] == 0);
      reply(rpc, request(5, "modelProvider/list"), "result", directory(entry.id, "externallyConfigured"));
      ProviderCatalog.Entry managedEntry = entry(entry.id, "externallyConfigured");
      JSONObject managed = config(managedEntry, "", auth, "v3");
      GatewayKeyManager.State saved = inspect(rpc, 6, managedEntry, managed);
      assertTrue(saved.hasKey);
      assertTrue(saved.config.enrolled());

      result[0] = -1;
      byte[] replacement = "synthetic-replacement-key\n".getBytes(StandardCharsets.US_ASCII);
      app.gatewayKeys.change(saved, true, replacement, code -> result[0] = code);
      // Rotation updates the existing file in place and sends no configuration write.
      reply(rpc, request(7, "modelProvider/list"), "result", directory(entry.id, "externallyConfigured"));
      waitFor(() -> result[0] == 0 && !app.providers.loading);
      assertFile(ssh, path, "synthetic-replacement-key\n");
      assertArrayEquals(new byte[replacement.length], replacement);

      String[] blocked = {""};
      app.providers.save(Json.obj("providerId", entry.id, "type", "customGateway", "baseUrl", "https://different.invalid"),
          ignored -> fail("Managed auth must not be forwarded to a different endpoint"), reason -> blocked[0] = reason);
      reply(rpc, request(8, "config/read"), "result", managed);
      waitFor(() -> !blocked[0].isEmpty());
      assertTrue(app.error.isEmpty());

      result[0] = -1;
      app.gatewayKeys.change(saved, false, null, code -> result[0] = code);
      JSONObject remove = request(9, "config/batchWrite");
      JSONArray undo = remove.getJSONObject("params").getJSONArray("edits");
      assertEquals(ENV, undo.getJSONObject(0).getString("value"));
      assertTrue(undo.getJSONObject(1).isNull("value"));
      try (GatewayKeyFiles keys = GatewayKeyFiles.open(ssh, saved.config)) { assertFalse(keys.exists()); }
      reply(rpc, remove, "result", Json.obj("status", "ok"));
      reply(rpc, request(10, "modelProvider/list"), "result", directory(entry.id, "environmentVariable"));
      waitFor(() -> result[0] == 0);
      assertFalse(outgoing.toString("UTF-8").contains("synthetic-first-key"));
      assertFalse(outgoing.toString("UTF-8").contains("synthetic-replacement-key"));
      assertTrue(app.error.isEmpty());

      boolean[] oldCallback = {false};
      app.gatewayKeys.inspect(entry, (value, error) -> oldCallback[0] = true);
      JSONObject oldRead = request(11, "config/read");
      field("generation", app.connectionGeneration() + 1);
      reply(rpc, oldRead, "result", config(entry, ENV, null, "v4"));
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertFalse(oldCallback[0]);
    } finally { field("transport", null); field("rpc", null); }
  }

  @Test public void existingExternalAuthAndAnotherProviderKeepTheirConfiguration() throws Exception {
    ProviderCatalog.Entry gateway = entry("fixture-gateway", "environmentVariable");
    JSONObject valid = config(gateway, ENV, null, "v1");
    assertNotNull(GatewayKeyConfig.read(valid, gateway));
    assertNull(GatewayKeyConfig.read(valid, entry("other-gateway", "none")));
    JSONObject selected = valid.getJSONObject("config").getJSONObject("model_providers").getJSONObject(gateway.id);
    selected.put("auth", Json.obj("command", "/bin/other"));
    assertNull(GatewayKeyConfig.read(valid, gateway));
    selected.remove("auth");
    selected.put("env_http_headers", Json.obj("Authorization", "ANOTHER_KEY"));
    assertNull(GatewayKeyConfig.read(valid, gateway));
  }

  private static ProviderCatalog.Entry entry(String id, String mode) {
    return new ProviderCatalog.Entry(Json.obj("id", id, "name", "Fixture gateway", "baseUrl", URL, "canEdit", true,
        "settings", Json.obj("type", "customGateway", "auth", Json.obj("mode", mode, "envKey", ENV))));
  }

  private static JSONObject directory(String id, String mode) {
    return Json.obj("defaultProviderId", "openai", "data", new JSONArray().put(Json.obj("id", id, "name", "Fixture gateway",
        "baseUrl", URL, "canEdit", true, "settings", entry(id, mode).settings)));
  }

  private static JSONObject config(ProviderCatalog.Entry entry, String env, JSONObject auth, String version) {
    JSONObject layer = Json.obj("type", "user", "file", "/remote-test/.codex/config.toml");
    JSONObject origin = Json.obj("name", layer, "version", version);
    String scope = "model_providers." + entry.id + ".";
    return Json.obj("config", Json.obj("model_provider", "openai", "model_providers",
        Json.obj(entry.id, Json.obj("base_url", URL, "env_key", env.isEmpty() ? null : env, "auth", auth))),
        "origins", Json.obj(scope + "base_url", origin, scope + "env_key", origin, scope + "auth.command", origin,
            scope + "auth.args.0", origin, scope + "auth.args.1", origin, scope + "auth.args.2", origin,
            scope + "auth.args.3", origin, scope + "auth.args.4", origin, scope + "auth.refresh_interval_ms", origin));
  }

  private GatewayKeyManager.State inspect(RpcClient rpc, int index, ProviderCatalog.Entry entry, JSONObject config) throws Exception {
    GatewayKeyManager.State[] value = {null};
    app.gatewayKeys.inspect(entry, (state, error) -> { assertEquals(0, (int) error); value[0] = state; });
    reply(rpc, request(index, "config/read"), "result", config);
    waitFor(() -> value[0] != null);
    return value[0];
  }

  private static void assertFile(SshTransport ssh, String path, String expected) throws Exception {
    ChannelSftp sftp = ssh.sftp();
    try { assertEquals(0600, sftp.lstat(path).getPermissions() & 0777); }
    finally { sftp.disconnect(); }
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    ssh.download(path, bytes, 4096);
    assertEquals(expected, bytes.toString("US-ASCII"));
  }

  private JSONObject request(int index, String method) throws Exception {
    waitFor(() -> outgoing.toString().endsWith("\n") && outgoing.toString().split("\n").length > index);
    JSONObject request = new JSONObject(outgoing.toString("UTF-8").split("\n")[index]);
    assertEquals(method, request.getString("method"));
    return request;
  }

  private static void reply(RpcClient rpc, JSONObject request, String kind, JSONObject payload) throws Exception {
    Method receive = RpcClient.class.getDeclaredMethod("receive", JSONObject.class);
    receive.setAccessible(true);
    receive.invoke(rpc, Json.obj("id", request.get("id"), kind, payload));
  }

  private void field(String name, Object value) throws Exception {
    Field field = RemoteApp.class.getDeclaredField(name);
    field.setAccessible(true);
    field.set(app, value);
  }

  private static void waitFor(BooleanSupplier check) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!check.getAsBoolean() && System.nanoTime() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Thread.sleep(5);
    }
    assertTrue(check.getAsBoolean());
  }
}
