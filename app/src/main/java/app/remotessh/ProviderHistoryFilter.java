package app.remotessh;

import android.app.AlertDialog;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Inline provider filter for the project list and its selection dialog. */
final class ProviderHistoryFilter {
  private final RemoteApp app;
  private final RemoteScreens ui;
  private final BooleanSupplier browserShowing;
  private AlertDialog dialog;

  ProviderHistoryFilter(RemoteApp app, RemoteScreens ui, BooleanSupplier browserShowing) {
    this.app = app;
    this.ui = ui;
    this.browserShowing = browserShowing;
  }

  void appendTo(LinearLayout heading) {
    String selected = app.threadDirectory.providerFilter;
    String current = label(selected);
    TextView filter = ui.text(current, 14);
    filter.setTextColor(ui.muted);
    filter.setMaxLines(1);
    filter.setEllipsize(TextUtils.TruncateAt.END);
    filter.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    filter.setMinWidth(ui.dp(48));
    filter.setMinHeight(ui.dp(48));
    filter.setPaddingRelative(ui.dp(12), 0, 0, 0);
    filter.setCompoundDrawablesRelative(null, null, filterSuffix(), null);
    filter.setCompoundDrawablePadding(ui.dp(4));
    filter.setContentDescription(UiText.get(R.string.ui_provider_history_filter_value, current));
    ui.clickable(filter, this::show);

    FrameLayout end = new FrameLayout(ui.activity);
    end.addView(filter, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
    heading.addView(end, new LinearLayout.LayoutParams(0, -2, 1));
  }

  private Drawable filterSuffix() {
    LayerDrawable suffix = new LayerDrawable(new Drawable[] {
        AppIcons.drawable(ui.activity, "status", ui.muted), AppIcons.drawable(ui.activity, "filter", ui.muted)
    });
    suffix.setLayerSize(0, ui.dp(7), ui.dp(7));
    suffix.setLayerGravity(0, Gravity.START | Gravity.CENTER_VERTICAL);
    suffix.setLayerSize(1, ui.dp(18), ui.dp(18));
    suffix.setLayerGravity(1, Gravity.END | Gravity.CENTER_VERTICAL);
    suffix.setBounds(0, 0, ui.dp(29), ui.dp(18));
    return suffix;
  }

  private String label(String id) {
    return id == null || id.isEmpty() ? UiText.get(R.string.ui_all_providers) : app.providers.name(id);
  }

  private void show() {
    if (dialog != null) return;
    List<String> ids = new ArrayList<>(app.providers.entries.keySet());
    ids.add(0, "");
    String[] labels = ids.stream().map(this::label).toArray(String[]::new);
    int generation = app.connectionGeneration();
    dialog = new AlertDialog.Builder(ui.activity).setTitle(UiText.get(R.string.ui_provider_history_filter))
        .setSingleChoiceItems(labels, ids.indexOf(app.threadDirectory.providerFilter), (choice, which) -> {
          choice.dismiss();
          if (browserShowing.getAsBoolean() && generation == app.connectionGeneration())
            app.threadDirectory.filterProvider(ids.get(which));
        }).create();
    dialog.setOnDismissListener(ignored -> dialog = null);
    dialog.show();
  }

  void dismiss() {
    if (dialog != null) dialog.dismiss();
  }
}
