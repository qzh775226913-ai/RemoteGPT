package app.remotessh;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Paints a rounded surface over the shared timeline backdrop. */
final class ConversationGlass extends Drawable {
  final ConversationBackdrop backdrop;
  private final View owner;
  private final float density, corner;
  private final Drawable fallback, lightSurface;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final Path clip = new Path();
  private final RectF area = new RectF();
  private final Matrix sourceToOwner = new Matrix();
  private final Matrix sourceToRoot = new Matrix(), rootToOwner = new Matrix(), next = new Matrix();
  private ComposerButtonGlass buttonGlass;
  private int alpha = 255;

  ConversationGlass(View owner, ConversationBackdrop backdrop, float cornerDp, Drawable fallback) {
    this.owner = owner; this.backdrop = backdrop; this.fallback = fallback;
    density = owner.getResources().getDisplayMetrics().density;
    corner = cornerDp * density;
    lightSurface = backdrop != null ? null :
        (fallback != null ? fallback : ComposerSurface.create(owner.getContext(), 0xffeceef1));
    if (backdrop != null) backdrop.add(this);
  }

  private float radius(Rect bounds) {
    float max = Math.min(bounds.width(), bounds.height()) / 2f;
    return corner > 0 ? Math.min(max, corner) : max;
  }

  @Override protected void onBoundsChange(Rect bounds) {
    area.set(bounds);
    clip.reset();
    float radius = radius(bounds);
    clip.addRoundRect(area, radius, radius, Path.Direction.CW);
    if (fallback != null) fallback.setBounds(bounds);
    if (lightSurface != null && lightSurface != fallback) lightSurface.setBounds(bounds);
    if (buttonGlass != null) buttonGlass.invalidate();
  }

  void bindButtonGlass(ComposerButtonGlass view) { buttonGlass = view; }

  void clearFrame() {
    invalidateSelf();
    if (buttonGlass != null) buttonGlass.clearFrame();
  }

  void invalidateFrame() {
    if (!isOnScreen()) return;
    invalidateSelf();
    if (buttonGlass != null) buttonGlass.invalidate();
  }

  boolean isOnScreen() {
    return isVisible() && alpha != 0 && owner.getAlpha() > 0 && owner.isShown();
  }

  void trackGeometry() {
    if (!isOnScreen()) return;
    ConversationBackdrop.toRoot(owner, next);
    if (!next.invert(rootToOwner)) return;
    ConversationBackdrop.toRoot(backdrop.source, sourceToRoot);
    next.setConcat(rootToOwner, sourceToRoot);
    if (!sourceToOwner.equals(next)) {
      sourceToOwner.set(next);
      invalidateFrame();
    }
  }

  @Override public void draw(Canvas canvas) {
    if (alpha == 0 || getBounds().isEmpty()) return;
    if (lightSurface != null) {
      lightSurface.setAlpha(alpha); lightSurface.draw(canvas);
      return;
    }
    int saved = canvas.save();
    canvas.clipPath(clip);
    int layer = alpha < 255 ? canvas.saveLayerAlpha(area, alpha) : -1;
    paint.setColor(Color.WHITE);
    canvas.drawColor(Color.BLACK);
    int mapped = canvas.save();
    canvas.concat(sourceToOwner);
    boolean rendered = backdrop.draw(canvas, paint);
    canvas.restoreToCount(mapped);
    if (!rendered && fallback != null) fallback.draw(canvas);
    paint.setColor(0xaa1c1c1c);
    canvas.drawRect(area, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(Math.max(1, .75f * density));
    paint.setColor(0x38ffffff);
    float inset = paint.getStrokeWidth() / 2;
    float radius = Math.max(0, radius(getBounds()) - inset);
    canvas.drawRoundRect(area.left + inset, area.top + inset, area.right - inset,
        area.bottom - inset, radius, radius, paint);
    paint.setStyle(Paint.Style.FILL);
    if (layer != -1) canvas.restoreToCount(layer);
    canvas.restoreToCount(saved);
  }

  @Override public void getOutline(Outline outline) { outline.setRoundRect(getBounds(), radius(getBounds())); }
  @Override public void setAlpha(int value) { if (alpha != value) { alpha = value; invalidateSelf(); } }
  @Override public int getAlpha() { return alpha; }
  @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
  @SuppressWarnings("deprecation") @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
