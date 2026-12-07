package app.remotessh;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

/** Blurs the composited input text and its glass backdrop behind the expand button. */
final class ComposerButtonGlass extends View {
  private static final int SAMPLE_STEP = 2;
  private final View host, input;
  private final ConversationGlass backdrop;
  private final int blurRadius;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final Rect sample = new Rect();
  private final RectF area = new RectF();
  private final Matrix local = new Matrix(), fromRoot = new Matrix();
  private Bitmap image;
  private Canvas capture;
  private int[] pixels, work, coverage;

  ComposerButtonGlass(Context context, View host, View input, ConversationGlass backdrop) {
    super(context);
    this.host = host;
    this.input = input;
    this.backdrop = backdrop;
    blurRadius = GlassBlur.radius(5 * getResources().getDisplayMetrics().density, SAMPLE_STEP);
    setWillNotDraw(false);
    backdrop.bindButtonGlass(this);
  }

  @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    area.set(0, 0, w, h);
    release();
  }

  private void allocate() {
    int width = (getWidth() + SAMPLE_STEP - 1) / SAMPLE_STEP;
    int height = (getHeight() + SAMPLE_STEP - 1) / SAMPLE_STEP;
    int margin = blurRadius + 1;
    sample.set(margin, margin, margin + width, margin + height);
    image = Bitmap.createBitmap(width + 2 * margin, height + 2 * margin, Bitmap.Config.ARGB_8888);
    capture = new Canvas(image);
    pixels = new int[image.getWidth() * image.getHeight()];
    work = new int[pixels.length];
    coverage = new int[width * height];
    float radius = Math.min(getWidth(), getHeight()) / 2f;
    float centerX = getWidth() / 2f, centerY = getHeight() / 2f;
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        float dx = (x + .5f) * getWidth() / width - centerX;
        float dy = (y + .5f) * getHeight() / height - centerY;
        float t = Math.max(0, Math.min(1, (1 - (dx * dx + dy * dy) / (radius * radius)) / .9f));
        coverage[y * width + x] = Math.round(255 * t * t * (3 - 2 * t));
      }
    }
  }

  @Override protected void onDraw(Canvas canvas) {
    if (area.isEmpty()) return;
    ConversationBackdrop.toRoot(this, local);
    if (!local.invert(fromRoot)) return;
    if (image == null) allocate();
    int captureSave = capture.save();
    capture.drawColor(Color.BLACK);
    capture.translate(sample.left, sample.top);
    capture.scale(sample.width() / area.width(), sample.height() / area.height());
    int save = capture.save();
    ConversationBackdrop.toRoot(host, local);
    capture.concat(fromRoot);
    capture.concat(local);
    backdrop.draw(capture);
    capture.restoreToCount(save);
    save = capture.save();
    ConversationBackdrop.toRoot(input, local);
    capture.concat(fromRoot);
    capture.concat(local);
    capture.clipRect(0, 0, input.getWidth(), input.getHeight());
    capture.translate(-input.getScrollX(), -input.getScrollY());
    try { input.draw(capture); }
    catch (IllegalArgumentException | IllegalStateException unsupported) { /* Keep the blurred backdrop. */ }
    finally { capture.restoreToCount(save); }
    capture.restoreToCount(captureSave);

    int width = image.getWidth(), height = image.getHeight();
    image.getPixels(pixels, 0, width, 0, 0, width, height);
    GlassBlur.apply(pixels, work, width, height, blurRadius);
    for (int y = 0; y < sample.height(); y++) {
      int row = (y + sample.top) * width + sample.left;
      int fade = y * sample.width();
      for (int x = 0; x < sample.width(); x++) {
        int index = row + x;
        pixels[index] = (pixels[index] & 0x00ffffff) | (coverage[fade + x] << 24);
      }
    }
    Bitmap frame = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    canvas.drawBitmap(frame, sample, area, paint);
  }

  void release() {
    capture = null;
    if (image != null) image.recycle();
    image = null;
    pixels = null;
    work = null;
    coverage = null;
  }

  @Override protected void onDetachedFromWindow() {
    release();
    super.onDetachedFromWindow();
  }
}
