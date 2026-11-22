package app.remotessh;

import android.app.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Reference-inspired host chips, project list, project threads and search. */
final class RemoteBrowser {
  interface Actions {
    void connect(Profile p);

    default void version() {}

    void add();

    void settings();

    default void edit() {}

    void directories();

    void diagnostics();

    void chat();
  }

  private final RemoteApp app;
  private final RemoteScreens ui;
  private final ProviderSettingsDialog providerSettings;
  private final Actions actions;
  private final Dialog dialog;
  private Dialog providerDialog;
  private final LinearLayout list, hosts;
  private final TextView heading, subtitle, primary;
  private final EditText search;
  private String filter = "", project = "";
  private final Set<String> expandedProjects = new HashSet<>();
  private String renderedSignature = "";
  private final Runnable remoteSearch;

  private boolean centerHost = true;

  RemoteBrowser(Activity activity, RemoteApp app, boolean dark, Actions actions) {
    this.app = app;
    remoteSearch = () -> { if (app.connected && isShowing()) app.refreshThreads(false); };
    this.ui = new RemoteScreens(activity, dark);
    providerSettings = new ProviderSettingsDialog(app, ui);
    this.actions = actions;
    LinearLayout root = ui.column();
    root.setContentDescription(UiText.get(R.string.ui_remote_project_list));
    dialog = ui.window(root);
    dialog.setOnDismissListener(ignored -> {
      providerSettings.dismiss();
      if (providerDialog != null) providerDialog.dismiss();
    });
    LinearLayout header = ui.row();
    header.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16));
    header.addView(
        ui.icon(
            "back",
            UiText.get(R.string.ui_back),
            () -> {
              dialog.dismiss();
            }),
        new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
    heading = ui.heading(header, UiText.get(R.string.ui_remote_control));
    IconView menu =
        ui.icon(
            "more",
            UiText.get(R.string.ui_remote_control_menu),
            this::showMenu);
    header.addView(menu, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
    root.addView(header);
    HorizontalScrollView scrollHosts = new HorizontalScrollView(activity);
    scrollHosts.setHorizontalScrollBarEnabled(false);
    hosts = ui.row();
    hosts.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(18));
    scrollHosts.addView(hosts);
    root.addView(scrollHosts);
    subtitle = ui.text("", 13);
    subtitle.setTextColor(ui.muted);
    subtitle.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(12));
    subtitle.setContentDescription(UiText.get(R.string.ui_remote_version_and_updates));
    subtitle.setOnClickListener(v -> { if (app.connected) actions.version(); });
    root.addView(subtitle);
    ScrollView scroll = new ScrollView(activity);
    list = ui.column();
    list.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(16));
    scroll.addView(list);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout footer = ui.row();
    footer.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(20));
    search = new EditText(activity);
    search.setTextSize(16);
    search.setTextColor(ui.fg);
    search.setHintTextColor(ui.muted);
    search.setHint(UiText.get(R.string.ui_search_projects_and_conversations));
    search.setContentDescription(UiText.get(R.string.ui_search_projects_and_conversations));
    search.setSingleLine(true);
    search.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12));
    search.setBackground(ui.rounded(ui.panel));
    footer.addView(search, new LinearLayout.LayoutParams(0, ui.dp(54), 1));
    primary =
        ui.button(
            UiText.get(R.string.ui_new_project),
            true,
            () -> {
              if (project.isEmpty()) actions.directories();
              else {
                if (!app.canSwitchConversation()) {
                  Toast.makeText(activity, UiText.get(R.string.ui_resuming_session_or_uploading_attachment_please_wait), Toast.LENGTH_SHORT).show();
                  return;
                }
                if (app.useProject(project)) {
                  dialog.dismiss();
                  actions.chat();
                }
              }
            });
    LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, ui.dp(54));
    pp.leftMargin = ui.dp(10);
    footer.addView(primary, pp);
    root.addView(footer);
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            String query = s.toString().trim();
            if (!query.equals(app.historySearch)) {
              app.historySearch = query;
              app.threadDirectory.invalidate();
              search.removeCallbacks(remoteSearch);
              search.postDelayed(remoteSearch, 300);
            }
            refreshList();
          }

          public void afterTextChanged(Editable e) {}
        });
  }

  String[] menuLabels() {
    String[] labels = project.isEmpty()
        ? new String[] {UiText.get(R.string.ui_add_connection), UiText.get(R.string.ui_edit_current_connection), UiText.get(R.string.ui_refresh_projects_and_conversations), UiText.get(R.string.ui_settings)}
        : new String[] {UiText.get(R.string.ui_new_conversation_in_this_project), UiText.get(R.string.ui_refresh_project_conversations), UiText.get(R.string.ui_copy_project_path)};
    if (!project.isEmpty() || !app.connected) return labels;
    labels = Arrays.copyOf(labels, labels.length + 1);
    labels[labels.length - 1] = UiText.get(R.string.ui_remote_providers);
    return labels;
  }

  private void showMenu() {
    new AlertDialog.Builder(ui.activity).setTitle(project.isEmpty() ? UiText.get(R.string.ui_remote_control) : UiText.get(R.string.ui_project_273))
        .setItems(menuLabels(), (d, w) -> {
          if (!project.isEmpty()) {
            if (w == 0) {
              if (!app.canSwitchConversation()) { Toast.makeText(ui.activity, UiText.get(R.string.ui_resuming_session_or_uploading_attachment_please_wait), Toast.LENGTH_SHORT).show(); return; }
              if (app.useProject(project)) { dialog.dismiss(); actions.chat(); }
            } else if (w == 1) app.refreshThreads(false);
            else {
              ((android.content.ClipboardManager) ui.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE))
                  .setPrimaryClip(android.content.ClipData.newPlainText(UiText.get(R.string.ui_project_path), project));
              Toast.makeText(ui.activity, UiText.get(R.string.ui_project_path_copied), Toast.LENGTH_SHORT).show();
            }
          } else {
            if (w == 0) actions.add();
            else if (w == 1) actions.edit();
            else if (w == 2) app.refreshThreads(false);
            else if (w == 4) providerSettings.show();
            else actions.settings();
          }
        }).show();
  }

  void show() {
    ui.show(dialog);
    renderedSignature = "";
    project = "";
    if (!app.historyProject.isEmpty()) {
      app.historyProject = "";
      app.threadDirectory.invalidate();
      if (app.connected) app.refreshThreads(false);
    }
    filter = app.profile == null ? (app.vault.profiles.isEmpty() ? "" : app.vault.profiles.get(0).id) : app.profile.id;
    refresh();
    app.providers.discover();
  }

  boolean isShowing() {
    return dialog.isShowing();
  }

  void dismiss() {
    search.removeCallbacks(remoteSearch);
    if (providerDialog != null) providerDialog.dismiss();
    dialog.dismiss();
  }

  void openProject(String path) {
    expandedProjects.add(path);
    filter = app.profile == null ? "" : app.profile.id;
    refreshList();
  }

  void refresh() {
    if (!isShowing()) return;
    if (!search.getText().toString().trim().equals(app.historySearch)) search.setText(app.historySearch);
    subtitle.setText(
        app.connecting || app.recoveryInProgress()
            ? (app.profile==null?"":app.profile.title()+" · ")+ConnectionService.summary(app)
            : app.connected
                ? app.profile.title()+UiText.get(R.string.ui_connected)+app.remoteVersion.label()+(project.isEmpty()?"":"\n"+project)
                : UiText.get(R.string.ui_select_a_computer_to_view_projects_and_conversations));
    String signature = signature();
    if (signature.equals(renderedSignature)) return;
    renderedSignature = signature;
    heading.setText(project.isEmpty() ? UiText.get(R.string.ui_remote_control) : RemoteDirectory.name(project));
    heading.setMaxLines(1);
    heading.setEllipsize(TextUtils.TruncateAt.END);
    primary.setText(project.isEmpty() ? UiText.get(R.string.ui_new_project) : UiText.get(R.string.ui_chat));
    ((View)hosts.getParent()).setVisibility(project.isEmpty()?View.VISIBLE:View.GONE);
    hosts.removeAllViews();
    for (Profile p : app.vault.profiles) {
      boolean active = app.connected && app.profile != null && p.id.equals(app.profile.id);
      TextView chip =
          ui.button(
              (active ? "● " : "○ ") + p.title(),
              filter.equals(p.id),
              () -> {
                centerHost = true;
                filter = p.id;
                project = "";
                if (active) {
                  app.historyProject = "";
                  app.threadDirectory.invalidate();
                  app.refreshThreads(false);
                } else {
                  app.historyProject = "";
                  actions.connect(p);
                }
                refresh();
              });
      chip.setText(AppIcons.label(ui.activity,chip.getText().toString(),active?"status":"radio",null,filter.equals(p.id)?android.graphics.Color.WHITE:ui.fg,ui.dp(16)));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      lp.leftMargin = ui.dp(8);
      hosts.addView(chip, lp);
      if (centerHost && filter.equals(p.id)) {
        centerHost = false;
        chip.post(() -> {
          HorizontalScrollView scroll = (HorizontalScrollView) hosts.getParent();
          scroll.scrollTo(Math.max(0, chip.getLeft() + chip.getWidth() / 2 - scroll.getWidth() / 2), 0);
        });
      }
    }
    refreshList();
  }

  private String signature() {
    StringBuilder value = new StringBuilder(filter).append('|').append(project).append('|')
        .append(app.connected).append('|').append(app.connecting).append('|')
        .append(app.profile == null ? "" : app.profile.id).append('|')
        .append(app.providers.supported).append(app.providers.name(app.threadDirectory.providerFilter)).append(app.threadDirectory.providerFilter)
        .append(app.remoteVersion.label()).append('|').append(app.nextCursor).append('|').append(app.canSwitchConversation());
    for (Profile p : app.vault.profiles)
      value.append("|p:").append(p.id).append(':').append(p.name).append(':').append(p.cwd)
          .append(':').append(p.projects.hashCode());
    for (int i = 0; i < app.threads.length(); i++) {
      JSONObject thread = app.threads.optJSONObject(i);
      if (thread != null) value.append("|t:").append(thread.optString("id"))
          .append(':').append(thread.optString("name")).append(':').append(thread.optString("preview"))
          .append(':').append(thread.optString("cwd")).append(':').append(thread.optLong("updatedAt"))
          .append(':').append(app.threadRunning(thread))
          .append(':').append(app.threadDirectory.pinned(thread.optString("id")));
    }
    return value.toString();
  }

  private boolean matches(String text) {
    return text.toLowerCase(Locale.ROOT)
        .contains(search.getText().toString().trim().toLowerCase(Locale.ROOT));
  }

  private void section(String title) {
    TextView label = ui.text(title, 21);
    label.setPadding(0, ui.dp(12), 0, ui.dp(16));
    list.addView(label);
  }

  private void refreshList() {
    list.removeAllViews();
    List<JSONObject> visible = new ArrayList<>();
    if (app.connected && app.profile != null && filter.equals(app.profile.id)) {
      for (int i=0;i<app.threads.length();i++) {
        JSONObject thread=app.threads.optJSONObject(i);
        if(thread!=null)visible.add(thread);
      }
      if (app.providers.supported) {
        String selected = app.threadDirectory.providerFilter;
        String label = selected == null ? UiText.get(R.string.ui_remote_default)
            : selected.isEmpty() ? UiText.get(R.string.ui_all_providers) : app.providers.name(selected);
        list.addView(ui.button(UiText.get(R.string.ui_provider_history_filter_value, label), false, this::showProviderFilter));
      }
      visible.sort((a,b)->Boolean.compare(app.threadDirectory.pinned(b.optString("id")),
          app.threadDirectory.pinned(a.optString("id"))));
    }
    section(UiText.get(R.string.ui_project_273));
    int projectCount=0;
    for(Profile profile:app.vault.profiles) {
      if(!filter.equals(profile.id))continue;
      LinkedHashSet<String> paths=new LinkedHashSet<>(profile.projects);
      if(!profile.cwd.isEmpty())paths.add(profile.cwd);
      for(JSONObject thread:visible)if(!thread.optString("cwd").isEmpty())paths.add(thread.optString("cwd"));
      for(String path:paths) {
        List<JSONObject> children=new ArrayList<>();
        for(JSONObject thread:visible)if(path.equals(thread.optString("cwd")) && matches(threadName(thread)))children.add(thread);
        if(!matches(path) && children.isEmpty())continue;
        projectCount++;
        boolean expanded=expandedProjects.contains(path) || !search.getText().toString().trim().isEmpty();
        LinearLayout row=ui.row();
        row.setPadding(0,ui.dp(4),0,ui.dp(4));
        row.addView(new IconView(ui.activity,expanded?"folderOpen":"folder",ui.fg),
            new LinearLayout.LayoutParams(ui.dp(34),ui.dp(48)));
        TextView name=ui.text(RemoteDirectory.name(path),20);
        name.setMaxLines(1);name.setEllipsize(TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER_VERTICAL);name.setPadding(ui.dp(8),0,0,0);
        row.addView(name,new LinearLayout.LayoutParams(0,ui.dp(52),1));
        IconView create=new IconView(ui.activity,"new",ui.muted);
        create.setContentDescription(UiText.get(R.string.ui_new_conversation_in_this_project));
        ui.clickable(create,()->newProjectChat(path,profile));
        row.addView(create,new LinearLayout.LayoutParams(ui.dp(44),ui.dp(48)));
        ui.clickable(row,()->toggleProject(path));
        list.addView(row);
        if(expanded)for(JSONObject thread:children)addThreadRow(thread,true);
      }
    }
    if(projectCount==0) {
      TextView note=ui.text(UiText.get(R.string.ui_select_a_remote_folder_or_create_a_project),14);
      note.setTextColor(ui.muted);note.setPadding(0,0,0,ui.dp(12));list.addView(note);
      list.addView(ui.button(UiText.get(R.string.ui_choose_path_new_project),false,actions::directories));
    }
    section(UiText.get(R.string.ui_recent));
    int recent=0;
    for(JSONObject thread:visible)if(matches(threadName(thread))) {addThreadRow(thread,false);recent++;}
    if(recent==0) {
      TextView note=ui.text(UiText.get(R.string.ui_no_conversations),16);
      note.setTextColor(ui.muted);note.setGravity(Gravity.CENTER);
      note.setPadding(0,ui.dp(24),0,ui.dp(24));list.addView(note);
    }
    if(app.connected && !app.nextCursor.isEmpty())
      list.addView(ui.button(UiText.get(R.string.ui_load_more),false,()->app.refreshThreads(true)));
    if(!app.connected && app.vault.profiles.isEmpty())
      list.addView(ui.button(UiText.get(R.string.ui_add_ssh_connection_211),true,actions::add));
  }

  private void showProviderFilter() {
    List<String> ids = new ArrayList<>(app.providers.entries.keySet());
    ids.add(0, "");
    ids.add(0, null);
    String[] labels = ids.stream().map(id -> id == null ? UiText.get(R.string.ui_remote_default)
        : id.isEmpty() ? UiText.get(R.string.ui_all_providers) : app.providers.name(id)).toArray(String[]::new);
    int generation = app.connectionGeneration();
    providerDialog = new AlertDialog.Builder(ui.activity).setTitle(UiText.get(R.string.ui_provider_history_filter))
        .setSingleChoiceItems(labels, ids.indexOf(app.threadDirectory.providerFilter), (dialog, which) -> {
          dialog.dismiss();
          if (isShowing() && generation == app.connectionGeneration()) app.threadDirectory.filterProvider(ids.get(which));
        }).show();
  }

  private String threadName(JSONObject thread) {
    String name=thread.isNull("name")?"":thread.optString("name");
    if(name.trim().isEmpty())name=thread.optString("preview",UiText.get(R.string.ui_new_conversation));
    return name.trim().isEmpty()?UiText.get(R.string.ui_new_conversation):name;
  }

  private void toggleProject(String path) {
    if(!expandedProjects.add(path))expandedProjects.remove(path);
    refreshList();
  }

  private void newProjectChat(String path,Profile profile) {
    if(!app.connected || app.profile!=profile) {
      actions.connect(profile);
      Toast.makeText(ui.activity,UiText.get(R.string.ui_connect_to_this_computer_before_opening_the_project),Toast.LENGTH_SHORT).show();
      return;
    }
    if(!app.canSwitchConversation()) {
      Toast.makeText(ui.activity,UiText.get(R.string.ui_resuming_session_or_uploading_attachment_please_wait),Toast.LENGTH_SHORT).show();return;
    }
    if(app.useProject(path)){dialog.dismiss();actions.chat();}
  }

  private void addThreadRow(JSONObject thread,boolean nested) {
    String name=threadName(thread), id=thread.optString("id");
    LinearLayout row=ui.row();
    if(nested)row.setPadding(ui.dp(42),0,0,0);
    TextView text=ui.text((app.threadDirectory.pinned(id)?"★  ":"")+name,nested?16:18);
    text.setMaxLines(1);text.setEllipsize(TextUtils.TruncateAt.END);
    text.setPadding(0,ui.dp(nested?10:16),ui.dp(12),ui.dp(nested?10:16));
    row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
    long age=Math.max(0,System.currentTimeMillis()/1000-thread.optLong("updatedAt",System.currentTimeMillis()/1000));
    TextView time=ui.text(age<3600?UiText.get(R.string.ui_just_now):age<86400?
        UiText.quantity(R.plurals.ui_hours,(int)Math.min(Integer.MAX_VALUE,age/3600)):
        UiText.quantity(R.plurals.ui_days,(int)Math.min(Integer.MAX_VALUE,age/86400)),12);
    time.setTextColor(ui.muted);
    if(app.threadRunning(thread)) {
      ProgressBar running=new ProgressBar(ui.activity);running.setIndeterminate(true);
      running.setContentDescription(UiText.get(R.string.ui_conversation_is_running));
      LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ui.dp(20),ui.dp(20));
      lp.setMargins(0,0,ui.dp(10),0);row.addView(running,lp);
    }
    row.addView(time);
    ui.clickable(row,()->{
      if(!app.canSwitchConversation()) {
        app.openConversation(id);
        Toast.makeText(ui.activity,UiText.get(R.string.ui_restoring_the_conversation_it_will_open_automatically),Toast.LENGTH_SHORT).show();
      } else app.viewConversation(id);
      dialog.dismiss();
    });
    row.setOnLongClickListener(v->{showThreadActions(thread,name);return true;});
    list.addView(row);
  }

  private void showThreadActions(JSONObject thread, String name) {
    String id = thread.optString("id");
    boolean pinned = app.threadDirectory.pinned(id);
    new AlertDialog.Builder(ui.activity).setTitle(name)
        .setItems(new String[] {UiText.get(R.string.ui_rename_conversation),
            UiText.get(pinned ? R.string.ui_unpin_conversation : R.string.ui_pin_conversation)},
            (dialog, which) -> {
              if (which == 0) renameThread(id, name);
              else { app.threadDirectory.pin(id, !pinned); refresh(); }
            }).show();
  }

  private void renameThread(String id, String oldName) {
    EditText input = new EditText(ui.activity);
    input.setSingleLine(true);
    input.setText(oldName);
    input.selectAll();
    new AlertDialog.Builder(ui.activity).setTitle(UiText.get(R.string.ui_rename_conversation))
        .setView(input).setNegativeButton(UiText.get(R.string.ui_cancel), null)
        .setPositiveButton(UiText.get(R.string.ui_save), (d, w) -> app.threadDirectory.rename(id, input.getText().toString()))
        .show();
  }
}
