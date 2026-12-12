package app.remotessh;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Model/effort/speed picker; owns and releases its catalog listener with its window. */
final class ModelPicker {
  private final Activity activity;
  private final RemoteApp app;
  private final DialogUi ui;
  private final boolean wide;
  private final Runnable newChat;
  private Dialog dialog, providerDialog;
  private Runnable catalogListener;

  ModelPicker(Activity activity, RemoteApp app, DialogUi ui, boolean wide, Runnable newChat) {
    this.activity = activity; this.app = app; this.ui = ui; this.wide = wide;
    this.newChat = newChat;
  }

  private boolean otherPage(String provider) {
    String id = app.providers.effectiveId(provider);
    return app.providers.supported && !id.isEmpty() && !app.providers.isOpenAi(id);
  }

  private void applySelection(String[] selected, boolean newDraft) {
    String provider = app.providers.effectiveId(selected[3]);
    if (newDraft && !selected[0].isEmpty() && app.providers.needsModel(provider)) selected[3] = provider;
    if (newDraft && !app.modelProvider.equals(selected[3])) {
      app.modelProvider = selected[3];
      app.inheritedServiceTier = "";
      app.inheritedTierKnown = false;
      app.effectiveServiceTier = "";
      app.tierOverrideApplied = false;
    }
    app.model = selected[0];
    app.reasoningEffort = selected[1];
    app.chooseServiceTier(selected[2]);
    dismiss();
  }

  private void releaseListener() {
    if (catalogListener != null) {
      app.stateListeners.remove(catalogListener);
      catalogListener = null;
    }
  }

  void dismiss() {
    releaseListener();
    if (providerDialog != null) providerDialog.dismiss();
    if (dialog != null) dialog.dismiss();
  }

  void show() {
    if (!app.connected) { ui.toast(UiText.get(R.string.ui_connect_to_select_a_remote_model)); return; }
    final String originalProvider = app.modelProvider;
    final String[] selected = {app.model, app.reasoningEffort, app.serviceTier, originalProvider};
    final Map<String, String[]> drafts = new HashMap<>();
    final String[] lastOther = {app.providers.effectiveId(originalProvider)};
    final Profile modelProfile = app.profile;
    final String modelThread = app.threadId;
    final int generation = app.connectionGeneration();
    java.util.function.BooleanSupplier current = () -> app.connected && generation == app.connectionGeneration()
        && app.profile == modelProfile && app.threadId.equals(modelThread) && app.modelProvider.equals(originalProvider)
        && (!modelThread.isEmpty() || !app.busy);
    LinearLayout panelView = ui.column();
    panelView.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(8));
    TextView subtitle = ui.text(UiText.get(R.string.ui_send_a_message_to_update_the_model), 12, ui.muted);
    subtitle.setPadding(ui.dp(4), 0, 0, ui.dp(16));
    panelView.addView(subtitle);
    TextView catalogStatus = ui.text("", 12, ui.muted);
    panelView.addView(catalogStatus);
    TextView otherProvider = ui.text("", 14, ui.fg);
    otherProvider.setMinHeight(ui.dp(44));
    otherProvider.setGravity(Gravity.CENTER_VERTICAL);
    panelView.addView(otherProvider);
    TextView pageAction = ui.text("", 14, ui.fg);
    pageAction.setPadding(ui.dp(8), 0, ui.dp(8), 0);
    pageAction.setMinHeight(ui.dp(48));
    pageAction.setGravity(Gravity.CENTER);
    ScrollView modelScroll = new ModelListScrollView(activity);
    int modelListBackground = ui.bg == Color.BLACK ? 0xff161616 : 0xfff8f8f8;
    modelScroll.setContentDescription(UiText.get(R.string.ui_scrollable_model_list));
    modelScroll.setBackground(ui.rounded(modelListBackground, 16));
    modelScroll.setClipToOutline(true);
    modelScroll.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
    modelScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
    LinearLayout modelList = ui.column(); modelScroll.addView(modelList);
    int modelCount = app.models.length() + 1;
    LinearLayout.LayoutParams modelScrollParams = new LinearLayout.LayoutParams(-1, ui.dp(Math.min(240, modelCount * 52 + 8)));
    modelScrollParams.topMargin = ui.dp(8);
    panelView.addView(modelScroll, modelScrollParams);
    TextView manualModel = ui.text("", 14, ui.fg);
    manualModel.setGravity(Gravity.CENTER_VERTICAL);
    manualModel.setMinHeight(ui.dp(48));
    panelView.addView(manualModel);
    LinearLayout effortHeader = ui.row();
    effortHeader.setPadding(ui.dp(4), ui.dp(20), ui.dp(4), ui.dp(4));
    TextView effortTitle = ui.text(UiText.get(R.string.ui_reasoning_effort), 13, ui.muted);
    effortHeader.addView(effortTitle, new LinearLayout.LayoutParams(0, -2, 1));
    TextView resetEffort = ui.text(UiText.get(R.string.ui_default), 12, ui.muted);
    resetEffort.setPadding(ui.dp(12), ui.dp(8), ui.dp(4), ui.dp(8));
    resetEffort.setContentDescription(UiText.get(R.string.ui_reset_reasoning_effort_to_default));
    effortHeader.addView(resetEffort);
    panelView.addView(effortHeader);
    LinearLayout effortPanel = ui.column();
    TextView effortValue = ui.text(UiText.get(R.string.ui_default), 22, ui.fg);
    effortValue.setTypeface(null, Typeface.BOLD);
    effortValue.setPadding(ui.dp(4), ui.dp(4), 0, ui.dp(4));
    effortPanel.addView(effortValue);
    SeekBar effortSlider = new SeekBar(activity);
    effortSlider.setContentDescription(UiText.get(R.string.ui_reasoning_effort_slider));
    effortSlider.setPadding(ui.dp(12), 0, ui.dp(12), 0);
    effortSlider.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.fg));
    effortSlider.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(ui.line));
    effortSlider.setThumbTintList(android.content.res.ColorStateList.valueOf(ui.fg));
    GradientDrawable tick = new GradientDrawable();
    tick.setShape(GradientDrawable.OVAL); tick.setColor(ui.muted); tick.setSize(ui.dp(3), ui.dp(3));
    effortSlider.setTickMark(tick);
    effortSlider.setKeyProgressIncrement(1);
    effortPanel.addView(effortSlider, new LinearLayout.LayoutParams(-1, ui.dp(48)));
    LinearLayout endpoints = ui.row(); endpoints.setPadding(ui.dp(6), 0, ui.dp(6), 0);
    TextView low = ui.text("", 12, ui.muted), high = ui.text("", 12, ui.muted);
    endpoints.addView(low, new LinearLayout.LayoutParams(0, -2, 1));
    high.setGravity(Gravity.END); endpoints.addView(high, new LinearLayout.LayoutParams(0, -2, 1));
    effortPanel.addView(endpoints);
    panelView.addView(effortPanel);
    TextView effortHint = ui.text("", 12, ui.muted);
    effortHint.setPadding(ui.dp(4), ui.dp(12), 0, ui.dp(16)); panelView.addView(effortHint);
    TextView speedTitle = ui.text(UiText.get(R.string.ui_speed), 13, ui.muted);
    speedTitle.setPadding(ui.dp(4), ui.dp(4), 0, ui.dp(8)); panelView.addView(speedTitle);
    LinearLayout speedChoices = ui.row(); panelView.addView(speedChoices);
    TextView speedHint = ui.text("", 12, ui.muted);
    speedHint.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(12)); panelView.addView(speedHint);
    Dialog[] holder = new Dialog[1];
    Runnable[] redraw = new Runnable[1];
    Runnable renderCatalogStatus = () -> {
      String status = selected[3].isEmpty() || !app.providers.supported
          ? app.modelsStatus : app.providers.models(selected[3]).status;
      String provider = selected[3].isEmpty() && !modelThread.isEmpty() ? ""
          : app.providers.effectiveId(selected[3]);
      ProviderCatalog.Models providerModels = app.providers.models(provider);
      if (!providerModels.missingKey.isEmpty())
        catalogStatus.setText(UiText.get(R.string.ui_provider_missing_key, providerModels.missingKey));
      else if (providerModels.activationRequired)
        catalogStatus.setText(UiText.get(R.string.ui_provider_restart_to_apply));
      else if (app.providers.needsModel(provider))
        catalogStatus.setText(UiText.get(R.string.ui_model_status_with_provider, UiText.get(providerModels.verified
            ? R.string.ui_provider_verified : R.string.ui_provider_saved_unverified), app.providers.name(provider)));
      else catalogStatus.setText(status.isEmpty()
          ? UiText.get(R.string.ui_models_are_provided_by_the_server_if_a_new_model_is_missing_check)
          : UiPresentation.modelStatus(status, app.providers.name(provider)));
      List<String> alternatives = app.providers.otherIds();
      boolean other = otherPage(selected[3]);
      boolean canReturn = !app.providers.openAiId().isEmpty() || !otherPage(originalProvider);
      boolean canFlip = other ? canReturn : !alternatives.isEmpty();
      pageAction.setVisibility(app.providers.supported ? View.VISIBLE : View.GONE);
      pageAction.setEnabled(canFlip);
      pageAction.setAlpha(canFlip ? 1f : .4f);
      pageAction.setText(UiText.get(other ? R.string.ui_back : R.string.ui_other_models));
      otherProvider.setVisibility(other && alternatives.size() > 1 ? View.VISIBLE : View.GONE);
      if (otherProvider.getVisibility() == View.VISIBLE)
        otherProvider.setText(UiText.get(R.string.ui_choose_provider_value, app.providers.name(provider)));
    };
    redraw[0] = () -> {
      renderCatalogStatus.run();
      String provider = app.providers.effectiveId(selected[3]);
      boolean gateway = app.providers.needsModel(provider);
      boolean keepRemoteDefault = !gateway || !modelThread.isEmpty()
          && provider.equals(app.providers.effectiveId(originalProvider));
      if (!keepRemoteDefault && selected[0].isEmpty()) selected[0] = app.providers.defaultModel(provider);
      JSONArray catalog = app.providers.choices(selected[3]);
      modelScroll.setVisibility(keepRemoteDefault || catalog.length() > 0 ? View.VISIBLE : View.GONE);
      modelScroll.getLayoutParams().height = ui.dp(Math.min(240, (catalog.length() + (keepRemoteDefault ? 1 : 0)) * 52 + 8));
      modelScroll.requestLayout();
      modelList.removeAllViews();
      for (int i = keepRemoteDefault ? -1 : 0; i < catalog.length(); i++) {
        JSONObject model = i < 0 ? null : catalog.optJSONObject(i);
        if (i >= 0 && model == null) continue;
        String id = model == null ? "" : ModelOptions.id(model);
        boolean checked = selected[0].equals(id);
        LinearLayout option = ui.row(); option.setPadding(ui.dp(14), 0, ui.dp(10), 0);
        option.setBackground(ui.rounded(checked ? ui.panel : modelListBackground, 14));
        TextView label = ui.text(model == null ? UiText.get(R.string.ui_remote_default) : ModelOptions.displayName(catalog, id), 15, ui.fg);
        label.setMaxLines(1); label.setEllipsize(TextUtils.TruncateAt.END); label.setGravity(Gravity.CENTER_VERTICAL);
        option.addView(label, new LinearLayout.LayoutParams(0, ui.dp(52), 1));
        if (checked) option.addView(new IconView(activity, "check", ui.fg), new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)));
        option.setContentDescription(UiText.get(R.string.ui_select_model_1_s, id));
        ui.clickable(option, () -> {
          selected[0] = id; selected[1] = ""; redraw[0].run();
          effortPanel.setAlpha(.3f); effortPanel.setTranslationY(ui.dp(6));
          effortPanel.animate().alpha(1).translationY(0).setDuration(180).start();
        });
        modelList.addView(option);
      }
      manualModel.setVisibility(gateway ? View.VISIBLE : View.GONE);
      manualModel.setText(!selected[0].isEmpty() && ServiceTierOptions.model(catalog, selected[0]) == null
          ? UiText.get(R.string.ui_provider_model_id_value, selected[0]) : UiText.get(R.string.ui_provider_model_id));
      JSONObject resolved = gateway && !selected[0].isEmpty()
          ? ServiceTierOptions.model(catalog, selected[0]) : app.selectedModel(selected[0], selected[3]);
      JSONObject chosen = resolved;
      speedChoices.removeAllViews();
      String supported = ServiceTierOptions.supportedId(resolved, selected[2]);
      boolean revoked = !selected[2].isEmpty() && (!app.supportsServiceTier(selected[3])
          || !selected[2].equals(ServiceTierOptions.STANDARD) && (!app.modelSettings.allowed(selected[2], app.currentProject()) || supported.isEmpty()));
      if (revoked) selected[2] = "";
      else if (!selected[2].isEmpty()) selected[2] = supported;
      List<JSONObject> speeds = ServiceTierOptions.choices(resolved, app.supportsServiceTier(selected[3]), true);
      speeds.removeIf(tier -> !app.modelSettings.allowed(tier.optString("id"), app.currentProject()));
      // Each option stays readable when a future server offers more than Fast.
      LinearLayout speedRows = ui.column();
      speedChoices.addView(speedRows, new LinearLayout.LayoutParams(-1, -2));
      LinearLayout speedRow = null;
      for (int i = 0; i < speeds.size(); i++) {
        if (i % 3 == 0) { speedRow = ui.row(); speedRows.addView(speedRow); }
        String tier = speeds.get(i).optString("id");
        TextView option = ui.text(ServiceTierOptions.label(tier, resolved), 13, ui.fg);
        option.setGravity(Gravity.CENTER); option.setMinHeight(ui.dp(44)); option.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        option.setBackground(ui.rounded(selected[2].equals(tier) ? ui.panel : ui.bg, 12));
        option.setTypeface(null, selected[2].equals(tier) ? Typeface.BOLD : Typeface.NORMAL);
        option.setContentDescription(UiText.get(R.string.ui_select_speed_1_s, tier.isEmpty() ? UiText.get(R.string.ui_remote_default) : tier));
        option.setSelected(selected[2].equals(tier));
        LinearLayout.LayoutParams speedParams = new LinearLayout.LayoutParams(0, -2, 1);
        speedParams.setMargins(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2));
        speedRow.addView(option, speedParams);
        ui.clickable(option, () -> { selected[2] = tier; redraw[0].run(); });
      }
      String speedDetail = "";
      if (selected[2].isEmpty()) speedDetail = selected[3].isEmpty() && (app.inheritedTierKnown || app.modelSettings.configKnown)
          ? UiText.get(R.string.ui_use_remote_default) + ServiceTierOptions.label(app.defaultServiceTier(resolved), resolved) : UiText.get(R.string.ui_use_remote_defaults_without_overriding_the_remote_configuration);
      else if (selected[2].equals(ServiceTierOptions.STANDARD)) {
        speedDetail = ServiceTierOptions.description(selected[2], resolved);
        if (speedDetail.isEmpty()) speedDetail = UiText.get(R.string.ui_standard_speed_applies_next_turn);
      }
      else speedDetail = ServiceTierOptions.description(selected[2], resolved);
      if (!selected[2].isEmpty() && !selected[2].equals(ServiceTierOptions.STANDARD) && speedDetail.isEmpty())
        speedDetail = UiText.get(R.string.ui_remote_tier) + selected[2] + UiText.get(R.string.ui_applies_next_turn);
      if (!app.supportsServiceTier(selected[3])) speedDetail = UiText.get(R.string.ui_no_speed_options_were_provided_you_can_use_the_remote_default);
      else if (!app.speedSelectionEnabled() && !app.modelSettings.independentSpeed) speedDetail += UiText.get(R.string.ui_speed_selection_is_disabled_on_the_server);
      else if (resolved == null) speedDetail += app.modelSettingsLoading ? UiText.get(R.string.ui_checking_the_remote_default_model) : UiText.get(R.string.ui_select_a_model_or_wait_for_automatic_synchronization_to_confirm_s);
      else if (ServiceTierOptions.tiers(resolved).isEmpty()) speedDetail += UiText.get(R.string.ui_this_model_offers_no_additional_speed_tiers);
      if (revoked) speedDetail = UiText.get(R.string.ui_the_selected_speed_is_no_longer_available_using_the_remote_defaul) + speedDetail;
      speedHint.setText(speedDetail);
      List<String> efforts = ModelOptions.efforts(chosen);
      effortPanel.setVisibility(efforts.isEmpty() ? View.GONE : View.VISIBLE);
      String defaultEffort = chosen == null ? "" : chosen.optString("defaultReasoningEffort");
      int defaultIndex = Math.max(0, efforts.indexOf(defaultEffort));
      int index = efforts.indexOf(selected[1]);
      if (index < 0) index = defaultIndex;
      effortSlider.setOnSeekBarChangeListener(null);
      effortSlider.setMax(Math.max(1, efforts.size() - 1));
      effortSlider.setEnabled(efforts.size() > 1);
      effortSlider.setProgress(efforts.isEmpty() ? 0 : index);
      if (!selected[1].isEmpty() && !efforts.contains(selected[1])) selected[1] = "";
      effortValue.setText(efforts.isEmpty() ? UiText.get(R.string.ui_default) : ModelOptions.label(efforts.get(index)));
      if (Build.VERSION.SDK_INT >= 30) effortSlider.setStateDescription(effortValue.getText());
      low.setText(efforts.isEmpty() ? "" : ModelOptions.label(efforts.get(0)));
      high.setText(efforts.size() < 2 ? "" : ModelOptions.label(efforts.get(efforts.size() - 1)));
      effortHint.setText(efforts.isEmpty() ? UiText.get(R.string.ui_this_model_offers_no_reasoning_effort_options) : UiText.get(R.string.ui_default_256) + ModelOptions.label(efforts.get(defaultIndex)));
      resetEffort.setEnabled(!efforts.isEmpty());
      resetEffort.setAlpha(efforts.isEmpty() ? .4f : 1);
      ui.clickable(resetEffort, () -> {
        effortSlider.setProgress(defaultIndex); selected[1] = "";
      });
      effortSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
        public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
          if (efforts.isEmpty()) return;
          selected[1] = efforts.get(Math.min(progress, efforts.size() - 1));
          effortValue.setText(ModelOptions.label(selected[1]));
          if (Build.VERSION.SDK_INT >= 30) bar.setStateDescription(effortValue.getText());
          if (fromUser) bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        public void onStartTrackingTouch(SeekBar bar) {
          effortValue.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start();
        }
        public void onStopTrackingTouch(SeekBar bar) {
          effortValue.animate().scaleX(1).scaleY(1).setDuration(120).start();
        }
      });
    };
    ui.clickable(manualModel, () -> {
      if (!current.getAsBoolean()) return;
      LinearLayout form = ui.column();
      form.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
      EditText id = ui.field(form, UiText.get(R.string.ui_provider_model_id), selected[0], "", false);
      AlertDialog window = new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_provider_model_id))
          .setView(form).setNegativeButton(UiText.get(R.string.ui_cancel), null)
          .setPositiveButton(UiText.get(R.string.ui_done), null).show();
      providerDialog = window;
      window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
        if (!current.getAsBoolean() || !dialog.isShowing()) { window.dismiss(); return; }
        String value = id.getText().toString().trim();
        if (value.isEmpty()) {
          id.setError(UiText.get(R.string.ui_provider_required_field));
          return;
        }
        selected[0] = value;
        selected[1] = selected[2] = "";
        window.dismiss();
        redraw[0].run();
      });
    });
    java.util.function.Consumer<String> openPage = id -> {
      String key = id.equals(app.providers.effectiveId(originalProvider)) ? originalProvider : id;
      if (key.equals(selected[3])) return;
      drafts.put(selected[3], selected.clone());
      String[] choice = drafts.get(key);
      if (choice == null) choice = new String[] {"", "", "", key};
      System.arraycopy(choice, 0, selected, 0, selected.length);
      if (otherPage(key)) lastOther[0] = id;
      modelScroll.scrollTo(0, 0);
      app.providers.refresh(key);
      redraw[0].run();
    };
    ui.clickable(pageAction, () -> {
      if (!current.getAsBoolean()) return;
      if (otherPage(selected[3])) {
        String openAi = app.providers.openAiId();
        openPage.accept(openAi.isEmpty() ? app.providers.effectiveId(originalProvider) : openAi);
      } else {
        List<String> alternatives = app.providers.otherIds();
        if (!alternatives.isEmpty())
          openPage.accept(alternatives.contains(lastOther[0]) ? lastOther[0] : alternatives.get(0));
      }
    });
    ui.clickable(otherProvider, () -> {
      List<String> alternatives = app.providers.otherIds();
      String[] labels = alternatives.stream().map(app.providers::name).toArray(String[]::new);
      providerDialog = new AlertDialog.Builder(activity).setTitle(UiText.get(R.string.ui_choose_provider))
          .setSingleChoiceItems(labels, alternatives.indexOf(app.providers.effectiveId(selected[3])), (choice, which) -> {
            choice.dismiss();
            String id = alternatives.get(which);
            if (current.getAsBoolean() && dialog.isShowing() && app.providers.entries.containsKey(id)) openPage.accept(id);
          }).show();
    });
    redraw[0].run();
    TextView apply = ui.action(UiText.get(R.string.ui_done), () -> {
      if (!current.getAsBoolean()) {
        dismiss();
        return;
      }
      String provider = app.providers.effectiveId(selected[3]);
      boolean changeProvider = !app.providers.effectiveId(originalProvider).equals(provider);
      String previousModel = app.model.isEmpty() ? app.effectiveModel : app.model;
      boolean changeGatewayModel = app.providers.needsModel(provider) && !selected[0].isEmpty()
          && !selected[0].equals(previousModel);
      if ((modelThread.isEmpty() || changeProvider) && selected[0].isEmpty()
          && app.providers.needsModel(provider)) {
        ui.toast(UiText.get(R.string.ui_provider_select_model));
        return;
      }
      if (modelThread.isEmpty() || !changeProvider && !changeGatewayModel) {
        applySelection(selected, modelThread.isEmpty());
        return;
      }
      String[] choice = selected.clone();
      providerDialog = new AlertDialog.Builder(activity)
          .setTitle(UiText.get(changeProvider ? R.string.ui_change_provider_new_chat : R.string.ui_change_gateway_model_new_chat))
          .setNegativeButton(UiText.get(R.string.ui_cancel), null)
          .setPositiveButton(UiText.get(R.string.ui_new_conversation), (confirmation, which) -> {
            if (!current.getAsBoolean() || !app.canSwitchConversation()) return;
            newChat.run();
            if (generation == app.connectionGeneration() && app.threadId.isEmpty()) applySelection(choice, true);
          }).show();
    });
    apply.setTextColor(ui.bg); apply.setBackground(ui.rounded(ui.fg, 22));
    ScrollView pickerScroll = new ScrollView(activity); pickerScroll.setFillViewport(false); pickerScroll.addView(panelView);
    LinearLayout pickerContainer = ui.column();
    int available = Math.max(ui.dp(180), activity.getResources().getDisplayMetrics().heightPixels - ui.dp(232));
    panelView.measure(View.MeasureSpec.makeMeasureSpec(wide ? ui.dp(500) : activity.getResources().getDisplayMetrics().widthPixels - ui.dp(16), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    pickerContainer.addView(pickerScroll, new LinearLayout.LayoutParams(-1, Math.min(available, panelView.getMeasuredHeight())));
    LinearLayout pickerFooter = ui.column(); pickerFooter.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(8));
    pickerFooter.addView(apply); pickerContainer.addView(pickerFooter);
    holder[0] = ui.sheet(UiText.get(R.string.ui_model), pickerContainer, wide, pageAction);
    dialog = holder[0];
    final JSONArray[] rendered = {app.modelsFor(selected[3])};
    final JSONArray[] unscoped = {app.models};
    final ModelSettings[] renderedSettings = {app.modelSettings};
    final boolean[] settingsLoading = {app.modelSettingsLoading};
    final boolean[] providerSupport = {app.providers.supported};
    Runnable updateModels = () -> {
      if (!dialog.isShowing()) return;
      if (!current.getAsBoolean()) {
        dismiss(); return;
      }
      renderCatalogStatus.run();
      boolean discovered = !providerSupport[0] && app.providers.supported;
      JSONArray currentCatalog = app.modelsFor(selected[3]);
      if (rendered[0] != currentCatalog || unscoped[0] != app.models || renderedSettings[0] != app.modelSettings
          || settingsLoading[0] != app.modelSettingsLoading || discovered) {
        rendered[0] = currentCatalog;
        unscoped[0] = app.models;
        renderedSettings[0] = app.modelSettings; settingsLoading[0] = app.modelSettingsLoading;
        providerSupport[0] = app.providers.supported;
        redraw[0].run();
        if (discovered) app.providers.ensure(selected[3]);
      }
    };
    catalogListener = updateModels;
    app.stateListeners.add(updateModels);
    holder[0].setOnDismissListener(d -> {
      if (dialog == d) {
        releaseListener();
        if (providerDialog != null) providerDialog.dismiss();
      }
    });
    app.providers.discover();
    app.providers.refresh(selected[3]);
    renderCatalogStatus.run();
    app.refreshModels();
    app.refreshModelSettings();
  }

}
