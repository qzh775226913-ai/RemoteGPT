package app.remotessh;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

/** Consistent touch feedback for the app's custom TextView, IconView and row controls. */
final class PressFeedback {
  private PressFeedback() {}

  static void apply(View view, boolean dark) {
    view.setClickable(true);
    view.setFocusable(true);
    int ripple = dark ? 0x33ffffff : 0x22000000;
    if (view instanceof IconView && "copy".equals(((IconView) view).icon)) {
      if (view.getBackground() instanceof RippleDrawable) view.setBackground(null);
      ((IconView) view).setCopyFeedback(ripple);
      return;
    }
    if (view.getBackground() instanceof RippleDrawable) {
      RippleDrawable existing = (RippleDrawable) view.getBackground();
      if (existing.getNumberOfLayers() == 1 && existing.getId(0) == android.R.id.mask) {
        view.setBackground(null);
        view.setForeground(existing);
      }
      return;
    }
    view.setForeground(new RippleDrawable(ColorStateList.valueOf(ripple), null, new FeedbackMask(view)));
  }

  /** Uses the face of the button, including any inset inside its hit target. */
  private static final class FeedbackMask extends Drawable {
    private final View owner;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Outline outline = new Outline();
    private final Rect face = new Rect();

    FeedbackMask(View owner) { this.owner = owner; }

    @Override public void draw(Canvas canvas) {
      if (readRoundedFace()) {
        float radius = outline.getRadius();
        canvas.drawRoundRect(face.left, face.top, face.right, face.bottom, radius, radius, paint);
        return;
      }
      Rect bounds = getBounds();
      if (owner instanceof IconView) {
        float radius = Math.min(bounds.width(), bounds.height()) / 2f;
        canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, paint);
      } else canvas.drawRect(bounds, paint);
    }

    private boolean readRoundedFace() {
      Drawable background = owner.getBackground();
      if (background == null) return false;
      outline.setEmpty();
      background.getOutline(outline);
      return outline.getRadius() > 0 && outline.getRect(face);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @SuppressWarnings("deprecation") @Override public int getOpacity() {
      if (owner instanceof IconView || readRoundedFace() || paint.getAlpha() < 255 || paint.getColorFilter() != null)
        return PixelFormat.TRANSLUCENT;
      return PixelFormat.OPAQUE;
    }
  }
}
