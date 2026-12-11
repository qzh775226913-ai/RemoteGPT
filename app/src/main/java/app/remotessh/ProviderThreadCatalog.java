package app.remotessh;

import android.content.res.AssetManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Prepares the model catalog for a single gateway thread without changing Codex defaults. */
final class ProviderThreadCatalog {
  private static final int MAX_CATALOG_BYTES = 16 * 1024 * 1024;
  private static final int DISCOVERY_SECONDS = 8;

  static final class Failure extends IOException {
    final int label;
    final String model;

    Failure(int label, String message, String model) {
      super(message);
      this.label = label;
      this.model = model;
    }

    String localized() { return model.isEmpty() ? UiText.get(label) : UiText.get(label, model); }
  }

  private final SshTransport transport;
  private final AssetManager assets;
  private final ProviderCatalog.Entry entry;
  private final String provider, model, path;
  private final boolean starting, explicitCatalog;
  private final JSONArray scoped, unscoped;

  ProviderThreadCatalog(SshTransport transport, AssetManager assets, ProviderCatalog.Entry entry,
      String provider, String model, String path, boolean starting, boolean explicitCatalog,
      JSONArray scoped, JSONArray unscoped) {
    this.transport = transport;
    this.assets = assets;
    this.entry = entry;
    this.provider = provider;
    this.model = model;
    this.path = path;
    this.starting = starting;
    this.explicitCatalog = explicitCatalog;
    this.scoped = scoped;
    this.unscoped = unscoped;
  }

  static boolean absolutePath(String path) {
    return path.startsWith("/") || path.matches("[A-Za-z]:[/\\\\].+");
  }

  static void request(ProviderThreadCatalog catalog, RpcClient rpc, String method, JSONObject params, boolean paging,
      BooleanSupplier active, BiConsumer<JSONObject, Throwable> completion) {
    if (catalog != null) try {
      catalog.prepare(rpc, params, active);
    } catch (Exception failure) {
      if (active.getAsBoolean()) completion.accept(null, failure);
      return;
    }
    if (active.getAsBoolean()) HistoryProtocol.request(rpc, method, params, paging, completion);
  }

  private void prepare(RpcClient rpc, JSONObject params, BooleanSupplier active) throws Exception {
    if (!active.getAsBoolean()) return;
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DISCOVERY_SECONDS);
    ProviderCatalog.Entry route = entry == null ? findProvider(rpc, deadline) : entry;
    if (route == null || !route.isGateway()) return;
    if (starting && model.isEmpty())
      throw new Failure(R.string.ui_provider_select_model, "Choose a gateway model", "");
    String catalogPath = path;
    if (!catalogPath.isEmpty()) {
      validateFile(catalogPath, active);
    } else if (hasNativeModel(route, scoped, unscoped)) {
      return;
    } else if (route.isDeepSeek() && (ProviderModels.isDeepSeekModel(model) || !starting && model.isEmpty())) {
      if (!active.getAsBoolean()) return;
      try {
        catalogPath = transport.installModelCatalog(ProviderModels.bundled(assets).content);
      } catch (Exception unavailable) {
        throw new Failure(R.string.ui_provider_catalog_install_failed, "Could not install the DeepSeek catalog", "");
      }
    } else if (!starting) {
      return;
    } else if (scoped.length() == 0 && nativeDiscoveryHasModel(rpc, route, deadline, active)) {
      return;
    } else {
      throw missingModel(model);
    }
    JSONObject overrides = params.optJSONObject("config");
    if (overrides == null) {
      overrides = new JSONObject();
      params.put("config", overrides);
    }
    overrides.put("model_catalog_json", catalogPath);
  }

  private ProviderCatalog.Entry findProvider(RpcClient rpc, long deadline) throws Exception {
    JSONObject response;
    try {
      response = read(rpc, "modelProvider/list", Json.obj(), deadline);
    } catch (Exception failure) {
      if (ProviderCatalog.methodMissing(failure) || !starting) return null;
      throw failure;
    }
    JSONArray entries = response.optJSONArray("data");
    if (entries == null) return null;
    for (int i = 0; i < entries.length(); i++) {
      JSONObject row = entries.optJSONObject(i);
      if (provider.equals(ProviderCatalog.id(row, "id"))) return new ProviderCatalog.Entry(row);
    }
    return null;
  }

  private boolean hasNativeModel(ProviderCatalog.Entry route, JSONArray scoped, JSONArray unscoped) {
    return !model.isEmpty() && ServiceTierOptions.model(
        ProviderModels.nativeChoices(route, scoped, unscoped, explicitCatalog), model) != null;
  }

  private boolean nativeDiscoveryHasModel(RpcClient rpc, ProviderCatalog.Entry route, long deadline,
      BooleanSupplier active) {
    try {
      JSONArray remote = ModelCatalog.load(params -> {
        if (!active.getAsBoolean()) throw new IOException("Connection changed");
        params.put("modelProvider", provider);
        return read(rpc, "model/list", params, deadline);
      });
      return hasNativeModel(route, remote, unscoped);
    } catch (Exception unavailable) {
      return false;
    }
  }

  private static JSONObject read(RpcClient rpc, String method, JSONObject params, long deadline) throws Exception {
    long remaining = deadline - System.nanoTime();
    if (remaining <= 0) throw new IOException("Model catalog lookup timed out");
    return rpc.request(method, params).get(remaining, TimeUnit.NANOSECONDS);
  }

  private void validateFile(String path, BooleanSupplier active) throws Failure {
    JSONArray models;
    try {
      if (!absolutePath(path)) throw new IOException("Expected an absolute path");
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      transport.download(path, bytes, MAX_CATALOG_BYTES, active);
      models = new JSONObject(bytes.toString(StandardCharsets.UTF_8.name())).getJSONArray("models");
      for (int i = 0; i < models.length(); i++) {
        String slug = models.getJSONObject(i).getString("slug");
        if (!slug.isEmpty() && (model.isEmpty() || model.equals(slug))) return;
      }
    } catch (Exception invalid) {
      // Parser and SFTP messages can contain private file content or paths.
      throw invalidFile();
    }
    if (model.isEmpty()) throw invalidFile();
    throw missingModel(model);
  }

  private static Failure invalidFile() {
    return new Failure(R.string.ui_provider_catalog_file_invalid, "The remote model catalog could not be read", "");
  }

  private static Failure missingModel(String model) {
    return new Failure(R.string.ui_provider_catalog_model_missing, "No Codex model metadata for " + model, model);
  }
}
