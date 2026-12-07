package app.remotessh;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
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
  private GlassRenderNode hardware;
  private Paint fade;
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
    int width = (w + SAMPLE_STEP - 1) / SAMPLE_STEP;
    int height = (h + SAMPLE_STEP - 1) / SAMPLE_STEP;
    int margin = blurRadius + 1;
    sample.set(margin, margin, margin + width, margin + height);
  }

  private void allocate() {
    int width = sample.width(), height = sample.height();
    image = Bitmap.createBitmap(imageWidth(), imageHeight(), Bitmap.Config.ARGB_8888);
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
        coverage[y * width + x] = fadeAlpha((dx * dx + dy * dy) / (radius * radius));
      }
    }
  }

  @Override protected void onDraw(Canvas canvas) {
    if (area.isEmpty()) return;
    ConversationBackdrop.toRoot(this, local);
    if (!local.invert(fromRoot)) return;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated() && drawHardware(canvas)) return;
    if (image == null) allocate();
    drawContents(capture);

    int width = image.getWidth(), height = image.getHeight();
    image.getPixels(pixels, 0, width, 0, 0, width, height);
    GlassBlur.apply(pixels, work, width, height, blurRadius);
    for (int y = 0; y < sample.height(); y++) {
      int row = (y + sample.top) * width + sample.left;
      int mask = y * sample.width();
      for (int x = 0; x < sample.width(); x++) {
        int index = row + x;
        pixels[index] = (pixels[index] & 0x00ffffff) | (coverage[mask + x] << 24);
      }
    }
    Bitmap frame = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    canvas.drawBitmap(frame, sample, area, paint);
  }

  private int imageWidth() { return sample.width() + 2 * sample.left; }
  private int imageHeight() { return sample.height() + 2 * sample.top; }

  private void drawContents(Canvas canvas) {
    int captureSave = canvas.save();
    try {
      canvas.drawColor(Color.BLACK);
      canvas.translate(sample.left, sample.top);
      canvas.scale(sample.width() / area.width(), sample.height() / area.height());
      int save = canvas.save();
      ConversationBackdrop.toRoot(host, local);
      canvas.concat(fromRoot);
      canvas.concat(local);
      backdrop.draw(canvas);
      canvas.restoreToCount(save);
      ConversationBackdrop.toRoot(input, local);
      canvas.concat(fromRoot);
      canvas.concat(local);
      canvas.clipRect(0, 0, input.getWidth(), input.getHeight());
      canvas.translate(-input.getScrollX(), -input.getScrollY());
      try { input.draw(canvas); }
      catch (IllegalArgumentException | IllegalStateException unsupported) { /* Keep the blurred backdrop. */ }
    } finally {
      canvas.restoreToCount(captureSave);
    }
  }

  private boolean drawHardware(Canvas canvas) {
    if (hardware == null) hardware = new GlassRenderNode("Composer button glass");
    if (!hardware.record(imageWidth(), imageHeight(), blurRadius, this::drawContents)) return false;
    if (fade == null) {
      int[] colors = new int[9];
      for (int i = 0; i < colors.length; i++) {
        float distance = i / (float) (colors.length - 1);
        colors[i] = fadeAlpha(distance * distance) << 24;
      }
      fade = new Paint(Paint.ANTI_ALIAS_FLAG);
      float radius = Math.min(area.width(), area.height()) / 2f;
      fade.setShader(new RadialGradient(area.centerX(), area.centerY(), radius, colors, null, Shader.TileMode.CLAMP));
      fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }
    int layer = canvas.saveLayer(area, null);
    int mapped = canvas.save();
    canvas.clipRect(area);
    canvas.scale(area.width() / sample.width(), area.height() / sample.height());
    canvas.translate(-sample.left, -sample.top);
    hardware.draw(canvas);
    canvas.restoreToCount(mapped);
    canvas.drawRect(area, fade);
    canvas.restoreToCount(layer);
    return true;
  }

  private static int fadeAlpha(float distanceSquared) {
    float t = Math.max(0, Math.min(1, (1 - distanceSquared) / .9f));
    return Math.round(255 * t * t * (3 - 2 * t));
  }

  void clearFrame() {
    if (hardware != null) hardware.clear();
    invalidate();
  }

  void release() {
    if (hardware != null) hardware.clear();
    hardware = null;
    fade = null;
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
