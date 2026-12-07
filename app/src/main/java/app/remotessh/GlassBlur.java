package app.remotessh;

/** A separable triangular blur for the sampled glass backgrounds. */
final class GlassBlur {
  private static final int MAX_RADIUS = 15;
  private static final int RECIPROCAL_SHIFT = 24;

  private GlassBlur() {}

  static int radius(float screenRadius, int sampleStep) {
    return Math.max(1, Math.min(MAX_RADIUS, Math.round(screenRadius / sampleStep)));
  }

  static void apply(int[] pixels, int[] work, int width, int height, int radius) {
    blurRowsAndTranspose(pixels, work, width, height, radius);
    blurRowsAndTranspose(work, pixels, height, width, radius);
  }

  private static void blurRowsAndTranspose(int[] input, int[] output, int width, int height,
      int radius) {
    int last = width - 1;
    int peak = radius + 1;
    int weight = peak * peak;
    int rounding = weight / 2;
    int reciprocal = ((1 << RECIPROCAL_SHIFT) + weight - 1) / weight;
    for (int line = 0; line < height; line++) {
      int start = line * width;
      long weighted = 0, trailing = 0, leading = 0;
      for (int offset = -radius; offset <= radius; offset++) {
        long pixel = channels(input[start + Math.max(0, Math.min(last, offset))]);
        weighted += pixel * (peak - Math.abs(offset));
        if (offset <= 0) trailing += pixel;
        else leading += pixel;
      }
      for (int point = 0, target = line; point <= last; point++, target += height) {
        output[target] = average(weighted, rounding, reciprocal);
        long departing = channels(input[start + Math.max(0, point - radius)]);
        long arriving = channels(input[start + Math.min(last, point + radius + 1)]);
        long nextCenter = channels(input[start + Math.min(last, point + 1)]);
        // Moving the center adds one unit of weight ahead and removes one behind.
        weighted += leading + arriving - trailing;
        trailing += nextCenter - departing;
        leading += arriving - nextCenter;
      }
    }
  }

  private static long channels(int color) {
    // With radius at most 15, every weighted channel fits in its own 16 bits.
    long alpha = color >>> 24;
    long red = (color >>> 16) & 0xff;
    long green = (color >>> 8) & 0xff;
    long blue = color & 0xff;
    return (alpha << 48) | (red << 32) | (green << 16) | blue;
  }

  private static int average(long weighted, int rounding, int reciprocal) {
    int alpha = normalize((int) (weighted >>> 48), rounding, reciprocal);
    int red = normalize((int) (weighted >>> 32) & 0xffff, rounding, reciprocal);
    int green = normalize((int) (weighted >>> 16) & 0xffff, rounding, reciprocal);
    int blue = normalize((int) weighted & 0xffff, rounding, reciprocal);
    return (alpha << 24) | (red << 16) | (green << 8) | blue;
  }

  private static int normalize(int channel, int rounding, int reciprocal) {
    // This fixed-point division is exact for 8-bit channels and kernel weights up to 256.
    return ((channel + rounding) * reciprocal) >>> RECIPROCAL_SHIFT;
  }
}
