package app.remotessh;

import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import org.json.JSONObject;

/** Connection-scoped enrollment, rotation and removal of gateway credentials. */
final class GatewayKeyManager {
  static final class State {
    final GatewayKeyConfig config;
    final SshTransport ssh;
    final int generation;
    final boolean hasKey;

    State(GatewayKeyConfig config, SshTransport ssh, int generation, boolean hasKey) {
      this.config = config;
      this.ssh = ssh;
      this.generation = generation;
      this.hasKey = hasKey;
    }

    boolean canRemove() { return hasKey || config.enrolled(); }
  }

  private final RemoteApp app;
  private final Executor worker;
  private int writingGeneration = -1;

  GatewayKeyManager(RemoteApp app, Executor worker) {
    this.app = app;
    this.worker = worker;
  }

  void inspect(ProviderCatalog.Entry entry, BiConsumer<State, Integer> complete) {
    SshTransport ssh = app.currentTransport();
    int generation = app.connectionGeneration();
    if (ssh == null || !app.rpcAvailable()) {
      complete.accept(null, R.string.ui_gateway_key_failed);
      return;
    }
    if (!entry.isGateway() || !entry.canEdit) {
      complete.accept(null, R.string.ui_gateway_key_external);
      return;
    }
    read(response -> {
      GatewayKeyConfig config = GatewayKeyConfig.read(response, entry);
      if (config == null) {
        complete.accept(null, R.string.ui_gateway_key_external);
        return;
      }
      worker.execute(() -> {
        if (!current(generation)) return;
        try (GatewayKeyFiles keys = GatewayKeyFiles.open(ssh, config)) {
          State state = new State(config, ssh, generation, keys.exists());
          app.main.post(() -> { if (current(generation)) complete.accept(state, 0); });
        } catch (Exception failure) {
          app.main.post(() -> { if (current(generation)) complete.accept(null, R.string.ui_gateway_key_failed); });
        }
      });
    }, ignored -> complete.accept(null, R.string.ui_gateway_key_failed));
  }

  void change(State state, boolean save, byte[] secret, IntConsumer complete) {
    if (!current(state.generation) || writingGeneration == state.generation || !app.rpcAvailable()) {
      erase(secret);
      complete.accept(R.string.ui_gateway_key_failed);
      return;
    }
    writingGeneration = state.generation;
    worker.execute(() -> {
      if (!current(state.generation)) { erase(secret); return; }
      try (GatewayKeyFiles keys = GatewayKeyFiles.open(state.ssh, state.config)) {
        if (!save) keys.remove();
        else if (secret != null) keys.replace(secret);
        else if (state.config.enrolled() || !keys.exists()) throw new java.io.IOException("No pending gateway key");
        String path = keys.path;
        app.main.post(() -> {
          if (!current(state.generation)) return;
          if (save == state.config.enrolled()) {
            finish(state, complete, 0);
            return;
          }
          app.requestQuiet("config/batchWrite", state.config.change(path, save), response -> {
            finish(state, complete, "ok".equals(response.optString("status")) ? 0 : pending(save));
          }, ignored -> finish(state, complete, pending(save)));
        });
      } catch (Exception failure) {
        app.main.post(() -> { if (current(state.generation)) finish(state, complete, R.string.ui_gateway_key_failed); });
      } finally { erase(secret); }
    });
  }

  void allowEndpointChange(String provider, Runnable allowed, Consumer<String> blocked) {
    read(response -> {
      if (GatewayKeyConfig.ownsAuth(response, provider)) blocked.accept(UiText.get(R.string.ui_gateway_key_remove_before_endpoint));
      else allowed.run();
    }, ignored -> blocked.accept(UiText.get(R.string.ui_gateway_key_failed)));
  }

  private void read(Consumer<JSONObject> success, Consumer<Throwable> failure) {
    app.protectRemoteDiagnostics();
    app.requestQuiet("config/read", Json.obj("includeLayers", false), success, failure);
  }

  private void finish(State state, IntConsumer complete, int error) {
    writingGeneration = -1;
    if (error != R.string.ui_gateway_key_failed) app.providers.credentialsChanged(state.config.provider);
    complete.accept(error);
  }

  private boolean current(int generation) { return generation == app.connectionGeneration(); }

  private static int pending(boolean save) {
    return save ? R.string.ui_gateway_key_activation_pending : R.string.ui_gateway_key_restore_pending;
  }

  private static void erase(byte[] secret) { if (secret != null) Arrays.fill(secret, (byte) 0); }
}
