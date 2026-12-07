package app.remotessh;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** Keeps touches that moved through a drag from becoming clicks. */
final class TapGesture {
  private TapGesture() {}

  static boolean moved(MotionEvent event, float downX, float downY, int slop) {
    float x = event.getRawX() - downX, y = event.getRawY() - downY;
    if (Math.max(Math.abs(x), Math.abs(y)) > slop) return true;
    for (int i = 0; i < event.getHistorySize(); i++) {
      float dx = x + event.getHistoricalX(i) - event.getX();
      float dy = y + event.getHistoricalY(i) - event.getY();
      if (Math.max(Math.abs(dx), Math.abs(dy)) > slop) return true;
    }
    return false;
  }

  @SuppressLint("ClickableViewAccessibility") // Regular taps and accessibility use the view's own click path.
  static void cancelDragClicks(View view) {
    int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
    view.setOnTouchListener(new View.OnTouchListener() {
      private float downX, downY;
      private boolean cancelled;

      @Override public boolean onTouch(View target, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
          downX = event.getRawX(); downY = event.getRawY(); cancelled = false;
        }
        if (cancelled) return true;
        boolean travel = action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP;
        if (action != MotionEvent.ACTION_POINTER_DOWN && !(travel && moved(event, downX, downY, slop))) return false;
        cancelled = true;
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        try { target.onTouchEvent(cancel); }
        finally { cancel.recycle(); }
        return true;
      }
    });
  }
}
