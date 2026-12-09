package app.remotessh;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.Duration;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers="zh-rCN-w411dp-h891dp-xhdpi",shadows=RegionDecoderShadow.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MainActivityTest {
  private ActivityController<MainActivity> controller;
  private MainActivity activity;

  @Before
  public void open() {
    controller = Robolectric.buildActivity(MainActivity.class).setup();
    activity = controller.get();
  }

  @After
  public void close() {
    controller.pause().stop().destroy();
  }

  private View find(View root, String label) {
    if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return root;
    if (label.contentEquals(
        root.getContentDescription() == null ? "" : root.getContentDescription())) return root;
    if (root instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
        View v = find(((ViewGroup) root).getChildAt(i), label);
        if (v != null) return v;
      }
    return null;
  }

  private View content() {
    return activity.findViewById(android.R.id.content);
  }

  private ContextRingView contextRing(View root) {
    if (root instanceof ContextRingView) return (ContextRingView) root;
    if (root instanceof ViewGroup) for (int i=0;i<((ViewGroup)root).getChildCount();i++) {
      ContextRingView found=contextRing(((ViewGroup)root).getChildAt(i));if(found!=null)return found;
    }
    return null;
  }

  private void capture(String name) throws Exception {
    captureView(content(), name);
  }

  private void captureView(View v, String name) throws Exception {
    int width = activity.getResources().getDisplayMetrics().widthPixels;
    int height = activity.getResources().getDisplayMetrics().heightPixels;
    v.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    v.layout(0, 0, width, height);
    captureLaidOutView(v, name);
  }

  private void captureLaidOutView(View v, String name) throws Exception {
    Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
    v.draw(new Canvas(b));
    File directory = new File("build/screenshots");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    try (FileOutputStream out = new FileOutputStream(new File(directory, name + ".png"))) {
      assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, out));
    }
  }

  private EditText inputField(View root, String label) {
    if (root instanceof EditText && label.contentEquals(root.getContentDescription()))
      return (EditText) root;
    if (root instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
        EditText found = inputField(((ViewGroup) root).getChildAt(i), label);
        if (found != null) return found;
      }
    return null;
  }

  private void documentImagePickerAvailable() {
    android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
        .setType("image/*").addCategory(android.content.Intent.CATEGORY_OPENABLE);
    android.content.pm.ResolveInfo info = new android.content.pm.ResolveInfo();
    info.activityInfo = new android.content.pm.ActivityInfo(); info.activityInfo.packageName = "test.files";
    info.activityInfo.name = "test.files.Picker"; info.activityInfo.exported = true;
    shadowOf(activity.getPackageManager()).addResolveInfoForIntent(intent, info);
  }

  @Test public void imageSourcesOfferGalleryAppsAndMultiSelectFallback() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    documentImagePickerAvailable();
    find(content(), "添加附件").performClick();
    View sheet = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
    assertNotNull(find(sheet, "手机相册")); assertNotNull(find(sheet, "其他相册 / 图片 App"));
    assertNotNull(find(sheet, "系统选择器")); captureView(sheet, "image-source-picker");
    find(sheet, "手机相册").performClick();
    org.robolectric.shadows.ShadowActivity.IntentForResult started = shadowOf(activity).getNextStartedActivityForResult();
    assertEquals(ImagePicker.REQUEST, started.requestCode);
    assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, started.intent.getAction());
    assertTrue(started.intent.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, false));
    activity.onActivityResult(ImagePicker.REQUEST, android.app.Activity.RESULT_CANCELED, null);
    assertTrue(app.draftImages.isEmpty()); assertFalse(app.attaching);
    find(content(), "添加附件").performClick();
    assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing());
  }

  @Test public void runningAttachmentPickerOffersFilesAndImageOnlySendDoesNotStop() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.busy=true;app.threadId="run";app.turnId="turn";
    app.draftImages.add("/existing.png");app.draftFiles.add(new FileAttachment("报告.pdf","/remote/report.pdf",1000));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(find(content(),"发送引导消息"));assertNull(find(content(),"停止生成"));
    find(content(),"添加附件").performClick();View panel=org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
    assertNotNull(find(panel,"手机相册"));assertNotNull(find(panel,"选择文件"));
    android.content.pm.ResolveInfo info=new android.content.pm.ResolveInfo();info.activityInfo=new android.content.pm.ActivityInfo();
    info.activityInfo.packageName="test.documents";info.activityInfo.name="test.documents.Picker";info.activityInfo.exported=true;
    shadowOf(activity.getPackageManager()).addResolveInfoForIntent(FilePicker.documentIntent(7),info);
    captureView(panel,"attachment-source-picker");find(panel,"选择文件").performClick();
    var started=shadowOf(activity).getNextStartedActivityForResult();assertEquals(FilePicker.REQUEST,started.requestCode);
    assertEquals("*/*",started.intent.getType());assertTrue(started.intent.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE,false));
    controller.recreate();activity=controller.get();app.threadId="other";
    activity.onActivityResult(FilePicker.REQUEST,android.app.Activity.RESULT_OK,new android.content.Intent().setData(android.net.Uri.parse("content://documents/report")));
    assertFalse(app.attaching);assertEquals(1,app.draftFiles.size());
    app.threadId="run";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(),"移除图片 1").performClick();assertTrue(app.draftImages.isEmpty());
    find(content(),"移除文件 报告.pdf").performClick();assertTrue(app.draftFiles.isEmpty());
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));assertNotNull(find(content(),"停止生成"));
  }

  @Test public void multiImageResultSurvivesRotationAndRejectsChangedConversation() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile(); app.threadId = "original";
    app.draftImages.addAll(java.util.Arrays.asList("/1.png", "/2.png", "/3.png"));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); documentImagePickerAvailable();
    find(content(), "添加附件").performClick();
    find(org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView(), "系统选择器").performClick();
    controller.recreate(); activity = controller.get();
    android.content.ClipData clip = android.content.ClipData.newUri(app.getContentResolver(), "images", android.net.Uri.parse("content://album/1"));
    clip.addItem(new android.content.ClipData.Item(android.net.Uri.parse("content://album/2")));
    android.content.Intent multiple = new android.content.Intent(); multiple.setClipData(clip);
    activity.onActivityResult(ImagePicker.REQUEST, android.app.Activity.RESULT_OK, multiple);
    assertTrue("Unexpected result after rotation: " + app.error + ", thread=" + app.threadId + ", images=" + app.draftImages.size(), app.error.contains("还能添加 1 张"));
    assertEquals(3, app.draftImages.size()); assertFalse(app.attaching);
    app.error = ""; app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    documentImagePickerAvailable(); find(content(), "添加附件").performClick();
    find(org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView(), "系统选择器").performClick();
    app.threadId = "another-conversation";
    activity.onActivityResult(ImagePicker.REQUEST, android.app.Activity.RESULT_OK,
        new android.content.Intent().setData(android.net.Uri.parse("content://album/single")));
    assertEquals("", app.error); assertEquals(3, app.draftImages.size()); assertFalse(app.attaching);
  }

  @Test public void browserShowsOnlySelectedHostAndConnectsOnChipTap() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.vault.profiles.clear();
    for (int i=0;i<9;i++) {
      Profile p=new Profile(); p.name="电脑 " + i; p.projects.add("/projects/host-"+i);
      app.vault.profiles.add(p);
    }
    app.profile=app.vault.profiles.get(5); app.connected=true;
    final Profile[] clicked={null};
    RemoteBrowser browser=new RemoteBrowser(activity,app,false,new RemoteBrowser.Actions(){
      public void connect(Profile p){clicked[0]=p;}
      public void add(){} public void settings(){} public void directories(){} public void diagnostics(){} public void chat(){}
    });
    browser.show();
    android.app.Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View panel=dialog.getWindow().getDecorView();
    captureView(panel,"selected-host-browser");
    shadowOf(android.os.Looper.getMainLooper()).idle();
    assertNull(find(panel,"全部"));
    assertNotNull(find(panel,"host-5")); assertNull(find(panel,"host-0"));
    View selected=find(panel,"● 电脑 5"); assertNotNull(selected);
    HorizontalScrollView hostScroll=(HorizontalScrollView) selected.getParent().getParent();
    assertTrue(hostScroll.getScrollX()>0);
    captureView(panel,"selected-host-browser");
    find(panel,"○ 电脑 2").performClick();
    assertSame(app.vault.profiles.get(2),clicked[0]);
    browser.dismiss();
  }

  @Test
  public void runningSendOpensChoiceAndShowsCancelableQueue() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true; app.busy = true; app.threadId = "t"; app.turnId = "run";
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    EditText input = (EditText) find(content(), "消息输入框"); input.setText("下一轮补充测试");
    find(content(), "发送引导消息").performClick();
    android.app.Dialog choices = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View panel = choices.getWindow().getDecorView();
    assertNotNull(find(panel, "立即引导")); assertNotNull(find(panel, "稍后发送"));
    assertEquals("", app.queuedMessage()); assertFalse(app.steering);
    captureView(panel, "running-send-options");
    find(panel, "稍后发送").performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("下一轮补充测试", app.queuedMessage()); assertEquals("", input.getText().toString());
    assertNotNull(find(content(), "待发送 · 下一轮补充测试"));
    capture("queued-message");
    find(content(), "取消待发消息").performClick();
    assertEquals("", app.queuedMessage()); assertTrue(app.busy);
    input.setText("保留这条草稿"); find(content(), "发送引导消息").performClick();
    choices = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    app.turnId = "different-turn";
    find(choices.getWindow().getDecorView(), "立即引导").performClick();
    assertFalse(app.steering); assertEquals("保留这条草稿", input.getText().toString());
  }

  @Test
  public void conversationPreservesReadingAndResumesFollowingAfterJump() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true;
    for (int i = 0; i < 25; i++) app.items.add(new ChatItem("m" + i, "agentMessage", "消息 " + i + "\n这是流式内容"));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("scroll-initial"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    ScrollView sc = (ScrollView) find(content(), "对话消息");
    ViewGroup conversation = (ViewGroup) sc.getChildAt(0);
    assertTrue(sc.getScrollY() > 0);
    assertEquals(conversation.getHeight() - sc.getHeight() + sc.getPaddingTop() + sc.getPaddingBottom(), sc.getScrollY());
    sc.scrollTo(0, 0);
    ChatItem latest = new ChatItem("latest", "agentMessage", "最新回复\n".repeat(50));
    app.items.add(latest); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("scroll-new-item"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(0, sc.getScrollY());
    latest.text += "继续输出\n".repeat(40); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("scroll-streaming"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(0, sc.getScrollY());
    View delayedMedia = new View(activity);
    conversation.addView(delayedMedia, new LinearLayout.LayoutParams(200, 400));
    capture("scroll-late-layout"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(0, sc.getScrollY());
    sc.getLayoutParams().height = 300; sc.requestLayout();
    capture("scroll-viewport-resize"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(0, sc.getScrollY());
    find(content(), "滚动到最新消息").performClick();
    capture("scroll-jump"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(conversation.getHeight() - sc.getHeight() + sc.getPaddingTop() + sc.getPaddingBottom(), sc.getScrollY());
    latest.text += "跟随输出\n".repeat(20); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("scroll-follow-stream"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(conversation.getHeight() - sc.getHeight() + sc.getPaddingTop() + sc.getPaddingBottom(), sc.getScrollY());
    sc.scrollTo(0, 200);
    app.items.add(new ChatItem("last2", "agentMessage", "另一个工具结果\n".repeat(10))); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("scroll-reading-offset"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(200, sc.getScrollY());
    capture("scroll-follow-latest");
  }

  @Test
  public void historyContentAndViewsStayFrozenUntilManualReturnToBottom() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true;
    for (int i = 0; i < 25; i++) app.items.add(new ChatItem("freeze" + i, "agentMessage", "历史消息 " + i + "\n原始内容"));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("freeze-initial"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
    ConversationScrollView sc = (ConversationScrollView) find(content(), "对话消息");
    ViewGroup conversation = (ViewGroup) sc.getChildAt(0);
    java.lang.reflect.Field field = MainActivity.class.getDeclaredField("messageBodies"); field.setAccessible(true);
    @SuppressWarnings("unchecked") java.util.Map<String, MessageBodyView> bodies = (java.util.Map<String, MessageBodyView>) field.get(activity);
    TextView original = (TextView)bodies.get("freeze0").getChildAt(0);
    String originalText = original.getText().toString();
    int originalHeight = conversation.getHeight();
    sc.scrollTo(0, 200);
    app.items.get(0).text += "上方内容流式变长\n".repeat(60);
    app.items.get(24).text += "末尾更新\n".repeat(40);
    app.items.add(new ChatItem("freeze-new", "agentMessage", "离线接收的新消息"));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    capture("freeze-reading"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertFalse(sc.isFollowing()); assertEquals(200, sc.getScrollY());
    assertEquals(originalHeight, conversation.getHeight());
    assertSame(original, bodies.get("freeze0").getChildAt(0));
    assertEquals(originalText, original.getText().toString());
    assertFalse(bodies.containsKey("freeze-new"));
    assertEquals(26, app.items.size()); // Transport continues receiving while the UI is frozen.
    sc.scrollTo(0, conversation.getHeight());
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("freeze-resumed"); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertTrue(sc.isFollowing()); assertTrue(bodies.containsKey("freeze-new"));
    assertTrue(original.getText().toString().contains("上方内容流式变长"));
    assertEquals(conversation.getHeight() - sc.getHeight() + sc.getPaddingTop() + sc.getPaddingBottom(), sc.getScrollY());
  }

  @Test public void browserStatusShowsVersionsAndOffersManualUpdateEntry() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.profile.name = "开发电脑"; app.vault.profiles.add(app.profile);
    app.remoteVersion.running = "0.156.1";
    app.remoteVersion.accept(Json.obj("installed", "0.156.1", "latest", "0.160.0", "manager", "npm", "path", "/codex"));
    final boolean[] clicked = {false};
    RemoteBrowser browser = new RemoteBrowser(activity, app, false, new RemoteBrowser.Actions() {
      public void connect(Profile p) {} public void add() {} public void settings() {}
      public void directories() {} public void diagnostics() {} public void chat() {}
      public void version() { clicked[0] = true; }
    });
    browser.show();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View shell = dialog.getWindow().getDecorView();
    TextView status = (TextView) find(shell, "远端版本与更新");
    assertTrue(status.getText().toString().contains("已连接 · Codex 0.156.1"));
    assertTrue(status.getText().toString().contains("待更新（现版本 0.156.1 → 最新版 0.160.0）"));
    status.performClick(); assertTrue(clicked[0]);
    captureView(shell, "remote-version-browser");
    app.remoteVersion.updating = true; browser.refresh();
    assertTrue(status.getText().toString().contains("正在更新至 0.160.0"));
    browser.dismiss();
  }

  @Test public void outdatedRemotePromptsOnceAndDecliningKeepsConnection() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.remoteVersion.running = "0.100.0";
    app.remoteVersion.accept(Json.obj("installed", "0.100.0", "latest", "0.101.0", "manager", "npm", "path", "/codex"));
    app.remoteVersion.prompt = true; app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog.isShowing());
    assertTrue(shadowOf(dialog).getMessage().toString().contains("0.101.0"));
    dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
    assertTrue(app.connected); assertFalse(app.remoteVersion.updating); assertFalse(app.remoteVersion.prompt);
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertFalse(dialog.isShowing());
    java.lang.reflect.Method show = MainActivity.class.getDeclaredMethod("showRemoteVersion"); show.setAccessible(true); show.invoke(activity);
    android.app.AlertDialog reopened = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(reopened.isShowing());
    captureView(reopened.getWindow().getDecorView(), "remote-version-confirmation");
  }

  @Test public void versionDialogCannotApplyToAnotherConnection() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.remoteVersion.running = "0.100.0";
    app.remoteVersion.accept(Json.obj("installed", "0.100.0", "latest", "0.101.0", "manager", "npm", "path", "/codex"));
    java.lang.reflect.Method show = MainActivity.class.getDeclaredMethod("showRemoteVersion"); show.setAccessible(true); show.invoke(activity);
    android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    RemoteVersion previous = app.remoteVersion;
    app.remoteVersion = new RemoteVersion(); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertFalse(dialog.isShowing());
    app.updateRemoteVersion(previous, "0.101.0");
    assertFalse(app.remoteVersion.updating);
  }

  @Test public void installedUpdateAlwaysOffersAppRestartWithDestructiveConfirmation() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.profile.persistent = true;
    app.remoteVersion.running = "0.156.1";
    app.remoteVersion.accept(Json.obj("installed", "0.160.0", "latest", "0.160.0",
        "manager", "npm", "path", "/codex"));
    app.remoteVersion.restartSupported = false;
    java.lang.reflect.Method show = MainActivity.class.getDeclaredMethod("showRemoteVersion");
    show.setAccessible(true); show.invoke(activity);
    android.app.AlertDialog version = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(version.getButton(android.content.DialogInterface.BUTTON_POSITIVE));
    assertEquals("重启并启用新版", version.getButton(android.content.DialogInterface.BUTTON_POSITIVE).getText().toString());
    assertFalse(shadowOf(version).getMessage().toString().contains("于远端重启"));
    version.dismiss();
    java.lang.reflect.Method confirmMethod = MainActivity.class.getDeclaredMethod("confirmRemoteRestart", RemoteVersion.class);
    confirmMethod.setAccessible(true); confirmMethod.invoke(activity, app.remoteVersion);
    android.app.AlertDialog confirm = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertEquals("停止任务并重启？", shadowOf(confirm).getTitle().toString());
    String warning = shadowOf(confirm).getMessage().toString();
    assertTrue(warning.contains("所有进行中对话"));
    assertTrue(warning.contains("待处理审批"));
    assertEquals("停止任务并重启", confirm.getButton(android.content.DialogInterface.BUTTON_POSITIVE).getText().toString());
    captureView(confirm.getWindow().getDecorView(), "remote-restart-confirmation");
    confirm.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
    assertTrue(app.connected);
  }

  @Test public void savingPngOpensDocumentCreatorAsAnImage() throws Exception {
    shadowOf(android.webkit.MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("png", "image/png");
    RemoteApp app = (RemoteApp) activity.getApplication(); app.profile = new Profile();
    java.lang.reflect.Method save = MainActivity.class.getDeclaredMethod("saveMedia", String.class);
    save.setAccessible(true); save.invoke(activity, "sandbox:/tmp/generated.png");
    var request = shadowOf(activity).getNextStartedActivityForResult();
    assertEquals(44, request.requestCode);
    assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, request.intent.getAction());
    assertEquals("image/png", request.intent.getType());
    assertEquals("generated.png", request.intent.getStringExtra(android.content.Intent.EXTRA_TITLE));
  }

  @Test public void modelPanelUpdatesWhileOpenAndKeepsRemoteDefault() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.models = new org.json.JSONArray(); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(), "选择模型与推理强度").performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View shell = dialog.getWindow().getDecorView();
    app.models = new org.json.JSONArray().put(Json.obj("model", "gpt-6.1-sol", "displayName", "GPT-6.1 Sol",
        "isDefault", true, "defaultReasoningEffort", "medium", "supportedReasoningEfforts",
        new org.json.JSONArray().put("low").put("medium").put("future")));
    app.changed();
    assertNotNull(find(shell, "选择模型：gpt-6.1-sol"));
    assertNull(find(shell, "刷新模型"));
    assertNotNull(find(shell, "发送消息以更新模型"));
    // Catalog recommendation is not proof of the configured/inherited model.
    assertNotNull(find(shell, "此模型未提供可选强度"));
    app.modelSettings = new ModelSettings(); app.modelSettings.configKnown = true;
    app.modelSettings.model = "gpt-6.1-sol"; app.changed();
    assertNotNull(find(shell, "默认 · Medium"));
    find(shell, "完成").performClick();
    assertEquals("", app.model); assertEquals("", app.reasoningEffort);
  }

  @Test public void speedPickerUsesRemoteDetailsAndRevokesUnsupportedModelChoice() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.modelsStatus = "已同步远端模型";
    app.models = new org.json.JSONArray().put(Json.obj("model", "fast-model", "displayName", "Fast model", "serviceTiers",
        new org.json.JSONArray().put(Json.obj("id", "priority", "name", "Fast", "description", "Server speed and usage details"))))
        .put(Json.obj("model", "ordinary-model", "displayName", "Ordinary model", "serviceTiers", new org.json.JSONArray()));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(), "选择模型与推理强度").performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog(); View shell = dialog.getWindow().getDecorView();
    assertNotNull(find(shell, "已同步远端模型"));
    find(shell, "选择模型：fast-model").performClick();
    find(shell, "选择运行速度：priority").performClick();
    assertNotNull(find(shell, "Server speed and usage details"));
    captureView(shell, "model-speed-picker");
    find(shell, "完成").performClick();
    assertEquals("priority", app.serviceTier);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertTrue(((TextView) find(content(), "选择模型与推理强度")).getText().toString().contains("Fast"));
    find(content(), "选择模型与推理强度").performClick();
    shell = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
    find(shell, "选择模型：ordinary-model").performClick();
    assertNull(find(shell, "选择运行速度：priority"));
    find(shell, "完成").performClick(); assertEquals("", app.serviceTier);
  }

  @Test @Config(qualifiers="zh-rCN-w360dp-h640dp-xhdpi")
  public void speedPickerScrollsOnSmallPhoneAndHonorsRemoteFeatureGate() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.model = "gated"; app.modelSettings.fastEnabled = false;
    app.models = new org.json.JSONArray().put(Json.obj("model", "gated", "serviceTiers",
        new org.json.JSONArray().put(Json.obj("id", "priority", "name", "Fast"))));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(), "选择模型与推理强度").performClick();
    View shell = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
    assertNull(find(shell, "选择运行速度：priority"));
    assertNotNull(find(shell, "选择运行速度：default"));
    assertNotNull(find(shell, "完成")); captureView(shell, "model-speed-small-phone");
    android.graphics.Rect visible = new android.graphics.Rect();
    find(shell, "完成").getDrawingRect(visible);
    ((ViewGroup) shell).offsetDescendantRectToMyCoords(find(shell, "完成"), visible);
    assertTrue(visible.height() > 0); assertTrue(visible.top >= 0);
    assertTrue(visible.bottom <= activity.getResources().getDisplayMetrics().heightPixels);
  }

  @Test @Config(qualifiers="zh-rCN-w360dp-h640dp-night-xhdpi")
  public void modelListTouchScrollReachesLastModelWithoutMovingSettings() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.model = "model-0"; app.modelsStatus = "已同步远端模型";
    app.models = new org.json.JSONArray();
    for (int i = 0; i < 16; i++) app.models.put(Json.obj("model", "model-" + i, "displayName", "Model " + i,
        "defaultReasoningEffort", "high", "supportedReasoningEfforts", new org.json.JSONArray().put("low").put("medium").put("high")));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(), "选择模型与推理强度").performClick();
    View shell = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
    captureView(shell, "model-scroll-before");
    ScrollView models = (ScrollView) find(shell, "选择模型：model-0").getParent().getParent();
    ViewParent parent = models.getParent();
    while (!(parent instanceof ScrollView)) parent = parent.getParent();
    ScrollView settings = (ScrollView) parent;
    int originalSettingsY = settings.getScrollY();
    int[] settingsLocation = new int[2], modelsLocation = new int[2];
    settings.getLocationOnScreen(settingsLocation); models.getLocationOnScreen(modelsLocation);
    float x = modelsLocation[0] - settingsLocation[0] + models.getWidth() / 2f;
    float startY = modelsLocation[1] - settingsLocation[1] + models.getHeight() - 24;
    float endY = modelsLocation[1] - settingsLocation[1] + 24;
    for (int swipe = 0; swipe < 12 && models.canScrollVertically(1); swipe++) {
      long start = android.os.SystemClock.uptimeMillis();
      dispatchTouch(settings, start, start, MotionEvent.ACTION_DOWN, x, startY);
      for (int step = 1; step <= 10; step++)
        dispatchTouch(settings, start, start + step * 20, MotionEvent.ACTION_MOVE, x, startY + (endY - startY) * step / 10);
      dispatchTouch(settings, start, start + 220, MotionEvent.ACTION_UP, x, endY);
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    }
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    models.computeScroll();
    assertTrue("Touch swipes must scroll the model list", models.getScrollY() > 0);
    assertFalse("The last model must be reachable", models.canScrollVertically(1));
    assertEquals("Model gestures must not scroll the settings container", originalSettingsY, settings.getScrollY());
    View last = find(shell, "选择模型：model-15");
    Rect lastBounds = new Rect(); last.getDrawingRect(lastBounds);
    models.offsetDescendantRectToMyCoords(last, lastBounds);
    lastBounds.offset(0, -models.getScrollY());
    assertTrue(lastBounds.top >= 0); assertTrue(lastBounds.bottom <= models.getHeight());
    captureLaidOutView(shell, "model-scroll-last");
    long tap = android.os.SystemClock.uptimeMillis();
    int[] lastLocation = new int[2]; last.getLocationOnScreen(lastLocation);
    settings.getLocationOnScreen(settingsLocation);
    float lastY = lastLocation[1] - settingsLocation[1] + last.getHeight() / 2f;
    dispatchTouch(settings, tap, tap, MotionEvent.ACTION_DOWN, x, lastY);
    dispatchTouch(settings, tap, tap + 40, MotionEvent.ACTION_UP, x, lastY);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    // A new gesture outside the model list must still scroll the remaining settings.
    long start = android.os.SystemClock.uptimeMillis();
    dispatchTouch(settings, start, start, MotionEvent.ACTION_DOWN, x, settings.getHeight() - 12);
    for (int step = 1; step <= 8; step++)
      dispatchTouch(settings, start, start + step * 20, MotionEvent.ACTION_MOVE, x, settings.getHeight() - 12 - step * 20);
    dispatchTouch(settings, start, start + 180, MotionEvent.ACTION_UP, x, settings.getHeight() - 172);
    assertTrue("A gesture outside the list must scroll the settings", settings.getScrollY() > originalSettingsY);
    View apply = find(shell, "完成");
    Rect applyBounds = new Rect(); apply.getDrawingRect(applyBounds);
    ((ViewGroup) shell).offsetDescendantRectToMyCoords(apply, applyBounds);
    assertTrue("The fixed footer must keep its height: " + applyBounds, applyBounds.height() > 0);
    assertTrue("The fixed footer must stay visible: " + applyBounds, applyBounds.top >= 0 && applyBounds.bottom <= shell.getHeight());
    captureLaidOutView(shell, "model-settings-scrolled");
    find(shell, "完成").performClick(); assertEquals("model-15", app.model);
  }

  private void dispatchTouch(View target, long downTime, long time, int action, float x, float y) {
    MotionEvent event = MotionEvent.obtain(downTime, time, action, x, y, 0);
    try { target.dispatchTouchEvent(event); } finally { event.recycle(); }
  }

  @Test
  public void modelPanelSelectsSupportedEffortAndPermissionIconSharesRow() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication(); app.connected = true; app.profile = new Profile();
    app.models = new org.json.JSONArray().put(Json.obj("model", "model-a", "displayName", "Model A",
        "defaultReasoningEffort", "medium", "supportedReasoningEfforts", new org.json.JSONArray()
        .put(Json.obj("reasoningEffort", "low")).put(Json.obj("reasoningEffort", "medium"))
        .put(Json.obj("reasoningEffort", "high"))));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    View model = find(content(), "选择模型与推理强度");
    View permission = find(content(), "权限：沿用远端权限");
    assertSame(model.getParent(), permission.getParent());
    assertNull(find(content(), "SSH 加密连接 · 在你的电脑上运行"));
    model.performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View shell = dialog.getWindow().getDecorView();
    find(shell, "选择模型：model-a").performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
    SeekBar slider = (SeekBar) find(shell, "推理强度滑条");
    assertEquals(2, slider.getMax());
    assertEquals(1, slider.getProgress());
    slider.setProgress(2);
    assertNotNull(find(shell, "High"));
    captureView(shell, "model-effort-picker");
    assertEquals(R.style.SheetAnimation, dialog.getWindow().getAttributes().windowAnimations);
    find(shell, "完成").performClick();
    assertEquals("model-a", app.model); assertEquals("high", app.reasoningEffort);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("Model A · High", ((TextView) model).getText().toString());
    assertNull("the model chip uses a single foreground ripple", model.getBackground());
    assertTrue(model.getForeground() instanceof android.graphics.drawable.RippleDrawable);
    permission.performClick();
    dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    captureView(dialog.getWindow().getDecorView(), "permission-icons");
    find(dialog.getWindow().getDecorView(), "权限选项：完全访问").performClick();
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("bolt", ((IconView) permission).icon);
    capture("inline-model-permission");
  }

  @Test
  @Config(qualifiers="zh-rCN-w320dp-h720dp-xhdpi")
  public void compactComposerKeepsFullModelAndImagePreviews() throws Exception {
    verifyComposer("composer-narrow");
  }

  @Test public void composerTracksKeyboardInsetsAndReturnsToNavigationInset() {
    View root = ((ViewGroup) content()).getChildAt(0);
    EditText input = inputField(root, "消息输入框");
    assertNotNull(input);
    WindowInsets bars = new WindowInsets.Builder()
        .setInsets(WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, 48, 0, 32))
        .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.NONE)
        .setVisible(WindowInsets.Type.ime(), false).build();
    WindowInsets keyboard = new WindowInsets.Builder(bars)
        .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 560))
        .setVisible(WindowInsets.Type.ime(), true).build();
    root.dispatchApplyWindowInsets(bars);
    assertEquals(32, root.getPaddingBottom());
    input.setText("one\ntwo\nthree\nfour\nfive");
    input.requestFocus();
    root.dispatchApplyWindowInsets(keyboard);
    assertEquals(560, root.getPaddingBottom());
    assertEquals(4, input.getMaxLines());
    root.dispatchApplyWindowInsets(bars);
    assertEquals(32, root.getPaddingBottom());
    assertEquals(3, input.getMaxLines());
    assertSame(input, inputField(root, "消息输入框"));
  }

  @Test @Config(sdk={26,35},qualifiers="zh-rCN-w411dp-h891dp-night-xhdpi")
  public void typingKeepsComposerGlassAcrossInputGrowth() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="edit-render";
    for(int i=0;i<35;i++)app.items.add(new ChatItem("item-"+i,"agentMessage","Background content "+i+"\nMore content"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.scrollTo(0,scroll.getScrollY()/2);layoutContent();
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);View host=(View)composer.getParent();
    FrameLayout inputLayer=(FrameLayout)composer.getChildAt(1);EditText input=(EditText)inputLayer.getChildAt(0);
    View haze=inputLayer.getChildAt(1),expand=inputLayer.getChildAt(2);int padding=input.getPaddingRight();
    input.requestFocus();layoutContent();assertEquals("the button backdrop remains visible while editing",View.VISIBLE,haze.getVisibility());
    assertTrue("the button blurs the text and backdrop",haze instanceof ComposerButtonGlass);
    assertEquals(View.VISIBLE,expand.getVisibility());
    assertEquals("the blur and icon share the same horizontal position",expand.getLeft(),haze.getLeft());
    assertEquals("the blur and icon share the same vertical position",expand.getTop(),haze.getTop());
    assertEquals(expand.getWidth(),haze.getWidth());assertEquals(expand.getHeight(),haze.getHeight());
    expand.performClick();layoutContent();assertEquals("collapse",((IconView)expand).icon);
    assertEquals(expand.getLeft(),haze.getLeft());assertEquals(expand.getTop(),haze.getTop());
    expand.performClick();layoutContent();assertEquals("expand",((IconView)expand).icon);
    android.graphics.drawable.Drawable background=host.getBackground();assertTrue(background instanceof ConversationGlass);
    for(String text:new String[]{"A","A longer line","first\nsecond\nthird\nfourth"}){
      input.setText(text);
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(40));layoutContent();
      host.getViewTreeObserver().dispatchOnPreDraw();
      int w=host.getWidth(),h=host.getHeight();assertTrue(w>100 && h>30);
      Bitmap surface=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
      background.setBounds(0,0,w,h);background.draw(new Canvas(surface));
      assertSame("typing keeps the same glass surface",background,host.getBackground());
      int margin=Math.round(35*activity.getResources().getDisplayMetrics().density);
      for(int x:new int[]{margin,w/2,w-margin})assertEquals("no transparent hole while typing",255,Color.alpha(surface.getPixel(x,h/2)));
      assertEquals("input text layout remains unchanged",padding,input.getPaddingRight());
    }
    java.lang.reflect.Method size=MainActivity.class.getDeclaredMethod("sizeComposer",boolean.class);size.setAccessible(true);
    size.invoke(activity,true);assertEquals("keyboard keeps its four-line limit",4,input.getMaxLines());
    captureLaidOutView(content(),"composer-editing-glass-dark");
    input.clearFocus();layoutContent();assertEquals("the normal unfocused surface returns",View.VISIBLE,haze.getVisibility());
  }

  @Test public void expandedComposerKeepsKeyboardHeightAndAddsSixLinesWithoutKeyboard() throws Exception {
    EditText input=inputField(content(),"消息输入框");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);
    ((FrameLayout)composer.getChildAt(1)).getChildAt(2).performClick();
    java.lang.reflect.Method size=MainActivity.class.getDeclaredMethod("sizeComposer",boolean.class);size.setAccessible(true);
    size.invoke(activity,false);assertEquals(14,input.getMinLines());assertEquals(14,input.getMaxLines());
    size.invoke(activity,true);assertEquals(8,input.getMinLines());assertEquals(8,input.getMaxLines());
    size.invoke(activity,false);assertEquals(14,input.getMaxLines());
  }

  @Test public void compactStatusTransitionsAndExpandsBothChromeSections() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="status-bubble";app.turnId="running";app.busy=true;
    app.items.add(new ChatItem("line","agentMessage","Content"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    field=MainActivity.class.getDeclaredField("headerMotion");field.setAccessible(true);
    Object header=field.get(activity);field=ConversationHeaderMotion.class.getDeclaredField("bubble");field.setAccessible(true);
    View bubble=(View)field.get(header);assertEquals(View.VISIBLE,bubble.getVisibility());
    assertEquals(UiText.get(R.string.ui_the_current_conversation_is_running),bubble.getContentDescription());
    app.busy=false;app.turnId="";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
    assertEquals(UiText.get(R.string.ui_task_completed),bubble.getContentDescription());
    field=bubble.getClass().getDeclaredField("transition");field.setAccessible(true);
    android.animation.ValueAnimator transition=(android.animation.ValueAnimator)field.get(bubble);
    field=bubble.getClass().getDeclaredField("completion");field.setAccessible(true);
    if(transition!=null){transition.setCurrentPlayTime(210);
      float mid=field.getFloat(bubble);assertTrue("completion draws progressively",mid>0 && mid<1);transition.end();}
    assertEquals(1f,field.getFloat(bubble),.001f);
    assertTrue(bubble.performClick());shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    field=MainActivity.class.getDeclaredField("headerDetails");field.setAccessible(true);assertEquals(View.VISIBLE,((View)field.get(activity)).getVisibility());
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);assertEquals(View.VISIBLE,((View)field.get(activity)).getVisibility());
    assertEquals(View.INVISIBLE,bubble.getVisibility());
    app.threadId="other-status";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    assertEquals("a different idle thread must not inherit completion",UiText.get(R.string.ui_conversation_information),bubble.getContentDescription());
  }

  @Test @Config(sdk={26,35}) public void compactStatusHasNoIdleDotAndCompletionExpiresWithoutLeaking() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="status-expiry";app.busy=false;app.remoteRunning=false;app.turnId="";
    app.items.add(new ChatItem("one","agentMessage","Content"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    field=MainActivity.class.getDeclaredField("headerMotion");field.setAccessible(true);Object motion=field.get(activity);
    field=ConversationHeaderMotion.class.getDeclaredField("bubble");field.setAccessible(true);View bubble=(View)field.get(motion);
    assertEquals("idle must not leave a dot or empty bubble",View.INVISIBLE,bubble.getVisibility());
    app.busy=true;app.turnId="turn";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
    assertEquals(View.VISIBLE,bubble.getVisibility());
    app.busy=false;app.turnId="";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
    field=bubble.getClass().getDeclaredField("transition");field.setAccessible(true);
    android.animation.ValueAnimator change=(android.animation.ValueAnimator)field.get(bubble);if(change!=null)change.end();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(2600));
    assertEquals("the check stays visible for a few seconds",View.VISIBLE,bubble.getVisibility());
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(700));
    field=bubble.getClass().getDeclaredField("fade");field.setAccessible(true);
    android.animation.ValueAnimator fade=(android.animation.ValueAnimator)field.get(bubble);if(fade!=null)fade.end();
    assertEquals("the bubble disappears after the check",View.INVISIBLE,bubble.getVisibility());
    app.busy=true;app.turnId="next";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
    assertEquals("a new run restores the spinner",View.VISIBLE,bubble.getVisibility());
    app.busy=false;app.turnId="";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
    field=bubble.getClass().getDeclaredField("transition");field.setAccessible(true);
    change=(android.animation.ValueAnimator)field.get(bubble);if(change!=null)change.end();
    app.busy=true;app.turnId="newer";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(3500));
    assertEquals("an older expiry cannot hide a new run",View.VISIBLE,bubble.getVisibility());
    app.threadId="other";app.busy=false;app.turnId="";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(3500));
    assertEquals("a different thread does not inherit the prior status",View.INVISIBLE,bubble.getVisibility());
  }

  @Test @Config(sdk={26,35}) public void expandedAndCompactControlsKeepTheirAnchorsAndGlass() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="aligned-chrome";app.busy=true;app.turnId="turn";
    for(int i=0;i<50;i++)app.items.add(new ChatItem("alignment-"+i,"agentMessage","Message "+i+"\nMore text"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.scrollTo(0,scroll.getScrollY()/2);layoutContent();
    field=MainActivity.class.getDeclaredField("headerMotion");field.setAccessible(true);Object motion=field.get(activity);
    field=ConversationHeaderMotion.class.getDeclaredField("left");field.setAccessible(true);View left=(View)field.get(motion);
    field=ConversationHeaderMotion.class.getDeclaredField("right");field.setAccessible(true);View right=(View)field.get(motion);
    int[] l0=new int[2],r0=new int[2],a=new int[2],b=new int[2];left.getLocationOnScreen(l0);right.getLocationOnScreen(r0);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);View composer=(View)field.get(activity);
    View host=(View)composer.getParent();assertTrue("composer uses the shared glass material",host.getBackground() instanceof ConversationGlass);
    android.graphics.Outline outline=new android.graphics.Outline();host.getBackground().getOutline(outline);assertTrue(outline.canClip());
    field=MainActivity.class.getDeclaredField("jump");field.setAccessible(true);View jump=(View)field.get(activity);
    host.getLocationOnScreen(a);jump.getLocationOnScreen(b);int bottom=a[1]+host.getHeight(),gap=a[1]-b[1]-jump.getHeight();
    String theme=(getResourcesNight()?"dark":"light");captureLaidOutView(content(),"aligned-glass-expanded-"+theme);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));layoutContent();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    android.graphics.drawable.LayerDrawable layers=(android.graphics.drawable.LayerDrawable)left.getBackground();
    android.graphics.drawable.InsetDrawable inset=(android.graphics.drawable.InsetDrawable)layers.getDrawable(0);
    assertEquals("compact side glass matches the jump button without a sharp background leaking through",255,inset.getDrawable().getAlpha());
    int[] l1=new int[2],r1=new int[2];left.getLocationOnScreen(l1);right.getLocationOnScreen(r1);
    assertArrayEquals("left button stays anchored",l0,l1);assertArrayEquals("right button stays anchored",r0,r1);
    host.getLocationOnScreen(a);jump.getLocationOnScreen(b);
    assertEquals("composer stays anchored at the bottom",bottom,a[1]+host.getHeight(),2);
    assertEquals("jump spacing stays matched",gap,a[1]-b[1]-jump.getHeight(),2);
    field=MainActivity.class.getDeclaredField("headerOverlay");field.setAccessible(true);
    ConversationHeaderOverlay overlay=(ConversationHeaderOverlay)field.get(activity);
    assertEquals("collapsed header has no obsolete extra top padding",overlay.header.getHeight(),scroll.getPaddingTop());
    captureLaidOutView(content(),"aligned-glass-compact-"+theme);
  }

  private boolean getResourcesNight(){return (activity.getResources().getConfiguration().uiMode &
      android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;}

  @Test @Config(sdk=35,qualifiers="zh-rCN-w411dp-h891dp-night-xhdpi")
  public void darkControlsKeepAlignedAndGlass() throws Exception {expandedAndCompactControlsKeepTheirAnchorsAndGlass();}

  @Test public void unfocusedComposerKeepsMultilineDraftReadable() {
    EditText input = inputField(content(), "消息输入框");
    assertNotNull(input);
    String draft = "first line\nsecond line\nthird line\nfourth line\nfifth line";
    input.setText(draft);
    assertEquals(3, input.getMaxLines());
    input.requestFocus();
    assertEquals(3, input.getMaxLines());
    input.clearFocus();
    assertEquals(3, input.getMaxLines());
    assertEquals(draft, input.getText().toString());
    input.setText("");
    assertEquals(1, input.getMaxLines());
  }

  @Test public void allFoldedToolBubblesAreCompactAndCentered() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true;
    String[] types = {"reasoning", "commandExecution", "fileChange", "mcpToolCall",
        "imageView", "imageGeneration", "webSearch"};
    for (String type : types) {
      ChatItem item = new ChatItem(type, type, "tool-" + type);
      if (type.equals("reasoning")) item.detail = "摘要";
      app.items.add(item);
    }
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    captureView(content(), "compact-folded-details");
    for (ChatItem item : app.items) {
      String title=item.type.equals("reasoning")?ToolActivityPresenter.reasoningPreview(item):
          item.type.equals("fileChange")?item.text:UiPresentation.itemTitle(item);
      TextView bubble = (TextView) find(content(), "›  " + title + "  ›");
      assertNotNull(bubble);
      assertTrue(bubble instanceof CompactSummaryTextView);
      assertFalse(bubble.getIncludeFontPadding());
      assertEquals(bubble.getPaddingTop(), bubble.getPaddingBottom());
      assertTrue((bubble.getGravity() & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.CENTER_VERTICAL);
      assertTrue(bubble.getHeight() <= Math.round(32 * activity.getResources().getDisplayMetrics().density));
      android.graphics.Rect ink=new android.graphics.Rect();
      String label=title.replaceAll("\\s+"," ");
      bubble.getPaint().getTextBounds(label,0,label.length(),ink);
      float inkCenter=bubble.getBaseline()+((CompactSummaryTextView)bubble).opticalShift()
          +(ink.top+ink.bottom)/2f;
      assertEquals("Visible glyphs must be optically centered: "+item.type,
          bubble.getHeight()/2f,inkCenter,activity.getResources().getDisplayMetrics().density);
    }
  }

  @Test public void newConversationResetsExpandedComposerBeforeAnotherTap() {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true; app.threadId = "previous-thread";
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    EditText input = inputField(content(), "消息输入框");
    assertNotNull(input);
    input.setText("old draft\nsecond line");
    input.requestFocus();
    assertEquals(3, input.getMaxLines());
    app.newChat();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("", input.getText().toString());
    assertEquals(1, input.getMaxLines());
    assertFalse(input.hasFocus());
  }

  @Test @Config(sdk={26,35}) public void newConversationHomeKeepsComposerOpenWhileScrolling() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="";app.items.clear();app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("empty");field.setAccessible(true);LinearLayout empty=(LinearLayout)field.get(activity);
    assertEquals(View.VISIBLE,empty.getVisibility());View filler=new View(activity);filler.setMinimumHeight(1600);empty.addView(filler);layoutContent();
    field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);LinearLayout composer=(LinearLayout)field.get(activity);View host=(View)composer.getParent();
    scroll.follow();scroll.pin();layoutContent();int width=host.getWidth(),height=host.getHeight(),bottom=scroll.getScrollY();assertTrue(bottom>250);
    long now=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,20,300);dispatchTouch(scroll,now,now+30,MotionEvent.ACTION_MOVE,20,520);
    dispatchTouch(scroll,now,now+60,MotionEvent.ACTION_UP,20,520);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertTrue("the home content must actually scroll",scroll.getScrollY()<bottom);
    assertEquals(View.VISIBLE,composer.getVisibility());assertEquals(width,host.getWidth());assertEquals(height,host.getHeight());
    now+=500;dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,20,520);dispatchTouch(scroll,now,now+30,MotionEvent.ACTION_MOVE,20,300);
    dispatchTouch(scroll,now,now+60,MotionEvent.ACTION_UP,20,300);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(View.VISIBLE,composer.getVisibility());assertEquals(width,host.getWidth());assertEquals(height,host.getHeight());
    ((FrameLayout)composer.getChildAt(1)).getChildAt(2).performClick();layoutContent();int enlarged=host.getHeight();assertTrue(enlarged>height);
    scroll.follow();scroll.pin();now+=500;dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,20,300);
    dispatchTouch(scroll,now,now+30,MotionEvent.ACTION_MOVE,20,520);dispatchTouch(scroll,now,now+60,MotionEvent.ACTION_UP,20,520);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals("explicit eight-line expansion remains available on the home screen",enlarged,host.getHeight());assertEquals(View.VISIBLE,composer.getVisibility());
    app.threadId="started";for(int i=0;i<40;i++)app.items.add(new ChatItem("message-"+i,"agentMessage","Message "+i));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300));layoutContent();scroll.follow();scroll.pin();
    now+=500;dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,20,300);
    dispatchTouch(scroll,now,now+30,MotionEvent.ACTION_MOVE,20,520);dispatchTouch(scroll,now,now+60,MotionEvent.ACTION_UP,20,520);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals("once conversation messages exist, scrolling can shrink the composer",View.GONE,composer.getVisibility());
  }

  @Test public void returningToTheSameEmptyHomeRestoresAShrunkenComposer() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="";
    app.items.add(new ChatItem("pending","agentMessage","A message before the server assigned a thread"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);LinearLayout composer=(LinearLayout)field.get(activity);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(View.GONE,composer.getVisibility());app.newChat();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertTrue(app.items.isEmpty());assertEquals("",app.threadId);assertEquals(View.VISIBLE,composer.getVisibility());
  }

  @Test public void openingHistorySettlesComposerBeforeInputIsTapped() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true; app.threadId = "previous-thread";
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    EditText input = inputField(content(), "消息输入框");
    assertNotNull(input);
    input.setText("one\ntwo\nthree\nfour\nfive");
    capture("composer-before-history-switch");
    int expandedHeight = input.getHeight();
    assertEquals(3, input.getMaxLines());

    app.threadId = "history-thread";
    app.readOnly = true;
    app.draftText = "";
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("composer-history-settled");
    int settledHeight = input.getHeight();
    assertEquals("", input.getText().toString());
    assertEquals(1, input.getMaxLines());
    assertFalse(input.hasFocus());
    assertTrue(settledHeight < expandedHeight);

    input.requestFocus();
    input.clearFocus();
    capture("composer-history-after-focus-cycle");
    assertEquals("A focus cycle must not be needed to repair the height", settledHeight, input.getHeight());
  }

  @Test
  @Config(qualifiers="en-rUS-w280dp-h720dp-xhdpi")
  public void englishOlderMessagesButtonFitsWrappedLabel() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true;
    for (int i = 0; i < 95; i++) app.items.add(new ChatItem("older" + i, "agentMessage", "Message " + i));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    captureView(content(), "older-messages-en-narrow");
    TextView button = (TextView) find(content(), "Load older messages");
    assertNotNull(button);
    assertTrue(button.getText().toString().startsWith("Earlier messages"));
    assertEquals(Math.round(8 * activity.getResources().getDisplayMetrics().density),
        button.getPaddingLeft());
    assertEquals(button.getPaddingLeft(), button.getPaddingRight());
    assertTrue(button.getLayout().getLineCount() <= 2);
    assertEquals(button.length(), button.getLayout().getLineEnd(button.getLayout().getLineCount() - 1));
    assertTrue(button.getHeight() - button.getTotalPaddingTop() - button.getTotalPaddingBottom()
        >= button.getLayout().getHeight());
  }

  @Test
  @Config(qualifiers="zh-rCN-w360dp-h800dp-night-xhdpi")
  public void darkComposerKeepsFullModelAndImagePreviews() throws Exception {
    verifyComposer("composer-dark");
  }

  @Test
  @Config(qualifiers="zh-rCN-w1280dp-h800dp-mdpi")
  public void tabletComposerKeepsFullModelAndImagePreviews() throws Exception {
    verifyComposer("composer-tablet");
  }

  private void verifyComposer(String screenshot) throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true;
    app.model = "long-model"; app.reasoningEffort = "xhigh";
    app.models = new org.json.JSONArray().put(Json.obj("model", app.model,
        "displayName", "GPT-5.3-Codex-Spark"));
    Bitmap bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap); canvas.drawColor(Color.rgb(120, 180, 210));
    Paint paint = new Paint(); paint.setColor(Color.rgb(35, 110, 65));
    canvas.drawRect(0, 100, 240, 160, paint);
    paint.setColor(Color.YELLOW); canvas.drawCircle(180, 40, 22, paint);
    for (int i = 0; i < 4; i++) {
      String path = "/tmp/image-" + i + ".png";
      app.draftImages.add(path); app.draftImagePreviews.put(path, bitmap);
    }
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture(screenshot);
    TextView model = (TextView) find(content(), "选择模型与推理强度");
    View plus = find(content(), "添加附件");
    View permission = find(content(), "权限：沿用远端权限");
    View send = find(content(), "发送消息");
    assertEquals(0, plus.getLeft());
    assertEquals(Math.round(4 * activity.getResources().getDisplayMetrics().density), ((View)plus.getParent()).getLeft());
    assertTrue(plus.getRight() <= model.getLeft());
    assertTrue(model.getRight() <= permission.getLeft());
    assertTrue(permission.getRight() <= send.getLeft());
    assertTrue(send.getRight() <= ((View) send.getParent()).getWidth());
    assertEquals(0f, model.getElevation(), 0f);
    android.text.Layout layout = model.getLayout();
    assertEquals(model.length(), layout.getLineEnd(layout.getLineCount() - 1));
    for (int i = 0; i < layout.getLineCount(); i++) assertEquals(0, layout.getEllipsisCount(i));
    assertTrue(layout.getHeight() <= model.getHeight() - model.getTotalPaddingTop() - model.getTotalPaddingBottom());
    ImageView preview = (ImageView) find(content(), "待发送图片 1");
    assertNotNull(preview.getDrawable());
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(((ImageView) find(content(), "待发送图片 1")).getDrawable());
    controller.recreate(); activity = controller.get();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(((ImageView) find(content(), "待发送图片 1")).getDrawable());
    find(content(), "移除图片 1").performClick();
    assertEquals(3, app.draftImages.size()); assertEquals(3, app.draftImagePreviews.size());
    app.newChat();
    assertTrue(app.draftImages.isEmpty()); assertTrue(app.draftImagePreviews.isEmpty());
    app.attaching = true; app.pendingImagePreview = bitmap; app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(((ImageView) find(content(), "待发送图片 1")).getDrawable());
    assertNotNull(find(content(), "图片上传中…"));
    assertNull(find(content(), "移除图片 1"));
    app.disconnect(); assertNull(app.pendingImagePreview);
  }

  @Test
  @Config(qualifiers="zh-rCN-w360dp-h720dp-xhdpi")
  public void fontSizeChoicePersistsAndScalesNewActivity() throws Exception {
    float originalScale = activity.getResources().getConfiguration().fontScale;
    activity.getSharedPreferences("display", 0).edit().putFloat("fontScale", 1.3f).apply();
    controller.recreate(); activity = controller.get();
    assertEquals(originalScale * 1.15f, activity.getResources().getConfiguration().fontScale, .001f);
    assertEquals(1.3f, activity.getSharedPreferences("display", 0).getFloat("fontScale", 0), .001f);
    // A saved old "small" value keeps its size and is now named "medium".
    activity.getSharedPreferences("display", 0).edit().putFloat("fontScale", .9f).apply();
    controller.recreate(); activity = controller.get();
    find(content(), "打开连接和聊天记录").performClick();
    android.app.Dialog nav=org.robolectric.shadows.ShadowDialog.getLatestDialog();
    find(nav.getWindow().getDecorView(),"远程控制菜单").performClick();
    android.app.AlertDialog menu=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();menu.getListView().performItemClick(null,3,3);
    android.app.AlertDialog settings=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(.14f, menu.getWindow().getAttributes().dimAmount, .001f);
    assertEquals(.14f, settings.getWindow().getAttributes().dimAmount, .001f);
    assertEquals("后台连接设置",settings.getListView().getAdapter().getItem(1));
    assertEquals("字体大小",settings.getListView().getAdapter().getItem(2));
    settings.getListView().performItemClick(null,2,2);
    android.app.AlertDialog sizes = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(.14f, sizes.getWindow().getAttributes().dimAmount, .001f);
    assertEquals(5, sizes.getListView().getAdapter().getCount());
    String[] labels = {"跟随系统", "小", "中", "大", "更大"};
    for (int i = 0; i < labels.length; i++) assertEquals(labels[i], sizes.getListView().getAdapter().getItem(i));
    assertEquals("中", sizes.getListView().getAdapter().getItem(2));
    assertEquals(2, sizes.getListView().getCheckedItemPosition());
    assertEquals(originalScale * .9f, activity.getResources().getConfiguration().fontScale, .001f);
    sizes.getListView().performItemClick(null, 1, 1);
    assertEquals(.75f, activity.getSharedPreferences("display", 0).getFloat("fontScale", 0), .001f);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    activity = controller.get();
    assertEquals(originalScale * .75f, activity.getResources().getConfiguration().fontScale, .001f);
    capture("font-small-phone");
  }

  @Test
  public void compactToolsLiveReasoningAndSteeringControls() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.profile.host = "test-host";
    app.connected = true; app.busy = true; app.turnId = "running"; app.threadId = "chat";
    app.threadTitle = "运行中引导"; app.threadCwd = "/projects/demo";
    ChatItem reasoning = new ChatItem("r", "reasoning", "思考过程");
    reasoning.detail = "正在检查服务器返回的状态";
    app.items.add(reasoning);
    ChatItem command = new ChatItem("cmd", "commandExecution", "./gradlew test\n第二行不应撑开卡片");
    command.detail = "测试输出"; command.status = "inProgress";
    app.items.add(command); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    TextView tool = (TextView) find(content(), "›  ./gradlew test 第二行不应撑开卡片  ›");
    assertNotNull(tool); assertEquals(1, tool.getMaxLines());
    EditText input = (EditText) find(content(), "消息输入框");
    input.setText("先检查失败的测试");
    assertNotNull(find(content(), "发送引导消息"));
    assertTrue(find(content(), "发送引导消息").isEnabled());
    capture("steering-compact-permissions");
    input.setText(""); assertNotNull(find(content(), "停止生成"));
    find(content(), "›  正在检查服务器返回的状态  ›").performClick();
    android.app.Dialog details = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertNotNull(find(details.getWindow().getDecorView(), "正在检查服务器返回的状态"));
    reasoning.detail += "\n继续验证";
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
    assertNotNull(find(details.getWindow().getDecorView(), reasoning.detail));
    captureView(details.getWindow().getDecorView(), "live-reasoning");
    details.dismiss();
    find(content(), "权限：沿用远端权限").performClick();
    android.app.Dialog permissions = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    find(permissions.getWindow().getDecorView(), "权限选项：只读").performClick();
    assertEquals(PermissionMode.READ_ONLY, app.permissionMode);
  }

  @Test public void emptyReasoningFinishesWithoutAnEmptyCardOrStaleWaitingDialog() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.connected = true; app.threadId = "chat";
    ChatItem reasoning = new ChatItem("r", "reasoning", "思考过程");
    reasoning.status = "inProgress"; app.items.add(reasoning); app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    View card = find(content(), "›  正在等待思考摘要…  ›");
    assertEquals(View.VISIBLE, ((View) card.getParent()).getVisibility());
    card.performClick();
    android.app.Dialog details = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertNotNull(find(details.getWindow().getDecorView(), "正在等待思考摘要…"));
    reasoning.status = "completed"; app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
    assertEquals(View.GONE, ((View) card.getParent()).getVisibility());
    assertNull(find(details.getWindow().getDecorView(), "正在等待思考摘要…"));
    assertNotNull(find(details.getWindow().getDecorView(), "暂无摘要"));
    reasoning.detail = "远端随后返回摘要"; app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
    assertEquals(View.VISIBLE, ((View) card.getParent()).getVisibility());
    assertNotNull(find(details.getWindow().getDecorView(), reasoning.detail));
    details.dismiss();
  }

  @Test public void copyableBlocksAndReadOnlyButtons() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.readOnly=true;app.threadId="chat";
    app.items.add(new ChatItem("a","agentMessage","运行以下命令：\n```sh\ngit status\necho ready\n```\n然后查看结果。"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(),"复制内容块 1").performClick();
    android.content.ClipboardManager clipboard=(android.content.ClipboardManager)activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
    assertEquals("git status\necho ready\n",clipboard.getPrimaryClip().getItemAt(0).getText().toString());
    View resume=find(content(),"接续");
    java.lang.reflect.Field bar=MainActivity.class.getDeclaredField("readOnlyBar");bar.setAccessible(true);
    LinearLayout readOnly=(LinearLayout)bar.get(activity);
    assertEquals(1,readOnly.getChildCount());
    assertSame(resume,readOnly.getChildAt(0));
    assertNull(find(readOnly,"刷新"));assertNull(find(readOnly,"重连并接续"));
    capture("copy-blocks-readonly-single-resume");
  }

  @Test public void questionsRequireExplicitAnswerAndSurviveRotation() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.busy=true;app.threadId="chat";
    org.json.JSONObject req=Json.obj("id",17,"method","item/tool/requestUserInput","params",Json.obj("threadId","chat","isBlocking",true,"questions",new org.json.JSONArray().put(Json.obj("id","q","question","选择方案","options",new org.json.JSONArray().put(Json.obj("label","方案 A","description","优先兼容"))))));
    app.approvals.add(req);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertFalse(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled());assertSame(req,app.visibleApproval());
    find(dialog.getWindow().getDecorView(),"方案 A").performClick();assertTrue(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled());assertSame(req,app.visibleApproval());
    captureView(dialog.getWindow().getDecorView(),"question-choices-waiting");
    controller.recreate();activity=controller.get();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(((RadioButton)find(dialog.getWindow().getDecorView(),"方案 A")).isChecked());
    assertTrue(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled());assertSame(req,app.visibleApproval());
  }

  @Test public void minimizedQuestionStaysAboveComposerAndRestoresAfterRotation() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.busy=true;app.threadId="chat";
    org.json.JSONObject req=Json.obj("id",17,"method","item/tool/requestUserInput","params",Json.obj("threadId","chat","questions",
        new org.json.JSONArray().put(Json.obj("id","q","question","选择方案","options",new org.json.JSONArray().put(Json.obj("label","方案 A","description","优先兼容"))))));
    app.approvals.add(req);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(((TextView)find(dialog.getWindow().getDecorView(),"选择方案")).isTextSelectable());
    RadioButton option=(RadioButton)find(dialog.getWindow().getDecorView(),"方案 A");assertTrue(option.isTextSelectable());option.performClick();
    capture("question-before-minimize");
    find(dialog.getWindow().getDecorView(),"缩小提问").performClick();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    View bubble=find(content(),"恢复提问");assertEquals(View.VISIBLE,bubble.getVisibility());assertSame(req,app.visibleApproval());
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    View host=(View)((View)field.get(activity)).getParent();int[] bubblePos=new int[2],hostPos=new int[2];
    bubble.getLocationOnScreen(bubblePos);host.getLocationOnScreen(hostPos);
    assertTrue("bubble must sit above the input",bubblePos[1]+bubble.getHeight()<=hostPos[1]);
    capture("question-minimized");
    controller.recreate();activity=controller.get();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    bubble=find(content(),"恢复提问");assertEquals(View.VISIBLE,bubble.getVisibility());bubble.performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(((RadioButton)find(dialog.getWindow().getDecorView(),"方案 A")).isChecked());
    assertTrue(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled());assertSame(req,app.visibleApproval());
    assertEquals(View.INVISIBLE,bubble.getVisibility());
  }

  @Test public void minimizedQuestionsKeepTheirOwnAnswersAcrossConversations() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="chat";
    org.json.JSONObject first=Json.obj("id",1,"method","item/tool/requestUserInput","params",Json.obj("threadId","chat","questions",
        new org.json.JSONArray().put(Json.obj("id","q","question","问题 A","options",new org.json.JSONArray().put(Json.obj("label","答案 A"))))));
    org.json.JSONObject second=Json.obj("id",2,"method","item/tool/requestUserInput","params",Json.obj("threadId","other","questions",
        new org.json.JSONArray().put(Json.obj("id","q","question","问题 B","options",new org.json.JSONArray().put(Json.obj("label","答案 B"))))));
    app.approvals.add(first);app.inConversation("other",()->app.approvals.add(second));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture("question-cross-thread");
    android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    find(dialog.getWindow().getDecorView(),"答案 A").performClick();find(dialog.getWindow().getDecorView(),"缩小提问").performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    app.conversationStore.select("other");app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    RadioButton option=(RadioButton)find(dialog.getWindow().getDecorView(),"答案 B");assertNotNull(option);assertFalse(option.isChecked());
    option.performClick();find(dialog.getWindow().getDecorView(),"缩小提问").performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    app.conversationStore.select("chat");app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    View bubble=find(content(),"恢复提问");assertEquals(View.VISIBLE,bubble.getVisibility());bubble.performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(((RadioButton)find(dialog.getWindow().getDecorView(),"答案 A")).isChecked());assertNull(find(dialog.getWindow().getDecorView(),"答案 B"));
    assertSame(first,app.visibleApproval());
  }

  @Test public void replayPreservesMinimizedQuestionAndExpiredRequestRemovesIt() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="chat";
    org.json.JSONObject req=Json.obj("id",8,"method","item/tool/requestUserInput","params",Json.obj("threadId","chat","questions",
        new org.json.JSONArray().put(Json.obj("id","q","question","选择","options",new org.json.JSONArray().put(Json.obj("label","选项"))))));
    app.approvals.add(req);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    find(dialog.getWindow().getDecorView(),"选项").performClick();find(dialog.getWindow().getDecorView(),"缩小提问").performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    app.replaying=true;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(View.INVISIBLE,find(content(),"恢复提问").getVisibility());
    app.replaying=false;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    View bubble=find(content(),"恢复提问");assertEquals(View.VISIBLE,bubble.getVisibility());assertSame(req,app.visibleApproval());
    app.approvals.clear();app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(View.INVISIBLE,bubble.getVisibility());assertEquals("",app.questionUi.token);
  }

  @Test public void savedAsyncQuestionShowsChoicesAndKeepsPermission() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="chat";
    app.journal.apply(ConversationJournalTest.fixture("call"),"chat");app.syncJournalQuestions();app.effectivePermissionMode=PermissionMode.FULL;app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog.isShowing());assertNotNull(find(dialog.getWindow().getDecorView(),"A"));assertNotNull(find(dialog.getWindow().getDecorView(),"B"));
    assertFalse(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled());
    assertNotNull(find(content(),"权限：完全访问"));assertEquals(PermissionMode.INHERIT,app.permissionMode);
    captureView(dialog.getWindow().getDecorView(),"async-question-recovered");
    app.cancelQuestion(app.visibleApproval());app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertFalse(dialog.isShowing());assertNull(app.visibleApproval());assertEquals(PermissionMode.FULL,app.displayedPermission());
  }

  @Test
  public void conversationIdentityAndUsageAreVisible() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile();
    app.connected = true;
    app.threadId = "conversation-123";
    app.threadTitle = "接续远端对话";
    app.threadCwd = "/home/me/projects/remotesshapp";
    app.usage.update(Json.obj("rateLimits", Json.obj("primary", Json.obj("usedPercent", 25, "windowDurationMins", 300),
        "secondary", Json.obj("usedPercent", 10, "windowDurationMins", 10080))), true);
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(find(content(), "项目 · /home/me/projects/remotesshapp"));
    assertNotNull(find(content(), "剩余用量 · 5小时 75% · 7天 90%"));
    capture("conversation-context-usage");
    ((View) find(content(), "接续远端对话").getParent()).performClick();
    android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("当前项目与对话", dialog.getListView().getAdapter().getItem(0));
    dialog.getListView().performItemClick(null, 0, 0);
    dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(org.robolectric.Shadows.shadowOf(dialog).getMessage().toString().contains("conversation-123"));
    dialog.dismiss();
  }

  @Test
  @Config(qualifiers="zh-rCN-w360dp-h720dp-night-xhdpi")
  public void connectionEditorKeepsActionsVisibleAboveKeyboard() throws Exception {
    find(content(), "连接电脑").performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    ViewGroup editor = dialog.findViewById(R.id.connection_editor);
    captureView(editor, "connection-password");
    assertEquals(
        WindowManager.LayoutParams.MATCH_PARENT, dialog.getWindow().getAttributes().height);
    find(editor, "私钥登录").performClick();
    assertFalse(inputField(editor, "密码").isShown());
    assertTrue(inputField(editor, "私钥").isShown());
    find(editor, "项目与启动设置 ⌄").performClick();
    WindowInsets insets =
        new WindowInsets.Builder()
            .setInsets(WindowInsets.Type.systemBars(), Insets.of(0, 48, 0, 32))
            .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 560))
            .setVisible(WindowInsets.Type.ime(), true)
            .build();
    editor.dispatchApplyWindowInsets(insets);
    captureView(editor, "connection-keyboard");
    View save = find(editor, "保存并连接");
    // Measure inside the editor, independent of Robolectric's synthetic WindowManager.
    android.graphics.Rect visible =
        new android.graphics.Rect(0, 0, save.getWidth(), save.getHeight());
    editor.offsetDescendantRectToMyCoords(save, visible);
    assertTrue(save.getHeight() > 0);
    assertTrue(visible.top >= 0);
    assertTrue("Button must remain above IME", visible.bottom <= editor.getHeight() - 560);
    ScrollView form = (ScrollView) find(editor, "SSH 连接表单");
    form.fullScroll(View.FOCUS_DOWN);
    assertTrue("Long form must scroll", form.getScrollY() > 0);
    inputField(editor, "主机").setText("127.0.0.1");
    inputField(editor, "用户名").setText("fixture");
    inputField(editor, "端口").setText("65536");
    save.performClick();
    assertTrue(dialog.isShowing());
    assertNotNull(find(editor, "端口必须在 1–65535 之间"));
  }

  @Test
  @Config(qualifiers="zh-rCN-w320dp-h720dp-night-xhdpi")
  public void projectBrowserAndDirectoryPickerRender() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    Profile profile = new Profile();
    profile.name = "开发工作站";
    profile.cwd = "/projects/remotesshapp";
    profile.projects.add(profile.cwd);
    profile.projects.add("/projects/talk");
    app.profile = profile;
    app.vault.profiles.add(profile);
    app.connected = true;
    app.threads =
        new org.json.JSONArray()
            .put(Json.obj("id", "demo", "name", "开发极简 SSH 远程对话", "cwd", profile.cwd));
    app.changed();
    find(content(), "打开连接和聊天记录").performClick();
    android.app.Dialog browser = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View root = find(browser.getWindow().getDecorView(), "远程控制项目列表");
    assertNotNull(find(root, "remotesshapp"));
    captureView(root, "remote-projects");
    ((View) find(root, "remotesshapp").getParent()).performClick();
    assertNotNull(find(root, "在此项目新建对话"));
    assertNotNull(find(root, "开发极简 SSH 远程对话"));
    captureView(root, "remote-project-threads");
    browser.dismiss();
    DirectoryPicker picker = new DirectoryPicker(activity, app, true, path -> {});
    java.lang.reflect.Method display =
        DirectoryPicker.class.getDeclaredMethod("display", RemoteDirectory.class);
    display.setAccessible(true);
    java.lang.reflect.Field field = DirectoryPicker.class.getDeclaredField("dialog");
    field.setAccessible(true);
    android.app.Dialog dialog = (android.app.Dialog) field.get(picker);
    dialog.show();
    display.invoke(
        picker,
        new RemoteDirectory(
            "/projects", java.util.Arrays.asList("remotesshapp", "talk", "中文项目"), false));
    View directory = find(dialog.getWindow().getDecorView(), "远端目录选择器");
    assertNotNull(find(directory, "使用此文件夹"));
    assertNotNull(find(directory, "新建项目"));
    captureView(directory, "remote-directories");
    View create = find(directory, "新建项目"), choose = find(directory, "使用此文件夹");
    View up = find(directory, "上一级"), enter = find(directory, "输入路径");
    assertSame(create.getParent(), choose.getParent());
    assertSame(up.getParent(), enter.getParent());
    assertNotSame(up.getParent(), create.getParent());
    assertEquals(2, ((ViewGroup) up.getParent()).getChildCount());
    assertEquals(2, ((ViewGroup) create.getParent()).getChildCount());
    assertEquals(create.getTop(), choose.getTop());
    for (View button : new View[] {create, choose, up, enter}) {
      assertEquals(1, ((TextView) button).getLineCount());
      assertTrue(button.getWidth() > 0);
    }
    create.performClick();
    android.app.AlertDialog prompt = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertEquals("新建项目", shadowOf(prompt).getTitle().toString());
    prompt.dismiss();
    dialog.dismiss();
  }

  @Test public void streamingUpdatesDoNotRecreateBrowserConversationRows() {
    RemoteApp app = (RemoteApp) activity.getApplication();
    Profile profile = new Profile(); profile.name = "工作站";
    app.profile = profile; app.vault.profiles.add(profile); app.connected = true;
    app.threadId = "running"; app.busy = true; app.remoteRunning = true; app.turnId = "turn";
    app.threads = new org.json.JSONArray().put(Json.obj("id", "running", "name", "正在回复的对话",
        "status", Json.obj("type", "active")));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    find(content(), "打开连接和聊天记录").performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View root = find(dialog.getWindow().getDecorView(), "远程控制项目列表");
    View original = (View) find(root, "正在回复的对话").getParent();
    app.items.add(new ChatItem("a", "agentMessage", "第一个 token"));
    app.changed(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertSame(original, (View) find(root, "正在回复的对话").getParent());
    dialog.dismiss();
  }

  @Test
  public void errorBannerDoesNotDumpRemoteWarningIntoHome() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.error = "连接失败 · 远端握手\n\n原因：EOFException\n远端诊断输出：[UNDICI-EHPA] Warning";
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    TextView banner = (TextView) find(content(), "查看连接错误");
    assertFalse(banner.getText().toString().contains("UNDICI"));
    banner.performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertNotNull(find(dialog.getWindow().getDecorView(), app.error));
    assertNotNull(find(dialog.getWindow().getDecorView(), "复制诊断"));
  }

  @Test
  public void disconnectedHomeAndConnectionFormRender() throws Exception {
    assertNotNull(find(content(), "你的电脑，随时连接"));
    capture("phone-home");
    find(content(), "连接电脑").performClick();
    assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing());
    assertNotNull(
        find(
            org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView(),
            "主机"));
  }

  @Test
  public void conversationRendersStructuredItemsAndSurvivesRecreation() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    Profile p = new Profile();
    p.name = "开发电脑";
    p.host = "dev.example";
    p.user = "dev";
    app.profile = p;
    app.connected = true;
    app.threadId = "fixture-thread";
    app.items.add(new ChatItem("u1", "userMessage", "帮我检查一下这个项目，并介绍它的结构。"));
    app.items.add(new ChatItem("a1", "agentMessage", "我会先查看项目目录，再检查构建配置。"));
    ChatItem command = new ChatItem("c1", "commandExecution", "ls -la /workspace");
    command.status = "completed";
    command.detail = "app/\nbuild.gradle\nREADME.md";
    app.items.add(command);
    app.items.add(
        new ChatItem(
            "a2",
            "agentMessage",
            "## 项目概览\n"
                + "这是一个原生 Android 应用。\n\n"
                + "- **界面**：极简对话布局\n"
                + "- **连接**：SSH 加密通道\n\n"
                + "可以用以下命令构建：\n"
                + "```sh\n"
                + "./gradlew assembleDebug\n"
                + "```\n"
                + "接下来，你想检查哪一部分？"));
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
    capture("phone-chat");
    assertNotNull(find(content(), "消息输入框"));
    EditText input = (EditText) find(content(), "消息输入框");
    input.setText("尚未发送的草稿");
    controller.recreate();
    activity = controller.get();
    assertEquals("尚未发送的草稿", ((EditText) find(content(), "消息输入框")).getText().toString());
    assertEquals(4, app.items.size());
  }

  @Test
  @Config(qualifiers="zh-rCN-w1024dp-h768dp-xhdpi")
  public void tabletLayoutRenders() throws Exception {
    assertNotNull(find(content(), "最近的对话"));
    capture("tablet-home");
  }

  @Test
  @Config(qualifiers="zh-rCN-w411dp-h891dp-night-xhdpi")
  public void darkLayoutRenders() throws Exception {
    capture("phone-dark");
  }
  @Test public void conversationMenuDoesNotOpenNavigation() throws Exception {
    assertNotNull(contextRing(content()));
    contextRing(content()).performClick();
    android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("上下文信息", dialog.getListView().getAdapter().getItem(0));
    assertEquals("压缩上下文", dialog.getListView().getAdapter().getItem(1));
    assertEquals("新对话", dialog.getListView().getAdapter().getItem(2));
    assertEquals("最近一次错误", dialog.getListView().getAdapter().getItem(3));
    assertEquals(4,dialog.getListView().getAdapter().getCount());
    captureView(dialog.getWindow().getDecorView(), "conversation-menu");
  }

  @Test public void projectMenuDiffersFromHostMenu() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile();
    RemoteBrowser browser = new RemoteBrowser(activity, app, false, new RemoteBrowser.Actions() {
      public void connect(Profile p) {} public void add() {} public void settings() {}
      public void directories() {} public void diagnostics() {} public void chat() {}
    });
    assertArrayEquals(new String[]{"添加连接","编辑当前连接","刷新项目与对话","设置"},browser.menuLabels());
    browser.openProject("/work/project");
    assertArrayEquals(new String[]{"添加连接","编辑当前连接","刷新项目与对话","设置"},browser.menuLabels());
    app.connected = true;
    assertArrayEquals(new String[]{"添加连接","编辑当前连接","刷新项目与对话","设置","编辑服务商"},browser.menuLabels());
  }

  @Test public void readOnlyHistoryAcceptsDraftAndAttachmentSelectionWithoutSending() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.readOnly=true;app.threadId="history";
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    EditText draft=(EditText)find(content(),"消息输入框");assertTrue(draft.isEnabled());draft.setText("接续前准备的消息");
    assertEquals("接续前准备的消息",app.draftText);assertFalse(find(content(),"发送消息").isEnabled());
    find(content(),"添加附件").performClick();android.app.Dialog picker=org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertNotNull(find(picker.getWindow().getDecorView(),"选择文件"));picker.dismiss();assertTrue(app.readOnly);
    controller.recreate();activity=controller.get();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("接续前准备的消息",((EditText)find(content(),"消息输入框")).getText().toString());assertTrue(app.readOnly);
  }

  @Test public void remoteControlSecondMenuItemEditsCurrentConnection() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.profile.host="100.100.100.100";
    find(content(),"打开连接和聊天记录").performClick();android.app.Dialog browser=org.robolectric.shadows.ShadowDialog.getLatestDialog();
    find(browser.getWindow().getDecorView(),"远程控制菜单").performClick();
    android.app.AlertDialog menu=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("编辑当前连接",menu.getListView().getAdapter().getItem(1));menu.getListView().performItemClick(null,1,1);
    android.app.Dialog editor=org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertEquals("100.100.100.100",inputField(editor.findViewById(R.id.connection_editor),"主机").getText().toString());
    View shell=editor.getWindow().getDecorView();captureView(shell,"connection-editor-actions");
    ScrollView form=(ScrollView)find(shell,"SSH 连接表单");
    form.scrollTo(0,form.getChildAt(0).getHeight());
    captureLaidOutView(shell,"connection-editor-actions");
    editor.dismiss();browser.dismiss();
  }

  @Test public void tailscaleModePassesCredentialValidation() {
    find(content(), "连接电脑").performClick();
    android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    View editor = dialog.findViewById(R.id.connection_editor);
    find(editor, "Tailscale SSH（免密码）").performClick();
    inputField(editor, "主机").setText("100.109.221.115");
    inputField(editor, "用户名").setText("fixture");
    assertFalse(inputField(editor, "密码").isShown());
    assertFalse(inputField(editor, "私钥").isShown());
    find(editor, "保存并连接").performClick();
    RemoteApp app = (RemoteApp) activity.getApplication();
    // Robolectric has no AndroidKeyStore; reaching storage confirms no password gate.
    assertTrue(app.error, app.error.startsWith("保存失败"));
  }
  @Test public void generatedImageRendersAndOpensSavePicker() throws Exception {
    RemoteApp app = (RemoteApp) activity.getApplication();
    app.profile = new Profile(); app.profile.name = "测试主机"; app.connected = true;
    Bitmap sample = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(sample); canvas.drawColor(Color.rgb(44, 100, 165));
    Paint paint = new Paint(); paint.setColor(Color.WHITE); paint.setTextSize(35);
    canvas.drawText("Image preview fixture", 45, 160, paint);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream(); sample.compress(Bitmap.CompressFormat.PNG, 100, bytes); sample.recycle();
    ChatItem image = new ChatItem("image", "agentMessage", "这是生成的图片。");image.phase="final_answer";
    image.images.add("data:image/png;base64," + android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP));
    app.items.add(image);
    app.items.add(new ChatItem("reply", "agentMessage", "[下载报告](sandbox:/mnt/data/report.pdf)"));
    app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture("image-placeholder");
    ImageView preview = (ImageView) find(content(), "消息图片，点击查看大图");
    for (int i = 0; i < 150 && preview.getDrawable() == null; i++) {
      Thread.sleep(10); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));
    }
    assertNull(find(content(), "保存图片"));
    assertNotNull(preview.getDrawable());
    capture("image-and-download");
    preview.performClick();
    android.app.AlertDialog largeImage=(android.app.AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
    largeImage.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
    shadowOf(android.os.Looper.getMainLooper()).idle();
    org.robolectric.shadows.ShadowActivity.IntentForResult request = shadowOf(activity).getNextStartedActivityForResult();
    assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, request.intent.getAction());
    assertEquals(44, request.requestCode);
  }

  @Test public void savingGeneratedImageKeepsLargeInlineDataOutOfWindowState() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="image-state";
    String inline="iVBORw0KGgo"+"A".repeat(1024*1024);
    ChatItem image=ChatItem.from(Json.obj("id","generated","type","imageGeneration","savedPath","/work/photo.png","result",inline));
    image.turnId="turn";app.items.add(image);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    ImageView preview=(ImageView)find(content(),"消息图片，点击查看大图");assertNotNull(preview);preview.performClick();
    android.app.AlertDialog dialog=(android.app.AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
    shadowOf(android.os.Looper.getMainLooper()).idle();
    android.os.Bundle saved=new android.os.Bundle();controller.saveInstanceState(saved);
    assertEquals("/work/photo.png",saved.getString("download"));
    assertTrue("saved state must contain only a short cache identity",saved.getString("downloadScope","").length()<100);
  }

  @Test public void answeredAsyncDeliveryShowsOnlyQuestionCardAfterRecreation() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="chat";
    org.json.JSONObject req=InteractionHistoryTest.question("echo","t1");app.interactions.question(req);
    ChatItem echo=InteractionHistoryTest.message("echo","agentMessage","t1","选择方案");echo.phase="final_answer";
    app.items.add(echo);app.items.add(InteractionHistoryTest.message("answer","userMessage","t2","回答上一轮的问题：\n选择方案\nB\n\n"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(find(content(),"交互提问 · 已回答"));assertNull(find(content(),"回复"));assertNotNull(find(content(),"✓  B"));
    find(content(),"复制交互问答").performClick();
    android.content.ClipboardManager clipboard=(android.content.ClipboardManager)activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
    assertEquals("选择方案\n○ A — 优先兼容\n✓ B\n回答：B",clipboard.getPrimaryClip().getItemAt(0).getText().toString());
    capture("async-question-without-echo");
    controller.recreate();activity=controller.get();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertNotNull(find(content(),"交互提问 · 已回答"));assertNull(find(content(),"回复"));assertEquals(2,app.items.size());
  }

  @Test public void draftThumbnailOpensOriginalDuringRunWithoutRemovingOrSending() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="chat";app.turnId="running";app.busy=true;
    Bitmap original=Bitmap.createBitmap(900,450,Bitmap.Config.ARGB_8888);new Canvas(original).drawColor(Color.rgb(44,100,165));
    ByteArrayOutputStream bytes=new ByteArrayOutputStream();original.compress(Bitmap.CompressFormat.PNG,100,bytes);original.recycle();
    String source="data:image/png;base64,"+android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
    Bitmap thumbnail=Bitmap.createBitmap(32,16,Bitmap.Config.ARGB_8888);app.draftImages.add(source);app.draftImagePreviews.put(source,thumbnail);
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertTrue(find(content(),"待发送图片 1").performClick());
    android.app.Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();assertTrue(dialog.isShowing());
    ZoomImageView image=(ZoomImageView)find(dialog.getWindow().getDecorView(),"原图预览");
    for(int i=0;i<150 && org.robolectric.util.ReflectionHelpers.getField(image,"document")==null;i++){Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));}
    ImageDocument document=org.robolectric.util.ReflectionHelpers.getField(image,"document");assertNotNull(document);Bitmap displayed=document.overview;
    assertEquals(900,displayed.getWidth());assertEquals(450,displayed.getHeight());assertFalse(thumbnail.isRecycled());
    assertEquals(1,app.draftImages.size());assertTrue(app.busy);captureView(dialog.getWindow().getDecorView(),"draft-original-preview");
    dialog.dismiss();for(int i=0;i<150 && !displayed.isRecycled();i++){Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idle();}assertTrue(displayed.isRecycled());assertFalse(thumbnail.isRecycled());
    app.draftImagePreviews.clear();app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertTrue("Restored drafts with no cached thumbnail also open the original",find(content(),"待发送图片 1").performClick());
    dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();assertTrue(dialog.isShowing());dialog.dismiss();
    find(content(),"移除图片 1").performClick();assertTrue(app.draftImages.isEmpty());
    assertFalse(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing());assertTrue(app.busy);
    thumbnail.recycle();
  }

  @Test public void conversationShowsTypedQuestionHistoryAndCopyActions() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="chat";
    org.json.JSONObject req=InteractionHistoryTest.question("fixture","t1");app.interactions.question(req);
    app.interactions.answered(req,Json.obj("answers",Json.obj("q0",Json.obj("answers",new org.json.JSONArray().put("B")))));
    ChatItem progress=InteractionHistoryTest.message("progress","agentMessage","t1","正在检查项目结构。"),result=InteractionHistoryTest.message("result","agentMessage","t1","输出结果：\n```text\n版本 1.0.35\n```" );
    progress.phase="commentary";result.phase="final_answer";
    String userText="请检查项目，并确认交互式提问的显示和回答状态是否正常。";
    app.items.add(InteractionHistoryTest.message("u","userMessage","t1",userText));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    capture("user-message-copy-position-"+((activity.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES?"dark":"light"));
    find(content(),"复制消息").performClick();
    android.content.ClipboardManager clipboard=(android.content.ClipboardManager)activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
    assertEquals(userText,clipboard.getPrimaryClip().getItemAt(0).getText().toString());
    app.items.add(progress);
    ChatItem reasoning=InteractionHistoryTest.message("reason","reasoning","t1","思考过程");reasoning.detail="优先检查关键流程";reasoning.status="completed";app.items.add(reasoning);
    app.items.add(result);app.items.add(InteractionHistoryTest.message("a","userMessage","t2","回答上一轮的问题：\n选择方案\nB\n\n"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));capture("typed-conversation-history-"+((activity.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES?"dark":"light"));
    assertNull(find(content(),"进展"));assertNotNull(find(content(),"正在检查项目结构。"));assertNotNull(find(content(),"回复"));assertNotNull(find(content(),"交互提问 · 已回答"));assertNull(find(content(),"你的回答"));assertNull(find(content(),"复制问答回答"));
    assertNotNull(find(content(),"✓  B"));assertNotNull(find(content(),"✓  优先检查关键流程  ›"));
    find(content(),"复制交互问答").performClick();
    assertEquals("选择方案\n○ A — 优先兼容\n✓ B\n回答：B",clipboard.getPrimaryClip().getItemAt(0).getText().toString());
    find(content(),"复制内容块 1").performClick();assertEquals("版本 1.0.35\n",clipboard.getPrimaryClip().getItemAt(0).getText().toString());
    controller.recreate();activity=controller.get();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));assertNotNull(find(content(),"交互提问 · 已回答"));assertNull(find(content(),"你的回答"));
    app.items.clear();app.interactions=new InteractionHistory();
    ChatItem before=new ChatItem("before","fileChange","文件更改");before.status="completed";app.items.add(before);
    ChatItem paragraph=new ChatItem("paragraph","agentMessage","\n\n关键回归检查已通过：运行中选附件、文件原样上传、附件单独发送、引导失败后的保留，以及排队附件与新草稿的隔离都正常。复制按钮的位置和接续动画也已核对；正在跑完整测试和安装包检查。\n\n");
    paragraph.phase="commentary";app.items.add(paragraph);
    ChatItem after=new ChatItem("after","commandExecution","检查安装包");after.status="completed";app.items.add(after);
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    capture("progress-paragraph-spacing-"+((activity.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES?"dark":"light"));
  }

  private View messageWrap(String id) throws Exception {
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("order");field.setAccessible(true);
    java.util.List<?> order=(java.util.List<?>)field.get(activity);
    field=MainActivity.class.getDeclaredField("messages");field.setAccessible(true);
    return ((LinearLayout)field.get(activity)).getChildAt(order.indexOf(id));
  }
  private void assertGap(String before,String after,int gap) throws Exception {
    View a=messageWrap(before),b=messageWrap(after);float density=activity.getResources().getDisplayMetrics().density;
    assertEquals(before+" → "+after,Math.round(gap*density),b.getTop()-a.getBottom());
  }
  private void verifyConversationSpacing(String screenshot) throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="spacing";
    app.threadCwd="/home/example/AI-Workspace/装修效果图";
    app.usage.update(Json.obj("rateLimits",Json.obj("primary",Json.obj("usedPercent",76,"windowDurationMins",300),"secondary",Json.obj("usedPercent",78,"windowDurationMins",10080))),true);
    for(int i=0;i<60;i++){ChatItem hidden=InteractionHistoryTest.message("hidden"+i,"reasoning","old","思考过程");hidden.status="completed";app.items.add(hidden);}
    ChatItem first=InteractionHistoryTest.message("first","commandExecution","q-turn","检查项目路径"),second=InteractionHistoryTest.message("second","commandExecution","q-turn","读取已有记录");
    first.status=second.status="completed";app.items.add(first);app.items.add(second);
    org.json.JSONObject req=Json.obj("method",ConversationJournal.METHOD,"params",Json.obj("callId","spacing-q","turnId","q-turn","questions",new org.json.JSONArray().put(Json.obj("id","q0","question","请补充房屋所在城市，以及是否有地暖。没有量过的部分可写暂不清楚。"))));
    app.interactions.question(req);app.interactions.answered(req,Json.obj("answers",Json.obj("q0",Json.obj("answers",new org.json.JSONArray().put("有地暖，房在西安。其他不清楚。")))));
    ChatItem third=InteractionHistoryTest.message("third","commandExecution","work","检查尺寸与管线"),fourth=InteractionHistoryTest.message("fourth","commandExecution","work","更新方案");third.status=fourth.status="completed";
    ChatItem progress=InteractionHistoryTest.message("paragraph","agentMessage","work","\n\n已记录城市与地暖信息，窗宽先按可调整的估算建模，并明确标注。\n\n\n灯光以 3000K 为基础，厨房和书桌补充任务光。\n\n");progress.phase="commentary";
    ChatItem reply=InteractionHistoryTest.message("reply","agentMessage","work","\n\n方案已经更新。\n\n请核对尺寸。\n\n");reply.phase="final_answer";
    ChatItem user=InteractionHistoryTest.message("user","userMessage","next","先按这个方案继续。");
    app.items.add(third);app.items.add(progress);app.items.add(fourth);app.items.add(reply);app.items.add(user);
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture(screenshot);
    ConversationScrollView scroll=(ConversationScrollView)find(content(),"对话消息");scroll.scrollTo(0,0);captureLaidOutView(content(),screenshot);
    assertGap("activity-q-turn-first","interaction-call:spacing-q",8);assertGap("interaction-call:spacing-q","third",8);
    assertGap("third","paragraph",6);assertGap("paragraph","fourth",6);assertGap("fourth","reply",8);assertGap("reply","user",8);
    android.graphics.Rect history=new android.graphics.Rect(),firstRect=new android.graphics.Rect();find(content(),"加载更早的消息").getGlobalVisibleRect(history);messageWrap("activity-q-turn-first").getGlobalVisibleRect(firstRect);
    assertEquals("History button has the same compact gap as cards",Math.round(8*activity.getResources().getDisplayMetrics().density),firstRect.top-history.bottom);
    assertEquals("History button aligns with the messages",firstRect.left,history.left);assertEquals(firstRect.right,history.right);
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("projectLabel");field.setAccessible(true);TextView path=(TextView)field.get(activity);
    field=MainActivity.class.getDeclaredField("usageLabel");field.setAccessible(true);TextView usage=(TextView)field.get(activity);
    assertEquals(0,path.getPaddingBottom()+usage.getPaddingTop());
    assertNotNull(find(content(),"交互提问 · 已回答"));assertNotNull(find(content(),"复制消息"));assertNotNull(find(content(),"复制回复"));
    scroll.follow();app.items.get(10).status="inProgress";app.items.get(10).detail="读取上下文";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture(screenshot+"-reasoning-update");
    assertEquals(View.VISIBLE,messageWrap("hidden10").getVisibility());assertGap("hidden10","activity-q-turn-first",2);
    assertGap("activity-q-turn-first","interaction-call:spacing-q",8);assertGap("interaction-call:spacing-q","third",8);
  }
  @Test public void conversationSpacingIsBalancedAcrossCardsParagraphsAndHistory() throws Exception {verifyConversationSpacing("conversation-spacing-light");}
  @Test @Config(sdk={26,35}) public void newSummaryAnimatesButHistoryRebuildAndThreadSwitchStayStill() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="summary-rebuild";app.turnId="turn";app.busy=true;
    ChatItem edit=ChatItem.from(Json.obj("id","edit","type","fileChange","changes",
        new org.json.JSONArray().put(Json.obj("path","src/Main.java","diff","@@ -1 +1 @@\n-old\n+new\n"))));edit.turnId="turn";
    ChatItem answer=new ChatItem("answer","agentMessage","Done");answer.turnId="turn";answer.phase="commentary";
    app.items.add(edit);app.items.add(answer);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    answer.phase="final_answer";app.turnId="";app.busy=false;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("activityViews");field.setAccessible(true);
    java.util.Map<?,?> views=(java.util.Map<?,?>)field.get(activity);ToolActivityGroupView first=(ToolActivityGroupView)views.get("files-turn");
    assertNotNull(first);java.lang.reflect.Field initial=ToolActivityGroupView.class.getDeclaredField("animateInitialSummary");initial.setAccessible(true);
    assertTrue("a newly completed summary gets an initial animation (recovery="+app.recoveryInProgress()+", readOnly="+app.readOnly+")",initial.getBoolean(first));
    assertTrue("a newly completed summary still rolls once",first.countsAnimating() || first.countTransitioned("header",0,"+","0","1"));
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(700));assertFalse(first.countsAnimating());
    app.items.add(0,new ChatItem("earlier","userMessage","Earlier"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    ToolActivityGroupView rebuilt=(ToolActivityGroupView)views.get("files-turn");
    assertNotNull(rebuilt);assertNotSame("changing earlier content rebuilds the card",first,rebuilt);
    assertFalse("the same historical summary must not roll again",rebuilt.countsAnimating());
    app.threadId="other-thread";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    ToolActivityGroupView switched=(ToolActivityGroupView)views.get("files-turn");assertNotNull(switched);
    assertFalse("a summary loaded in another thread stays still",switched.countsAnimating());
    app.readOnly=true;ChatItem older=ChatItem.from(Json.obj("id","older-edit","type","fileChange","changes",
        new org.json.JSONArray().put(Json.obj("path","src/Old.java","diff","-old\n+new\n"))));older.turnId="old-turn";
    ChatItem oldAnswer=new ChatItem("old-answer","agentMessage","Earlier result");oldAnswer.turnId="old-turn";oldAnswer.phase="final_answer";
    app.items.add(older);app.items.add(oldAnswer);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    ToolActivityGroupView loaded=(ToolActivityGroupView)views.get("files-old-turn");assertNotNull(loaded);
    assertFalse("summaries loaded during read-only history must stay still",loaded.countsAnimating());
  }

  @Test public void activityGroupAndFinalDiffCardExpandWithoutLosingFileCounts() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="timeline";
    ChatItem command=ChatItem.from(Json.obj("id","cmd","type","commandExecution","command","git diff --check"));command.turnId="turn";
    ChatItem edit=ChatItem.from(Json.obj("id","edit","type","fileChange","changes",
        new org.json.JSONArray().put(Json.obj("path","src/Main.java","diff","@@ -1 +1,2 @@\n-old\n+new\n+more\n"))));edit.turnId="turn";
    ChatItem reply=new ChatItem("reply","agentMessage","完成修改。");reply.turnId="turn";reply.phase="final_answer";
    app.items.add(command);app.items.add(edit);app.items.add(reply);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("activityViews");field.setAccessible(true);
    java.util.Map<?,?> groups=(java.util.Map<?,?>)field.get(activity);
    ToolActivityGroupView actions=(ToolActivityGroupView)groups.get("activity-turn-cmd");
    ToolActivityGroupView files=(ToolActivityGroupView)groups.get("files-turn");
    assertNotNull(actions);assertNotNull(files);
    assertEquals(View.GONE,actions.getChildAt(1).getVisibility());
    actions.getChildAt(0).performClick();files.getChildAt(0).performClick();
    assertEquals(View.VISIBLE,actions.getChildAt(1).getVisibility());
    LinearLayout fileRow=(LinearLayout)((LinearLayout)((LinearLayout)files.getChildAt(1)).getChildAt(0)).getChildAt(0);
    assertTrue(((TextView)fileRow.getChildAt(1)).getText().toString().contains("src/Main.java"));
    assertTrue(((TextView)files.getChildAt(0)).getText().toString().contains("+2 −1"));
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(1200));
    android.text.Spanned settled=(android.text.Spanned)((TextView)files.getChildAt(0)).getText();
    int statsStart=settled.toString().indexOf("+2");assertTrue(statsStart>=0);
    assertEquals("the numbers stop rolling even though the static arrow is an inline icon",0,
        settled.getSpans(statsStart,statsStart+"+2 −1".length(),android.text.style.ReplacementSpan.class).length);
    capture("nested-tool-actions-and-final-diff");
    fileRow.performClick();
    LinearLayout expandedFile=(LinearLayout)((LinearLayout)files.getChildAt(1)).getChildAt(0);
    ToolInlineDetailView code=(ToolInlineDetailView)expandedFile.getChildAt(1);
    assertTrue(((TextView)((HorizontalScrollView)code.getChildAt(0)).getChildAt(0)).getText().toString().contains("+new"));
    capture("nested-inline-code-diff");
  }
  @Test public void readingBubbleRestoresDraftAndReadOnlyControlsStayBehindComposer() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.readOnly=true;app.threadId="history";app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    EditText draft=(EditText)find(content(),"消息输入框");draft.setText("未发送草稿");draft.clearFocus();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("readOnlyBar");field.setAccessible(true);
    View readOnly=(View)field.get(activity);
    assertTrue(readOnly.getParent() instanceof LinearLayout);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);
    TextView compact=(TextView)((FrameLayout)composer.getParent()).getChildAt(1);
    assertEquals("发送消息",compact.getText().toString());
    compact.performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    assertEquals("未发送草稿",draft.getText().toString());
    assertEquals(View.VISIBLE,draft.getVisibility());
    IconView enlarge=(IconView)((FrameLayout)composer.getChildAt(1)).getChildAt(2);
    enlarge.performClick();assertEquals("收起输入框",enlarge.getContentDescription());
    chrome.restore();assertEquals("放大输入框",enlarge.getContentDescription());
  }
  @Test public void expandedComposerBeforeResumeKeepsInputAndResumeSeparate() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.readOnly=true;app.threadId="history";app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    capture("before-resume-normal-composer");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);
    field=MainActivity.class.getDeclaredField("readOnlyBar");field.setAccessible(true);
    LinearLayout readOnly=(LinearLayout)field.get(activity);
    TextView resume=(TextView)readOnly.getChildAt(0);
    assertTrue(resume.getWidth()<composer.getWidth()/2);
    int[] resumeLocation=new int[2],composerLocation=new int[2];
    readOnly.getLocationOnScreen(resumeLocation);composer.getLocationOnScreen(composerLocation);
    assertTrue(resumeLocation[1]+readOnly.getHeight()<composerLocation[1]);
    FrameLayout inputLayer=(FrameLayout)composer.getChildAt(1);
    EditText input=(EditText)inputLayer.getChildAt(0);
    assertEquals(input.getHeight(),inputLayer.getHeight());
    IconView enlarge=(IconView)((FrameLayout)composer.getChildAt(1)).getChildAt(2);
    enlarge.performClick();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    capture("before-resume-expanded-composer");
    assertEquals(Gravity.TOP|Gravity.START,input.getGravity()&(Gravity.VERTICAL_GRAVITY_MASK|Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK));
    assertEquals(input.getHeight(),composer.getChildAt(1).getHeight());
    assertTrue(((View)composer.getParent()).getClipToOutline());
    assertEquals(View.VISIBLE,readOnly.getVisibility());
    int[] buttonLocation=new int[2];
    View controls=composer.getChildAt(2);controls.getLocationOnScreen(buttonLocation);
    assertTrue("controls lost height: composer="+composer.getHeight()+" input="+input.getHeight(),
        controls.getHeight()>=activity.getResources().getDisplayMetrics().density*40);
    assertTrue("controls below screen: top="+buttonLocation[1]+" height="+controls.getHeight()+
        " composer="+composer.getHeight()+" input="+input.getHeight(),
        buttonLocation[1]+controls.getHeight()<=activity.getResources().getDisplayMetrics().heightPixels);
    enlarge.performClick();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    assertEquals(View.VISIBLE,readOnly.getVisibility());
    input.requestFocus();assertEquals(View.VISIBLE,readOnly.getVisibility());
  }
  @Test @Config(sdk={26,35}) public void runningSpinnerDrawsAndRecoversThroughChromeTransitions() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="running-visual";app.busy=true;app.turnId="turn";
    app.items.add(new ChatItem("item","agentMessage","Content"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("runningIndicator");field.setAccessible(true);
    ImageView indicator=(ImageView)field.get(activity);assertEquals(View.VISIBLE,indicator.getVisibility());
    captureLaidOutView(content(),"running-header-fixed");
    LoadingSpinner spinner=(LoadingSpinner)indicator.getDrawable();assertTrue(spinner.isRunning());
    int width=indicator.getWidth(),height=indicator.getHeight();assertEquals(width,height);assertTrue(width>0);
    Bitmap first=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);indicator.draw(new Canvas(first));
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(180));
    Bitmap second=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);indicator.draw(new Canvas(second));
    assertFalse("spinner must draw and visibly rotate",first.sameAs(second));
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
    app.busy=false;app.turnId="";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals(View.GONE,indicator.getVisibility());assertFalse(spinner.isRunning());
    app.busy=true;app.turnId="next";app.changed();chrome.setCompact(false);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(View.VISIBLE,indicator.getVisibility());assertTrue(spinner.isRunning());
    assertEquals(1f,indicator.getAlpha(),.001f);assertEquals(1f,indicator.getScaleX(),.001f);
    assertEquals(1f,indicator.getScaleY(),.001f);assertEquals(0f,indicator.getTranslationX(),.001f);
    controller.pause().stop();assertFalse(spinner.isRunning());controller.start().resume();
    assertTrue("returning to the foreground restarts the active indicator",spinner.isRunning());
  }

  @Test @Config(sdk={26,35}) public void initialHomeHidesReconnectUntilAConversationExists() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.connected=false;app.connecting=false;
    app.busy=false;app.profile=null;app.threadId="";app.readOnly=false;app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("readOnlyBar");field.setAccessible(true);
    View bar=(View)field.get(activity);assertEquals("fresh home has no reconnect control",View.GONE,bar.getVisibility());
    app.profile=new Profile();app.profile.lastThread="saved";app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    assertEquals("a saved profile alone does not show a resume control",View.GONE,bar.getVisibility());
    app.threadId="offline";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    assertEquals("a disconnected conversation still offers reconnect",View.VISIBLE,bar.getVisibility());
  }

  @Test @Config(sdk={26,35},qualifiers="zh-rCN-w411dp-h891dp-night-xhdpi")
  public void compactTopButtonsUseJumpGlassAndExpandedHeaderIsBlack() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="glass-style";app.items.add(new ChatItem("one","agentMessage","Content"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("headerOverlay");field.setAccessible(true);
    ConversationHeaderOverlay overlay=(ConversationHeaderOverlay)field.get(activity);
    assertEquals(Color.BLACK,((android.graphics.drawable.ColorDrawable)overlay.header.getBackground()).getColor());
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    field=MainActivity.class.getDeclaredField("headerMotion");field.setAccessible(true);Object motion=field.get(activity);
    for(String name:new String[]{"left","right"}){
      field=ConversationHeaderMotion.class.getDeclaredField(name);field.setAccessible(true);View button=(View)field.get(motion);
      android.graphics.drawable.LayerDrawable background=(android.graphics.drawable.LayerDrawable)button.getBackground();
      android.graphics.drawable.InsetDrawable inset=(android.graphics.drawable.InsetDrawable)background.getDrawable(0);
      assertTrue(name+" uses the same glass as jump",inset.getDrawable() instanceof ConversationGlass);
      assertEquals(255,inset.getDrawable().getAlpha());
    }
    field=ConversationHeaderMotion.class.getDeclaredField("bubble");field.setAccessible(true);View bubble=(View)field.get(motion);
    assertTrue(bubble.getBackground() instanceof ConversationGlass);
    field=MainActivity.class.getDeclaredField("jump");field.setAccessible(true);assertTrue(((View)field.get(activity)).getBackground() instanceof ConversationGlass);
    assertEquals(0,overlay.header.getBackground().getAlpha());
    chrome.setCompact(false);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    assertEquals(255,overlay.header.getBackground().getAlpha());
  }

  @Test @Config(sdk={26,35},qualifiers="zh-rCN-w411dp-h891dp-notnight-xhdpi")
  public void lightCompactSideButtonsAreOpaqueWhileRetainingTouchTargets() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="light-surfaces";app.busy=true;app.turnId="turn";app.items.add(new ChatItem("one","agentMessage","Content"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    field=MainActivity.class.getDeclaredField("headerMotion");field.setAccessible(true);Object motion=field.get(activity);
    for(String name:new String[]{"left","right"}){
      field=ConversationHeaderMotion.class.getDeclaredField(name);field.setAccessible(true);View button=(View)field.get(motion);
      android.graphics.drawable.LayerDrawable layers=(android.graphics.drawable.LayerDrawable)button.getBackground();
      android.graphics.drawable.InsetDrawable inset=(android.graphics.drawable.InsetDrawable)layers.getDrawable(0);
      assertEquals("light buttons are opaque",255,inset.getDrawable().getAlpha());
      assertEquals(Math.round(48*activity.getResources().getDisplayMetrics().density),button.getWidth());
    }
    captureLaidOutView(content(),"light-recessed-controls");
  }

  @Test @Config(sdk={26,35}) public void disconnectedResumeRemainsVisibleAcrossEditorAndChromeStates() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=false;
    app.threadId="offline-history";app.readOnly=false;app.connecting=false;app.busy=false;app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("readOnlyBar");field.setAccessible(true);
    View bar=(View)field.get(activity);assertEquals(View.VISIBLE,bar.getVisibility());
    field=MainActivity.class.getDeclaredField("resumeButton");field.setAccessible(true);TextView resume=(TextView)field.get(activity);
    assertTrue(resume.isEnabled());assertEquals(UiText.get(R.string.ui_reconnect_and_resume),resume.getText());
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);LinearLayout composer=(LinearLayout)field.get(activity);
    ((FrameLayout)composer.getChildAt(1)).getChildAt(2).performClick();
    EditText input=(EditText)find(content(),"消息输入框");input.requestFocus();
    java.lang.reflect.Method size=MainActivity.class.getDeclaredMethod("sizeComposer",boolean.class);size.setAccessible(true);size.invoke(activity,true);
    assertEquals("keyboard and enlarged input must not hide resume",View.VISIBLE,bar.getVisibility());
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(View.VISIBLE,bar.getVisibility());
    field=MainActivity.class.getDeclaredField("headerOverlay");field.setAccessible(true);
    ConversationHeaderOverlay overlay=(ConversationHeaderOverlay)field.get(activity);
    assertEquals("compact background is fully transparent",0,overlay.header.getBackground().getAlpha());
    chrome.setCompact(false);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(255,overlay.header.getBackground().getAlpha());
    field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);View scroll=(View)field.get(activity);
    assertEquals("timeline extends behind the header",0,((View)scroll.getParent()).getTop());
    app.connected=true;app.readOnly=false;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    assertEquals(View.GONE,bar.getVisibility());
  }

  @Test public void resumeStaysNearHeaderAndSeparateFromJumpAcrossRecoveryStates() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.readOnly=true;app.threadId="history";
    for(int i=0;i<30;i++)app.items.add(new ChatItem("old-"+i,"agentMessage","Message "+i+"\nMore history"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));capture("resume-at-top");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.follow();scroll.pin();
    scroll.scrollBy(0,-Math.round(300*activity.getResources().getDisplayMetrics().density));layoutContent();
    field=MainActivity.class.getDeclaredField("readOnlyBar");field.setAccessible(true);
    View bar=(View)field.get(activity);
    field=MainActivity.class.getDeclaredField("resumeButton");field.setAccessible(true);
    TextView resume=(TextView)field.get(activity);
    field=MainActivity.class.getDeclaredField("jump");field.setAccessible(true);View jump=(View)field.get(activity);
    field=MainActivity.class.getDeclaredField("headerDetails");field.setAccessible(true);View details=(View)field.get(activity);
    assertEquals(View.VISIBLE,bar.getVisibility());assertEquals(View.VISIBLE,jump.getVisibility());
    Rect resumeBounds=new Rect(),jumpBounds=new Rect(),headerBounds=new Rect();
    assertTrue(resume.getGlobalVisibleRect(resumeBounds));assertTrue(jump.getGlobalVisibleRect(jumpBounds));
    assertTrue(details.getGlobalVisibleRect(headerBounds));
    assertFalse("resume and jump must not overlap",Rect.intersects(resumeBounds,jumpBounds));
    assertTrue("resume follows the top information",resumeBounds.top>=headerBounds.bottom);
    assertTrue("resume stays close to the header",resumeBounds.top-headerBounds.bottom<=
        Math.round(10*activity.getResources().getDisplayMetrics().density));
    int width=resume.getWidth(),height=resume.getHeight();
    app.replaying=true;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    assertEquals("resume shape stays stable while synchronizing",width,resume.getWidth());assertEquals(height,resume.getHeight());
    app.replaying=false;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    assertEquals(width,resume.getWidth());assertEquals(height,resume.getHeight());
    captureLaidOutView(content(),"resume-and-jump-separated");
  }
  @Test public void fileSummaryCanRepeatedlyExpandAndShowInlineColoredDiff() {
    UiText.initialize(activity.getApplication());
    DialogUi ui=new DialogUi(activity,Color.BLACK,0xffeeeeee,0xffaaaaaa,0xff303030,0xff444444);
    ChatItem summary=new ChatItem("files-five","fileSummary","已更改 5 个文件");summary.detail="+5 −5";
    for(int i=0;i<5;i++){
      ChatItem file=new ChatItem("file-"+i,"fileChange","File"+i+".java");
      file.detail="@@ -1 +1 @@\n-old\n+new\n";
      file.changes=new org.json.JSONArray().put(Json.obj("path",file.text,"diff",file.detail));
      summary.children.add(file);
    }
    ToolActivityGroupView card=new ToolActivityGroupView(activity,ui,summary,new java.util.HashSet<>(),item->{});
    card.getChildAt(0).performClick();
    LinearLayout content=(LinearLayout)card.getChildAt(1);
    assertEquals(4,content.getChildCount());
    content.getChildAt(3).performClick();assertEquals(6,content.getChildCount());
    content.getChildAt(5).performClick();assertEquals(4,content.getChildCount());
    LinearLayout first=(LinearLayout)content.getChildAt(0);
    first.getChildAt(0).performClick();
    first=(LinearLayout)content.getChildAt(0);
    assertEquals(3,first.getChildCount());
    ToolInlineDetailView inline=(ToolInlineDetailView)first.getChildAt(1);
    HorizontalScrollView code=(HorizontalScrollView)inline.getChildAt(0);
    TextView source=(TextView)code.getChildAt(0);
    assertTrue(source.getText().toString().contains("+new"));
    assertTrue(source.getText() instanceof android.text.Spanned);
  }
  @Test public void liveReasoningAndToolsFoldTogetherWithReadableDetails() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="chat";app.busy=true;app.turnId="turn";
    ChatItem thought=new ChatItem("thought","reasoning","思考过程");
    thought.turnId="turn";thought.status="inProgress";thought.detail="先检查文件，再核对输出。";
    ChatItem command=new ChatItem("command","commandExecution","git diff --check");
    command.turnId="turn";command.detail="检查通过";
    ChatItem edit=ChatItem.from(Json.obj("id","edit","type","fileChange","changes",
        new org.json.JSONArray().put(Json.obj("path","src/Main.java","diff","@@ -1 +1 @@\n-old\n+new\n"))));
    edit.turnId="turn";
    app.items.add(thought);app.items.add(command);app.items.add(edit);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("activityViews");field.setAccessible(true);
    java.util.Map<?,?> groups=(java.util.Map<?,?>)field.get(activity);
    ToolActivityGroupView group=(ToolActivityGroupView)groups.get("activity-turn-thought");
    assertNotNull(group);
    TextView header=(TextView)group.getChildAt(0);
    assertFalse(header.getText().toString().contains("思考过程"));
    assertTrue(header.getText().toString().contains("+1 −1"));
    assertFalse("unchanged values remain still",group.countsAnimating());
    group.getChildAt(0).performClick();
    LinearLayout children=(LinearLayout)group.getChildAt(1);
    assertEquals(3,children.getChildCount());
    ((LinearLayout)children.getChildAt(0)).getChildAt(0).performClick();
    ToolInlineDetailView prose=(ToolInlineDetailView)((LinearLayout)children.getChildAt(0)).getChildAt(1);
    assertEquals("先检查文件，再核对输出。",((TextView)prose.getChildAt(0)).getText().toString());
    ((LinearLayout)children.getChildAt(2)).getChildAt(0).performClick();
    ToolInlineDetailView diff=(ToolInlineDetailView)((LinearLayout)children.getChildAt(2)).getChildAt(1);
    TextView code=(TextView)((HorizontalScrollView)diff.getChildAt(0)).getChildAt(0);
    assertTrue(code.getText().toString().contains("+new"));
    assertTrue(code.getText() instanceof android.text.Spanned);
    capture("live-reasoning-tool-group");
    field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.follow();scroll.pin();
    edit.changes=new org.json.JSONArray().put(Json.obj("path","src/Main.java","diff","@@ -1 +1,2 @@\n-old\n+new\n+more\n"));
    edit.detail="@@ -1 +1,2 @@\n-old\n+new\n+more\n";app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(45));
    assertTrue("changed total rolls from its old value",group.countTransitioned("header",0,"+","1","2"));
    assertFalse("unchanged deletion count remains still",group.countAnimating("header",1,"−"));
    assertTrue("changed visible file count rolls from its old value",group.countTransitioned("file:edit",0,"+","1","2"));
    app.turnId="";app.busy=false;app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertFalse("task completion settles all counters immediately",group.countsAnimating());
  }
  @Test public void runningFileNumbersOnlyRollOnChangeAndStopWhenTurnCompletes() {
    UiText.initialize(activity.getApplication());
    DialogUi ui=new DialogUi(activity,Color.BLACK,0xffeeeeee,0xffaaaaaa,0xff303030,0xff444444);
    ChatItem running=new ChatItem("activity","activityGroup","已执行 1 项操作");
    running.status="inProgress";
    ToolActivityGroupView card=new ToolActivityGroupView(activity,ui,running,new java.util.HashSet<>(),item->{});
    ((ViewGroup)content()).addView(card,new FrameLayout.LayoutParams(-1,-2));layoutContent();
    assertFalse(card.countsAnimating());
    running.text="已编辑 1 个文件  +2 −1";card.bind(running);
    assertTrue("newly reported additions roll from zero",card.countAnimating("header",0,"+"));
    assertTrue("newly reported removals roll from zero",card.countAnimating("header",1,"−"));
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
    assertFalse(card.countsAnimating());
    running.text="已编辑 1 个文件  +3 −1";card.bind(running);
    assertTrue(card.countAnimating("header",0,"+"));assertFalse(card.countAnimating("header",1,"−"));
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300));card.bind(running);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
    assertFalse("rebinding unchanged numbers must not restart the animation",card.countsAnimating());
    running.text="已编辑 1 个文件  +4 −2";card.bind(running);
    assertTrue(card.countAnimating("header",0,"+"));assertTrue(card.countAnimating("header",1,"−"));
    running.text="已编辑 1 个文件  +5 −2";card.bind(running);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(1100));
    assertFalse("rapid updates settle on their latest value",card.countsAnimating());
    assertTrue(((TextView)card.getChildAt(0)).getText().toString().contains("+5 −2"));
    running.text="已编辑 1 个文件  +6 −2";card.bind(running);assertTrue(card.countsAnimating());
    running.status="completed";card.bind(running);assertFalse(card.countsAnimating());
  }

  @Test public void serverPatchUpdatesLiveCountsWithoutRebuildingWhenAnimationStops() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="chat";app.turnId="turn";app.busy=true;
    ChatItem thought=new ChatItem("thought","reasoning","");thought.turnId="turn";thought.status="inProgress";thought.detail="Checking";
    ChatItem edit=ChatItem.from(Json.obj("id","edit","type","fileChange","status","inProgress","changes",
        new org.json.JSONArray().put(Json.obj("path","src/Main.java","diff","-old\n+new\n"))));edit.turnId="turn";
    app.items.add(thought);app.items.add(edit);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("activityViews");field.setAccessible(true);
    ToolActivityGroupView group=(ToolActivityGroupView)((java.util.Map<?,?>)field.get(activity)).get("activity-turn-thought");
    group.getChildAt(0).performClick();LinearLayout children=(LinearLayout)group.getChildAt(1);
    ((LinearLayout)children.getChildAt(1)).getChildAt(0).performClick();
    java.lang.reflect.Method event=RemoteApp.class.getDeclaredMethod("event",org.json.JSONObject.class);event.setAccessible(true);
    org.json.JSONArray changes=new org.json.JSONArray().put(Json.obj("path","src/Main.java","kind","update","diff","-old\n+new\n+more\n"));
    org.json.JSONObject update=Json.obj("method","item/fileChange/patchUpdated","params",
        Json.obj("threadId","chat","turnId","turn","itemId","edit","changes",changes));
    event.invoke(app,update);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(45));
    assertTrue(group.countTransitioned("header",0,"+","1","2"));assertFalse(group.countAnimating("header",1,"−"));
    assertTrue(group.countTransitioned("file:edit",0,"+","1","2"));
    View expandedRow=children.getChildAt(1);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
    assertSame("finishing a count must not rebuild the expanded detail",expandedRow,children.getChildAt(1));assertFalse(group.countsAnimating());
    event.invoke(app,update);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertFalse("unchanged server values must stay still",group.countsAnimating());assertSame(expandedRow,children.getChildAt(1));
  }
  @Test public void fileNameNumbersAreNotColoredOrAnimatedAsChangeCounts() {
    DialogUi ui=new DialogUi(activity,Color.WHITE,Color.BLACK,0xff666666,0xffeeeeee,0xffdddddd);
    String path="src/my +12 file −7.java";
    ChatItem edit=ChatItem.from(Json.obj("id","edit","type","fileChange","changes",
        new org.json.JSONArray().put(Json.obj("path",path,"diff","@@ -1 +1 @@\n-old\n+new\n"))));
    ChatItem group=new ChatItem("group","activityGroup","已编辑 1 个文件  +1 −1");group.children.add(edit);
    java.util.Set<String> open=new java.util.HashSet<>();open.add(group.id);
    ToolActivityGroupView card=new ToolActivityGroupView(activity,ui,group,open,item->{});
    LinearLayout row=(LinearLayout)((LinearLayout)((LinearLayout)card.getChildAt(1)).getChildAt(0)).getChildAt(0);
    android.text.Spanned label=(android.text.Spanned)((TextView)row.getChildAt(1)).getText();
    String value=label.toString();int filenameNumber=value.indexOf("+12"),added=value.lastIndexOf("+1");
    assertEquals(0,label.getSpans(filenameNumber,filenameNumber+3,android.text.style.ForegroundColorSpan.class).length);
    assertEquals(1,label.getSpans(added,added+2,android.text.style.ForegroundColorSpan.class).length);
    android.text.Spanned single=(android.text.Spanned)ToolActivityGroupView.tintStats("✓  "+path+"  +1 −1  ›",false);
    int pathPlus=single.toString().indexOf("+12"),actualPlus=single.toString().lastIndexOf("+1");
    assertEquals(0,single.getSpans(pathPlus,pathPlus+3,android.text.style.ForegroundColorSpan.class).length);
    assertEquals(1,single.getSpans(actualPlus,actualPlus+2,android.text.style.ForegroundColorSpan.class).length);
  }
  @Test public void scrollingToOlderMessagesCollapsesHeaderAndComposerThenRestoresThem() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="scroll";
    for(int i=0;i<24;i++)app.items.add(new ChatItem("message-"+i,"agentMessage",
        "Message "+i+"\nA longer line of content to make the conversation scroll."));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    capture("scroll-chrome-expanded");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("headerDetails");field.setAccessible(true);
    View details=(View)field.get(activity);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);
    EditText input=(EditText)find(content(),"消息输入框");
    input.requestFocus();
    assertTrue(input.hasFocus());
    assertTrue(scroll.getScrollY()>120);
    long time=android.os.SystemClock.uptimeMillis();
    int latestY=scroll.getScrollY();
    dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,20,120);
    dispatchTouch(scroll,time,time+10,MotionEvent.ACTION_MOVE,20,180);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_MOVE,20,520);
    dispatchTouch(scroll,time,time+30,MotionEvent.ACTION_UP,20,520);
    assertTrue("reading gesture must move toward older messages",scroll.getScrollY()<latestY);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    assertEquals(View.GONE,details.getVisibility());
    assertEquals(View.GONE,composer.getVisibility());
    assertEquals("发送消息",((TextView)((FrameLayout)composer.getParent()).getChildAt(1)).getText().toString());
    captureLaidOutView(content(),"scroll-chrome-compact-corrected");
    time=android.os.SystemClock.uptimeMillis();
    int olderY=scroll.getScrollY();
    dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,20,600);
    dispatchTouch(scroll,time,time+10,MotionEvent.ACTION_MOVE,20,540);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_MOVE,20,250);
    assertTrue("return scroll must advance toward latest: "+olderY+" -> "+scroll.getScrollY(),scroll.getScrollY()>olderY);
    dispatchTouch(scroll,time,time+30,MotionEvent.ACTION_UP,20,250);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    assertFalse("the reverse gesture remains in history",scroll.nearBottom());
    assertEquals(View.GONE,details.getVisibility());
    assertEquals(View.GONE,composer.getVisibility());
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    field=MainActivity.class.getDeclaredField("jump");field.setAccessible(true);
    ((View)field.get(activity)).performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    assertEquals(View.VISIBLE,details.getVisibility());
  }
  @Test @Config(sdk={26,35}) public void shortReadingSwipeKeepsMessagesAnchoredWhenComposerSettles() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();
    app.profile=new Profile();app.connected=true;app.threadId="short-swipe";
    for(int i=0;i<24;i++)app.items.add(new ChatItem("line-"+i,"agentMessage",
        "Message "+i+"\nA longer line of content to make the conversation scroll."));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    ConversationScrollView scroll=(ConversationScrollView)find(content(),"对话消息");
    View timeline=scroll.getChildAt(0);
    LinearLayout footer=org.robolectric.util.ReflectionHelpers.getField(activity,"footer");
    int expandedHeight=footer.getHeight(),initialPadding=scroll.getPaddingBottom(),latestY=scroll.getScrollY();
    int slop=ViewConfiguration.get(activity).getScaledTouchSlop();
    long now=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,20,120);
    dispatchTouch(scroll,now,now+40,MotionEvent.ACTION_MOVE,20,120+2*slop);
    dispatchTouch(scroll,now,now+80,MotionEvent.ACTION_MOVE,20,120+3*slop);
    dispatchTouch(scroll,now,now+100,MotionEvent.ACTION_CANCEL,20,120+3*slop);
    layoutContent();
    int readingY=scroll.getScrollY();
    assertTrue("the short swipe must move into history",readingY<latestY && !scroll.isFollowing());
    int anchoredTop=timeline.getTop()-readingY;
    for(int i=0;i<35;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16));layoutContent();
      assertEquals("stationary messages must remain anchored after the swipe at frame "+i,
          anchoredTop,timeline.getTop()-scroll.getScrollY());
    }
    assertTrue(expandedHeight-footer.getHeight()>latestY-readingY);
    assertEquals("retain the scroll space while it anchors this reading position",initialPadding,scroll.getPaddingBottom());
    assertFalse(scroll.isFollowing());
    scroll.scrollTo(0,scroll.getScrollY()-4*expandedHeight);
    int nextAnchor=timeline.getTop()-scroll.getScrollY();
    shadowOf(android.os.Looper.getMainLooper()).idle();layoutContent();
    assertEquals(nextAnchor,timeline.getTop()-scroll.getScrollY());
    assertEquals(footer.getHeight()+Math.round(8*activity.getResources().getDisplayMetrics().density),scroll.getPaddingBottom());
  }

  @Test public void flingBounceAndLayoutDoNotCountAsReverseReading() {
    ConversationScrollView scroll=new ConversationScrollView(activity);
    java.util.List<Boolean> observed=new java.util.ArrayList<>();
    scroll.setOnScrollChangeListener((v,x,y,ox,oy)->observed.add(scroll.userScrolling()));
    scroll.fling(5000);
    org.robolectric.util.ReflectionHelpers.setField(scroll,"handlingUserScroll",true);
    scroll.onScrollChanged(0,120,0,0);
    scroll.onScrollChanged(0,90,0,120);
    org.robolectric.util.ReflectionHelpers.setField(scroll,"pinning",true);
    scroll.onScrollChanged(0,130,0,90);
    org.robolectric.util.ReflectionHelpers.setField(scroll,"pinning",false);
    org.robolectric.util.ReflectionHelpers.setField(scroll,"layingOut",true);
    scroll.onScrollChanged(0,150,0,130);
    assertEquals(java.util.Arrays.asList(true,false,false,false),observed);
  }

  @Test public void bounceAfterReachingLatestDoesNotLoseFollowing() {
    ConversationScrollView scroll=new ConversationScrollView(activity);
    View timeline=new View(activity);timeline.setMinimumHeight(3000);scroll.addView(timeline,new ScrollView.LayoutParams(-1,3000));
    ((ViewGroup)content()).addView(scroll,new FrameLayout.LayoutParams(-1,400));layoutContent();
    scroll.follow();scroll.pin();int bottom=scroll.getScrollY();assertTrue(bottom>200);
    scroll.fling(10000);
    org.robolectric.util.ReflectionHelpers.setField(scroll,"handlingUserScroll",true);
    scroll.scrollTo(0,bottom-80);
    assertTrue("the spring-back of a fling toward latest must not abandon following",scroll.isFollowing());
    org.robolectric.util.ReflectionHelpers.setField(scroll,"handlingUserScroll",false);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(160));
    assertTrue("the final position must settle at the newest message",scroll.nearBottom());
  }

  @Test public void oneJumpStopsOlderFlingAndKeepsLatestMessageAboveComposer() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="jump-fling";
    app.draftText="first line\nsecond line\nthird line";app.draftFiles.add(new FileAttachment("notes.txt","/remote/notes.txt",12));
    for(int i=0;i<80;i++)app.items.add(new ChatItem("message-"+i,"agentMessage","Message "+i+"\nMore content"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    scroll.scrollTo(0,Math.max(0,scroll.getScrollY()-800));assertFalse(scroll.isFollowing());
    app.items.add(new ChatItem("latest","agentMessage","The actual last message"));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    field=MainActivity.class.getDeclaredField("jump");field.setAccessible(true);View jump=(View)field.get(activity);
    assertEquals(View.VISIBLE,jump.getVisibility());
    int readingPosition=scroll.getScrollY();
    long touch=android.os.SystemClock.uptimeMillis();
    float x=jump.getWidth()/2f,y=jump.getHeight()/4f;
    float moved=y+ViewConfiguration.get(activity).getScaledTouchSlop()+2;
    assertTrue(moved<jump.getHeight());
    dispatchTouch(jump,touch,touch,MotionEvent.ACTION_DOWN,x,y);
    dispatchTouch(jump,touch,touch+20,MotionEvent.ACTION_MOVE,x,moved);
    dispatchTouch(jump,touch,touch+40,MotionEvent.ACTION_UP,x,moved);
    shadowOf(android.os.Looper.getMainLooper()).idle();
    assertEquals("a drag starting on jump must not scroll to latest",readingPosition,scroll.getScrollY());
    assertFalse(scroll.isFollowing());
    scroll.fling(-10000);jump.performClick();
    for(int i=0;i<45;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16));scroll.computeScroll();layoutContent();
    }
    assertTrue("one tap should remain at the newest message after the old fling",scroll.isFollowing());
    assertTrue("the latest message must be reached",scroll.nearBottom());
    field=MainActivity.class.getDeclaredField("messages");field.setAccessible(true);LinearLayout messages=(LinearLayout)field.get(activity);
    View last=messages.getChildAt(messages.getChildCount()-1);assertNotNull(find(last,"The actual last message"));
    field=MainActivity.class.getDeclaredField("footer");field.setAccessible(true);View footer=(View)field.get(activity);
    int[] lastPos=new int[2],footerPos=new int[2];last.getLocationOnScreen(lastPos);footer.getLocationOnScreen(footerPos);
    assertTrue("the final message must be above the input bubble",lastPos[1]+last.getHeight()<=footerPos[1]);
    int latest=scroll.getScrollY();long now=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,20,150);
    dispatchTouch(scroll,now,now+20,MotionEvent.ACTION_MOVE,20,520);
    dispatchTouch(scroll,now,now+40,MotionEvent.ACTION_UP,20,520);
    assertTrue("a new reading gesture must work after jumping",scroll.getScrollY()<latest);
    assertFalse(scroll.isFollowing());
  }
  @Test @Config(sdk={26,35}) public void fastFlingContinuesWhileExpandedChromeCollapses() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="fling-collapse";
    app.usage.update(Json.obj("rateLimits",Json.obj("primary",Json.obj("usedPercent",30,"windowDurationMins",300))),true);
    for(int i=0;i<100;i++)app.items.add(new ChatItem("fast-"+i,"agentMessage","Message "+i+"\nMore content"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.scrollTo(0,scroll.getScrollY()/2);layoutContent();
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(350));layoutContent();
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);((FrameLayout)composer.getParent()).getChildAt(1).performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(50));layoutContent();
    long now=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,now,now,MotionEvent.ACTION_DOWN,30,120);
    dispatchTouch(scroll,now,now+12,MotionEvent.ACTION_MOVE,30,240);
    dispatchTouch(scroll,now,now+24,MotionEvent.ACTION_MOVE,30,360);
    dispatchTouch(scroll,now,now+32,MotionEvent.ACTION_UP,30,360);
    field=ConversationChromeController.class.getDeclaredField("headerAnimator");field.setAccessible(true);
    assertNotNull("reading starts the independent header animation",field.get(chrome));
    scroll.fling(-8000);int start=scroll.getScrollY(),padding=scroll.getPaddingTop();
    for(int i=0;i<14;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16));scroll.computeScroll();layoutContent();
      assertEquals("header motion must not relayout the scrolling viewport every frame",padding,scroll.getPaddingTop());
    }
    assertTrue("fling must keep moving through the collapse",start-scroll.getScrollY()>100);
    assertTrue("the fling must remain active during the animation",scroll.interactionActive());
  }

  @Test public void quickFlingToLatestExpandsChromeWithoutOscillation() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="fling";
    for(int i=0;i<60;i++)app.items.add(new ChatItem("line-"+i,"agentMessage","Message "+i+"\nSecond line"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));capture("fling-before");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);View host=(View)composer.getParent();
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    scroll.follow();scroll.pin();int bottom=scroll.getScrollY();
    scroll.scrollTo(0,Math.max(0,bottom-Math.round(250*activity.getResources().getDisplayMetrics().density)));
    assertFalse(scroll.nearBottom());int previous=host.getWidth();
    long time=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,20,650);
    dispatchTouch(scroll,time,time+10,MotionEvent.ACTION_MOVE,20,570);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_MOVE,20,80);
    dispatchTouch(scroll,time,time+30,MotionEvent.ACTION_UP,20,60);
    for(int i=0;i<40;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16));scroll.computeScroll();layoutContent();
      assertTrue("composer must not shrink during return to latest",host.getWidth()>=previous-2);
      previous=host.getWidth();
    }
    assertTrue("the fling reaches the latest messages",scroll.nearBottom());
    assertTrue("the bounced fling must keep following the latest message",scroll.isFollowing());
    assertEquals(View.VISIBLE,composer.getVisibility());
    field=MainActivity.class.getDeclaredField("footer");field.setAccessible(true);View footer=(View)field.get(activity);
    assertEquals("the settled composer needs its own timeline space",footer.getHeight()+Math.round(8*activity.getResources().getDisplayMetrics().density),scroll.getPaddingBottom());
    field=MainActivity.class.getDeclaredField("messages");field.setAccessible(true);LinearLayout messages=(LinearLayout)field.get(activity);
    View last=messages.getChildAt(messages.getChildCount()-1);int[] lastPos=new int[2],footerPos=new int[2];
    last.getLocationOnScreen(lastPos);footer.getLocationOnScreen(footerPos);
    assertTrue("the newest message must not sit behind the composer",lastPos[1]+last.getHeight()<=footerPos[1]);
    captureLaidOutView(content(),"fling-at-latest");
  }
  @Test public void followingDuringComposerExpansionReservesSpaceWithoutFrameByFrameTimelineLayout() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="frame-follow";app.turnId="running";app.busy=true;
    app.draftText="one line\ntwo lines\nthree lines";app.draftFiles.add(new FileAttachment("notes.txt","/remote/notes.txt",10));
    for(int i=0;i<40;i++)app.items.add(new ChatItem("msg-"+i,"agentMessage","Message "+i+"\nContent"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("footer");field.setAccessible(true);View footer=(View)field.get(activity);
    field=MainActivity.class.getDeclaredField("messages");field.setAccessible(true);LinearLayout messages=(LinearLayout)field.get(activity);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    scroll.follow();scroll.pin();chrome.setCompact(false);
    field=ConversationChromeController.class.getDeclaredField("composerAnimator");field.setAccessible(true);
    android.animation.ValueAnimator motion=(android.animation.ValueAnimator)field.get(chrome);
    int reserved=scroll.getPaddingBottom();
    for(int i=0;i<25;i++){
      motion.setCurrentPlayTime(i*8L);layoutContent();
      assertEquals("a running follow must not remeasure the timeline for every frame",reserved,scroll.getPaddingBottom());
      View last=messages.getChildAt(messages.getChildCount()-1);int[] lastPos=new int[2],footerPos=new int[2];
      last.getLocationOnScreen(lastPos);footer.getLocationOnScreen(footerPos);
      assertTrue("latest message must stay above the expanding footer at frame "+i,lastPos[1]+last.getHeight()<=footerPos[1]+2);
    }
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertTrue(scroll.isFollowing());assertTrue(scroll.nearBottom());
    assertEquals(0f,scroll.getChildAt(0).getTranslationY(),.01f);
    assertEquals(footer.getHeight()+Math.round(8*activity.getResources().getDisplayMetrics().density),scroll.getPaddingBottom());
  }

  @Test public void composerExpansionNeverOvershootsAndKeepsAttachmentVisibility() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="motion";
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    EditText input=(EditText)find(content(),"消息输入框");input.setText("first\nsecond\nthird");input.clearFocus();
    capture("composer-motion-normal");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);FrameLayout host=(FrameLayout)composer.getParent();
    int normalHeight=host.getHeight(),normalWidth=host.getWidth();
    assertEquals(View.GONE,composer.getChildAt(0).getVisibility());
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    layoutContent();int compactHeight=host.getHeight(),previous=compactHeight;
    assertTrue(compactHeight<normalHeight);
    chrome.setCompact(false);
    for(int i=0;i<10;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));layoutContent();
      int height=host.getHeight();
      assertTrue("expansion must not shrink at frame "+i+": "+previous+" -> "+height,height>=previous);
      assertTrue("expansion must not overshoot its final height",height<=normalHeight);
      if(i==3)captureLaidOutView(content(),"composer-motion-mid-expansion");
      previous=height;
    }
    assertEquals(normalHeight,host.getHeight());assertEquals(normalWidth,host.getWidth());
    assertEquals(View.GONE,composer.getChildAt(0).getVisibility());
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(70));layoutContent();
    int interrupted=host.getHeight();chrome.setCompact(false);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));layoutContent();
    assertTrue("reversing the animation should continue from its current height",host.getHeight()>=interrupted);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(normalHeight,host.getHeight());
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    previous=host.getHeight();chrome.setCompact(false);
    java.lang.reflect.Field animationField=ConversationChromeController.class.getDeclaredField("composerAnimator");
    animationField.setAccessible(true);android.animation.ValueAnimator animator=(android.animation.ValueAnimator)animationField.get(chrome);
    for(int time=0;time<=224;time+=8){
      animator.setCurrentPlayTime(time);layoutContent();int height=host.getHeight();
      assertTrue("8 ms frame samples stay monotonic",height>=previous);
      assertTrue("8 ms frame samples stay within the final size",height<=normalHeight);
      assertTrue("8 ms frame samples avoid jumps",height-previous<=Math.max(3,(normalHeight-compactHeight)*.12f));
      previous=height;
    }
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(normalHeight,host.getHeight());
    IconView send=(IconView)find(content(),"发送消息");
    android.graphics.Rect inset=new android.graphics.Rect();send.getBackground().getPadding(inset);
    assertEquals(send.getWidth()*.75f,send.getWidth()-inset.left-inset.right,2f);
    assertEquals(.36f,send.glyphScale,.001f);
    captureLaidOutView(content(),"composer-motion-settled");
    app.draftFiles.add(new FileAttachment("report.txt","/remote/report.txt",42));app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();
    int attachmentHeight=host.getHeight();
    ((FrameLayout)composer.getChildAt(1)).getChildAt(2).performClick();layoutContent();
    int largeHeight=host.getHeight();assertTrue(largeHeight>normalHeight);
    assertEquals(View.VISIBLE,composer.getChildAt(0).getVisibility());
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    previous=host.getHeight();chrome.setCompact(false);
    for(int i=0;i<10;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));layoutContent();
      int height=host.getHeight();assertTrue(height>=previous);assertTrue(height<=largeHeight);previous=height;
    }
    assertEquals(largeHeight,host.getHeight());assertEquals(View.VISIBLE,composer.getChildAt(0).getVisibility());
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    chrome.setCompact(false);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(60));layoutContent();
    ((FrameLayout)composer.getChildAt(1)).getChildAt(2).performClick();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals("changing input size while expanding retargets the animation",attachmentHeight,host.getHeight());
  }

  @Test public void streamingUpdatesPreserveComposerControlsAndTheirThreadOwnership() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="live";app.turnId="turn";app.busy=true;
    FileAttachment original=new FileAttachment("report.txt","/remote/report.txt",42);
    app.draftFiles.add(original);assertTrue(app.queueMessage("later"));
    ChatItem reply=new ChatItem("reply","agentMessage","A");app.items.add(reply);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("attachmentStrip");field.setAccessible(true);
    LinearLayout attachments=(LinearLayout)field.get(activity);View attachment=attachments.getChildAt(0);
    field=MainActivity.class.getDeclaredField("queuedBar");field.setAccessible(true);
    LinearLayout queue=(LinearLayout)field.get(activity);View queued=queue.getChildAt(0);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    field=ConversationChromeController.class.getDeclaredField("composerAnimator");field.setAccessible(true);
    Object animator=field.get(chrome);
    for(int i=0;i<3;i++){
      reply.text+=" more";app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(45));
      layoutContent();
      assertSame("unchanged attachments must survive streaming updates",attachment,attachments.getChildAt(0));
      assertSame("unchanged queued controls must survive streaming updates",queued,queue.getChildAt(0));
      assertSame("streaming must not restart the composer animation",animator,field.get(chrome));
    }
    FileAttachment replacement=new FileAttachment("report.txt","/remote/report.txt",42);
    app.threadId="other";app.draftFiles.clear();app.draftFiles.add(replacement);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));layoutContent();
    assertNotSame("switching conversation must rebind attachment actions",attachment,attachments.getChildAt(0));
    find(content(),"移除文件 report.txt").performClick();assertTrue(app.draftFiles.isEmpty());
  }

  @Test @Config(sdk={26,35}) public void fingerTrackingStaysStableWhileHeaderCollapses() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="drag-frame";app.turnId="turn";app.busy=true;
    for(int i=0;i<60;i++)app.items.add(new ChatItem("drag-"+i,"agentMessage","Message "+i+"\nMore content"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.follow();scroll.pin();scroll.scrollTo(0,scroll.getScrollY()/2);layoutContent();
    View root=content(),timeline=scroll.getChildAt(0);int[] rootPos=new int[2],scrollPos=new int[2],timelinePos=new int[2];
    root.getLocationOnScreen(rootPos);scroll.getLocationOnScreen(scrollPos);
    float x=scrollPos[0]-rootPos[0]+40,y=scrollPos[1]-rootPos[1]+scroll.getHeight()/2f;
    long now=android.os.SystemClock.uptimeMillis();
    dispatchTouch(root,now,now,MotionEvent.ACTION_DOWN,x,y);
    dispatchTouch(root,now,now+20,MotionEvent.ACTION_MOVE,x,y+100);layoutContent();
    assertFalse(scroll.isFollowing());timeline.getLocationOnScreen(timelinePos);int anchored=timelinePos[1];
    int initialScroll=scroll.getScrollY();scroll.getLocationOnScreen(scrollPos);int initialTop=scrollPos[1];
    for(int i=1;i<=24;i++){
      if(i%6==0){app.items.add(new ChatItem("live-"+i,"agentMessage","New streamed output"));app.changed();}
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(8));layoutContent();
      timeline.getLocationOnScreen(timelinePos);
      scroll.getLocationOnScreen(scrollPos);
      assertEquals("stationary frame "+i+" scroll "+initialScroll+" -> "+scroll.getScrollY()+" viewport "+initialTop+" -> "+scrollPos[1]+" translation "+timeline.getTranslationY()+" following "+scroll.isFollowing(),anchored,timelinePos[1],2);
    }
    int previous=timelinePos[1];
    for(int i=1;i<=5;i++){
      float next=y+100+12*i;dispatchTouch(root,now,now+220+i*16,MotionEvent.ACTION_MOVE,x,next);
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16));layoutContent();timeline.getLocationOnScreen(timelinePos);
      assertEquals("content must follow the finger while the chrome moves",12,timelinePos[1]-previous,3);previous=timelinePos[1];
    }
    dispatchTouch(root,now,now+320,MotionEvent.ACTION_UP,x,y+160);
  }

  @Test @Config(sdk={26,35}) public void fingerTrackingStaysStableWhileHeaderExpandsAndDirectionReverses() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="drag-return";
    for(int i=0;i<60;i++)app.items.add(new ChatItem("line-"+i,"agentMessage","Message "+i+"\nMore content"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);scroll.follow();scroll.pin();scroll.scrollTo(0,scroll.getScrollY()/2);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);chrome.setCompact(true);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    View root=content(),timeline=scroll.getChildAt(0);int[] rootPos=new int[2],scrollPos=new int[2],timelinePos=new int[2];
    root.getLocationOnScreen(rootPos);scroll.getLocationOnScreen(scrollPos);
    float x=scrollPos[0]-rootPos[0]+40,y=scrollPos[1]-rootPos[1]+scroll.getHeight()/2f;
    long now=android.os.SystemClock.uptimeMillis();
    dispatchTouch(root,now,now,MotionEvent.ACTION_DOWN,x,y);
    dispatchTouch(root,now,now+20,MotionEvent.ACTION_MOVE,x,y-100);layoutContent();
    assertFalse(scroll.isFollowing());timeline.getLocationOnScreen(timelinePos);int anchored=timelinePos[1];
    for(int i=1;i<=20;i++){
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(8));layoutContent();timeline.getLocationOnScreen(timelinePos);
      assertEquals("stationary finger must remain anchored during header expansion",anchored,timelinePos[1],2);
    }
    int previous=timelinePos[1];
    for(int i=1;i<=12;i++){
      int delta=i<=6?-12:12;float next=i<=6?y-100-12*i:y-172+12*(i-6);
      dispatchTouch(root,now,now+180+i*16,MotionEvent.ACTION_MOVE,x,next);
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16));layoutContent();timeline.getLocationOnScreen(timelinePos);
      assertEquals("content must follow the finger through a direction change at step "+i,delta,timelinePos[1]-previous,3);
      previous=timelinePos[1];
    }
    dispatchTouch(root,now,now+400,MotionEvent.ACTION_UP,x,y-100);
  }

  @Test public void readingDuringLiveMotionKeepsTimelineStableAndJumpAboveComposer() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;
    app.threadId="live-motion";app.turnId="turn";app.busy=true;
    for(int i=0;i<30;i++)app.items.add(new ChatItem("line-"+i,"agentMessage","Message "+i+"\nAnother line"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(120));layoutContent();
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    scroll.scrollTo(0,Math.max(0,scroll.getScrollY()-500));assertFalse(scroll.isFollowing());
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("footer");field.setAccessible(true);View footer=(View)field.get(activity);
    field=MainActivity.class.getDeclaredField("jump");field.setAccessible(true);View jump=(View)field.get(activity);
    int initialPadding=scroll.getPaddingBottom(),initialHeight=footer.getHeight();chrome.setCompact(true);
    field=ConversationChromeController.class.getDeclaredField("composerAnimator");field.setAccessible(true);
    android.animation.ValueAnimator motion=(android.animation.ValueAnimator)field.get(chrome);
    assertTrue("the test must exercise a running animation",motion.isRunning());
    java.lang.reflect.Method render=MainActivity.class.getDeclaredMethod("render");render.setAccessible(true);
    for(int i=0;i<20;i++){
      if(i%5==0){app.items.get(0).text+=" updated";render.invoke(activity);}
      motion.setCurrentPlayTime(i*8L);layoutContent();
      assertEquals("timeline padding changed at frame "+i,initialPadding,scroll.getPaddingBottom());
      assertTrue("jump must remain above the moving composer",jump.getBottom()+jump.getTranslationY()<=footer.getTop()+2);
    }
    assertTrue("composer must actually shrink during the animation",footer.getHeight()<initialHeight);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    shadowOf(android.os.Looper.getMainLooper()).idle();layoutContent();
    int expected=footer.getHeight()+Math.round(8*activity.getResources().getDisplayMetrics().density);
    assertEquals("timeline padding must match the settled composer",expected,scroll.getPaddingBottom());
    assertEquals(0f,jump.getTranslationY(),.01f);
  }

  private void layoutContent() {
    View view=content();int width=activity.getResources().getDisplayMetrics().widthPixels;
    int height=activity.getResources().getDisplayMetrics().heightPixels;
    view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
    view.layout(0,0,width,height);
  }

  @Test public void foldedSummaryScrollsHorizontallyWithoutTriggeringItsClick() {
    DialogUi ui=new DialogUi(activity,Color.WHITE,Color.BLACK,0xff666666,0xffeeeeee,0xffdddddd);
    TextView summary=ui.compactSummary();
    summary.setText("已编辑 12 个文件 +123 −456 · 已浏览 28 个文件 · 已执行 37 项操作");
    int[] clicks={0};summary.setOnClickListener(v->clicks[0]++);
    int width=ui.dp(140);((ViewGroup)content()).addView(summary,new FrameLayout.LayoutParams(width,-2));
    layoutContent();
    long time=android.os.SystemClock.uptimeMillis();float y=summary.getHeight()/2f;
    dispatchTouch(summary,time,time,MotionEvent.ACTION_DOWN,width-5,y);
    dispatchTouch(summary,time,time+10,MotionEvent.ACTION_MOVE,5,y);
    dispatchTouch(summary,time,time+20,MotionEvent.ACTION_UP,5,y);
    assertTrue("the full label must be reachable by swiping",summary.getScrollX()>0);assertEquals(0,clicks[0]);
    time+=100;dispatchTouch(summary,time,time,MotionEvent.ACTION_DOWN,5,y);
    dispatchTouch(summary,time,time+10,MotionEvent.ACTION_MOVE,width-5,y);
    dispatchTouch(summary,time,time+20,MotionEvent.ACTION_UP,width-5,y);
    assertEquals(0,summary.getScrollX());assertEquals(0,clicks[0]);
    time+=100;dispatchTouch(summary,time,time,MotionEvent.ACTION_DOWN,20,y);
    dispatchTouch(summary,time,time+10,MotionEvent.ACTION_UP,20,y);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));assertEquals(1,clicks[0]);
  }
  @Test public void finalFileSummaryDoesNotChangeComposerWhenItsLayoutMovesTheTimeline() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="summary";
    for(int i=0;i<18;i++)app.items.add(new ChatItem("text-"+i,"agentMessage","Message "+i+" with enough content to scroll."));
    ChatItem edit=ChatItem.from(Json.obj("id","edit","type","fileChange","changes",
        new org.json.JSONArray().put(Json.obj("path","src/Main.java","diff","@@ -1 +1 @@\n-old\n+new\n"))));
    edit.turnId="turn";app.items.add(edit);
    ChatItem reply=new ChatItem("answer","agentMessage","Done");reply.turnId="turn";reply.phase="final_answer";
    app.items.add(reply);app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
    capture("summary-independent-before");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("activityViews");field.setAccessible(true);
    ToolActivityGroupView summary=(ToolActivityGroupView)((java.util.Map<?,?>)field.get(activity)).get("files-turn");
    assertNotNull(summary);
    field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);
    for(boolean compact:new boolean[]{false,true}){
      chrome.setCompact(compact);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
      layoutContent();scroll.follow();scroll.pin();int before=scroll.getScrollY();
      View header=summary.getChildAt(0);int[] headerPos=new int[2],scrollPos=new int[2];
      header.getLocationOnScreen(headerPos);scroll.getLocationOnScreen(scrollPos);
      float x=headerPos[0]-scrollPos[0]+header.getWidth()/2f,y=headerPos[1]-scrollPos[1]+header.getHeight()/2f;
      assertTrue("summary header should be visible",y>=0 && y<scroll.getHeight());
      long time=android.os.SystemClock.uptimeMillis();
      dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,x,y);
      dispatchTouch(scroll,time,time+10,MotionEvent.ACTION_MOVE,x+1,y+1);
      dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_UP,x+1,y+1);
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));layoutContent();scroll.pin();
      shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
      assertEquals(compact?View.GONE:View.VISIBLE,summary.getChildAt(1).getVisibility());
      assertEquals("summary must leave the composer state unchanged",compact?View.GONE:View.VISIBLE,composer.getVisibility());
      assertNotEquals("the expanded/collapsed summary must actually move the timeline",before,scroll.getScrollY());
    }
    captureLaidOutView(content(),"summary-independent-after");
  }
  @Test public void tappingPlainMessageAtBottomRestoresChromeWithoutOpeningKeyboard() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="tap";
    for(int i=0;i<18;i++)app.items.add(new ChatItem("old-"+i,"agentMessage","Earlier message "+i));
    String message="轻点这条消息以展开界面";app.items.add(new ChatItem("last","userMessage",message));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(150));capture("reading-tap-before");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("chrome");field.setAccessible(true);
    ConversationChromeController chrome=(ConversationChromeController)field.get(activity);
    field=MainActivity.class.getDeclaredField("scroll");field.setAccessible(true);
    ConversationScrollView scroll=(ConversationScrollView)field.get(activity);
    field=MainActivity.class.getDeclaredField("composer");field.setAccessible(true);
    LinearLayout composer=(LinearLayout)field.get(activity);
    field=MainActivity.class.getDeclaredField("headerDetails");field.setAccessible(true);
    View details=(View)field.get(activity);
    chrome.setCompact(true);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    layoutContent();scroll.follow();scroll.pin();layoutContent();assertTrue(scroll.nearBottom());
    View text=find(content(),message);assertNotNull(text);
    int[] textPos=new int[2],scrollPos=new int[2];text.getLocationOnScreen(textPos);scroll.getLocationOnScreen(scrollPos);
    float x=textPos[0]-scrollPos[0]+text.getWidth()/2f,y=textPos[1]-scrollPos[1]+text.getHeight()/2f;
    assertTrue("the tapped message must be visible",y>=0 && y<scroll.getHeight());
    long time=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,x,y);
    dispatchTouch(scroll,time,time+30,MotionEvent.ACTION_UP,x,y);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(400));layoutContent();
    assertEquals(View.VISIBLE,details.getVisibility());assertEquals(View.VISIBLE,composer.getVisibility());
    assertFalse(((EditText)find(content(),"消息输入框")).hasFocus());
    captureLaidOutView(content(),"reading-tap-restored");
  }

  @Test public void readingTapDoesNotInterceptButtonsLinksDragsOrLongPress() {
    ConversationScrollView scroll=new ConversationScrollView(activity);LinearLayout list=new LinearLayout(activity);
    list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list,new ScrollView.LayoutParams(-1,-2));
    int[] wake={0},buttonClicks={0},linkClicks={0};scroll.setOnReadingTap(()->wake[0]++);
    TextView plain=new TextView(activity);plain.setText("Plain selectable message");plain.setTextIsSelectable(true);
    list.addView(plain,new LinearLayout.LayoutParams(-1,80));
    TextView button=new TextView(activity);button.setText("Open details");button.setOnClickListener(v->buttonClicks[0]++);
    list.addView(button,new LinearLayout.LayoutParams(-1,80));
    TextView link=new TextView(activity);android.text.SpannableString linked=new android.text.SpannableString("visit link now");
    linked.setSpan(new android.text.style.ClickableSpan(){@Override public void onClick(View view){linkClicks[0]++;}},
        6,10,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    link.setText(linked);link.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    list.addView(link,new LinearLayout.LayoutParams(-1,80));
    ((ViewGroup)content()).addView(scroll,new FrameLayout.LayoutParams(-1,400));layoutContent();
    long time=android.os.SystemClock.uptimeMillis();
    dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,10,40);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_UP,10,40);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(50));assertEquals(1,wake[0]);
    time+=100;dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,100,320);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_UP,100,320);assertEquals(2,wake[0]);
    time+=100;dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,10,120);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_UP,10,120);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
    assertEquals(1,buttonClicks[0]);assertEquals(2,wake[0]);
    float linkX=link.getLayout().getPrimaryHorizontal(8)+link.getTotalPaddingLeft();
    float linkY=160+link.getTotalPaddingTop()+link.getLayout().getLineBaseline(0)/2f;
    time+=100;dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,linkX,linkY);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_UP,linkX,linkY);
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
    assertEquals(1,linkClicks[0]);assertEquals(2,wake[0]);
    time+=100;dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,10,40);
    dispatchTouch(scroll,time,time+20,MotionEvent.ACTION_MOVE,80,40);
    dispatchTouch(scroll,time,time+40,MotionEvent.ACTION_UP,80,40);assertEquals(2,wake[0]);
    time+=100;dispatchTouch(scroll,time,time,MotionEvent.ACTION_DOWN,10,40);
    dispatchTouch(scroll,time,time+ViewConfiguration.getLongPressTimeout()+50,MotionEvent.ACTION_UP,10,40);
    assertEquals(2,wake[0]);
  }
  @Test @Config(qualifiers="zh-rCN-w411dp-h891dp-night-xhdpi")
  public void conversationSpacingIsBalancedInDarkTheme() throws Exception {verifyConversationSpacing("conversation-spacing-dark");}
  @Test @Config(qualifiers="zh-rCN-w360dp-h720dp-night-xhdpi")
  public void conversationSpacingOnSmallPhoneWithLargeText() throws Exception {
    activity.getSharedPreferences("display",0).edit().putFloat("fontScale",1.3f).apply();controller.recreate();activity=controller.get();verifyConversationSpacing("conversation-spacing-large-text");
  }
  @Test @Config(qualifiers="zh-rCN-w1280dp-h800dp-mdpi")
  public void conversationSpacingIsBalancedOnTablet() throws Exception {verifyConversationSpacing("conversation-spacing-tablet");}

  @Test public void resumeButtonWorksBeforeHistoryHasLoaded() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="previous";
    java.io.PipedOutputStream server=new java.io.PipedOutputStream();java.io.ByteArrayOutputStream sent=new java.io.ByteArrayOutputStream();
    java.util.concurrent.atomic.AtomicBoolean receivedLateRead=new java.util.concurrent.atomic.AtomicBoolean();
    RpcClient rpc=new RpcClient(new java.io.PipedInputStream(server,65536),sent,new RpcClient.Events(){
      public void onEvent(org.json.JSONObject event){app.main.post(()->receivedLateRead.set(true));}
      public void onClosed(Exception error){}
    });
    java.lang.reflect.Field field=RemoteApp.class.getDeclaredField("rpc");field.setAccessible(true);field.set(app,rpc);rpc.start();
    try{
      app.viewConversation("history");shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
      TextView button=(TextView)find(content(),"接续");assertNotNull(button);
      assertEquals("接续",button.getText().toString());
      assertTrue(button.isEnabled());assertNull(button.getCompoundDrawables()[0]);
      EditText draft=(EditText)find(content(),"消息输入框");draft.setText("准备发送的草稿");
      for(int i=0;i<200 && !sent.toString("UTF-8").contains("thread/read");i++){Thread.sleep(5);shadowOf(android.os.Looper.getMainLooper()).idle();}
      org.json.JSONObject read=new org.json.JSONObject(sent.toString("UTF-8").trim());assertEquals("thread/read",read.optString("method"));
      button.performClick();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
      assertEquals("接续中",button.getText().toString());assertFalse(button.isEnabled());
      IconView send=org.robolectric.util.ReflectionHelpers.getField(activity,"send");
      assertTrue(app.readOnly);assertTrue(app.resumingCurrentThread());assertFalse(send.isEnabled());
      for(int i=0;i<200 && !sent.toString("UTF-8").contains("thread/resume");i++){Thread.sleep(5);shadowOf(android.os.Looper.getMainLooper()).idle();}
      org.json.JSONObject resume=new org.json.JSONObject(sent.toString("UTF-8").split("\n")[1]);
      assertEquals("thread/resume",resume.optString("method"));
      assertEquals("history",Json.object(resume,"params").getString("threadId"));
      org.json.JSONObject resumed=Json.obj("id","history","name","接续后的对话","status",Json.obj("type","idle"),"turns",new org.json.JSONArray());
      org.json.JSONObject stale=Json.obj("id","history","name","较旧的历史标题","status",Json.obj("type","idle"),"turns",new org.json.JSONArray());
      server.write((Json.obj("id",resume.getLong("id"),"result",Json.obj("thread",resumed))+"\n"
          +Json.obj("id",read.getLong("id"),"result",Json.obj("thread",stale))+"\n"
          +Json.obj("method","test/repliesDelivered")+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));server.flush();
      for(int i=0;i<200 && !receivedLateRead.get();i++){Thread.sleep(5);shadowOf(android.os.Looper.getMainLooper()).idle();}
      assertTrue(receivedLateRead.get());assertFalse(app.readOnly);assertFalse(app.recoveryInProgress());
      assertEquals("接续后的对话",app.threadTitle);assertEquals("准备发送的草稿",app.draftText);
    }finally{rpc.close();server.close();field.set(app,null);}
  }

  @Test public void anotherConversationResumingDoesNotChangeTheSelectedButton() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.readOnly=true;app.threadId="selected";
    java.lang.reflect.Field loading=RemoteApp.class.getDeclaredField("loadingThread");loading.setAccessible(true);loading.set(app,"other");
    java.lang.reflect.Field resuming=RemoteApp.class.getDeclaredField("loadingResuming");resuming.setAccessible(true);resuming.setBoolean(app,true);
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    TextView button=(TextView)find(content(),"接续");assertEquals("接续",button.getText().toString());
    assertFalse(button.isEnabled());assertNull(button.getCompoundDrawables()[0]);
    loading.set(app,"selected");app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("接续中",button.getText().toString());assertNotNull(button.getCompoundDrawables()[0]);
    loading.set(app,"");resuming.setBoolean(app,false);
  }

  @Test public void recoveryButtonsAnimateUntilHistoryAndReplayAreReady() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.readOnly=true;app.threadId="chat";
    java.lang.reflect.Field loading=RemoteApp.class.getDeclaredField("loadingThread");loading.setAccessible(true);loading.set(app,"chat");
    java.lang.reflect.Field resuming=RemoteApp.class.getDeclaredField("loadingResuming");resuming.setAccessible(true);resuming.setBoolean(app,true);
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    TextView button=(TextView)find(content(),"接续");assertEquals("接续中",button.getText().toString());assertFalse(button.isEnabled());
    LoadingSpinner spinner=(LoadingSpinner)button.getCompoundDrawables()[0];assertTrue(spinner.isRunning());
    capture("resume-progress");
    app.replaying=true;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));assertEquals("同步中",button.getText().toString());
    assertEquals("正在同步离线消息…",ConnectionService.summary(app));
    controller.pause().stop();assertFalse(spinner.isRunning());controller.start().resume();
    app.replaying=false;loading.set(app,"");app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    assertEquals("接续",button.getText().toString());assertTrue(button.isEnabled());assertNull(button.getCompoundDrawables()[0]);assertFalse(spinner.isRunning());
  }

  @Test public void browserConnectionStagesMatchNotificationWithoutRebuildingList() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.vault.profiles.add(app.profile);app.connecting=true;app.state="正在验证 SSH 身份…";
    RemoteBrowser browser=new RemoteBrowser(activity,app,false,new RemoteBrowser.Actions(){
      public void connect(Profile p){}public void add(){}public void settings(){}public void directories(){}public void diagnostics(){}public void chat(){}
    });browser.show();
    android.app.Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();View shell=dialog.getWindow().getDecorView();
    TextView status=(TextView)find(shell,"远端版本与更新");assertTrue(status.getText().toString().contains(ConnectionService.summary(app)));
    View chip=find(shell,"○ "+app.profile.title());assertNotNull(chip);
    app.state="正在启动远端 Codex…";browser.refresh();
    assertTrue(status.getText().toString().contains(ConnectionService.summary(app)));assertSame(chip,find(shell,"○ "+app.profile.title()));
    captureView(shell,"connecting-progress-browser");browser.dismiss();
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    java.lang.reflect.Field resumeField=MainActivity.class.getDeclaredField("resumeButton");resumeField.setAccessible(true);
    TextView reconnect=(TextView)resumeField.get(activity);assertEquals("连接中",reconnect.getText().toString());assertTrue(((LoadingSpinner)reconnect.getCompoundDrawables()[0]).isRunning());
    app.connecting=false;app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));assertNull(reconnect.getCompoundDrawables()[0]);
  }

  @Test @Config(qualifiers="zh-rCN-w411dp-h891dp-night-xhdpi")
  public void typedQuestionHistoryAlsoRendersInDarkTheme() throws Exception {conversationShowsTypedQuestionHistoryAndCopyActions();}

  @Test public void unchangedImageLoadsAgainAfterConnectionGenerationChanges() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="photos";
    Bitmap sample=Bitmap.createBitmap(30,30,Bitmap.Config.ARGB_8888);ByteArrayOutputStream bytes=new ByteArrayOutputStream();sample.compress(Bitmap.CompressFormat.PNG,100,bytes);sample.recycle();
    ChatItem message=new ChatItem("photo","agentMessage","");message.images.add("data:image/png;base64,"+android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP));app.items.add(message);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture("image-before-reconnect");
    ImageView preview=(ImageView)find(content(),"消息图片，点击查看大图");
    for(int i=0;i<150 && preview.getDrawable()==null;i++){Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));}
    assertNotNull(preview.getDrawable());
    ConversationScrollView scroll=(ConversationScrollView)find(content(),"对话消息");scroll.read();
    org.robolectric.util.ReflectionHelpers.setField(app,"generation",app.connectionGeneration()+1);app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    java.util.List<?> tiles=org.robolectric.util.ReflectionHelpers.getField(activity,"mediaTiles");
    assertTrue("Reconnect must refresh the viewport without a scroll",org.robolectric.util.ReflectionHelpers.<Boolean>callInstanceMethod(tiles.get(0),"valid"));
    for(int i=0;i<150 && preview.getDrawable()==null;i++){Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));}
    assertNotNull("Same-source image must recover even while reading old messages",preview.getDrawable());
    assertFalse("Reconnect must preserve reading position",scroll.isFollowing());
  }

  @Test public void answeredQuestionCardKeepsItsPlaceBeforeLaterWorkInTheSameTurn() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="questions";
    org.json.JSONObject req=InteractionHistoryTest.question("call","turn");app.interactions.question(req);
    app.items.add(InteractionHistoryTest.message("call","agentMessage","turn","选择方案\n- A\n- B"));
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    capture("question-position-pending");
    app.interactions.answered(req,Json.obj("answers",Json.obj("q0",Json.obj("answers",new org.json.JSONArray().put("B")))));
    app.items.add(InteractionHistoryTest.message("after","commandExecution","turn","根据回答继续执行"));
    ChatItem reply=InteractionHistoryTest.message("final","agentMessage","turn","已完成后续任务");reply.phase="final_answer";app.items.add(reply);
    app.changed();shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture("question-position-answered");
    java.util.List<String> order=org.robolectric.util.ReflectionHelpers.getField(activity,"order");
    assertEquals(java.util.Arrays.asList("interaction-call:call","after","final"),order);
    assertNotNull(find(content(),"交互提问 · 已回答"));
  }

  @Test public void longImageHistoryRendersInPagesAndLoadsOnlyVisibleThumbnails() throws Exception {
    RemoteApp app=(RemoteApp)activity.getApplication();app.profile=new Profile();app.connected=true;app.threadId="photos";
    Bitmap sample=Bitmap.createBitmap(30,30,Bitmap.Config.ARGB_8888);ByteArrayOutputStream bytes=new ByteArrayOutputStream();sample.compress(Bitmap.CompressFormat.PNG,100,bytes);sample.recycle();
    String source="data:image/png;base64,"+android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
    for(int i=0;i<400;i++){ChatItem m=new ChatItem("photo"+i,"userMessage","图片消息 "+i);m.images.add(source);app.items.add(m);}app.changed();
    shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));capture("paged-photo-history");
    java.lang.reflect.Field field=MainActivity.class.getDeclaredField("currentItems");field.setAccessible(true);
    assertEquals(60,((java.util.Map<?,?>)field.get(activity)).size());assertEquals(400,app.items.size());
    field=MainActivity.class.getDeclaredField("mediaTiles");field.setAccessible(true);java.util.List<?> tiles=(java.util.List<?>)field.get(activity);
    int loaded=0;for(int i=0;i<100 && loaded==0;i++){Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(30));loaded=0;for(Object tile:tiles){java.lang.reflect.Field f=tile.getClass().getDeclaredField("loaded");f.setAccessible(true);if(f.getBoolean(tile))loaded++;}}
    assertTrue("Visible thumbnails must load",loaded>0);assertTrue("Offscreen history must not decode eagerly",loaded<6);
    ConversationScrollView scroll=(ConversationScrollView)find(content(),"对话消息");scroll.scrollTo(0,200);
    int before=scroll.getScrollY();assertFalse(scroll.isFollowing());find(content(),"加载更早的消息").performClick();
    capture("paged-photo-history-older");shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    field=MainActivity.class.getDeclaredField("currentItems");field.setAccessible(true);assertEquals(120,((java.util.Map<?,?>)field.get(activity)).size());
    assertFalse("Loading history must keep reading mode",scroll.isFollowing());assertTrue("Prepending keeps the old content on screen",scroll.getScrollY()>before);
    assertEquals(400,app.items.size());
  }
}
