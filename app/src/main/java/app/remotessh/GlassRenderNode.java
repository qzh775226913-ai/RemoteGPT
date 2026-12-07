package app.remotessh;

import android.annotation.TargetApi;
import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import java.util.function.Consumer;

/** Records a bounded glass backdrop for Android's hardware renderer. */
@TargetApi(Build.VERSION_CODES.S)
final class GlassRenderNode {
  private final RenderNode first, second;
  private RenderNode frame;
  private RenderEffect effect;
  private int radius;

  GlassRenderNode(String name) {
    first = new RenderNode(name);
    second = new RenderNode(name);
  }

  boolean record(int width, int height, int sampleRadius, Consumer<Canvas> draw) {
    RenderNode next = frame == first ? second : first;
    try {
      if (radius != sampleRadius || effect == null) {
        // Match the spread of the triangular CPU blur using HWUI's radius-to-sigma mapping.
        double sigma = Math.sqrt(sampleRadius * (sampleRadius + 2) / 6.0);
        float blur = (float) ((sigma - .5) * Math.sqrt(3));
        effect = RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP);
        radius = sampleRadius;
      }
      next.setRenderEffect(effect);
      next.setPosition(0, 0, width, height);
      RecordingCanvas canvas = next.beginRecording();
      try { draw.accept(canvas); }
      finally { next.endRecording(); }
    } catch (IllegalArgumentException | IllegalStateException unsupported) {
      next.discardDisplayList();
      return false;
    }
    frame = next;
    return true;
  }

  boolean hasFrame() { return frame != null; }

  void draw(Canvas canvas) { canvas.drawRenderNode(frame); }

  void clear() {
    first.discardDisplayList();
    second.discardDisplayList();
    frame = null;
  }
}
