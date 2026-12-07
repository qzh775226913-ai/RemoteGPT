package app.remotessh;

import static org.junit.Assert.*;
import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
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
    assertEquals(R.drawable.remote_dialog_light, windowBackground(menu.getContext()));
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
  public void menusDetailsAndSheetsShareATranslucentSurface() throws Exception {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    try {
      Activity activity = owner.get();
      UiText.initialize(activity);
      RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
      for (boolean dark : new boolean[] {false, true}) {
        activity.setTheme(dark ? R.style.AppThemeDark : R.style.AppTheme);
        DialogUi palette = dark ? ui(activity) : new DialogUi(activity,
            0xfff5f6f7, 0xff171717, 0xff626262, 0xffeceef1, 0xffd9dde2);
        ContextMenuPanel panel = new ContextMenuPanel(activity, app, palette, () -> {}, () -> {});
        int dialogBackground = dark ? R.drawable.remote_dialog_dark : R.drawable.remote_dialog_light;
        panel.show();
        AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
        try {
          verifyGlass(menu, dialogBackground, dark, 8);
          assertEquals(4, menu.getListView().getCount());
          if (Build.VERSION.SDK_INT >= 31) savePreview(menu, "glass-conversation-menu", dark);
          menu.getListView().performItemClick(null, 0, 0);
          AlertDialog details = ShadowAlertDialog.getLatestAlertDialog();
          try {
            verifyGlass(details, dialogBackground, dark, 8);
            if (Build.VERSION.SDK_INT >= 31) savePreview(details, "glass-conversation-details", dark);
          } finally { details.dismiss(); }
        } finally { menu.dismiss(); }
        Dialog sheet = palette.sheet(UiText.get(R.string.ui_add_attachment), palette.column(), true);
        try {
          verifyGlass(sheet, dark ? R.drawable.remote_glass_dark : R.drawable.remote_glass_light, dark, 0);
        } finally { sheet.dismiss(); }
      }
    } finally { owner.pause().stop().destroy(); }
  }

  private static int windowBackground(Context context) {
    TypedValue background = new TypedValue();
    assertTrue(context.getTheme().resolveAttribute(android.R.attr.windowBackground, background, true));
    return background.resourceId;
  }

  private static void verifyGlass(Dialog dialog, int background, boolean dark, int paddingDp) {
    Context themed = dialog.getContext();
    assertEquals(background, windowBackground(themed));
    TypedValue translucent = new TypedValue();
    assertTrue(themed.getTheme().resolveAttribute(android.R.attr.windowIsTranslucent, translucent, true));
    assertTrue(translucent.data != 0);
    assertEquals(.14f, dialog.getWindow().getAttributes().dimAmount, .001f);
    TypedValue blur = new TypedValue();
    boolean configured = themed.getTheme().resolveAttribute(android.R.attr.windowBackgroundBlurRadius, blur, true);
    if (Build.VERSION.SDK_INT >= 31) {
      assertTrue(configured);
      assertEquals(14f, TypedValue.complexToFloat(blur.data), 0f);
    } else assertFalse(configured);

    Drawable glass = themed.getDrawable(background);
    Rect padding = new Rect();
    glass.getPadding(padding);
    float density = themed.getResources().getDisplayMetrics().density;
    int inset = Math.round(paddingDp * density);
    assertEquals(new Rect(inset, inset, inset, inset), padding);
    glass.setBounds(0, 0, 320, 240);
    Outline outline = new Outline();
    glass.getOutline(outline);
    assertEquals(24 * density, outline.getRadius(), .001f);

    Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    glass.draw(canvas);
    assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)));
    int opacity = Color.alpha(bitmap.getPixel(160, 120));
    assertTrue("at least 50 of 255 backdrop levels survive the tint", opacity > 0 && opacity <= 205);
    bitmap.eraseColor(dark ? Color.WHITE : Color.BLACK);
    glass.draw(canvas);
    int center = bitmap.getPixel(160, 120);
    assertEquals(Color.red(center), Color.green(center));
    assertEquals(Color.red(center), Color.blue(center));
    for (int y : new int[] {24, 215}) {
      assertEquals("the tint stays even across the menu", center, bitmap.getPixel(160, y));
    }
    double foreground = Color.luminance(dark ? 0xffececec : 0xff171717);
    double luminance = Color.luminance(center);
    assertTrue((Math.max(foreground, luminance) + .05) / (Math.min(foreground, luminance) + .05) >= 4.5);

    View decor = layoutDecor(dialog);
    Bitmap composed = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
    Canvas compositing = new Canvas(composed);
    int right = decor.getWidth() - Math.round(18 * density), middle = decor.getHeight() / 2;
    composed.eraseColor(Color.BLACK);
    decor.draw(compositing);
    int overBlack = Color.red(composed.getPixel(right, middle));
    composed.eraseColor(Color.WHITE);
    decor.draw(compositing);
    int overWhite = Color.red(composed.getPixel(right, middle));
    assertTrue("the actual dialog must show its backdrop: " + overBlack + ", " + overWhite,
        overWhite - overBlack >= 50);
  }

  private static View layoutDecor(Dialog dialog) {
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    View decor = dialog.getWindow().getDecorView();
    float density = decor.getResources().getDisplayMetrics().density;
    decor.measure(View.MeasureSpec.makeMeasureSpec(Math.round(300 * density), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(Math.round(420 * density), View.MeasureSpec.AT_MOST));
    decor.layout(0, 0, decor.getMeasuredWidth(), decor.getMeasuredHeight());
    return decor;
  }

  private static void savePreview(Dialog dialog, String name, boolean dark) throws Exception {
    View decor = dialog.getWindow().getDecorView();
    Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    canvas.drawColor(dark ? 0xff111111 : 0xffeeeeee);
    Paint backdrop = new Paint(Paint.ANTI_ALIAS_FLAG);
    backdrop.setColor(dark ? 0xff515151 : 0xffb8b8b8);
    float width = bitmap.getWidth(), height = bitmap.getHeight();
    canvas.drawRoundRect(width * .45f, height * .14f, width * .88f, height * .36f, 18, 18, backdrop);
    canvas.drawRoundRect(width * .18f, height * .63f, width * .75f, height * .80f, 18, 18, backdrop);
    decor.draw(canvas);
    File directory = new File("build/screenshots");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    File preview = new File(directory, name + (dark ? "-dark.png" : "-light.png"));
    try (FileOutputStream out = new FileOutputStream(preview)) {
      assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
    }
  }
}
