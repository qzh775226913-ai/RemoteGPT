package app.remotessh;

import android.app.Application;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** All visible state belongs to the application; rotation never restarts an SSH command. */
public final class RemoteApp extends Application {
  public final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newCachedThreadPool();
  public Vault vault;
  public Profile profile;
  DiagnosticText errorDiagnostic, lastErrorDiagnostic;
  public String state = "未连接", error = "", threadId = "", turnId = "", model = "", unsentText = "";
  public boolean connecting, connected, busy, steering;
  public String reasoningEffort = "", draftText = "";
  public String serviceTier = "", inheritedServiceTier = "", effectiveServiceTier = "", effectiveModel = "";
  boolean inheritedTierKnown, tierOverrideApplied;
  public ModelSettings modelSettings = new ModelSettings();
  public boolean modelSettingsLoading;
  String modelProvider = "";
  TurnController.ProviderAttempt providerAttempt;
  ProviderCatalog.Models providerConfig;
  final ProviderCatalog providers = new ProviderCatalog(this);
  final GatewayKeyManager gatewayKeys = new GatewayKeyManager(this, worker);
  private int settingsRevision;
  private boolean serviceTierProtocol;
  public PermissionMode permissionMode = PermissionMode.INHERIT;
  PermissionMode effectivePermissionMode = PermissionMode.INHERIT;
  ForcedApprovalController.State forcedApprovalState = new ForcedApprovalController.State();
  final ForcedApprovalController forcedApprovals = new ForcedApprovalController(this);
  String journalPath = "";
  ConversationJournal journal = new ConversationJournal();
  private String journalScript;
  InteractionHistory interactions = new InteractionHistory();
  final ThumbnailCache thumbnails = new ThumbnailCache();
  private final Set<String> journalPolling = new HashSet<>();
  public boolean readOnly, remoteRunning;
  public final UsageLimits usage = new UsageLimits();
  ContextUsage contextUsage = new ContextUsage();
  ConversationRuntime runtime = new ConversationRuntime();
  ConversationHistory.State historyState = new ConversationHistory.State();
  final ConversationHistory history = new ConversationHistory(this);
  QuestionUiState questionUi = new QuestionUiState();
  public String threadCwd = "";
  private String reconnectThread = "", resumeDraftThread = "";
  private boolean resumeAfterReconnect;
  public String threadTitle = "", historyProject = "", historySearch = "", lastError = "";
  private String observedError = "";
  final Set<String> loadedThreads = new HashSet<>();
  private final Set<String> recoveringThreads = new HashSet<>();
  private final Set<String> statusPolling = new HashSet<>();
  long statusRevision;
  private final Runnable hideError =
      () -> {
        error = "";
        observedError = "";
        if (this.observer != null) this.observer.run();
      };
  public final List<String> draftImages = new ArrayList<>();
  final List<FileAttachment> draftFiles = new ArrayList<>();
  public final Map<String, android.graphics.Bitmap> draftImagePreviews = new HashMap<>();
  public android.graphics.Bitmap pendingImagePreview;
  public boolean attaching;
  boolean attachingFiles;
  public int imageUploadIndex, imageUploadCount;
  public final List<ChatItem> items = new ArrayList<>();
  public final List<JSONObject> approvals = new ArrayList<>();
  public JSONArray threads = new JSONArray(), models = new JSONArray();
  public RemoteVersion remoteVersion = new RemoteVersion();
  private boolean restartingRemote;
  private HostedSessionLaunch lastHostedLaunch;
  private String remoteSessionFolder = "";
  public boolean modelsLoading;
  public String modelsStatus = "";
  public String nextCursor = "";
  public Runnable observer;
  public final Set<Runnable> stateListeners = new HashSet<>();
  public boolean replaying;
  public String trustHost = "", trustFingerprint = "";
  private CompletableFuture<Boolean> trustAnswer;
  private volatile SshTransport transport;
  private RpcClient rpc;
  JSONObject lastMcpLogin;
  private volatile int generation;
  int connectionGeneration() { return generation; }
  boolean rpcAvailable() { return connected && rpc != null; }
  public LiveStatusNotifications liveStatus;
  private final Map<JSONObject, String> approvalTokens = new IdentityHashMap<>();
  private final Set<JSONObject> answering = Collections.newSetFromMap(new IdentityHashMap<>());
  boolean stopping;
  private boolean readPolling;
  final ConnectionRecovery connectionRecovery = new ConnectionRecovery(this, () -> reconnect(false, true));

  private final ConversationPreferences preferences = new ConversationPreferences(this);
  private final ConversationResume resumes = new ConversationResume(this);
  final ConversationStore conversationStore = new ConversationStore(this);
  private final TurnController turns = new TurnController(this);
  private final AttachmentController attachments = new AttachmentController(this);
  private final DirectoryController directories = new DirectoryController(this);
  final ThreadDirectory threadDirectory = new ThreadDirectory(this);
  final ContextCompactionController contextCompaction = new ContextCompactionController(this);
  final ModelRefreshScheduler modelRefresh = new ModelRefreshScheduler(this);
  private final ArrayDeque<String> restoreQueue = new ArrayDeque<>();
  private String restoringThread = "", pendingNavigation = "", replayThread = "";
  String loadingThread = "";
  private String loadingStage="";
  private boolean loadingResuming;
  private ThreadSnapshot preparedThread;
  private boolean multiSessionHost = true;

  void checkpoint() { conversationStore.checkpoint(); }

  List<String> conversationIds() { return conversationStore.ids(); }

  void inConversation(String id, Runnable action) { conversationStore.dispatch(id, action); }

  boolean canSwitchConversation() {
    return connected && !restartingRemote && !attaching && !(busy && threadId.isEmpty()) && !recoveryInProgress();
  }

  boolean recoveryInProgress() {
    return connected && (!reconnectThread.isEmpty() || !loadingThread.isEmpty() || !restoringThread.isEmpty()
        || !restoreQueue.isEmpty() || !replayThread.isEmpty() || replaying);
  }

  boolean resumingCurrentThread() {
    return connected && !threadId.isEmpty() && threadId.equals(loadingThread) && loadingResuming;
  }

  boolean canResumeCurrentThread() {
    return !runtime.archived && runtime.activity.directInput && !connecting && readOnly && !threadId.isEmpty() && (canSwitchConversation()
        || !replaying && replayThread.isEmpty() && reconnectThread.isEmpty() && resumes.canInterruptHistory());
  }

  private void clearThreadLoading() {
    loadingThread = ""; loadingResuming = false; resumes.finishHistory();
  }

  String recoveryStatus() {
    if(connecting)return state;
    if(!replayThread.isEmpty() || replaying)return "正在同步离线消息…";
    if(!loadingThread.isEmpty())return loadingStage.isEmpty()?"正在获取对话历史…":loadingStage;
    return recoveryInProgress()?"正在恢复其他对话…":"";
  }

  void select(String id) {
    if (!id.equals(threadId)) leaveIdleConversation();
    conversationStore.select(id);
    if (profile != null) { profile.lastThread=id; save(); }
  }

  List<JSONObject> allApprovals() { return conversationStore.approvals(); }

  android.content.Intent conversationIntent(Class<?> activity, String id) {
    return new android.content.Intent(this, activity).setAction(android.content.Intent.ACTION_VIEW)
        .setData(new android.net.Uri.Builder().scheme("remotegpt").authority("conversation")
            .appendPath(profile == null ? "" : profile.id).appendPath(id).build())
        .putExtra("profileId", profile == null ? "" : profile.id).putExtra("threadId", id);
  }

  boolean ownsIntent(android.content.Intent intent) {
    return intent != null && profile != null && profile.id.equals(intent.getStringExtra("profileId"));
  }

  void openConversation(String id) {
    if (!canSwitchConversation()) { pendingNavigation=id; return; }
    viewConversation(id);
  }

  private void refreshOtherLegacyThreads(String restored) {
    if (multiSessionHost) return;
    for (String id : new ArrayList<>(loadedThreads)) {
      if (id.equals(restored)) continue;
      inConversation(id, () -> request("thread/read", Json.obj("threadId", id, "includeTurns", true), r -> {
        applyThread(r, id, readOnly);
      }));
    }
  }

  String hostedSessionFolder() { return remoteSessionFolder; }
  void restoreSession(JSONObject session, String resumeId) {
    multiSessionHost=session.optBoolean("multiSession");
    String remoteId = session.optString("lastThread");
    String restoreId = resumeId.isEmpty() ? remoteId : resumeId;
    resumeAfterReconnect |= connectionRecovery.reattachHeldWriter(restoreId, session);
    JSONArray ids = session.optJSONArray("threads");
    java.util.LinkedHashSet<String> restore = new java.util.LinkedHashSet<>();
    if (!restoreId.isEmpty()) restore.add(restoreId);
    if (ids != null) for (int i=0;i<ids.length();i++) restore.add(ids.optString(i));
    restore.addAll(getSharedPreferences("sessions", MODE_PRIVATE).getStringSet(profile.id, Collections.emptySet()));
    restore.addAll(recoveringThreads);
    restore.remove("");
    recoveringThreads.addAll(restore);
    if (!restoreId.isEmpty()) select(restoreId);
    restoreQueue.addAll(restore); restoreNext();
  }

  private void restoreNext() {
    if (!restoringThread.isEmpty()) return;
    if (restoreQueue.isEmpty()) {
      connectionRecovery.clearHeldWriter();
      if (!pendingNavigation.isEmpty()) { String id=pendingNavigation; pendingNavigation=""; viewConversation(id); }
      return;
    }
    String id = restoreQueue.removeFirst(); restoringThread=id; loadingThread=id;loadingResuming=false;loadingStage="正在检查对话状态…";
    boolean resume = resumeAfterReconnect;
    resumeAfterReconnect = false;
    resumes.beginHistory(!resume && id.equals(threadId));
    inConversation(id, () -> {
      if (resume) { requestResume(id); return; }
      readOnly=true;busy=true;
      request("thread/read", Json.obj("threadId", id, "includeTurns", false), snapshot -> {
        runtime.activity.snapshot(snapshot);
        if (runtime.activity.directInput && Json.object(Json.object(snapshot, "thread"), "status").optString("type").equals("active")) {
          String provider = ProviderCatalog.threadProvider(snapshot);
          if (!provider.isEmpty()) modelProvider = provider;
          remoteRunning = true;
          requestResume(id);
        } else {
          loadingStage="正在获取对话历史…";
          request("thread/read",Json.obj("threadId",id,"includeTurns",true),history->{
            applyThread(history,id,true);
            if (runtime.activity.directInput) request("thread/unsubscribe", Json.obj("threadId", id), ignored -> {});
          });
          changed();
        }
      });
      changed();
    });
  }

  public void setForeground(boolean visible) {
    // Keep the selected writer across backgrounding; an async question may arrive later.
    connectionRecovery.setForeground(visible);
  }

  boolean currentThreadRunning() {
    return connected && !threadId.isEmpty() && !replaying && replayThread.isEmpty()
        && (remoteRunning || (busy && !turnId.isEmpty()) || !approvals.isEmpty());
  }

  public boolean threadRunning(JSONObject thread) {
    if (!connected || !replayThread.isEmpty()) return false;
    String id = thread.optString("id");
    if (id.equals(threadId)) return currentThreadRunning();
    ConversationState cached = conversationStore.get(id);
    if (cached != null) return !cached.replaying && (cached.remoteRunning
        || (cached.busy && !cached.turnId.isEmpty()) || !cached.approvals.isEmpty());
    return Json.object(thread, "status").optString("type").equals("active");
  }

  void leaveIdleConversation() {
    if (attaching || busy || replaying || currentThreadRunning() || threadId.isEmpty()) return;
    releaseThread(threadId);
    readOnly = true;
    checkpoint();
  }

  // Browsing history must not resume a writer or update its remote timestamp.
  public void viewConversation(String id) {
    if (!canSwitchConversation() || id.isEmpty()) return;
    checkpoint();
    boolean loaded = loadedThreads.contains(id);
    select(id);
    if (loaded) { changed(); return; }
    readOnly = true; busy = true; loadingThread = id; loadingResuming=false;loadingStage="正在获取对话历史…";
    resumes.beginHistory(true); readThread(id); changed();
  }

  JSONObject visibleApproval() {
    if (!replayThread.isEmpty()) return null;
    JSONObject selected = replaying ? null : forcedApprovals.visible(approvals, forcedApprovalState, !readOnly);
    if (selected != null) return selected;
    checkpoint();
    for (ConversationState c : conversationStore.values())
      if (!c.replaying) { JSONObject request = forcedApprovals.visible(c.approvals, c.forcedApproval, !c.readOnly); if (request != null) return request; }
    return null;
  }

  // Passive threads have no subscription: recheck them even with the app in background.
  void pollPassiveStatus() {
    if (!connected || rpc == null) return;
    final RpcClient client = rpc;
    final int g = generation;
    final long revision = statusRevision;
    for (String id : conversationIds()) {
      ConversationState c = conversationStore.get(id);
      if (loadedThreads.contains(id) || !c.remoteRunning || !statusPolling.add(id)) continue;
      worker.execute(() -> client.request("thread/read", Json.obj("threadId", id, "includeTurns", false))
          .whenComplete((r, e) -> main.post(() -> {
            if (g != generation) return;
            statusPolling.remove(id);
            if (e != null || revision != statusRevision || loadedThreads.contains(id)) return;
            inConversation(id, () -> {
              remoteRunning = Json.object(Json.object(r, "thread"), "status").optString("type").equals("active");
              if (!remoteRunning) { busy=false; turnId=""; clearServerRequests(); }
              changed();
            });
          })));
    }
  }

  public void pollReadOnly() {
    if (!connected || !readOnly || busy || readPolling || historyState.loading || rpc == null || threadId.isEmpty() || threadId.equals(loadingThread)) return;
    final String id = threadId;
    final long revision = statusRevision;
    readPolling = true;
    requestQuiet("thread/read", Json.obj("threadId", id, "includeTurns", true), r -> {
      readPolling = false;
      if (conversationStore.isScoped() || !id.equals(threadId) || !readOnly || busy || historyState.loading || revision != statusRevision) return;
      history.refresh(r, id);
    }, e -> { readPolling = false; });
  }

  void pollConversationJournals() {
    if(!connected || transport==null || profile==null)return;
    final SshTransport current=transport;final int g=generation;final long revision=statusRevision;
    for(String id:conversationIds())inConversation(id,()->{
      String path=journalPath;ConversationJournal reader=journal;
      if(!path.startsWith("/") || !path.endsWith(".jsonl") || !journalPolling.add(id))return;
      long offset=reader.offset;
      JSONArray questionCalls=new JSONArray();for(String key:interactions.entries.keySet())if(key.startsWith("call:"))questionCalls.put(key.substring(5));
      worker.execute(()->{
        try {
          String script;
          synchronized(this){
            if(journalScript==null)try(java.io.InputStream input=getAssets().open("conversation_state.py")){
              java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();MediaFiles.copy(input,bytes,65536);
              journalScript=bytes.toString(java.nio.charset.StandardCharsets.UTF_8.name());
            }
            script=journalScript;
          }
          JSONObject result=current.jsonCommand(script,Json.obj("path",path,"offset",offset,"questionCalls",questionCalls),20);
          main.post(()->{
            if(g!=generation || current!=transport)return;
            journalPolling.remove(id);
            if(revision!=statusRevision)return;
            inConversation(id,()->{
              if(journal!=reader || !journalPath.equals(path))return;
              JSONArray records=result.optJSONArray("records");
              if(result.optLong("offset")==reader.offset && !result.optBoolean("reset") && result.optJSONObject("context")==null
                  && (records==null || records.length()==0))return;
              reader.apply(result,id);
              long historyRevision=interactions.revision;interactions.archive(result,id);
              PermissionMode mode=reader.context==null ? null : PermissionMode.fromRemote(reader.context.opt("approval_policy"),reader.context.optJSONObject("sandbox_policy"),reader.context.optString("approvals_reviewer"));
              if(mode!=null)effectivePermissionMode=mode;
              if(result.optLong("offset")>=result.optLong("size"))syncJournalQuestions();
              if(interactions.revision!=historyRevision)saveInteractions();
              changed();
            });
          });
        }catch(Exception ignored){main.post(()->{if(g==generation)journalPolling.remove(id);});}
      });
    });
  }

  void syncJournalQuestions() {
    Set<String> dismissed=getSharedPreferences("question-answers",MODE_PRIVATE).getStringSet(tierPreferenceKey(threadId),Collections.emptySet());
    journal.dismissed.addAll(dismissed);
    approvals.removeIf(req->{boolean removed=ConversationJournal.savedQuestion(req)
        && (!journal.pending.containsKey(Json.object(req,"params").optString("callId")) || journal.dismissed.contains(Json.object(req,"params").optString("callId")));
      if(removed)interactions.status(req,"expired");return removed;});
    for(JSONObject req:journal.pending.values()) {
      String call=Json.object(req,"params").optString("callId");
      if(journal.dismissed.contains(call))continue;
      boolean present=false;for(JSONObject known:approvals)if(known.optString("id").equals(req.optString("id")))present=true;
      if(!present)approvals.add(req);
      interactions.question(req);interactions.status(req,"pending");
    }
    saveInteractions();
  }

  void clearServerRequests() { approvals.removeIf(req->{if(ConversationJournal.savedQuestion(req) || ServerInteraction.standalone(req))return false;interactions.status(req,"expired");return true;});saveInteractions(); }

  List<ChatItem> displayItems() {return interactions.present(items);}
  long savedInteractionRevision;
  void restoreInteractions(ConversationState state, String id) { preferences.restoreInteractions(state, id); }
  private void saveInteractions() { preferences.saveInteractions(); }

  void cancelQuestion(JSONObject req) {
    String target=Json.object(req,"params").optString("threadId",threadId);
    inConversation(target,()->{
      if(!ConversationJournal.savedQuestion(req)){interrupt();return;}
      dismissSavedQuestion(req);changed();
    });
  }

  private void dismissSavedQuestion(JSONObject req) {
    interactions.status(req,"skipped");saveInteractions();
    journal.dismiss(req);approvals.remove(req);
    Set<String> old=getSharedPreferences("question-answers",MODE_PRIVATE).getStringSet(tierPreferenceKey(threadId),Collections.emptySet());
    LinkedHashSet<String> ids=new LinkedHashSet<>(old);ids.add(Json.object(req,"params").optString("callId"));
    while(ids.size()>100)ids.remove(ids.iterator().next());
    getSharedPreferences("question-answers",MODE_PRIVATE).edit().putStringSet(tierPreferenceKey(threadId),ids).apply();
  }

  void restorePermission(ConversationState state, String id) { preferences.restorePermission(state, id); }
  void choosePermission(PermissionMode mode) { runtime.permissionProfile = ""; permissionMode = mode; forcedApprovals.selectionChanged(); savePermission(); changed(); }
  void savePermission() { preferences.savePermission(); }
  PermissionMode displayedPermission() {return permissionMode==PermissionMode.INHERIT ? effectivePermissionMode:permissionMode;}


  AppLanguage language;

  @Override public void onConfigurationChanged(android.content.res.Configuration config) {
    super.onConfigurationChanged(config);
    AppLanguage.refresh(this);
    if (language != null) language.notifyPresentation();
  }

  @Override public void onCreate() {
    super.onCreate();
    language = new AppLanguage(this);
    java.security.Security.removeProvider("BC");
    java.security.Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
    android.content.pm.ShortcutManager shortcuts = getSystemService(android.content.pm.ShortcutManager.class);
    if (shortcuts != null) {
      List<String> obsolete = new ArrayList<>();
      if (android.os.Build.VERSION.SDK_INT >= 30)
        for (android.content.pm.ShortcutInfo shortcut : shortcuts.getShortcuts(
            android.content.pm.ShortcutManager.FLAG_MATCH_DYNAMIC | android.content.pm.ShortcutManager.FLAG_MATCH_CACHED))
          obsolete.add(shortcut.getId());
      shortcuts.removeAllDynamicShortcuts();
      if (android.os.Build.VERSION.SDK_INT >= 30) shortcuts.removeLongLivedShortcuts(obsolete);
    }
    liveStatus = new LiveStatusNotifications(this);
    vault = new Vault(this);
    try {
      vault.read();
    } catch (Exception e) {
      error = "无法读取已保存的连接：" + e.getMessage();
    }
  }

  public void changed() {
    if (conversationStore.deferChanges()) return;
    checkpoint();
    forcedApprovals.schedule();
    if (profile != null && connected) {
      Set<String> remembered = new HashSet<>(recoveringThreads);
      remembered.addAll(loadedThreads);
      getSharedPreferences("sessions", MODE_PRIVATE).edit().putStringSet(profile.id, remembered).apply();
    }
    if (liveStatus != null) liveStatus.observe();
    List<JSONObject> pendingApprovals = allApprovals();
    approvalTokens.keySet().removeIf(req -> !pendingApprovals.contains(req));
    if (!error.isEmpty() && !error.equals(observedError)) {
      observedError = error;
      lastError = error; lastErrorDiagnostic = errorDiagnostic;
      main.removeCallbacks(hideError);
      int timeout = 6500;
      if (android.os.Build.VERSION.SDK_INT >= 29) {
        android.view.accessibility.AccessibilityManager am =
            getSystemService(android.view.accessibility.AccessibilityManager.class);
        if (am != null)
          timeout =
              am.getRecommendedTimeoutMillis(
                  timeout,
                  android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT
                      | android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS);
      }
      main.postDelayed(hideError, timeout);
    } else if (error.isEmpty()) observedError = "";
    if (observer != null) observer.run();
    for (Runnable listener : new ArrayList<>(stateListeners)) listener.run();
  }

  public void reportFailure(String method, JSONObject params, Throwable failure) {
    errorDiagnostic = DiagnosticText.operation(method, params, failure);
    error = errorDiagnostic.raw;
    observedError = "";
    changed();
  }

  public void save() {
    try {
      vault.save();
    } catch (Exception e) {
      error = "保存失败：" + e.getMessage();
      changed();
    }
  }

  public boolean storeProfile(Profile profile) {
    synchronized (vault) {
      int index = -1;
      for (int i = 0; i < vault.profiles.size(); i++)
        if (vault.profiles.get(i).id.equals(profile.id)) {
          index = i;
          break;
        }
      Profile old = index < 0 ? null : vault.profiles.get(index);
      if (index < 0) vault.profiles.add(profile);
      else vault.profiles.set(index, profile);
      try {
        vault.save();
        changed();
        return true;
      } catch (Exception e) {
        if (index < 0) vault.profiles.remove(profile);
        else vault.profiles.set(index, old);
        error = "保存失败：" + message(e);
        changed();
        return false;
      }
    }
  }

  public void connect(Profile p) { connect(p, p.lastThread, false, null); }

  private void connect(Profile p, String targetThread, boolean automatic, ConversationState draft) {
    HostedSessionLaunch.Handoff handoff = HostedSessionLaunch.capture(this, p, lastHostedLaunch);
    String previousProfileId = profile == null ? "" : profile.id;
    boolean sameHost = profile != null && profile.id.equals(p.id);
    if (automatic) clearConnection(); else disconnect();
    conversationStore.clear();
    if (!sameHost) permissionMode = PermissionMode.INHERIT;
    profile = p;
    journalPath="";journal=new ConversationJournal();effectivePermissionMode=PermissionMode.INHERIT;interactions=new InteractionHistory();savedInteractionRevision=0;
    reconnectThread = targetThread;
    model = modelProvider = "";
    reasoningEffort = "";
    serviceTier = ""; inheritedServiceTier = ""; effectiveServiceTier = ""; effectiveModel = "";
    inheritedTierKnown = false; tierOverrideApplied = false; serviceTierProtocol = false;
    modelSettings = new ModelSettings();
    draftText = unsentText = "";
    draftImages.clear();
    draftFiles.clear();
    draftImagePreviews.clear();
    pendingImagePreview = null;
    attaching = false; attachingFiles = false;
    threadId = "";
    threadTitle = "";
    runtime = new ConversationRuntime(); historyState = new ConversationHistory.State();
    contextUsage = new ContextUsage();
    threadCwd = "";
    readOnly = false;
    historyProject = ""; historySearch = "";
    items.clear();
    threads = new JSONArray();
    models = new JSONArray();
    nextCursor = "";
    connecting = true;
    state = "正在连接…";
    error = "";
    if (draft != null) conversationStore.restoreAfterReconnect(targetThread, draft, automatic);
    connectionRecovery.ensureService();
    changed();
    int g = generation;
    SshTransport t = new SshTransport(phase -> main.post(() -> {
      if (g == generation && connecting) { state = phase + "…"; changed(); }
    }));
    transport = t;
    worker.execute(
        () -> {
          try {
            if (p.persistent)
              t.setHostedLaunch(HostedSessionLaunch.load(getAssets(), vault, previousProfileId, p, handoff, targetThread));
            RpcClient c =
                t.connect(
                    p,
                    vault,
                    (host, fingerprint) -> {
                      CompletableFuture<Boolean> answer = new CompletableFuture<>();
                      main.post(
                          () -> {
                            if (g != generation) {
                              answer.complete(false);
                              return;
                            }
                            trustAnswer = answer;
                            trustHost = host;
                            trustFingerprint = fingerprint;
                            changed();
                          });
                      try {
                        return answer.get(90, TimeUnit.SECONDS);
                      } finally {
                        main.post(
                            () -> {
                              if (trustAnswer == answer) {
                                trustAnswer = null;
                                trustHost = "";
                                changed();
                              }
                            });
                      }
                    },
                    new RpcClient.Events() {
                      public void onEvent(JSONObject event) {
                        main.post(
                            () -> {
                              if (g == generation) event(event);
                            });
                      }

                      public void onClosed(Exception e) {
                        main.post(
                            () -> {
                              if (g == generation && !restartingRemote) failConnection(e, t);
                            });
                      }
                    });
            main.post(
                () -> {
                  if (g != generation) {
                    worker.execute(
                        () -> {
                          c.close();
                          t.close();
                        });
                    return;
                  }
                  rpc = c;
                  c.start();
                  request(
                      "initialize",
                      Json.obj(
                          "clientInfo",
                          Json.obj(
                              "name", "remote_ssh_android", "title", "Remote", "version", "1.0.29"),
                          "capabilities", ServerInteraction.capabilities()),
                      r -> {
                        remoteVersion.running = RemoteVersion.fromHandshake(r);
                        completeInitialization(c, t, g);
                      });
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (g == generation) failConnection(e, t);
                });
          }
        });
  }

  // JSON-RPC notifications write to the SSH socket, just like requests do.
  // Never perform this handshake on the Android main thread.
  void completeInitialization(RpcClient c, SshTransport t, int g) {
    worker.execute(
        () -> {
          try {
            c.notify("initialized", new JSONObject());
            if (t != null) ConnectionPreflight.checkAccount(c);
            main.post(
                () -> {
                  if (g != generation) return;
                  connecting = false;
                  connected = true;
                  connectionRecovery.connected();
                  if (profile != null && profile.persistent)
                    recoveringThreads.addAll(getSharedPreferences("sessions", MODE_PRIVATE)
                        .getStringSet(profile.id, Collections.emptySet()));
                  state = "已连接";
                  changed();
                  refreshThreads(false);
                  refreshUsage();
                  String resumeId = reconnectThread;
                  if (profile != null && profile.persistent) {
                    request("remote/session", new JSONObject(), session -> {
                      reconnectThread = "";
                      remoteVersion.restartSupported = session.optBoolean("safeRestart");
                      remoteSessionFolder = session.optString("sessionFolder");
                      HostedSessionLaunch launch = t == null ? null : t.hostedLaunch();
                      if (launch != null) lastHostedLaunch = launch;
                      restoreSession(session, launch == null ? resumeId : launch.restoreTarget(this, session, resumeId));
                    }, failure -> { reconnectThread = ""; restoreNext(); });
                  } else {
                    reconnectThread = "";
                    if (resumeAfterReconnect && !resumeId.isEmpty()) resume(resumeId);
                    else if (!resumeId.isEmpty()) viewConversation(resumeId);
                    resumeAfterReconnect = false;
                  }
                  refreshModels();
                  providers.discover();
                  refreshModelSettings();
                  modelRefresh.start();
                  checkRemoteVersion(true);
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (g == generation) failConnection(e, t);
                });
          }
        });
  }

  private String maintenanceScript() throws java.io.IOException {
    try (java.io.InputStream input = getAssets().open("remote_maintenance.py")) {
      java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
      byte[] buffer = new byte[8192]; int n;
      while ((n = input.read(buffer)) != -1) bytes.write(buffer, 0, n);
      return bytes.toString("UTF-8");
    }
  }

  public void checkRemoteVersion(boolean prompt) {
    if (!connected || transport == null || profile == null || remoteVersion.checking || remoteVersion.updating) return;
    RemoteVersion version = remoteVersion;
    SshTransport current = transport;
    int g = generation;
    String command = profile.command;
    version.checking = true; version.error = ""; changed();
    worker.execute(() -> {
      JSONObject result;
      try { result = current.maintenance(maintenanceScript(), Json.obj("action", "check", "command", command)); }
      catch (Exception e) { result = Json.obj("error", message(e)); }
      JSONObject value = result;
      main.post(() -> {
        if (g != generation || current != transport || version != remoteVersion) return;
        version.checking = false; version.accept(value);
        version.prompt = prompt && version.updateAvailable(); changed();
      });
    });
  }

  public void updateRemoteVersion(RemoteVersion expected, String target) {
    if (expected != remoteVersion || !connected || transport == null || profile == null
        || !expected.canUpdate() || !expected.latest.equals(target)) return;
    SshTransport current = transport;
    int g = generation;
    String command = profile.command;
    expected.updating = true; expected.prompt = false; expected.error = ""; changed();
    worker.execute(() -> {
      JSONObject result;
      try { result = current.maintenance(maintenanceScript(), Json.obj("action", "update", "command", command,
          "target", target, "path", expected.path, "installed", expected.installed)); }
      catch (Exception e) { result = Json.obj("error", message(e)); }
      JSONObject value = result;
      main.post(() -> {
        if (g != generation || current != transport || expected != remoteVersion) return;
        expected.updating = false; expected.accept(value);
        expected.prompt = value.has("error") || expected.needsRestart();
        changed();
      });
    });
  }

  public void restartRemoteVersion(RemoteVersion expected) {
    if (expected != remoteVersion || !connected || profile == null || restartingRemote) return;
    restartingRemote = true;
    expected.error = "";
    state = "正在停止远端任务并重启 Codex…";
    changed();
    SshTransport current = transport;
    int g = generation;
    boolean persistent = profile.persistent;
    String command = profile.command;
    HostedSessionLaunch launch = current == null ? null : current.hostedLaunch();
    JSONArray identities = launch == null ? new JSONArray() : launch.identities();
    String sessionFolder = remoteSessionFolder;
    worker.execute(() -> {
      try {
        if (persistent) {
          JSONObject result = current.maintenance(maintenanceScript(), Json.obj(
              "action", "restart", "command", command, "identities", identities,
              "sessionFolder", sessionFolder));
          if (result.has("error")) throw new java.io.IOException(result.optString("error"));
        }
        main.post(() -> {
          if (g != generation) return;
          Profile target = profile;
          String previousThread = threadId.isEmpty() ? target.lastThread : threadId;
          String draft = unsentText;
          String savedDraft = draftText, savedModel = model, savedEffort = reasoningEffort, savedProvider = modelProvider;
          List<String> savedImages = new ArrayList<>(draftImages);
          List<FileAttachment> savedFiles = new ArrayList<>(draftFiles);
          Map<String, android.graphics.Bitmap> savedPreviews = new HashMap<>(draftImagePreviews);
          disconnect();
          state = "正在重启远端 Codex…"; changed();
          int disconnectedGeneration = generation;
          main.postDelayed(() -> {
            if (generation != disconnectedGeneration || connected || connecting) return;
            connect(target); reconnectThread = previousThread; unsentText = draft;
            resumeDraftThread = previousThread;
            draftText = savedDraft; model = savedModel; reasoningEffort = savedEffort; modelProvider = savedProvider;
            draftImages.addAll(savedImages); draftImagePreviews.putAll(savedPreviews); draftFiles.addAll(savedFiles);
          }, persistent ? 1200 : 0);
        });
      } catch (Exception e) {
        main.post(() -> {
          if (g != generation) return;
          restartingRemote = false;
          expected.error = "重启未执行：" + message(e); changed();
        });
      }
    });
  }

  public void refreshModels() {
    if (!connected || rpc == null || modelsLoading) return;
    int owner = quotas.revision;
    modelsLoading = true;
    modelsStatus = "正在刷新模型…";
    changed();
    loadModelCatalog("", (refreshed, failure) -> {
      if (owner != quotas.revision) return;
      modelsLoading = false;
      if (failure == null) {
        models = refreshed;
        serviceTierProtocol |= ServiceTierOptions.hasProtocolMetadata(refreshed);
        modelsStatus = models.length() == 0 ? "远端未返回可选模型，可使用远端默认" : "已同步远端模型";
      } else modelsStatus = "刷新失败，保留上次列表：" + message(failure);
      changed();
    });
  }

  void loadModelCatalog(String provider, java.util.function.BiConsumer<JSONArray, Throwable> complete) {
    final RpcClient client = rpc;
    final int g = generation;
    if (client == null) { complete.accept(null, new java.io.IOException("SSH 未连接")); return; }
    worker.execute(() -> {
      try {
        JSONArray refreshed = ModelCatalog.load(params -> {
          if (g != generation) throw new java.io.IOException("连接已切换");
          if (!provider.isEmpty()) params.put("modelProvider", provider);
          return client.request("model/list", params).get(35, TimeUnit.SECONDS);
        });
        main.post(() -> { if (g == generation && client == rpc) complete.accept(refreshed, null); });
      } catch (Exception e) {
        main.post(() -> { if (g == generation && client == rpc) complete.accept(null, e); });
      }
    });
  }

  public void refreshModelSettings() {
    if (!connected || rpc == null) return;
    protectRemoteDiagnostics();
    String cwd = currentProject();
    if (modelSettingsLoading && modelSettings.cwd.equals(cwd)) return;
    final RpcClient client = rpc; final int g = generation, revision = ++settingsRevision;
    modelSettingsLoading = true;
    // Keep the last usable snapshot while refreshing the same project.
    if (!modelSettings.cwd.equals(cwd)) { modelSettings = new ModelSettings(); modelSettings.cwd = cwd; }
    changed();
    worker.execute(() -> {
      ModelSettings refreshed = ModelSettings.load(request -> {
        if (g != generation || client != rpc) throw new java.io.IOException("连接已切换");
        return client.request(request.getString("method"), request.getJSONObject("params")).get(20, TimeUnit.SECONDS);
      }, cwd);
      main.post(() -> {
        if (g != generation || client != rpc || revision != settingsRevision) return;
        refreshed.retainMissing(modelSettings);
        modelSettings = refreshed; modelSettingsLoading = false; changed();
      });
    });
  }

  private String tierPreferenceKey(String id) { return preferences.key(id); }
  void saveServiceTier() { preferences.saveServiceTier(); }
  void restoreServiceTier(ConversationState state, String id) { preferences.restoreServiceTier(state, id); }

  JSONArray modelsFor(String provider) { return provider.isEmpty() || !providers.supported ? models : providers.models(provider).data; }

  JSONObject selectedModel(String selection) { return selectedModel(selection, modelProvider); }

  JSONObject selectedModel(String selection, String provider) {
    JSONArray models = modelsFor(provider);
    String id = selection;
    if (providers.supported && !provider.isEmpty() && id.isEmpty()) {
      if (!threadId.isEmpty() && provider.equals(modelProvider)) id = effectiveModel;
      return ServiceTierOptions.model(models, id);
    }
    if (id.isEmpty()) {
      if (!threadId.isEmpty() && !effectiveModel.isEmpty()) id = effectiveModel;
      else if (modelSettings.configKnown && modelSettings.cwd.equals(currentProject())) {
        id = reasoningEffort.isEmpty() && !modelSettings.managedModel.isEmpty() ? modelSettings.managedModel : modelSettings.model;
        if (id.isEmpty()) for (int i = 0; i < models.length(); i++) {
          JSONObject entry = models.optJSONObject(i);
          if (entry != null && entry.optBoolean("isDefault")) { id = ModelOptions.id(entry); break; }
        }
      }
    }
    return ServiceTierOptions.model(models, id);
  }

  boolean supportsServiceTier() { return supportsServiceTier(modelProvider); }

  boolean supportsServiceTier(String provider) {
    return ((provider.isEmpty() || !providers.supported) && serviceTierProtocol) || ServiceTierOptions.hasProtocolMetadata(modelsFor(provider));
  }

  boolean speedSelectionEnabled() {
    return modelSettings.cwd.equals(currentProject()) ? modelSettings.fastEnabled : modelSettings.globalFastEnabled;
  }

  String defaultServiceTier(JSONObject selected) {
    String tier = inheritedTierKnown ? inheritedServiceTier : "";
    if (!inheritedTierKnown && (modelProvider.isEmpty() || !providers.supported) && modelSettings.configKnown && modelSettings.cwd.equals(currentProject())) tier = modelSettings.tier;
    if (!inheritedTierKnown && tier.isEmpty() && selected != null && !selected.isNull("defaultServiceTier"))
      tier = selected.optString("defaultServiceTier");
    if (tier.isEmpty() || tier.equals(ServiceTierOptions.STANDARD)) return ServiceTierOptions.STANDARD;
    if (ServiceTierOptions.hasMetadata(selected)
        && ServiceTierOptions.supportedId(selected, tier).isEmpty())
      return ServiceTierOptions.STANDARD;
    return !ServiceTierOptions.hasMetadata(selected) ? tier : ServiceTierOptions.supportedId(selected, tier);
  }

  void chooseServiceTier(String choice) { serviceTier = choice; saveServiceTier(); changed(); }

  String serviceTierSummary() {
    JSONObject selected = selectedModel(model);
    String tier = serviceTier.isEmpty() ? (!tierOverrideApplied && !effectiveServiceTier.isEmpty() ? effectiveServiceTier : defaultServiceTier(selected)) : serviceTier;
    return serviceTier.isEmpty() && tier.equals(ServiceTierOptions.STANDARD) ? "" : ServiceTierOptions.label(tier, selected);
  }

  boolean validateServiceTier() {
    if (serviceTier.isEmpty()) return true;
    if (serviceTier.equals(ServiceTierOptions.STANDARD) && supportsServiceTier()) return true;
    JSONObject selected = selectedModel(model);
    if (!supportsServiceTier() || !modelSettings.allowed(serviceTier, currentProject()) || selected == null
        || ServiceTierOptions.supportedId(selected, serviceTier).isEmpty()) {
      error = "当前远端模型未提供所选速度档位，请在模型面板重新选择"; changed(); return false;
    }
    return true;
  }

  String requestedServiceTier() {
    if (serviceTier.isEmpty()) return defaultServiceTier(selectedModel(model));
    if (serviceTier.equals(ServiceTierOptions.STANDARD)) return serviceTier;
    return ServiceTierOptions.supportedId(selectedModel(model), serviceTier);
  }

  boolean shouldSendServiceTier() {
    if (!supportsServiceTier()) return false;
    if (!serviceTier.isEmpty() || tierOverrideApplied) return true;
    JSONObject selected = selectedModel(model);
    // A model change must not carry an inherited Fast tier onto a model which explicitly lacks it.
    return !model.isEmpty() && !model.equals(effectiveModel) && !effectiveServiceTier.isEmpty()
        && !effectiveServiceTier.equals(ServiceTierOptions.STANDARD) && ServiceTierOptions.hasMetadata(selected)
        && ServiceTierOptions.supportedId(selected, effectiveServiceTier).isEmpty();
  }

  private void failConnection(Throwable e, SshTransport t) {
    String detail = t == null ? "" : t.diagnostic();
    int exit = t == null ? -1 : t.exitStatus();
    ConnectionFailure.StreamEnd end = t == null ? ConnectionFailure.StreamEnd.UNKNOWN : t.streamEnd(exit);
    DiagnosticText failure = connectionRecovery.withNetworkContext(DiagnosticText.connection(e, t == null ? "初始化远端程序" : t.phase(), exit,
        detail, connected, t != null && t.isHosted(), end));
    connectionRecovery.lost(!ConnectionFailure.upstreamForbidden(detail), end, failure);
  }

  public void trust(boolean accept) {
    if (trustAnswer != null) trustAnswer.complete(accept);
    trustHost = "";
    changed();
  }

  public void disconnect() {
    connectionRecovery.cancel();
    connectionRecovery.stopService();
    clearConnection();
  }

  void clearConnection() {
    modelRefresh.stop();
    providers.clear();
    threadDirectory.providerFilter = null;
    providerAttempt = null; providerConfig = null;
    runtime = new ConversationRuntime(); historyState = new ConversationHistory.State();
    questionUi = new QuestionUiState();
    forcedApprovalState = new ForcedApprovalController.State();
    journalPolling.clear();
    recoveringThreads.clear();
    statusPolling.clear();
    statusRevision++;
    pendingImagePreview = null;
    imageUploadIndex = imageUploadCount = 0;
    generation++;
    approvalTokens.clear();
    answering.clear();
    readPolling = false;
    replaying = false;
    turns.clearReady();
    restoreQueue.clear(); restoringThread=""; pendingNavigation=""; replayThread="";
    clearThreadLoading(); loadingStage=""; preparedThread=null;
    conversationStore.clear();
    remoteRunning = false;
    reconnectThread = "";
    resumeDraftThread = "";
    resumeAfterReconnect = false;
    loadedThreads.clear();
    lastMcpLogin = null; usage.clear();
    attaching = false; attachingFiles = false;
    if (trustAnswer != null) trustAnswer.complete(false);
    trustAnswer = null;
    trustHost = "";
    RpcClient old = rpc;
    rpc = null;
    modelsLoading = false;
    modelsStatus = "";
    modelSettingsLoading = false; settingsRevision++;
    remoteVersion = new RemoteVersion();
    restartingRemote = false;
    remoteSessionFolder = "";
    SshTransport t = transport;
    transport = null;
    if (old != null || t != null)
      worker.execute(
          () -> {
            if (old != null) old.close();
            if (t != null) t.close();
          });
    connected = false;
    connecting = false;
    steering = false;
    busy = false;
    stopping = false;
    turnId = "";
    state = "未连接";
    approvals.clear();
    changed();
  }

  public void clearError() {
    error = "";
    main.removeCallbacks(hideError);
    changed();
  }

  private static String message(Throwable e) {
    return ConnectionFailure.reason(e);
  }

  void request(
      String method, JSONObject params, java.util.function.Consumer<JSONObject> success) {
    request(method,params,success,null);
  }
  void request(String method,JSONObject params,java.util.function.Consumer<JSONObject> success,java.util.function.Consumer<Throwable> failure) {
    request(method,params,success,failure,false);
  }

  void requestQuiet(String method,JSONObject params,java.util.function.Consumer<JSONObject> success,java.util.function.Consumer<Throwable> failure) {
    request(method,params,success,failure,true);
  }

  private void request(String method,JSONObject params,java.util.function.Consumer<JSONObject> success,java.util.function.Consumer<Throwable> failure, boolean quiet) {
    RpcClient c = rpc;
    if (c == null) {
      if(failure!=null)failure.accept(new java.io.IOException("SSH 未连接"));
      if (quiet) return;
      if (method.equals("thread/resume")
          || method.equals("thread/read")
          || method.equals("thread/start")
          || method.startsWith("turn/")) busy = false;
      if((method.equals("thread/resume") || method.equals("thread/read")) && !loadingThread.isEmpty() && loadingThread.equals(params.optString("threadId",threadId)))clearThreadLoading();
      error = "请先连接 SSH 主机";
      changed();
      return;
    }
    int g = generation;
    String requestThread = params.optString("threadId", threadId);
    Object historyRead = resumes.historyRequest(method, requestThread);
    boolean threadRequest = method.startsWith("thread/") && !method.equals("thread/list")
        || method.startsWith("turn/");
    ProviderThreadCatalog catalog = providers.threadCatalog(method, params, transport);
    boolean pagedHistory = history.supported();
    worker.execute(
        () ->
            ProviderThreadCatalog.request(catalog, c, method, params, pagedHistory, () -> g == generation && resumes.accepts(historyRead),
                    (r, failureCause) -> {
                        if (g != generation || !resumes.accepts(historyRead)) return;
                        ThreadSnapshot snapshot=failureCause==null && (method.equals("thread/resume") || method.equals("thread/fork") || (method.equals("thread/read") && params.optBoolean("includeTurns"))) ? new ThreadSnapshot(r) : null;
                        Throwable e=failureCause!=null?failureCause:snapshot==null?null:snapshot.failure;
                        main.post(
                            () -> {
                              if (g != generation || !resumes.accepts(historyRead)) return;
                              ThreadSnapshot previous=preparedThread;preparedThread=snapshot;
                              try {
                              Runnable completion = () -> {
                              if (e != null) {
                                if(failure!=null)failure.accept(e);
                                if (quiet || method.startsWith("modelProvider/") && failure != null) return;
                                if (method.equals("turn/steer")) {
                                  steering = false;
                                  reportFailure(method, params, e);
                                  drainQueuedMessage();
                                  return; // A rejected steer does not stop the active turn.
                                }
                                if (ConnectionFailure.isWriterConflict(e)) {
                                  readOnly = true;
                                  loadedThreads.remove(requestThread);
                                  if (requestThread.equals(loadingThread)) {
                                    loadingResuming = false;
                                    loadingStage = "正在获取对话历史…";
                                  }
                                  reportFailure(method, params, e);
                                  resumes.readOrReconnectWriter(requestThread, !restoringThread.isEmpty());
                                  return;
                                }
                                if (method.equals("initialize")) {
                                  failConnection(e, transport);
                                  return;
                                } else if (method.startsWith("turn/")
                                    || method.equals("thread/start")
                                    || method.equals("thread/resume")
                                    || method.equals("thread/read")) {
                                  busy = false;
                                  stopping = false;
                                }
                                if ((method.equals("thread/resume") || method.equals("thread/read"))
                                    && !requestThread.isEmpty() && (requestThread.equals(loadingThread) || requestThread.equals(restoringThread))) {
                                  if (requestThread.equals(loadingThread)) clearThreadLoading();
                                  if (requestThread.equals(restoringThread)) restoringThread="";
                                  main.post(this::restoreNext);
                                }
                                reportFailure(method, params, e);
                              } else success.accept(r);
                              };
                              if (threadRequest) inConversation(requestThread, completion); else completion.run();
                              } finally {preparedThread=previous;}
                            });
                    }));
  }

  public void refreshThreads(boolean more) { threadDirectory.refresh(more); }

  final UsageController quotas = new UsageController(this);
  public void refreshUsage() { quotas.refresh(); }

  public String currentProject() {
    return !threadId.isEmpty() ? threadCwd : profile == null ? "" : profile.cwd;
  }

  void resumeHostedWriter() { resumeAfterReconnect = true; }

  public void reconnectAndResume() { reconnect(true, false); }

  private void reconnect(boolean resume, boolean automatic) {
    if (profile == null || connecting || attaching || busy) return;
    String id = threadId.isEmpty() && modelProvider.isEmpty() ? profile.lastThread : threadId;
    checkpoint();
    ConversationState draft = conversationStore.get(threadId);
    connect(profile, id, automatic, draft);
    resumeAfterReconnect = resume && !id.isEmpty();
  }

  private void releaseThread(String id) {
    if (id.isEmpty() || !loadedThreads.remove(id) || !connected) return;
    request("thread/unsubscribe", Json.obj("threadId", id), r -> {});
  }

  public void newChat() {
    if (!canSwitchConversation()) return;
    select("");
    if (!modelProvider.isEmpty()) {
      modelProvider = "";
      model = reasoningEffort = serviceTier = inheritedServiceTier = effectiveServiceTier = effectiveModel = "";
      inheritedTierKnown = tierOverrideApplied = false;
    }
    busy=false; stopping=false; steering=false; replaying=false;
    approvals.clear();
    draftImages.clear();
    draftFiles.clear();
    draftImagePreviews.clear();
    attaching = false; attachingFiles = false;
    threadId = "";
    threadTitle = "";
    runtime = new ConversationRuntime(); historyState = new ConversationHistory.State();
    contextUsage = new ContextUsage();
    threadCwd = "";
    journalPath="";journal=new ConversationJournal();effectivePermissionMode=PermissionMode.INHERIT;interactions=new InteractionHistory();savedInteractionRevision=0;
    readOnly = false;
    remoteRunning = false;
    turnId = "";
    items.clear();
    error = "";
    unsentText = ""; draftText="";
    changed();
  }

  public void resume(String id) {
    if (id.isEmpty()) return;
    if (!canSwitchConversation()) {
      if (id.equals(threadId) && canResumeCurrentThread()) requestResume(id);
      return;
    }
    checkpoint();
    boolean cached = conversationStore.contains(id) && loadedThreads.contains(id);
    select(id);
    if (cached || runtime.archived || !runtime.activity.directInput) { changed(); return; }
    loadingThread = id;
    requestResume(id);
  }

  private void requestResume(String id) {
    boolean replacingHistory = resumes.finishHistory();
    error = ""; busy = true; loadingResuming = true; loadingStage = "正在接续对话…"; changed();
    resumes.request(id, replacingHistory, r -> applyThread(r, id, false));
  }

  void readThread(String id) {
    request(
        "thread/read",
        Json.obj("threadId", id, "includeTurns", true),
        r -> applyThread(r, id, true));
  }

  private static String nonempty(JSONObject object, String key) {
    return object.isNull(key) ? "" : object.optString(key, "").trim();
  }

  String restoredTitle(JSONObject thread, String id, String previous) {
    String name = nonempty(thread, "name");
    if (!name.isEmpty()) return name;
    if (!previous.trim().isEmpty()) return previous;
    String preview = nonempty(thread, "preview");
    for (int i = 0; i < threads.length(); i++) {
      JSONObject listed = threads.optJSONObject(i);
      if (listed == null || !id.equals(listed.optString("id"))) continue;
      name = nonempty(listed, "name");
      if (!name.isEmpty()) return name;
      if (preview.isEmpty()) preview = nonempty(listed, "preview");
    }
    return preview;
  }

  private void restoreTitleFromMessages() {
    if (!threadTitle.trim().isEmpty()) return;
    for (ChatItem item : items) if (item.user() && !item.text.trim().isEmpty()) {
      String title = item.text.replaceAll("\\s+", " ").trim();
      threadTitle = title.substring(0, Math.min(title.length(), 120));
      return;
    }
  }

  private void historicalError(String turn, String message) {
    if (message.trim().isEmpty()) return;
    String id = "historical-error-" + (turn.isEmpty() ? message : turn);
    ChatItem item = find(id);
    if (item == null) { item = new ChatItem(id, "historicalError", "历史任务错误"); items.add(item); }
    item.detail = message;
    item.status = "failed";
  }

  void applyThread(JSONObject r, String id, boolean readonly) {
    ThreadSnapshot snapshot=preparedThread!=null && preparedThread.response==r ? preparedThread : new ThreadSnapshot(r);
    JSONObject thread = Json.object(r, "thread");
    for (int n = 0; n < threads.length(); n++) {
      JSONObject listed = threads.optJSONObject(n);
      if (listed != null && listed.optString("id").equals(id) && thread.has("status"))
        try { listed.put("status", thread.opt("status")); } catch (JSONException ignored) {}
    }
    if (!id.equals(threadId) && !id.equals(resumeDraftThread)) {
      draftImages.clear();
      draftFiles.clear();
      draftImagePreviews.clear();
    }
    resumeDraftThread = "";
    if (!id.equals(threadId)) select(id);
    history.apply(r);
    if (r.optBoolean("remoteReplay")) runtime.completedTurns.clear();
    runtime.activity.snapshot(r);
    readonly |= !runtime.activity.directInput;
    String provider = ProviderCatalog.threadProvider(r);
    if (!provider.isEmpty()) modelProvider = provider;
    if (!readonly && r.has("model") && !r.isNull("model")) model = r.optString("model");
    if (!readonly && r.has("model") && !r.isNull("model")) effectiveModel = r.optString("model");
    if (!readonly && r.has("serviceTier")) {
      serviceTierProtocol = true;
      // remoteReplay is a historical baseline; it must not replace a saved choice/base.
      if (!r.optBoolean("remoteReplay") || r.optBoolean("remoteConfigCurrent") || effectiveServiceTier.isEmpty())
        effectiveServiceTier = r.isNull("serviceTier") ? ServiceTierOptions.STANDARD : r.optString("serviceTier");
      if (!inheritedTierKnown && serviceTier.isEmpty() && !tierOverrideApplied) {
        inheritedServiceTier = effectiveServiceTier; inheritedTierKnown = true; saveServiceTier();
      }
    }
    if (!readonly && r.has("reasoningEffort")) reasoningEffort = r.isNull("reasoningEffort") ? "" : r.optString("reasoningEffort");
    PermissionMode remotePermission=PermissionMode.fromRemote(r.opt("approvalPolicy"),r.optJSONObject("sandbox"),r.optString("approvalsReviewer"));
    if(remotePermission!=null && (!r.optBoolean("remoteReplay") || journal.context==null))effectivePermissionMode=remotePermission;
    String path=thread.optString("path");
    if(path.startsWith("/") && !path.equals(journalPath)){journalPath=path;journal=new ConversationJournal();}
    this.readOnly = readonly;
    remoteRunning = Json.object(thread, "status").optString("type").equals("active");
    threadId = thread.optString("id", id);
    if (!readonly) loadedThreads.add(threadId);
    else loadedThreads.remove(threadId);
    recoveringThreads.remove(threadId);
    threadTitle = restoredTitle(thread, threadId, threadTitle);
    Map<String, ChatItem> knownReasoning = new HashMap<>();
    for (ChatItem item : items)
      if (item.type.equals("reasoning") && !item.detail.trim().isEmpty()) knownReasoning.put(item.id, item);
    items.clear();
    if (!remoteRunning) clearServerRequests();
    busy = false;
    turnId = "";
    JSONArray turns = thread.optJSONArray("turns");
    if (turns != null)
      for (int i = 0; i < turns.length(); i++) {
        JSONObject turn = turns.optJSONObject(i);
        if (turn == null) continue;
        if (!turn.optString("status").equals("inProgress") && !turn.isNull("status")) runtime.rememberCompleted(turn.optString("id"));
        for (ChatItem incoming : snapshot.turns.get(i)) {
          if (incoming.type.equals("reasoning")) {
            preserveReasoning(incoming, knownReasoning.get(incoming.id));
            if (incoming.status.isEmpty()) incoming.status =
                i == turns.length() - 1 && turn.optString("status").equals("inProgress")
                    && (thread.optJSONObject("status") == null || remoteRunning) ? "inProgress" : "completed";
          }
          items.add(incoming);
        }
        if (turn.optJSONObject("error") != null)
          historicalError(turn.optString("id"), Json.object(turn, "error").optString("message"));
        if (!readonly && i == turns.length() - 1
            && turn.optString("status").equals("inProgress")
            && (thread.optJSONObject("status") == null
                || Json.object(thread, "status").optString("type").equals("active"))) {
          busy = true;
          turnId = turn.optString("id");
        }
      }
    saveInteractions();
    providers.ensure(modelProvider);
    restoreTitleFromMessages();
    if (!readonly && Json.object(thread, "status").optString("type").equals("active")) busy = true;
    main.post(this::pollConversationJournals);
    stopping = false;
    state = busy ? "正在处理…" : "已连接";
    String cwd = thread.optString("cwd");
    if (!cwd.startsWith("/")) cwd = r.optString("cwd");
    threadCwd = cwd.startsWith("/") ? cwd : "";
    if (cwd.startsWith("/")) {
      profile.cwd = cwd;
      profile.projects.add(cwd);
    }
    if (!conversationStore.isScoped()) { profile.lastThread = threadId; save(); }
    if (!busy) runtime.activity.end(); else runtime.activity.begin(turnId);
    if (quotas.scoped() && !readonly) refreshUsage();
    if (r.optBoolean("remoteReplay")) {
      // Acknowledge only after the baseline has been applied on the UI thread.
      // This prevents a very fast RPC response from racing event delivery.
      replaying = true; replayThread=threadId;
      RpcClient current = rpc;
      int g = generation;
      String restoreThread = threadId;
      worker.execute(() -> {
        try { current.notify("remote/replay", Json.obj("threadId", restoreThread)); }
        catch (Exception e) { main.post(() -> { if (g == generation) failConnection(e, transport); }); }
      });
    } else if (id.equals(loadingThread)) {
      clearThreadLoading();
      if (id.equals(restoringThread)) restoringThread="";
      main.post(this::restoreNext);
    }
    changed();
  }

  SshTransport currentTransport() { return transport; }
  void executeBackground(Runnable action) { worker.execute(action); }

  void protectRemoteDiagnostics() { SshTransport current = transport; if (current != null) current.protectDiagnostics(); }
  boolean isRestartingRemote() { return restartingRemote; }
  void rememberLoadedThread() { loadedThreads.add(threadId); }
  void noteServiceTierProtocol() { serviceTierProtocol = true; }

  public boolean send(String text) { return turns.send(text); }
  public String queuedMessage() { return turns.queuedMessage(); }
  public boolean queueMessage(String text) { return turns.queueMessage(text, false); }
  public boolean queueMessage(String text, boolean includeAttachments) { return turns.queueMessage(text, includeAttachments); }
  public void cancelQueuedMessage() { turns.cancelQueuedMessage(); }
  public void sendQueuedMessage() { turns.sendQueuedMessage(); }
  int remainingImages() { return turns.remainingImages(); }
  int remainingFiles() { return turns.remainingFiles(); }
  public boolean canSteer() { return turns.canSteer(); }
  public boolean steer(String text) { return turns.steer(text); }
  void drainQueuedMessage() { turns.drain(); }

  public void attachImage(android.net.Uri uri) { attachments.attachImage(uri); }
  public void attachImages(List<android.net.Uri> selected) { attachments.attachImages(selected); }
  public void attachFiles(List<android.net.Uri> selected) { attachments.attachFiles(selected); }
  boolean canAttach() { return attachments.canAttach(); }
  String attachmentUnavailable() { return attachments.attachmentUnavailable(); }
  public void readMedia(String source, java.io.OutputStream out, long limit) throws Exception {
    attachments.readMedia(source, out, limit);
  }
  public void readMedia(String source, java.io.OutputStream out, long limit, java.util.function.BooleanSupplier active) throws Exception {
    attachments.readMedia(source, out, limit, active);
  }

  public void browseDirectory(String path, java.util.function.Consumer<RemoteDirectory> success,
      java.util.function.Consumer<String> failure) { directories.browseDirectory(path, success, failure); }

  public void createProject(String parent, String name, java.util.function.Consumer<RemoteDirectory> success,
      java.util.function.Consumer<String> failure) { directories.createProject(parent, name, success, failure); }

  public boolean useProject(String path) {
    if (profile == null || !canSwitchConversation()) {
      error = "请先连接主机，并等待当前操作结束";
      changed();
      return false;
    }
    if (!path.startsWith("/") || path.indexOf('\0') >= 0) return false;
    profile.cwd = path;
    profile.projects.add(path);
    newChat();
    save();
    return true;
  }

  public void interrupt() {
    if (replaying) return;
    if (!busy || readOnly) return;
    stopping = true;
    state = "正在停止…";
    changed();
    if (!turnId.isEmpty())
      request("turn/interrupt", Json.obj("threadId", threadId, "turnId", turnId), r -> {});
  }

  String notificationApprovalToken(JSONObject request) {
    return approvalTokens.computeIfAbsent(request, ignored -> UUID.randomUUID().toString());
  }

  boolean isAnswering(JSONObject request) { return answering.contains(request); }

  void answerNotification(String token, String decision) {
    if (!connected) return;
    for (JSONObject request : allApprovals()) {
      if (token.equals(approvalTokens.get(request)) && ServerInteraction.automatic(request)) {
        answer(request, Json.obj("decision", decision));
        return;
      }
    }
  }

  public void answer(JSONObject req, JSONObject result) {
    if (LiveStatusNotifications.isApproval(req) && !ServerInteraction.decisionAllowed(req, result.optString("decision"))) return;
    String target = Json.object(req, "params").optString("threadId", threadId);
    if (!target.equals(threadId)) { inConversation(target, () -> answer(req, result)); return; }
    if(ConversationJournal.savedQuestion(req)) {answerSavedQuestion(req,result);return;}
    RpcClient c = rpc;
    if (replaying || c == null || !approvals.contains(req) || !answering.add(req)) return;
    changed();
    int g = generation;
    worker.execute(
        () -> {
          try {
            c.respond(req.opt("id"), result);
            main.post(
                () -> {
                  if (g == generation) {
                    answering.remove(req);
                    inConversation(target, () -> { interactions.answered(req,result);saveInteractions();approvals.remove(req);forcedApprovals.settled(req); changed(); });
                  }
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (g == generation) {
                    answering.remove(req);
                    inConversation(target, () -> { forcedApprovals.failed(req); error = message(e); changed(); });
                  }
                });
          }
        });
  }

  private void answerSavedQuestion(JSONObject req,JSONObject result) {
    if(!connected || replaying || rpc==null || !approvals.contains(req) || !answering.add(req))return;
    changed();
    java.util.function.Consumer<Throwable> failure=e->{answering.remove(req);};
    Runnable send=()->{
      if(attaching || stopping || restartingRemote || (busy && turnId.isEmpty())) {
        answering.remove(req);error="请等待当前操作完成后提交回答";changed();return;
      }
      StringBuilder text=new StringBuilder("回答上一轮的问题：\n");
      JSONArray questions=Json.object(req,"params").optJSONArray("questions");JSONObject answers=Json.object(result,"answers");
      if(questions==null){answering.remove(req);return;}
      for(int i=0;i<questions.length();i++) {
        JSONObject q=questions.optJSONObject(i);if(q==null)continue;
        JSONArray values=Json.object(answers,q.optString("id")).optJSONArray("answers");
        if(values==null || values.length()==0 || values.optString(0).trim().isEmpty()){answering.remove(req);return;}
        text.append(q.optString("question")).append('\n').append(values.optString(0)).append("\n\n");
      }
      Runnable accepted=()->{interactions.answered(req,result);saveInteractions();answering.remove(req);dismissSavedQuestion(req);};
      if(busy && !turnId.isEmpty()) {
        request("turn/steer",Json.obj("threadId",threadId,"expectedTurnId",turnId,"clientUserMessageId",UUID.randomUUID().toString(),"input",new JSONArray().put(Json.obj("type","text","text",text.toString()))),r->{accepted.run();changed();},failure);
      }else {
        if(!validateServiceTier()){answering.remove(req);return;}
        busy=true;stopping=false;state="正在提交回答…";unsentText=text.toString();
        turns.startTurn(text.toString(),Collections.emptyList(),accepted,failure);
      }
    };
    if (!runtime.activity.directInput || runtime.archived) { answering.remove(req); changed(); return; }
    if(readOnly)request("thread/resume",Json.obj("threadId",threadId),r->{applyThread(r,threadId,false);send.run();},failure);
    else send.run();
  }

  public void rejectUnsupported(JSONObject req) {
    RpcClient c = rpc;
    if (c != null)
      worker.execute(
          () -> {
            try {
              c.unsupported(req.opt("id"));
            } catch (Exception ignored) {
            }
          });
  }

  private ChatItem find(String id) {
    for (ChatItem m : items) if (m.id.equals(id)) return m;
    return null;
  }

  private void preserveReasoning(ChatItem incoming, ChatItem previous) {
    if (incoming.type.equals("reasoning") && incoming.detail.trim().isEmpty()
        && previous != null && previous.type.equals("reasoning")) incoming.detail = previous.detail;
  }

  private void event(JSONObject e) {
    String incomingMethod = e.optString("method");
    if (incomingMethod.equals("thread/status/changed") || incomingMethod.equals("turn/started")
        || incomingMethod.equals("turn/completed") || incomingMethod.equals("thread/closed") || e.has("id")) statusRevision++;
    JSONObject params = Json.object(e, "params");
    String id = params.optString("threadId");
    if (incomingMethod.equals("mcpServer/oauthLogin/completed")) { lastMcpLogin = params; changed(); return; }
    if (incomingMethod.equals("thread/name/updated")) {
      threadDirectory.onNameUpdated(params);
      return;
    }
    if (e.optString("method").equals("thread/status/changed")) {
      for (int i=0;i<threads.length();i++) {
        JSONObject listed=threads.optJSONObject(i);
        if (listed != null && listed.optString("id").equals(id))
          try { listed.put("status", params.opt("status")); } catch (JSONException ignored) {}
      }
    }
    if (e.optString("method").startsWith("remote/replay") && id.isEmpty()) id=replayThread.isEmpty() ? restoringThread : replayThread;
    if (e.optString("method").equals("serverRequest/resolved") && id.isEmpty()) {
      for (JSONObject req : allApprovals()) if (String.valueOf(req.opt("id")).equals(String.valueOf(params.opt("requestId")))) {
        id=Json.object(req,"params").optString("threadId"); break;
      }
    }
    if (!id.isEmpty() && !id.equals(threadId)) {
      if (conversationStore.contains(id) || e.has("id") || e.optString("method").equals("thread/status/changed")) inConversation(id, () -> applyEvent(e));
      return;
    }
    applyEvent(e);
  }

  private void applyEvent(JSONObject e) {
    String method = e.optString("method");
    JSONObject p = Json.object(e, "params");
    if (method.equals("remote/replayStarted")) {
      replaying = true; replayThread = threadId; changed(); return;
    }
    if (method.equals("remote/replayCompleted")) {
      replaying = false;
      if (threadId.equals(replayThread)) replayThread="";
      if (threadId.equals(loadingThread)) clearThreadLoading();
      changed();
      refreshOtherLegacyThreads(threadId);
      if (threadId.equals(restoringThread)) restoringThread="";
      main.post(this::restoreNext);
      return;
    }
    if (method.equals("account/updated")) {
      if (connected && !replaying) {
        settingsRevision++; modelSettingsLoading = false; modelsLoading = false;
        quotas.accountChanged();
      }
      return;
    }
    if (method.equals("account/rateLimits/updated")) {
      usage.update(p, false);
      changed();
      return;
    }
    if (!e.has("id") && (method.equals("thread/archived") || method.equals("thread/unarchived"))) {
      ThreadActions.archived(this, method.equals("thread/archived"));
      if (!replaying) refreshThreads(false);
      return;
    }
    if (!e.has("id") && (runtime.update(method,p) || runtime.activity.event(this, method, p))) { changed(); return; }
    if (method.equals("thread/tokenUsage/updated")) {
      contextUsage.update(p);
      changed();
      return;
    }
    // Older hosts replay journal events without per-event metadata. The replay
    // barrier also covers journal tails from other conversations on this socket.
    boolean historical = replaying || !replayThread.isEmpty();
    String eventThread = p.optString("threadId");
    String streamedType = ChatItem.streamedType(method);
    if (method.equals("thread/status/changed")) {
      for (int n = 0; n < threads.length(); n++) {
        JSONObject listed = threads.optJSONObject(n);
        if (listed != null && listed.optString("id").equals(eventThread))
          try { listed.put("status", p.opt("status")); } catch (JSONException ignored) {}
      }
    }
    if (method.equals("thread/closed")
        || (method.equals("thread/status/changed") && Json.object(p, "status").optString("type").equals("notLoaded"))) {
      loadedThreads.remove(eventThread);
      if (eventThread.equals(threadId)) {
        busy = false;
        stopping = false;
        turnId = "";
        readOnly = true;
        remoteRunning = false;
        clearServerRequests();
        runtime.activity.end(); approvals.removeIf(ServerInteraction::standalone);
        state = "线程已释放，请接续";
        changed();
      }
      return;
    }
    if (e.has("id")) {
      if (ServerInteraction.supported(e)) {
        forcedApprovals.observe(e, historical);
        approvals.removeIf(a -> String.valueOf(a.opt("id")).equals(String.valueOf(e.opt("id"))));
        approvals.add(e);
        interactions.question(e);saveInteractions();
        if (!ServerInteraction.standalone(e)) { remoteRunning = true; if (!readOnly) busy = true; }
        if (!p.isNull("turnId")) turnId = p.optString("turnId");
        changed();
      } else {
        rejectUnsupported(e);
        error = "远端请求暂不支持：" + method;
        changed();
      }
      return;
    }
    if (method.equals("serverRequest/resolved")) {
      Object id = p.opt("requestId");
      approvals.removeIf(a -> {if(!String.valueOf(a.opt("id")).equals(String.valueOf(id)))return false;interactions.status(a,"resolved");return true;});saveInteractions();
      changed();
      return;
    }
    if (p.has("threadId") && !p.optString("threadId").equals(threadId)) return;
    if (method.equals("thread/status/changed"))
      remoteRunning = Json.object(p, "status").optString("type").equals("active");
    if (method.equals("thread/status/changed")) {
      String type = Json.object(p, "status").optString("type");
      if (type.equals("active") && !readOnly) busy = true;
      else if (type.equals("idle") || type.equals("systemError")) {
        busy = false;
        stopping = false;
        turnId = "";
        runtime.activity.end(); clearServerRequests();
        state = "已连接";
      }
    } else if (method.equals("turn/started") && !readOnly) {
      if (runtime.completedTurns.contains(Json.object(p,"turn").optString("id"))) return;
      for(JSONObject req:new ArrayList<>(approvals))if(ConversationJournal.savedQuestion(req))dismissSavedQuestion(req);
      busy = true;
      remoteRunning = true;
      turnId = Json.object(p, "turn").optString("id");
      runtime.activity.begin(turnId);
      if (!historical) turns.providerTurnStarted(turnId);
      if (stopping) interrupt();
    } else if (method.equals("turn/completed")) {
      JSONObject turn = Json.object(p, "turn");
      if (runtime.ignoreCompletion(turnId, turn)) {
        if (!historical && turnId.isEmpty()) turns.providerTurnCompleted(turn);
        return;
      }
      runtime.activity.end();
      if (!historical && "completed".equals(Json.object(p, "turn").optString("status")))
        connectionRecovery.resetBudget();
      remoteRunning = false;
      busy = false;
      stopping = false;
      turnId = "";
      clearServerRequests();
      // Some servers deliver the final summary only in the turn snapshot.
      JSONArray completedItems = turn.optJSONArray("items");
      if (completedItems != null) for (int i = 0; i < completedItems.length(); i++) {
        JSONObject item = completedItems.optJSONObject(i);
        if (item == null || !item.optString("type").equals("reasoning")) continue;
        ChatItem incoming = ChatItem.from(item), previous = find(incoming.id);
        incoming.turnId=turn.optString("id",p.optString("turnId"));
        if(incoming.turnId.isEmpty() && previous!=null)incoming.turnId=previous.turnId;
        preserveReasoning(incoming, previous);
        incoming.status = "completed";
        if (previous == null) items.add(incoming);
        else items.set(items.indexOf(previous), incoming);
      }
      // Journal replay may complete older turns after loading an active baseline.
      if (!historical) for (ChatItem item : items)
        if (item.type.equals("reasoning") && item.status.equals("inProgress")) item.status = "completed";
      state = turn.optString("status").equals("interrupted") ? "已停止" : "已连接";
      if (turn.optJSONObject("error") != null) {
        String message = Json.object(turn, "error").optString("message");
        if (historical) historicalError(turn.optString("id"), message);
        else error = message;
      }
      if (!historical) turns.providerTurnCompleted(turn);
      if (!historical && turn.optString("status").equals("completed") && liveStatus != null && approvals.isEmpty())
        liveStatus.complete(threadId);
      if (!historical) refreshThreads(false);
      if (!historical && turn.optString("status").equals("completed") && !readOnly && !queuedMessage().isEmpty()) {
        turns.markReady();
        main.post(() -> inConversation(eventThread, this::drainQueuedMessage));
      } else turns.clearCurrentReady();
      String completedThread = threadId;
      if (!historical) main.post(() -> {
        if (!completedThread.equals(threadId))
          inConversation(completedThread, this::leaveIdleConversation);
      });
    } else if (method.equals("error")) {
      String message = Json.object(p, "error").optString("message", "远端发生错误");
      if (historical) historicalError(p.optString("turnId"), message);
      else error = message;
    } else if (method.equals("item/started") || method.equals("item/completed")) {
      ChatItem incoming = ChatItem.from(Json.object(p, "item"));
      incoming.turnId=p.optString("turnId",incoming.turnId.isEmpty()?turnId:incoming.turnId);
      if (incoming.type.equals("reasoning")) incoming.status = method.equals("item/completed") ? "completed" : "inProgress";
      if (incoming.user() && incoming.clientId.isEmpty()) unsentText = "";
      ChatItem old = find(incoming.id);
      if(old!=null && p.optString("turnId").isEmpty() && Json.object(p,"item").optString("turnId").isEmpty())incoming.turnId=old.turnId;
      if (old == null && incoming.user())
        for (ChatItem m : items)
          if (m.id.startsWith("local-") && (!incoming.clientId.isEmpty()
              ? incoming.clientId.equals(m.clientId) : m.text.equals(incoming.text) && m.images.equals(incoming.images))) {
            old = m;
            break;
          }
      if (incoming.user() && old != null && old.id.startsWith("local-")) unsentText = "";
      if (old == null) items.add(incoming);
      else {
        int i = items.indexOf(old);
        if (method.equals("item/started") && incoming.text.isEmpty()) incoming.text = old.text;
        if(incoming.phase.isEmpty())incoming.phase=old.phase;
        if(method.equals("item/started") && incoming.type.equals("fileChange") && old.type.equals("fileChange")
            && (incoming.changes==null || incoming.changes.length()==0) && old.changes!=null)
          incoming.updateFileChanges(old.changes);
        preserveReasoning(incoming, old);
        items.set(i, incoming);
      }
    } else if (method.equals("item/fileChange/patchUpdated")) {
      String id=p.optString("itemId"),eventTurn=p.optString("turnId");JSONArray changes=p.optJSONArray("changes");
      ChatItem m=id.isEmpty()?null:find(id);
      if(m==null && !id.isEmpty() && changes!=null){
        m=new ChatItem(id,"fileChange","文件更改");m.turnId=eventTurn.isEmpty()?turnId:eventTurn;m.status="inProgress";items.add(m);
      }
      if(m!=null && m.type.equals("fileChange") && changes!=null && (eventTurn.isEmpty() || m.turnId.isEmpty() || eventTurn.equals(m.turnId))
          && !m.status.equals("completed") && !m.status.equals("failed") && !m.status.equals("declined")){
        if(m.turnId.isEmpty())m.turnId=eventTurn;m.updateFileChanges(changes);
      }
    } else if (method.equals("item/reasoning/summaryPartAdded")) {
      ChatItem m = find(p.optString("itemId"));
      if (m != null && !m.detail.isEmpty() && !m.detail.endsWith("\n\n")) m.detail += "\n\n";
    } else if (!streamedType.isEmpty()) {
      String id = p.optString("itemId");
      if (id.isEmpty()) return;
      ChatItem m = find(id);
      if (m == null) {
        m = new ChatItem(id, streamedType, streamedType.equals("reasoning") ? "思考过程"
            : streamedType.equals("fileChange") ? "文件更改" : "");
        m.turnId=p.optString("turnId",turnId);
        if (streamedType.equals("reasoning") || streamedType.equals("fileChange")) m.status = "inProgress";
        items.add(m);
      }
      if (!streamedType.equals(m.type)) return;
      if (m.prose()) m.text += p.optString("delta");
      else m.detail += p.optString("delta");
    } else if (method.equals("turn/diff/updated")) {
      ChatItem d = find("diff-" + p.optString("turnId"));
      if (d == null) {
        d = new ChatItem("diff-" + p.optString("turnId"), "fileChange", "查看本轮更改");
        items.add(d);
      }
      d.turnId = p.optString("turnId");
      d.detail = p.optString("diff");
    } else if ((method.equals("warning") || method.equals("configWarning")) && !historical) {
      error = p.optString("message", p.optString("summary"));
    }
    restoreTitleFromMessages();
    changed();
  }
}
