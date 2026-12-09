package app.remotessh;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.HardwareRenderer;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.function.IntBinaryOperator;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PressFeedbackTest {
  @Test public void conversationControlsClipTheRippleToTheirVisibleFaces() throws Exception {
    try (var owner = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity activity = owner.get();
      layout(activity.findViewById(android.R.id.content), 411, 891);
      ContextRingView ring = ReflectionHelpers.getField(activity, "contextRing");
      View menu = ((ViewGroup) ring.getParent()).getChildAt(0);
      View send = ReflectionHelpers.getField(activity, "send");
      View jump = ReflectionHelpers.getField(activity, "jump");
      View model = ReflectionHelpers.getField(activity, "modelButton");

      assertEquals(dp(menu, 48), menu.getWidth());
      assertEquals(dp(ring, 48), ring.getWidth());
      assertEquals(dp(send, 44), send.getWidth());
      verifyRoundPress(menu, inset(menu, 4));
      verifyRoundPress(ring, inset(ring, 4));
      send.setEnabled(true);
      verifyRoundPress(send, inset(send, 5.5f));
      jump.setVisibility(View.VISIBLE);
      layout(jump, 44, 44);
      verifyRoundPress(jump, inset(jump, 0));
      assertNull("the model chip has exactly one ripple", model.getBackground());
      assertEquals(1, ((RippleDrawable) model.getForeground()).getNumberOfLayers());
    }
  }

  @Test public void dialogAndNavigationControlsUseRoundFeedback() throws Exception { checkDialogControls(); }

  @Test @Config(sdk = 26, qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
  public void android8HighDensityUsesTheSamePressedGeometry() throws Exception { checkDialogControls(); }

  private static void checkDialogControls() throws Exception {
    try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = owner.get();
      for (boolean dark : new boolean[] {false, true}) {
        int bg = dark ? Color.BLACK : Color.WHITE, fg = dark ? Color.WHITE : Color.BLACK;
        int panel = dark ? 0xff303030 : 0xffeceef1;
        DialogUi ui = new DialogUi(activity, bg, fg, fg, panel, panel);
        int[] clicks = {0};
        View close = ui.icon("close", "Close", () -> clicks[0]++);
        activity.setContentView(close);
        layout(close, 52, 44);
        Rect circle = inset(close, 0);
        circle.inset(dp(close, 4), 0);
        verifyRoundPress(close, circle);
        touch(close, MotionEvent.ACTION_DOWN, 0);
        touch(close, MotionEvent.ACTION_UP, 20);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("a corner of the larger hit target still clicks", 1, clicks[0]);

        View back = new RemoteScreens(activity, dark).icon("back", "Back", () -> {});
        layout(back, 48, 48);
        verifyRoundPress(back, inset(back, 0));

        View capsule = ui.action("Resume", () -> {});
        layout(capsule, 160, 44);
        verifyRoundPress(capsule, inset(capsule, 0));
        RippleDrawable ripple = (RippleDrawable) capsule.getForeground();
        Bitmap mask = Bitmap.createBitmap(capsule.getWidth(), capsule.getHeight(), Bitmap.Config.ARGB_8888);
        try {
          ripple.findDrawableByLayerId(android.R.id.mask).draw(new Canvas(mask));
          assertEquals("the capsule's ends receive feedback", 255, Color.alpha(mask.getPixel(dp(capsule, 4), mask.getHeight() / 2)));
        } finally { mask.recycle(); }
      }
    }
  }

  private static void verifyRoundPress(View view, Rect face) throws Exception {
    assertFalse("the background does not add another ripple", view.getBackground() instanceof RippleDrawable);
    RippleDrawable ripple = (RippleDrawable) view.getForeground();
    assertEquals(1, ripple.getNumberOfLayers());
    Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
    try {
      Canvas canvas = new Canvas(bitmap);
      view.draw(canvas);
      bitmap.eraseColor(Color.TRANSPARENT);
      Drawable mask = ripple.findDrawableByLayerId(android.R.id.mask);
      mask.draw(canvas);
      assertEquals(255, Color.alpha(bitmap.getPixel(face.centerX(), face.centerY())));
      IntBinaryOperator alpha = (x,y) -> Color.alpha(bitmap.getPixel(x,y));
      assertClearOutsideFace(face, alpha);

      bitmap.eraseColor(Color.TRANSPARENT);
      view.drawableHotspotChanged(face.exactCenterX(), face.exactCenterY());
      view.setPressed(true);
      if (Build.VERSION.SDK_INT >= 31) {
        verifyPatternedRipple(ripple, bitmap.getWidth(), bitmap.getHeight(), face);
      } else {
        ripple.jumpToCurrentState();
        ripple.draw(canvas);
        assertTrue("pressed state draws feedback", alpha.applyAsInt(face.centerX(), face.centerY()) > 0);
        assertClearOutsideFace(face, alpha);
      }
    } finally {
      view.setPressed(false);
      view.jumpDrawablesToCurrentState();
      bitmap.recycle();
    }
  }

  private static void verifyPatternedRipple(RippleDrawable ripple, int width, int height, Rect face) throws Exception {
    // Use the paused test looper for timing, then render the platform shader.
    ReflectionHelpers.callInstanceMethod(ripple, "setForceSoftware",
        ReflectionHelpers.ClassParameter.from(boolean.class, true));
    RenderNode node = new RenderNode("Pressed button");
    node.setPosition(0, 0, width, height);
    try (ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1)) {
      HardwareRenderer renderer = new HardwareRenderer();
      try {
        renderer.setOpaque(false);
        renderer.setSurface(reader.getSurface());
        renderer.setContentRoot(node);
        for (int frame = 0; frame < 10; frame++) {
          RecordingCanvas recording = node.beginRecording();
          try { ripple.draw(recording); }
          finally { node.endRecording(); }
          renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
          try (Image image = reader.acquireNextImage()) {
            if (image != null) {
              Image.Plane pixels = image.getPlanes()[0];
              ByteBuffer buffer = pixels.getBuffer();
              IntBinaryOperator alpha = (x, y) -> buffer.get(y * pixels.getRowStride() + x * pixels.getPixelStride() + 3) & 255;
              if (alpha.applyAsInt(face.centerX(), face.centerY()) > 0) {
                assertClearOutsideFace(face, alpha);
                return;
              }
            }
          }
          Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30));
        }
        fail("the patterned ripple must render on the hardware canvas");
      } finally { renderer.destroy(); }
    } finally { node.discardDisplayList(); }
  }

  private static void assertClearOutsideFace(Rect face, IntBinaryOperator alpha) {
    for (int x : new int[] {face.left + 1, face.right - 2})
      for (int y : new int[] {face.top + 1, face.bottom - 2})
        assertEquals("no feedback in the rounded-off corners", 0, alpha.applyAsInt(x, y));
    if (face.top > 0) assertEquals(0, alpha.applyAsInt(face.centerX(), face.top - 1));
    if (face.left > 0) assertEquals(0, alpha.applyAsInt(face.left - 1, face.centerY()));
  }

  private static Rect inset(View view, float dp) {
    int inset = dp(view, dp);
    return new Rect(inset, inset, view.getWidth() - inset, view.getHeight() - inset);
  }

  private static int dp(View view, float value) {
    return Math.round(value * view.getResources().getDisplayMetrics().density);
  }

  private static void layout(View view, int width, int height) {
    int w = dp(view, width), h = dp(view, height);
    view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    view.layout(0, 0, w, h);
  }

  private static void touch(View view, int action, long time) {
    MotionEvent event = MotionEvent.obtain(0, time, action, 1, 1, 0);
    try { assertTrue(view.dispatchTouchEvent(event)); }
    finally { event.recycle(); }
  }
}
