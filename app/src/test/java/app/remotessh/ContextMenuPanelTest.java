package app.remotessh;

import static org.junit.Assert.*;
import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class ContextMenuPanelTest {
  private DialogUi ui(Activity activity){return new DialogUi(activity,0xff000000,0xffeeeeee,0xffaaaaaa,0xff303030,0xff424242);}
  @Test public void readOnlyHistoryOffersResumeAndCompactConfirmation() {
    Activity activity=Robolectric.buildActivity(Activity.class).setup().get();
    UiText.initialize(activity);
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.profile=new Profile();app.connected=true;app.threadId="A";app.readOnly=true;
    new ContextMenuPanel(activity,app,ui(activity),()->{},()->{}).show();
    AlertDialog menu=ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(R.drawable.remote_menu_light, windowBackground(menu.getContext()));
    menu.getListView().performItemClick(null,1,1);
    AlertDialog confirm=ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(R.drawable.remote_dialog_light, windowBackground(confirm.getContext()));
    assertEquals(UiText.get(R.string.ui_compact_resume_confirmation),
        org.robolectric.Shadows.shadowOf(confirm).getMessage().toString());
    confirm.dismiss();
  }

  @Test public void activeCompactionShowsSpecificStatusInsteadOfIdleError() {
    Activity activity=Robolectric.buildActivity(Activity.class).setup().get();UiText.initialize(activity);
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.profile=new Profile();app.connected=true;app.threadId="active";app.turnId="compact-turn";
    app.readOnly=false;app.busy=true;app.remoteRunning=true;
    ChatItem compaction=new ChatItem("compact","contextCompaction","");compaction.turnId="compact-turn";
    app.items.add(compaction);
    new ContextMenuPanel(activity,app,ui(activity),()->{},()->{}).show();
    AlertDialog menu=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    menu.getListView().performItemClick(null,1,1);
    AlertDialog status=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(UiText.get(R.string.ui_context_compacting),
        org.robolectric.Shadows.shadowOf(status).getMessage().toString());
    status.dismiss();app.items.clear();
  }

  @Test
  @Config(sdk = {26, 35}, qualifiers = "zh-rCN-w320dp-h640dp-xhdpi")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  public void menuFinishPreservesDialogGeometryAndTextContrast() throws Exception {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    try {
      Activity activity = owner.get();
      UiText.initialize(activity);
      RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
      for (boolean dark : new boolean[] {false, true}) {
        activity.setTheme(dark ? R.style.AppThemeDark : R.style.AppTheme);
        ContextMenuPanel panel = new ContextMenuPanel(activity, app, ui(activity), () -> {}, () -> {});
        panel.show();
        AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
        try {
          Context themed = menu.getContext();
          assertEquals(dark ? R.drawable.remote_menu_dark : R.drawable.remote_menu_light,
              windowBackground(themed));
          Context regular = new AlertDialog.Builder(activity).getContext();
          assertStableFallback(themed, regular, dark);
          assertEquals(4, menu.getListView().getCount());
          TypedValue blur = new TypedValue();
          boolean configured = themed.getTheme().resolveAttribute(android.R.attr.windowBackgroundBlurRadius, blur, true);
          if (Build.VERSION.SDK_INT >= 31) {
            assertTrue(configured);
            assertEquals(26f, TypedValue.complexToFloat(blur.data), 0f);
          } else assertFalse(configured);
          if (Build.VERSION.SDK_INT >= 31) saveMenuPreview(menu, dark);
          menu.getListView().performItemClick(null, 0, 0);
          AlertDialog details = ShadowAlertDialog.getLatestAlertDialog();
          try {
            assertEquals(dark ? R.drawable.remote_dialog_dark : R.drawable.remote_dialog_light,
                windowBackground(details.getContext()));
          } finally { details.dismiss(); }
        } finally { menu.dismiss(); }
      }
    } finally { owner.pause().stop().destroy(); }
  }

  private static int windowBackground(Context context) {
    TypedValue background = new TypedValue();
    assertTrue(context.getTheme().resolveAttribute(android.R.attr.windowBackground, background, true));
    return background.resourceId;
  }

  private static void assertStableFallback(Context themed, Context regular, boolean dark) {
    Drawable glass = themed.getDrawable(windowBackground(themed));
    Drawable original = regular.getDrawable(windowBackground(regular));
    Rect padding = new Rect(), originalPadding = new Rect();
    glass.getPadding(padding);
    original.getPadding(originalPadding);
    assertEquals(originalPadding, padding);
    glass.setBounds(0, 0, 320, 240);
    original.setBounds(glass.getBounds());
    Outline outline = new Outline(), originalOutline = new Outline();
    glass.getOutline(outline);
    original.getOutline(originalOutline);
    assertEquals(originalOutline.getRadius(), outline.getRadius(), 0f);

    Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    glass.draw(canvas);
    assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)));
    int opacity = Color.alpha(bitmap.getPixel(160, 120));
    assertTrue(opacity > 0 && opacity < 255);
    bitmap.eraseColor(dark ? Color.WHITE : Color.BLACK);
    glass.draw(canvas);
    int center = bitmap.getPixel(160, 120);
    assertEquals(Color.red(center), Color.green(center));
    assertEquals(Color.red(center), Color.blue(center));
    for (int y : new int[] {24, 215}) {
      assertEquals("the tint stays even across the menu", center, bitmap.getPixel(160, y));
    }
    double foreground = Color.luminance(dark ? 0xffececec : 0xff171717);
    double background = Color.luminance(center);
    assertTrue((Math.max(foreground, background) + .05) / (Math.min(foreground, background) + .05) >= 4.5);
  }

  private static void saveMenuPreview(AlertDialog menu, boolean dark) throws Exception {
    View decor = menu.getWindow().getDecorView();
    float density = decor.getResources().getDisplayMetrics().density;
    decor.measure(View.MeasureSpec.makeMeasureSpec(Math.round(300 * density), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(Math.round(420 * density), View.MeasureSpec.AT_MOST));
    decor.layout(0, 0, decor.getMeasuredWidth(), decor.getMeasuredHeight());
    Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
    decor.draw(new Canvas(bitmap));
    File directory = new File("build/screenshots");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    File preview = new File(directory, dark ? "frosted-conversation-menu-dark.png" : "frosted-conversation-menu-light.png");
    try (FileOutputStream out = new FileOutputStream(preview)) {
      assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
    }
  }
}
