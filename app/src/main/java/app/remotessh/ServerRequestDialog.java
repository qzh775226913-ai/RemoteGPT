package app.remotessh;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.*;
import org.json.*;

/** Owns one server request window; all replies retain the original request identity. */
final class ServerRequestDialog {
  static AlertDialog show(DialogUi ui, RemoteApp app, JSONObject request, PermissionPicker permissions, Runnable closed) {
    JSONObject p = Json.object(request, "params");
    boolean grant = ServerInteraction.permissions(request), elicitation = ServerInteraction.elicitation(request);
    boolean human = ServerInteraction.human(request);
    String token = app.notificationApprovalToken(request);
    String thread = p.optString("threadId", app.threadId);
    ConversationState state = app.conversationStore.get(thread);
    ConversationRuntime runtime = thread.equals(app.threadId) || state == null ? app.runtime : state.runtime;
    int generation = app.connectionGeneration();
    LinearLayout body = ui.column(); body.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
    String description = elicitation ? p.optString("message") : ProviderCatalog.id(p, "reason");
    if (description.isEmpty()) description = UiText.get(R.string.ui_the_server_requests_the_following_action);
    if (human) description = UiText.get(R.string.ui_human_required) + "\n\n" + description;
    if (!p.isNull("environmentId")) description += "\n" + p.optString("environmentId");
    if (!elicitation && !grant) description += "\n\n" + p.optString("command", p.optString("grantRoot", UiText.get(R.string.ui_file_changes)));
    description += "\n" + ProviderCatalog.id(p, "cwd") + UiText.get(R.string.ui_session) + p.optString("threadId");
    if (elicitation) description += "\n" + p.optString("serverName");
    if (p.has("networkApprovalContext")) description += UiText.get(R.string.ui_network_access) + p.opt("networkApprovalContext");
    if (thread.equals(app.threadId) && !grant && !elicitation) for (ChatItem item : app.items)
      if (item.id.equals(p.optString("itemId")) && !item.detail.isEmpty()) description += "\n\n" + item.detail;
    TextView details = ui.text(description, 14, ui.fg); details.setTextIsSelectable(true); body.addView(details);
    PermissionGrantForm grantForm = grant ? new PermissionGrantForm(ui, Json.object(p, "permissions")) : null;
    if (grantForm != null) body.addView(grantForm.view);
    boolean url = elicitation && p.optString("mode").equals("url");
    ElicitationForm form = elicitation && !url ? new ElicitationForm(ui, Json.object(p, "requestedSchema"), runtime.elicitationDrafts.get(token)) : null;
    if (form != null) body.addView(form.view);
    if (url) {
      TextView address = ui.text(p.optString("url"), 14, ui.fg); address.setTextIsSelectable(true); body.addView(address);
      Button open = new Button(ui.activity); open.setText(UiText.get(R.string.ui_open_browser)); body.addView(open);
      open.setEnabled(browserUrl(p.optString("url")));
      open.setOnClickListener(v -> {
        try { ui.activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(p.optString("url")))); }
        catch (RuntimeException error) { ui.toast(UiText.get(R.string.ui_browser_unavailable)); }
      });
    }
    ScrollView scroll = new ScrollView(ui.activity); scroll.addView(body);
    boolean force = app.forcedApprovals.canOffer(request);
    AlertDialog dialog = new AlertDialog.Builder(ui.activity).setTitle(UiText.get(R.string.ui_your_confirmation_is_required))
        .setView(scroll).setCancelable(false)
        .setNegativeButton(UiText.get(R.string.ui_deny), (d, w) -> app.answer(request, grant
            ? ServerInteraction.permissionResult(new JSONObject(), false) : elicitation
            ? ServerInteraction.elicitationResult("decline", null) : Json.obj("decision", "decline")))
        .setPositiveButton(UiText.get(url ? R.string.ui_authorization_done : grant || elicitation ? R.string.ui_form_submit : R.string.ui_allow_once), null)
        .setNeutralButton(force ? UiText.get(R.string.ui_allow_all_forced) : elicitation || human ? UiText.get(R.string.ui_cancel) : null, null)
        .create();
    dialog.setOnDismissListener(d -> {
      if (form != null && generation == app.connectionGeneration() && app.allApprovals().contains(request) && !app.isAnswering(request)) runtime.elicitationDrafts.put(token, form.saved());
      else runtime.elicitationDrafts.remove(token);
      closed.run();
    });
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(form == null || form.supported());
    if (!elicitation && !grant) {
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(ServerInteraction.decisionAllowed(request, "accept"));
      dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(ServerInteraction.decisionAllowed(request, "decline"));
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      if (app.isAnswering(request)) return;
      JSONObject answer = form == null ? null : form.answer();
      if (form != null && answer == null) { ui.toast(UiText.get(R.string.ui_form_invalid)); return; }
      app.answer(request, grant ? grantForm.result() : elicitation ? ServerInteraction.elicitationResult("accept", answer) : Json.obj("decision", "accept"));
      dialog.dismiss();
    });
    if (force) {
      dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(permissions.red());
      dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> permissions.confirm(request));
    } else if (elicitation || human) {
      dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
        app.answer(request, elicitation ? ServerInteraction.elicitationResult("cancel", null) : Json.obj("decision", "cancel")); dialog.dismiss();
      });
    }
    return dialog;
  }
  static boolean browserUrl(String value) {
    try {
      java.net.URI uri = new java.net.URI(value);
      return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
          && uri.getHost() != null && uri.getUserInfo() == null;
    } catch (Exception error) { return false; }
  }
}
