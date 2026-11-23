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
  private static final int SAMPLE = 6;
  private static final int BLUR = 2;
  private static final int EDGE = BLUR + 1;
  private static final long REFRESH_MS = 80;
  final View source;
  private final ArrayList<ConversationGlass> surfaces = new ArrayList<>();
  private final int margin;
  private final Runnable refresh;
  private Bitmap scratch, image;
  private Canvas capture;
  private int[] pixels, work;
  private int left, top, viewportWidth, viewportHeight, sampledWidth, contentWidth, contentHeight;
  private float contentX, contentY;
  private View content;
  private long refreshAt, retryAt;
  private boolean dirty = true, capturing;

  ConversationBackdrop(View source) {
    this.source = source;
    refresh = source::invalidate;
    margin = Math.max(EDGE, (int) Math.ceil(96 * source.getResources().getDisplayMetrics().density / SAMPLE));
  }

  void add(ConversationGlass surface) { surfaces.add(surface); }

  void contentChanged() {
    if (capturing) return;
    dirty = true;
    source.invalidate();
  }

  void invalidateSurfaces() {
    for (ConversationGlass surface : surfaces) surface.invalidateFrame();
  }

  void prepareFrame() {
    boolean visible = false, editing = false;
    for (ConversationGlass surface : surfaces) {
      surface.trackGeometry();
      visible |= surface.isOnScreen();
      editing |= surface.isEditing();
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
    boolean outside = image == null || -x < left + EDGE * SAMPLE || -y < top + EDGE * SAMPLE ||
        width - x > left + (image.getWidth() - EDGE) * SAMPLE ||
        height - y > top + (image.getHeight() - EDGE) * SAMPLE;
    if (x != contentX || y != contentY || resized) invalidateSurfaces();
    contentX = x; contentY = y;
    viewportWidth = width; viewportHeight = height;

    long now = SystemClock.uptimeMillis();
    if (now < retryAt) return;
    if (outside || width != sampledWidth || reflowed || (dirty && (editing || now >= refreshAt))) {
      if (capture(nextContent, x, y, width, height)) {
        dirty = false;
        sampledWidth = width;
        contentWidth = content.getWidth(); contentHeight = content.getHeight();
        refreshAt = now + REFRESH_MS; retryAt = 0;
        source.removeCallbacks(refresh);
        invalidateSurfaces();
      } else {
        if (retryAt == 0) schedule(REFRESH_MS);
        retryAt = now + REFRESH_MS;
      }
    } else if (dirty) schedule(refreshAt - now);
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
    int sampleLeft = (int) Math.floor(-x / SAMPLE) - margin;
    int sampleTop = (int) Math.floor(-y / SAMPLE) - margin;
    int columns = roundedSize((int) Math.ceil((width - x) / SAMPLE) - sampleLeft + margin);
    int rows = roundedSize((int) Math.ceil((height - y) / SAMPLE) - sampleTop + margin);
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
      capture.scale(1f / SAMPLE, 1f / SAMPLE);
      capture.translate(-sampleLeft * SAMPLE, -sampleTop * SAMPLE);
      capture.clipRect(0, 0, view.getWidth(), view.getHeight());
      view.draw(capture);
    } catch (IllegalArgumentException | IllegalStateException unsupported) {
      return false;
    } finally {
      capture.restoreToCount(saved);
      capturing = false;
    }
    scratch.getPixels(pixels, 0, columns, 0, 0, columns, rows);
    boxBlur(pixels, work, columns, rows, BLUR);
    Bitmap frame = Bitmap.createBitmap(pixels, columns, rows, Bitmap.Config.ARGB_8888);
    frame.setDensity(Bitmap.DENSITY_NONE);
    image = frame;
    left = sampleLeft * SAMPLE; top = sampleTop * SAMPLE;
    return true;
  }

  private static int roundedSize(int size) { return (size + 15) / 16 * 16; }

  boolean draw(Canvas canvas, Paint paint) {
    if (image == null) return false;
    int saved = canvas.save();
    canvas.clipRect(0, 0, viewportWidth, viewportHeight);
    canvas.translate(contentX + left, contentY + top);
    canvas.scale(SAMPLE, SAMPLE);
    canvas.clipRect(EDGE, EDGE, image.getWidth() - EDGE, image.getHeight() - EDGE);
    canvas.drawBitmap(image, 0, 0, paint);
    canvas.restoreToCount(saved);
    return true;
  }

  private void schedule(long delay) {
    source.removeCallbacks(refresh);
    source.postDelayed(refresh, Math.max(1, delay));
  }

  void clear() {
    image = null;
    dirty = true;
    refreshAt = 0; retryAt = 0;
    source.removeCallbacks(refresh);
    invalidateSurfaces();
  }

  void dispose() {
    source.removeCallbacks(refresh);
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

  static void boxBlur(int[] pixels, int[] work, int width, int height, int radius) {
    blurPass(pixels, work, width, height, radius, true);
    blurPass(work, pixels, width, height, radius, false);
  }

  private static void blurPass(int[] input, int[] output, int width, int height, int radius, boolean horizontal) {
    int length = horizontal ? width : height, lines = horizontal ? height : width;
    int stride = horizontal ? 1 : width, count = radius * 2 + 1;
    for (int line = 0; line < lines; line++) {
      int start = horizontal ? line * width : line, a = 0, r = 0, g = 0, b = 0;
      for (int offset = -radius; offset <= radius; offset++) {
        int color = input[start + Math.max(0, Math.min(length - 1, offset)) * stride];
        a += Color.alpha(color); r += Color.red(color); g += Color.green(color); b += Color.blue(color);
      }
      for (int point = 0; point < length; point++) {
        output[start + point * stride] = Color.argb(a / count, r / count, g / count, b / count);
        int old = input[start + Math.max(0, point - radius) * stride];
        int next = input[start + Math.min(length - 1, point + radius + 1) * stride];
        a += Color.alpha(next) - Color.alpha(old); r += Color.red(next) - Color.red(old);
        g += Color.green(next) - Color.green(old); b += Color.blue(next) - Color.blue(old);
      }
    }
  }
}
