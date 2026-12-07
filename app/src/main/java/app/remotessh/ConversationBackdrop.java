package app.remotessh;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.widget.ScrollView;
import java.util.ArrayList;

/** One content-aligned blur for the visible timeline, independent of overlay sizes. */
final class ConversationBackdrop {
  private static final int MIN_SAMPLE_STEP = 2;
  private static final int MAX_FRAME_PIXELS = 256 * 1024;
  private static final int BLUR_RADIUS_DP = 8;
  private static final int HORIZONTAL_MARGIN_DP = 20;
  private static final int VERTICAL_MARGIN_DP = 96;
  private static final long CONTENT_REFRESH_MS = 100;
  private static final long COVERAGE_REFRESH_MS = 48;
  final View source;
  private final ArrayList<ConversationGlass> surfaces = new ArrayList<>();
  private final float density;
  private final Runnable refresh;
  private Bitmap scratch, image;
  private Canvas capture;
  private int[] pixels, work;
  private int left, top, viewportWidth, viewportHeight, sampledWidth, contentWidth, contentHeight;
  private int sampleStep = MIN_SAMPLE_STEP, sampleEdge;
  private float contentX, contentY;
  private View content;
  private long capturedAt, retryAt, scheduledAt;
  private boolean dirty = true, capturing;

  ConversationBackdrop(View source) {
    this.source = source;
    refresh = () -> {
      scheduledAt = 0;
      source.invalidate();
    };
    density = source.getResources().getDisplayMetrics().density;
  }

  void add(ConversationGlass surface) { surfaces.add(surface); }

  void contentChanged() {
    if (capturing || dirty) return;
    dirty = true;
    source.invalidate();
  }

  void invalidateSurfaces() {
    for (ConversationGlass surface : surfaces) surface.invalidateFrame();
  }

  void prepareFrame() {
    boolean visible = false;
    for (ConversationGlass surface : surfaces) {
      surface.trackGeometry();
      visible |= surface.isOnScreen();
    }
    if (!visible || source.getWidth() <= 0 || source.getHeight() <= 0) return;

    View nextContent = content();
    if (nextContent != content) {
      clear();
      content = nextContent;
    }
    float x = originX(), y = originY();
    int width = source.getWidth(), height = source.getHeight();
    boolean resized = width != viewportWidth || height != viewportHeight;
    boolean reflowed = contentWidth != content.getWidth() || contentHeight != content.getHeight();
    boolean outside = image == null || -x < left + sampleEdge * sampleStep ||
        -y < top + sampleEdge * sampleStep ||
        width - x > left + (image.getWidth() - sampleEdge) * sampleStep ||
        height - y > top + (image.getHeight() - sampleEdge) * sampleStep;
    if (x != contentX || y != contentY || resized) invalidateSurfaces();
    contentX = x; contentY = y;
    viewportWidth = width; viewportHeight = height;

    if (!outside && !dirty && !reflowed && width == sampledWidth) return;
    long now = SystemClock.uptimeMillis();
    if (now < retryAt) return;
    long nextCapture = image == null ? 0 : capturedAt + (outside ? COVERAGE_REFRESH_MS : CONTENT_REFRESH_MS);
    if (now < nextCapture) {
      schedule(nextCapture);
      return;
    }
    if (capture(nextContent, x, y, width, height)) {
      dirty = false;
      sampledWidth = width;
      contentWidth = content.getWidth();
      contentHeight = content.getHeight();
      capturedAt = now;
      retryAt = 0;
      cancelRefresh();
      invalidateSurfaces();
    } else {
      boolean firstFailure = retryAt == 0;
      retryAt = now + CONTENT_REFRESH_MS;
      if (firstFailure) schedule(retryAt);
    }
  }

  private View content() {
    if (source instanceof ScrollView && ((ScrollView) source).getChildCount() == 1)
      return ((ScrollView) source).getChildAt(0);
    return source;
  }

  private float originX() {
    return (content == source ? 0 : content.getX() - content.getScrollX()) - source.getScrollX();
  }

  private float originY() {
    return (content == source ? 0 : content.getY() - content.getScrollY()) - source.getScrollY();
  }

  private boolean capture(View view, float x, float y, int width, int height) {
    int step = Math.max(sampleStep, (int) Math.ceil(Math.sqrt((double) width * height / MAX_FRAME_PIXELS)));
    int radius, sampleLeft, sampleTop, columns, rows;
    while (true) {
      radius = GlassBlur.radius(BLUR_RADIUS_DP * density, step);
      int horizontalMargin = captureMargin(HORIZONTAL_MARGIN_DP, step, radius);
      int verticalMargin = captureMargin(VERTICAL_MARGIN_DP, step, radius);
      sampleLeft = (int) Math.floor(-x / step) - horizontalMargin;
      sampleTop = (int) Math.floor(-y / step) - verticalMargin;
      columns = roundedSize((int) Math.ceil((width - x) / step) - sampleLeft + horizontalMargin);
      rows = roundedSize((int) Math.ceil((height - y) / step) - sampleTop + verticalMargin);
      if ((long) columns * rows <= MAX_FRAME_PIXELS) break;
      step++;
    }
    if (scratch == null || columns != scratch.getWidth() || rows != scratch.getHeight()) {
      if (scratch != null) scratch.recycle();
      scratch = Bitmap.createBitmap(columns, rows, Bitmap.Config.ARGB_8888);
      capture = new Canvas(scratch);
      pixels = new int[columns * rows]; work = new int[pixels.length];
    }
    int saved = capture.save();
    capturing = true;
    try {
      capture.drawColor(Color.BLACK);
      capture.scale(1f / step, 1f / step);
      capture.translate(-sampleLeft * step, -sampleTop * step);
      capture.clipRect(0, 0, view.getWidth(), view.getHeight());
      view.draw(capture);
    } catch (IllegalArgumentException | IllegalStateException unsupported) {
      return false;
    } finally {
      capture.restoreToCount(saved);
      capturing = false;
    }
    scratch.getPixels(pixels, 0, columns, 0, 0, columns, rows);
    GlassBlur.apply(pixels, work, columns, rows, radius);
    Bitmap frame = Bitmap.createBitmap(pixels, columns, rows, Bitmap.Config.ARGB_8888);
    frame.setDensity(Bitmap.DENSITY_NONE);
    image = frame;
    sampleStep = step;
    sampleEdge = radius + 1;
    left = sampleLeft * step;
    top = sampleTop * step;
    return true;
  }

  private int captureMargin(int dp, int step, int radius) {
    return Math.max(radius + 2, (int) Math.ceil(dp * density / step));
  }

  private static int roundedSize(int size) { return (size + 15) / 16 * 16; }

  boolean draw(Canvas canvas, Paint paint) {
    if (image == null) return false;
    int saved = canvas.save();
    canvas.clipRect(0, 0, viewportWidth, viewportHeight);
    canvas.translate(contentX + left, contentY + top);
    canvas.scale(sampleStep, sampleStep);
    canvas.clipRect(sampleEdge, sampleEdge, image.getWidth() - sampleEdge, image.getHeight() - sampleEdge);
    canvas.drawBitmap(image, 0, 0, paint);
    canvas.restoreToCount(saved);
    return true;
  }

  private void schedule(long when) {
    if (scheduledAt == when) return;
    cancelRefresh();
    scheduledAt = when;
    source.postDelayed(refresh, Math.max(1, when - SystemClock.uptimeMillis()));
  }

  private void cancelRefresh() {
    if (scheduledAt == 0) return;
    source.removeCallbacks(refresh);
    scheduledAt = 0;
  }

  void clear() {
    image = null;
    sampleStep = MIN_SAMPLE_STEP;
    dirty = true;
    capturedAt = 0;
    retryAt = 0;
    cancelRefresh();
    invalidateSurfaces();
  }

  void dispose() {
    cancelRefresh();
    surfaces.clear();
    image = null; capture = null; content = null;
    if (scratch != null) scratch.recycle();
    scratch = null; pixels = null; work = null;
  }

  static void toRoot(View view, Matrix result) {
    result.reset();
    while (view.getParent() instanceof View) {
      View parent = (View) view.getParent();
      result.postConcat(view.getMatrix());
      result.postTranslate(view.getLeft() - parent.getScrollX(), view.getTop() - parent.getScrollY());
      view = parent;
    }
  }

}
