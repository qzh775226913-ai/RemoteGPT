package app.remotessh;

import android.app.AlertDialog;
import android.app.Dialog;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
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
  }

  void dismiss() {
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
      list.addView(screen.button(UiText.get(R.string.ui_retry), false, catalog::discover));
    }
    if (!catalog.supported) return;
    if (!catalog.defaultId.isEmpty())
      note(list, UiText.get(R.string.ui_server_default_provider, catalog.name(catalog.defaultId)));
    if (catalog.writeUnsupported) note(list, UiText.get(R.string.ui_provider_management_unsupported));
    else {
      TextView add = screen.button(UiText.get(R.string.ui_add_provider), true, this::choosePreset);
      add.setEnabled(catalog.canWrite());
      list.addView(add);
    }
    for (ProviderCatalog.Entry entry : catalog.entries.values()) {
      LinearLayout row = screen.row();
      row.setPadding(0, ui.dp(14), 0, ui.dp(14));
      LinearLayout details = screen.column();
      details.addView(screen.text(entry.name, 16));
      if (!entry.baseUrl.isEmpty()) note(details, entry.baseUrl);
      ProviderCatalog.Models models = catalog.models(entry.id);
      if (!models.missingKey.isEmpty()) note(details, UiText.get(R.string.ui_provider_missing_key, models.missingKey));
      else if (models.activationRequired) note(details, UiText.get(R.string.ui_provider_restart_to_apply));
      else if (models.verified) note(details, UiText.get(R.string.ui_provider_verified));
      else if (models.saved) note(details, UiText.get(R.string.ui_provider_saved_unverified));
      if (models.saved && !models.ready && !models.loading && !models.catalogPending && !models.status.isEmpty())
        note(details, UiPresentation.modelStatus(models.status));
      row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
      LinearLayout actions = screen.column();
      if (entry.canEdit && !catalog.writeUnsupported) {
        TextView edit = screen.button(UiText.get(R.string.ui_edit_provider), false, () -> edit(entry, false));
        edit.setEnabled(catalog.canWrite());
        actions.addView(edit);
      } else note(details, UiText.get(R.string.ui_read_only));
      if (entry.isDeepSeek())
        actions.addView(screen.button(UiText.get(R.string.ui_use_provider), false,
            () -> openNewConversation(entry, ProviderModels.DEEPSEEK_DEFAULT)));
      row.addView(actions);
      list.addView(row);
    }
  }

  private void note(LinearLayout parent, String text) {
    TextView label = ui.text(text, 13, ui.muted);
    label.setPadding(0, 0, 0, ui.dp(6));
    parent.addView(label);
  }

  private void choosePreset() {
    if (!app.providers.canWrite()) return;
    AlertDialog window = new AlertDialog.Builder(screen.activity)
        .setTitle(UiText.get(R.string.ui_add_provider))
        .setItems(new String[] {"DeepSeek", UiText.get(R.string.ui_add_custom_gateway)}, (ignored, index) -> {
          if (index == 0) {
            for (ProviderCatalog.Entry entry : app.providers.entries.values()) {
              if (entry.isDeepSeek()) {
                openNewConversation(entry, ProviderModels.DEEPSEEK_DEFAULT);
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

  private void edit(ProviderCatalog.Entry entry, boolean deepSeek) {
    if (!app.providers.canWrite()) return;
    int generation = app.connectionGeneration();
    LinearLayout form = ui.column();
    form.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(16));
    Map<String, EditText> fields = new LinkedHashMap<>();
    Map<String, String> initial = new LinkedHashMap<>();
    String type = entry == null ? "customGateway" : entry.type;
    JSONObject settings = entry == null ? Json.obj() : entry.settings;
    switch (type) {
      case "customGateway":
        if (deepSeek) {
          note(form, UiText.get(R.string.ui_provider_preset_setup, ProviderModels.DEEPSEEK_DEFAULT, ProviderModels.DEEPSEEK_KEY));
          break;
        }
        field(form, fields, initial, "name", R.string.ui_provider_name, entry == null ? "" : entry.name);
        field(form, fields, initial, "baseUrl", R.string.ui_provider_endpoint, entry == null ? "" : entry.baseUrl);
        JSONObject auth = Json.object(settings, "auth");
        if ("externallyConfigured".equals(ProviderCatalog.id(auth, "mode")))
          note(form, UiText.get(R.string.ui_provider_remote_auth));
        else {
          field(form, fields, initial, "envKey", R.string.ui_provider_env_key, ProviderCatalog.id(auth, "envKey"));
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
    ScrollView scroll = new ScrollView(screen.activity);
    scroll.addView(form);
    EditText model = entry == null && !deepSeek
        ? ui.field(form, UiText.get(R.string.ui_provider_model_id), "", "", false) : null;
    TextView error = ui.text("", 14, ui.fg);
    form.addView(error);
    boolean adding = entry == null;
    AlertDialog.Builder builder = new AlertDialog.Builder(screen.activity)
        .setTitle(deepSeek ? "DeepSeek" : adding ? UiText.get(R.string.ui_add_custom_gateway) : entry.name)
        .setView(scroll).setNegativeButton(UiText.get(R.string.ui_cancel), null)
        .setPositiveButton(UiText.get(adding ? R.string.ui_provider_save_and_use : R.string.ui_save), null);
    if (adding) builder.setNeutralButton(UiText.get(R.string.ui_save), null);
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
      if (deepSeek) patch = Json.obj("type", type, "name", "DeepSeek", "baseUrl", ProviderModels.DEEPSEEK_URL,
          "envKey", ProviderModels.DEEPSEEK_KEY);
      if (!collectPatch(entry, fields, initial, patch)) return;
      if (patch.length() == 2 && entry != null) {
        window.dismiss();
        return;
      }
      String modelId = deepSeek ? ProviderModels.DEEPSEEK_DEFAULT : model == null ? "" : model.getText().toString().trim();
      if (use && modelId.isEmpty()) {
        model.setError(UiText.get(R.string.ui_provider_required_field));
        return;
      }
      error.setText(null);
      window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
      if (adding) window.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
      app.providers.save(patch, saved -> {
        if (!window.isShowing()) return;
        window.dismiss();
        if (use) openNewConversation(saved, modelId);
      }, message -> {
        if (!window.isShowing()) return;
        error.setText(message.isEmpty() ? UiText.get(R.string.ui_provider_save_failed) : message);
        window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(app.providers.canWrite());
        if (adding) window.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(app.providers.canWrite());
      });
    };
    window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> save.accept(adding));
    if (adding) window.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(ignored -> save.accept(false));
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
      if (value.equals(initial.get(key).trim())) continue;
      if ("envKey".equals(key) && !value.isEmpty() && !value.matches("[A-Za-z_][A-Za-z0-9_]*")) {
        input.setError(UiText.get(R.string.ui_provider_env_key_invalid));
        return false;
      }
      if ("baseUrl".equals(key) && value.replaceFirst("/+$", "").matches(".*/(responses|chat/completions)")) {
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
}
