package app.remotessh;

import android.app.AlertDialog;
import android.text.Editable;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Arrays;

/** Masked, write-only key editor. The device retains neither the saved value nor a copy in preferences. */
final class GatewayKeyDialog {
  private final RemoteApp app;
  private final DialogUi ui;
  private AlertDialog window, confirmation;
  private GatewayKeyManager.State state;

  GatewayKeyDialog(RemoteApp app, DialogUi ui) { this.app = app; this.ui = ui; }

  void dismiss() {
    if (confirmation != null) confirmation.dismiss();
    if (window != null) window.dismiss();
  }

  void show(ProviderCatalog.Entry entry) {
    if (window != null) return;
    int generation = app.connectionGeneration();
    LinearLayout form = ui.column();
    form.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(12));
    form.setFocusableInTouchMode(true);
    TextView status = ui.text(UiText.get(R.string.ui_loading), 14, ui.fg);
    form.addView(status);
    TextView help = ui.text(UiText.get(R.string.ui_gateway_key_help), 13, ui.muted);
    help.setPadding(0, ui.dp(8), 0, 0);
    form.addView(help);
    EditText secret = ui.field(form, UiText.get(R.string.ui_gateway_key), "", "", true);
    secret.setSaveEnabled(false);
    secret.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    TextView result = ui.text("", 13, ui.fg);
    form.addView(result);
    android.widget.ScrollView scroll = new android.widget.ScrollView(ui.activity);
    scroll.addView(form);
    AlertDialog dialog = new AlertDialog.Builder(ui.activity).setTitle(entry.name).setView(scroll)
        .setNegativeButton(UiText.get(R.string.ui_cancel), null)
        .setNeutralButton(UiText.get(R.string.ui_gateway_key_remove), null)
        .setPositiveButton(UiText.get(R.string.ui_save), null).create();
    window = dialog;
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.show();
    Runnable connection = () -> {
      if (generation != app.connectionGeneration() || !app.rpcAvailable()) dismiss();
    };
    app.stateListeners.add(connection);
    dialog.setOnDismissListener(ignored -> {
      secret.getText().clear();
      if (confirmation != null) confirmation.dismiss();
      confirmation = null;
      app.stateListeners.remove(connection);
      state = null;
      if (window == dialog) window = null;
    });
    Runnable refresh = () -> {
      status.setText(UiText.get(R.string.ui_loading));
      enable(dialog, secret, false, false);
      app.gatewayKeys.inspect(entry, (loaded, error) -> {
        if (window != dialog || !dialog.isShowing()) return;
        state = loaded;
        status.setText(UiText.get(loaded == null ? error : status(loaded)));
        enable(dialog, secret, loaded != null, loaded != null && loaded.canRemove());
      });
    };
    java.util.function.BiConsumer<Boolean, byte[]> change = (save, token) -> {
      if (state == null || !dialog.isShowing()) { if (token != null) Arrays.fill(token, (byte) 0); return; }
      enable(dialog, secret, false, false);
      result.setText(null);
      app.gatewayKeys.change(state, save, token, error -> {
        if (window != dialog || !dialog.isShowing()) return;
        if (error == 0) secret.getText().clear();
        else result.setText(UiText.get(error));
        refresh.run();
      });
    };
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
      if (secret.length() == 0 && state != null && state.hasKey && !state.config.enrolled()) {
        change.accept(true, null);
        return;
      }
      byte[] token = encode(secret.getText());
      if (token == null) secret.setError(UiText.get(R.string.ui_gateway_key_invalid));
      else change.accept(true, token);
    });
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(ignored -> {
      if (confirmation != null) return;
      confirmation = new AlertDialog.Builder(ui.activity).setTitle(UiText.get(R.string.ui_gateway_key_remove))
          .setMessage(UiText.get(R.string.ui_gateway_key_remove_help))
          .setNegativeButton(UiText.get(R.string.ui_cancel), null)
          .setPositiveButton(UiText.get(R.string.ui_gateway_key_remove), (confirm, which) -> change.accept(false, null)).show();
      confirmation.setOnDismissListener(ignoredDialog -> confirmation = null);
    });
    refresh.run();
  }

  private static void enable(AlertDialog dialog, EditText secret, boolean save, boolean remove) {
    secret.setEnabled(save);
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(save);
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(remove);
  }

  private static int status(GatewayKeyManager.State state) {
    if (state.hasKey) return state.config.enrolled() ? R.string.ui_gateway_key_saved : R.string.ui_gateway_key_activation_pending;
    return state.config.enrolled() ? R.string.ui_gateway_key_restore_pending : R.string.ui_gateway_key_empty;
  }

  private static byte[] encode(Editable text) {
    int start = 0, end = text.length();
    while (start < end && text.charAt(start) <= ' ') start++;
    while (end > start && text.charAt(end - 1) <= ' ') end--;
    if (start == end || end - start > 4096) return null;
    for (int i = start; i < end; i++) if (text.charAt(i) < 33 || text.charAt(i) > 126) return null;
    byte[] result = new byte[end - start + 1];
    for (int i = start; i < end; i++) result[i - start] = (byte) text.charAt(i);
    result[result.length - 1] = '\n';
    return result;
  }
}
