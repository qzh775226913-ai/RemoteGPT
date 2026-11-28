package app.remotessh;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import org.json.JSONException;
import org.json.JSONObject;

/** Edits the fields exposed by the remote App Server for this connection. */
final class ProviderSettingsDialog {
  private final RemoteApp app;
  private final RemoteScreens screen;
  private final DialogUi ui;
  private final GatewayKeyDialog keys;
  private final BiPredicate<String, String> useProvider;
  private Dialog directory;
  private AlertDialog editor;
  private Runnable listener;

  ProviderSettingsDialog(RemoteApp app, RemoteScreens screen) {
    this(app, screen, app.providers::selectForNewConversation);
  }

  ProviderSettingsDialog(RemoteApp app, RemoteScreens screen, BiPredicate<String, String> useProvider) {
    this.app = app;
    this.screen = screen;
    this.useProvider = useProvider;
    ui = new DialogUi(screen.activity, screen.bg, screen.fg, screen.muted, screen.panel, screen.muted);
    keys = new GatewayKeyDialog(app, ui);
  }

  void dismiss() {
    keys.dismiss();
    if (editor != null) editor.dismiss();
    if (directory != null) directory.dismiss();
  }

  void show() {
    if (!app.rpcAvailable()) {
      ui.toast(UiText.get(R.string.ui_please_connect_to_the_ssh_host_first));
      return;
    }
    if (directory != null) return;

    int generation = app.connectionGeneration();
    LinearLayout root = screen.column(), header = screen.row(), list = screen.column();
    Dialog window = screen.window(root);
    directory = window;
    header.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
    header.addView(screen.icon("back", UiText.get(R.string.ui_back), window::dismiss),
        new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
    screen.heading(header, UiText.get(R.string.ui_remote_providers));
    header.addView(new View(screen.activity), new LinearLayout.LayoutParams(ui.dp(48), 1));
    root.addView(header);
    list.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(16));
    ScrollView scroll = new ScrollView(screen.activity);
    scroll.addView(list);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    int[] renderedRevision = {-1};
    listener = () -> {
      if (generation != app.connectionGeneration() || !app.rpcAvailable()) {
        dismiss();
        return;
      }
      if (renderedRevision[0] == app.providers.presentationRevision) return;
      renderedRevision[0] = app.providers.presentationRevision;
      render(list);
    };
    app.stateListeners.add(listener);
    window.setOnDismissListener(ignored -> {
      app.stateListeners.remove(listener);
      listener = null;
      directory = null;
      keys.dismiss();
      if (editor != null) editor.dismiss();
    });
    screen.show(window);
    app.providers.discover();
    listener.run();
  }

  private void render(LinearLayout list) {
    ProviderCatalog catalog = app.providers;
    list.removeAllViews();
    if (catalog.unsupported) {
      note(list, UiText.get(R.string.ui_provider_management_unsupported));
      return;
    }
    if (catalog.loading && !catalog.supported) note(list, UiText.get(R.string.ui_loading));
    if (!catalog.listError.isEmpty()) {
      note(list, catalog.listError);
      list.addView(action(R.string.ui_retry, false, catalog::discover), new LinearLayout.LayoutParams(-2, -2));
    }
    if (!catalog.supported) return;
    if (!catalog.defaultId.isEmpty())
      note(list, UiText.get(R.string.ui_server_default_provider, catalog.name(catalog.defaultId)));
    if (catalog.writeUnsupported) note(list, UiText.get(R.string.ui_provider_management_unsupported));
    else {
      TextView add = action(R.string.ui_add_provider, true, this::choosePreset);
      add.setEnabled(catalog.canWrite());
      LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(-2, -2);
      placement.setMargins(0, ui.dp(4), 0, ui.dp(12));
      list.addView(add, placement);
    }
    for (ProviderCatalog.Entry entry : catalog.entries.values()) renderEntry(list, entry);
  }

  private void renderEntry(LinearLayout list, ProviderCatalog.Entry entry) {
    ProviderCatalog catalog = app.providers;
    LinearLayout card = screen.column();
    card.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
    card.setBackground(ui.rounded(screen.panel, 16));
    TextView name = screen.text(entry.name, 16);
    name.setTypeface(null, Typeface.BOLD);
    card.addView(name);
    if (!entry.baseUrl.isEmpty()) {
      TextView endpoint = note(card, entry.baseUrl);
      endpoint.setMaxLines(2);
      endpoint.setEllipsize(TextUtils.TruncateAt.END);
    }
    ProviderCatalog.Models models = catalog.models(entry.id);
    if (!models.missingKey.isEmpty()) note(card, UiText.get(R.string.ui_provider_missing_key, models.missingKey));
    else if (models.activationRequired) note(card, UiText.get(R.string.ui_provider_restart_to_apply));
    else if (models.verified) note(card, UiText.get(R.string.ui_provider_verified));
    else if (models.saved) note(card, UiText.get(R.string.ui_provider_saved_unverified));
    if (models.saved && !models.ready && !models.loading && !models.catalogPending && !models.status.isEmpty())
      note(card, UiPresentation.modelStatus(models.status));
    LinearLayout actions = screen.row();
    boolean editable = entry.canEdit && !catalog.writeUnsupported;
    if (editable) {
      TextView edit = action(R.string.ui_edit_provider, false, () -> edit(entry, false));
      edit.setEnabled(catalog.canWrite());
      actions.addView(edit, new LinearLayout.LayoutParams(0, -1, 1));
    } else note(card, UiText.get(R.string.ui_read_only));
    if (!catalog.isOpenAi(entry.id)) {
      LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
      if (editable) size.setMarginStart(ui.dp(8));
      actions.addView(action(R.string.ui_use_provider, false, () -> chooseModel(entry)), size);
    }
    if (actions.getChildCount() > 0) {
      LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
      size.topMargin = ui.dp(8);
      card.addView(actions, size);
    }
    if (editable && entry.isGateway()) {
      LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
      size.topMargin = ui.dp(8);
      card.addView(action(R.string.ui_gateway_key, false, () -> keys.show(entry)), size);
    }
    LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(-1, -2);
    placement.bottomMargin = ui.dp(10);
    list.addView(card, placement);
  }

  private TextView action(int label, boolean primary, Runnable click) {
    TextView action = ui.action(UiText.get(label), click);
    action.setTextSize(14);
    action.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
    action.setBackground(ui.rounded(primary ? 0xff2564cb : screen.bg, 12));
    if (primary) action.setTextColor(Color.WHITE);
    return action;
  }

  private TextView note(LinearLayout parent, String text) {
    TextView label = ui.text(text, 13, ui.muted);
    label.setPadding(0, 0, 0, ui.dp(6));
    parent.addView(label);
    return label;
  }

  private void choosePreset() {
    if (!app.providers.canWrite()) return;
    AlertDialog window = new AlertDialog.Builder(screen.activity)
        .setTitle(UiText.get(R.string.ui_add_provider))
        .setItems(new String[] {"DeepSeek", UiText.get(R.string.ui_add_custom_gateway)}, (ignored, index) -> {
          if (index == 0) {
            for (ProviderCatalog.Entry entry : app.providers.entries.values()) {
              if (entry.isDeepSeek()) {
                chooseModel(entry);
                return;
              }
            }
          }
          edit(null, index == 0);
        })
        .setNegativeButton(UiText.get(R.string.ui_cancel), null).show();
    own(window);
  }

  private void openNewConversation(ProviderCatalog.Entry entry, String model) {
    if (useProvider.test(entry.id, model)) dismiss();
    else ui.toast(UiText.get(R.string.ui_connecting_session_or_uploading_attachment_please_wait));
  }

  private void own(AlertDialog window) {
    editor = window;
    window.setOnDismissListener(ignored -> { if (editor == window) editor = null; });
  }

  private void chooseModel(ProviderCatalog.Entry entry) {
    if (!entry.isGateway()) {
      openNewConversation(entry, "");
      return;
    }
    int generation = app.connectionGeneration();
    LinearLayout form = form();
    GatewayFields fields = gatewayFields(form, entry, entry.isDeepSeek());
    AlertDialog window = new AlertDialog.Builder(screen.activity).setTitle(entry.name)
        .setView(scroll(form)).setNegativeButton(UiText.get(R.string.ui_cancel), null)
        .setPositiveButton(UiText.get(R.string.ui_use_provider), null).show();
    own(window);
    window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
      if (generation != app.connectionGeneration() || !app.providers.entries.containsKey(entry.id)) return;
      if (!fields.valid(true)) return;
      fields.save(entry.id);
      openNewConversation(entry, fields.modelId());
    });
  }

  private LinearLayout form() {
    LinearLayout form = ui.column();
    form.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(16));
    form.setFocusableInTouchMode(true);
    return form;
  }

  private ScrollView scroll(LinearLayout form) {
    ScrollView scroll = new ScrollView(screen.activity);
    scroll.addView(form);
    return scroll;
  }

  private GatewayFields gatewayFields(LinearLayout form, ProviderCatalog.Entry entry, boolean deepSeek) {
    String model = entry == null ? (deepSeek ? ProviderModels.DEEPSEEK_DEFAULT : "") : app.providers.defaultModel(entry.id);
    EditText id = ui.field(form, UiText.get(R.string.ui_provider_model_id), model, "", false);
    if (deepSeek) note(form, UiText.get(R.string.ui_provider_preset_setup, ProviderModels.DEEPSEEK_DEFAULT, ProviderModels.DEEPSEEK_PRO));
    EditText path = ui.field(form, UiText.get(R.string.ui_provider_catalog_path),
        entry == null ? "" : app.providers.catalogPath(entry.id), "", false);
    note(form, UiText.get(R.string.ui_provider_catalog_help));
    return new GatewayFields(id, path);
  }

  private final class GatewayFields {
    final EditText model, catalog;

    GatewayFields(EditText model, EditText catalog) { this.model = model; this.catalog = catalog; }

    String modelId() { return model.getText().toString().trim(); }
    String catalogPath() { return catalog.getText().toString().trim(); }

    boolean valid(boolean use) {
      if (use && modelId().isEmpty()) {
        model.setError(UiText.get(R.string.ui_provider_required_field));
        return false;
      }
      if (!catalogPath().isEmpty() && !ProviderThreadCatalog.absolutePath(catalogPath())) {
        catalog.setError(UiText.get(R.string.ui_provider_catalog_absolute_path));
        return false;
      }
      return true;
    }

    void save(String provider) { app.providers.saveModelPreferences(provider, modelId(), catalogPath()); }
  }

  private void edit(ProviderCatalog.Entry entry, boolean deepSeek) {
    if (!app.providers.canWrite()) return;
    int generation = app.connectionGeneration();
    LinearLayout form = form();
    Map<String, EditText> fields = new LinkedHashMap<>();
    Map<String, String> initial = new LinkedHashMap<>();
    String type = entry == null ? "customGateway" : entry.type;
    JSONObject settings = entry == null ? Json.obj() : entry.settings;
    switch (type) {
      case "customGateway":
        field(form, fields, initial, "name", R.string.ui_provider_name, entry != null ? entry.name : deepSeek ? "DeepSeek" : "");
        field(form, fields, initial, "baseUrl", R.string.ui_provider_endpoint,
            entry != null ? entry.baseUrl : deepSeek ? ProviderModels.DEEPSEEK_URL : "");
        note(form, UiText.get(R.string.ui_provider_endpoint_base));
        JSONObject auth = Json.object(settings, "auth");
        if ("externallyConfigured".equals(ProviderCatalog.id(auth, "mode")))
          note(form, UiText.get(R.string.ui_provider_remote_auth));
        else {
          field(form, fields, initial, "envKey", R.string.ui_provider_env_key,
              deepSeek ? ProviderModels.DEEPSEEK_KEY : ProviderCatalog.id(auth, "envKey"));
          note(form, UiText.get(R.string.ui_provider_env_key_help));
        }
        break;
      case "bedrock":
        field(form, fields, initial, "profile", R.string.ui_provider_aws_profile, ProviderCatalog.id(settings, "profile"));
        field(form, fields, initial, "region", R.string.ui_provider_aws_region, ProviderCatalog.id(settings, "region"));
        break;
      case "gcp":
        field(form, fields, initial, "projectId", R.string.ui_provider_gcp_project, ProviderCatalog.id(settings, "projectId"));
        field(form, fields, initial, "location", R.string.ui_provider_gcp_location, ProviderCatalog.id(settings, "location"));
        field(form, fields, initial, "credentialFile", R.string.ui_provider_gcp_credential_path, ProviderCatalog.id(settings, "credentialFile"));
        break;
      default:
        return;
    }
    GatewayFields gateway = "customGateway".equals(type) ? gatewayFields(form, entry, deepSeek || entry != null && entry.isDeepSeek()) : null;
    TextView error = ui.text("", 14, ui.fg);
    form.addView(error);
    boolean adding = entry == null;
    AlertDialog.Builder builder = new AlertDialog.Builder(screen.activity)
        .setTitle(deepSeek ? "DeepSeek" : adding ? UiText.get(R.string.ui_add_custom_gateway) : entry.name)
        .setView(scroll(form)).setNegativeButton(UiText.get(R.string.ui_cancel), null)
        .setPositiveButton(UiText.get(gateway != null ? R.string.ui_provider_save_and_use : R.string.ui_save), null);
    if (gateway != null) builder.setNeutralButton(UiText.get(R.string.ui_save), null);
    AlertDialog window = builder.show();
    own(window);
    java.util.function.Consumer<Boolean> save = use -> {
      if (generation != app.connectionGeneration() || !app.providers.canWrite()) return;
      ProviderCatalog.Entry current = entry == null ? null : app.providers.entries.get(entry.id);
      if (entry != null && (current == null || !current.canEdit || !entry.type.equals(current.type))) {
        error.setText(UiText.get(R.string.ui_read_only));
        return;
      }
      JSONObject patch = Json.obj("type", type, "providerId", entry == null ? null : entry.id);
      if (!collectPatch(entry, fields, initial, patch)) return;
      if (gateway != null && !gateway.valid(use)) return;
      String modelId = gateway == null ? "" : gateway.modelId();
      String catalogPath = gateway == null ? "" : gateway.catalogPath();
      java.util.function.Consumer<ProviderCatalog.Entry> saved = provider -> {
        if (gateway != null) app.providers.saveModelPreferences(provider.id, modelId, catalogPath);
        if (!window.isShowing()) return;
        window.dismiss();
        if (use) openNewConversation(provider, modelId);
      };
      if (patch.length() == 2 && current != null) { saved.accept(current); return; }
      error.setText(null);
      window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
      if (gateway != null) window.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
      app.providers.save(patch, saved, message -> {
        if (!window.isShowing()) return;
        error.setText(message.isEmpty() ? UiText.get(R.string.ui_provider_save_failed) : message);
        window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(app.providers.canWrite());
        if (gateway != null) window.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(app.providers.canWrite());
      });
    };
    window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> save.accept(gateway != null));
    if (gateway != null) window.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(ignored -> save.accept(false));
  }

  private void field(LinearLayout form, Map<String, EditText> fields, Map<String, String> initial,
      String key, int label, String value) {
    fields.put(key, ui.field(form, UiText.get(label), value, "", false));
    initial.put(key, value);
  }

  private static boolean collectPatch(ProviderCatalog.Entry entry, Map<String, EditText> fields,
      Map<String, String> initial, JSONObject patch) {
    for (Map.Entry<String, EditText> field : fields.entrySet()) {
      String key = field.getKey();
      EditText input = field.getValue();
      String value = input.getText().toString().trim();
      if (value.isEmpty() && ("name".equals(key) || entry == null && "baseUrl".equals(key))) {
        input.setError(UiText.get(R.string.ui_provider_required_field));
        return false;
      }
      if (entry != null && value.equals(initial.get(key).trim()) || entry == null && value.isEmpty()) continue;
      if ("envKey".equals(key) && !value.isEmpty() && !value.matches("[A-Za-z_][A-Za-z0-9_]*")) {
        input.setError(UiText.get(R.string.ui_provider_env_key_invalid));
        return false;
      }
      if ("baseUrl".equals(key) && !value.isEmpty() && !validBaseUrl(value)) {
        input.setError(UiText.get(R.string.ui_provider_endpoint_base));
        return false;
      }
      try {
        patch.put(key, value.isEmpty() ? JSONObject.NULL : value);
      } catch (JSONException impossible) {
        throw new IllegalArgumentException(impossible);
      }
    }
    return true;
  }

  private static boolean validBaseUrl(String value) {
    try {
      URI uri = URI.create(value);
      if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null) return false;
      if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) return false;
      return !uri.getPath().replaceFirst("/+$", "").matches(".*/(responses|chat/completions)");
    } catch (IllegalArgumentException invalid) { return false; }
  }
}
