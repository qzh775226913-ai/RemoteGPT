package app.remotessh;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.HardwareRenderer;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.media.Image;
import android.media.ImageReader;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "en-w320dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ConversationHardwareGlassTest {
  @Test public void glassSharesAHardwareBackdropAndMovesItWithTheTimeline() {
    try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = owner.get();
      FrameLayout root = new FrameLayout(activity);
      ScrollView scroll = new ScrollView(activity);
      int[] captures = {0};
      boolean[] unavailable = {false};
      View messages = new View(activity) {
        @Override protected void onDraw(Canvas canvas) {
          assertTrue("the message backdrop records on a hardware canvas", canvas.isHardwareAccelerated());
          captures[0]++;
          if (unavailable[0]) throw new IllegalStateException("recording unavailable");
          canvas.drawColor(Color.WHITE);
        }
      };
      messages.setMinimumHeight(800);
      scroll.addView(messages, new ScrollView.LayoutParams(320, 800));
      root.addView(scroll, new FrameLayout.LayoutParams(320, 240));
      View top = new View(activity), bottom = new View(activity);
      root.addView(top, new FrameLayout.LayoutParams(320, 80));
      root.addView(bottom, new FrameLayout.LayoutParams(320, 80, Gravity.BOTTOM));
      layout(activity, root);
      ConversationBackdrop backdrop = new ConversationBackdrop(scroll);
      ConversationGlass upperGlass = new ConversationGlass(top, backdrop, 26, null);
      ConversationGlass lowerGlass = new ConversationGlass(bottom, backdrop, 26, null);
      upperGlass.setBounds(0, 0, 320, 80);
      lowerGlass.setBounds(0, 0, 320, 80);
      try {
        backdrop.prepareFrame(true);
        HardwareTarget upper = new HardwareTarget(), lower = new HardwareTarget();
        upperGlass.draw(upper);
        lowerGlass.draw(lower);
        RenderNode initial = upper.node;
        assertNotNull(initial);
        assertSame(initial, lower.node);
        assertTrue(initial.getWidth() * initial.getHeight() <= 256 * 1024);
        assertEquals(1, captures[0]);

        float before = upper.originY;
        scroll.scrollTo(0, 37);
        assertEquals(37, scroll.getScrollY());
        backdrop.prepareFrame(true);
        upperGlass.draw(upper);
        assertSame(initial, upper.node);
        assertEquals(before - 37, upper.originY, .01f);
        assertEquals("geometry can move without recording the messages again", 1, captures[0]);

        unavailable[0] = true;
        backdrop.contentChanged();
        ShadowSystemClock.advanceBy(Duration.ofMillis(100));
        backdrop.prepareFrame(true);
        upperGlass.draw(upper);
        assertEquals(2, captures[0]);
        assertSame("a failed recording leaves the previous valid frame visible", initial, upper.node);

        backdrop.clear();
        assertFalse("switching pages discards the old display list", initial.hasDisplayList());
        upper.node = null;
        upperGlass.draw(upper);
        assertNull(upper.node);
      } finally { backdrop.dispose(); }
    }
  }

  @Test public void expandButtonRecordsInputWithTheSharedHardwareBackdrop() {
    try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = owner.get();
      FrameLayout root = new FrameLayout(activity), host = new FrameLayout(activity);
      View source = new View(activity) {
        @Override protected void onDraw(Canvas canvas) { canvas.drawColor(Color.WHITE); }
      };
      int[] recordings = {0};
      View input = new View(activity) {
        @Override protected void onDraw(Canvas canvas) {
          assertTrue("the expand button captures its input on a hardware canvas", canvas.isHardwareAccelerated());
          recordings[0]++;
          canvas.drawColor(Color.WHITE);
        }
      };
      root.addView(source, new FrameLayout.LayoutParams(320, 240));
      root.addView(host, new FrameLayout.LayoutParams(320, 160));
      host.addView(input, new FrameLayout.LayoutParams(320, 160));
      ConversationBackdrop backdrop = new ConversationBackdrop(source);
      ConversationGlass glass = new ConversationGlass(host, backdrop, 26, null);
      glass.setBounds(0, 0, 320, 160);
      ComposerButtonGlass button = new ComposerButtonGlass(activity, host, input, glass);
      host.addView(button, new FrameLayout.LayoutParams(40, 36, Gravity.TOP | Gravity.RIGHT));
      layout(activity, root);
      try {
        backdrop.prepareFrame(true);
        HardwareTarget target = new HardwareTarget();
        glass.draw(target);
        RenderNode timeline = target.node;
        assertNotNull(timeline);
        button.draw(target);
        assertEquals(1, recordings[0]);
        RenderNode buttonFrame = target.node;
        assertNotNull(buttonFrame);
        assertNotSame(timeline, buttonFrame);
        assertTrue("the button only records a small region", buttonFrame.getWidth() < 40);
        backdrop.clear();
        assertFalse(timeline.hasDisplayList());
        assertFalse(buttonFrame.hasDisplayList());
      } finally { button.release(); backdrop.dispose(); }
    }
  }

  @Test public void hardwareRendererBlursTheBackgroundInsideTheGlass() {
    try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = owner.get();
      int width = 320, height = 160;
      FrameLayout root = new FrameLayout(activity);
      View source = new View(activity) {
        private final Paint ink = new Paint();
        @Override protected void onDraw(Canvas canvas) {
          assertTrue(canvas.isHardwareAccelerated());
          ink.setColor(Color.WHITE);
          canvas.drawRect(width / 2f, 0, width, height, ink);
        }
      };
      View host = new View(activity);
      root.addView(source, new FrameLayout.LayoutParams(width, height));
      root.addView(host, new FrameLayout.LayoutParams(width, height));
      layout(activity, root);
      ConversationBackdrop backdrop = new ConversationBackdrop(source);
      ConversationGlass glass = new ConversationGlass(host, backdrop, 26, null);
      glass.setBounds(0, 0, width, height);
      RenderNode output = new RenderNode("Hardware glass pixel check");
      output.setPosition(0, 0, width, height);
      try {
        backdrop.prepareFrame(true);
        RecordingCanvas canvas = output.beginRecording();
        try { glass.draw(canvas); }
        finally { output.endRecording(); }
        try (ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1)) {
          HardwareRenderer renderer = new HardwareRenderer();
          try {
            renderer.setSurface(reader.getSurface());
            renderer.setContentRoot(output);
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
            try (Image image = reader.acquireNextImage()) {
              assertNotNull(image);
              Image.Plane pixels = image.getPlanes()[0];
              int row = height / 2 * pixels.getRowStride(), stride = pixels.getPixelStride();
              int dark = pixels.getBuffer().get(row + 100 * stride) & 255;
              int middle = pixels.getBuffer().get(row + 159 * stride) & 255;
              int light = pixels.getBuffer().get(row + 220 * stride) & 255;
              assertTrue("the edge blends between both sides: " + dark + ", " + middle + ", " + light,
                  middle - dark > 10 && light - middle > 10);
            }
          } finally { renderer.destroy(); }
        }
      } finally {
        output.discardDisplayList();
        backdrop.dispose();
      }
    }
  }

  private static void layout(Activity activity, FrameLayout root) {
    activity.setContentView(root);
    root.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, 320, 240);
  }

  /** Observes hardware-node submissions without requiring a device compositor. */
  private static final class HardwareTarget extends Canvas {
    RenderNode node;
    float originY;

    HardwareTarget() { super(Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)); }

    @Override public boolean isHardwareAccelerated() { return true; }

    @Override public void drawRenderNode(RenderNode renderNode) {
      assertTrue(renderNode.hasDisplayList());
      node = renderNode;
      Matrix transform = new Matrix();
      getMatrix(transform);
      float[] origin = {0, 0};
      transform.mapPoints(origin);
      originY = origin[1];
    }
  }
}
