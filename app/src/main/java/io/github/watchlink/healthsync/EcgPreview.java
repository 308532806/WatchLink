package io.github.watchlink.healthsync;

import java.util.*;

/** Display-only excerpt. Stored samples and the 30-second detail waveform remain untouched. */
public final class EcgPreview {
    public record Point(float seconds, float millivolts) {}
    public record Window(float from, float until, float low, float high, List<Point> points) {}
    /** Physical viewport framing for EcgLineChart, whose line renderer uses fixed mm/mV * px/mm while fill uses YAxis bounds. */
    public record Frame(float gain, float low, float high) {}

    public static final float DEFAULT_HEIGHT_MM = 15.8f;

    public static float end(float widthDp) {
        return widthDp >= 600 ? 7f : 4.5f;
    }

    public static Window prepare(List<Float> source, int rate, float widthDp) {
        if (rate <= 0) throw new IllegalArgumentException("ECG_RATE");
        float span = widthDp >= 600 ? 5f : 2.5f;
        // Skip the initial 2.0 s sensor settling transient on standard 30 s recordings,
        // falling back to 1.0 s for shorter synthetic or truncated captures.
        float from = source.size() >= (int) ((2f + span) * rate) ? 2f : 1f;
        float until = from + span;
        int first = Math.min(source.size(), (int) (from * rate));
        int last = Math.min(source.size(), (int) (until * rate) + 1);
        float[] segment = new float[Math.max(0, last - first)];
        for (int i = 0; i < segment.length; i++) {
            float value = source.get(first + i) / 1_000_000f;
            if (!Float.isFinite(value)) throw new IllegalArgumentException("ECG_NONFINITE");
            segment[i] = value;
        }
        float[] sorted = segment.clone();
        Arrays.sort(sorted);
        int n = sorted.length;
        float median = n == 0 ? 0 : n % 2 == 0 ? (sorted[n / 2 - 1] + sorted[n / 2]) / 2 : sorted[n / 2];
        List<Point> points = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            points.add(new Point((first + i) / (float) rate, segment[i] - median));
        }
        List<Point> immutable = List.copyOf(points);
        Frame initial = frame(immutable, DEFAULT_HEIGHT_MM);
        return new Window(from, until, initial.low(), initial.high(), immutable);
    }

    /**
     * Computes gain (mm/mV) and Y-axis bounds [low, high] (mV) matching the chart's physical height in mm
     * so `(high - low) * gain == heightMm`. That keeps EcgLineChart's fixed-mm line path and YAxis-scaled
     * fill gradient pixel-aligned while shifting asymmetric R-peaks comfortably downward inside the grid.
     */
    public static Frame frame(Window window, float heightMm) {
        return frame(window == null ? List.of() : window.points(), heightMm);
    }

    public static Frame frame(List<Point> points, float heightMm) {
        float safeHeightMm = Float.isFinite(heightMm) && heightMm > 1f ? Math.max(8f, Math.min(60f, heightMm)) : DEFAULT_HEIGHT_MM;
        float minV = Float.POSITIVE_INFINITY, maxV = Float.NEGATIVE_INFINITY;
        if (points != null) {
            for (Point p : points) {
                float v = p.millivolts();
                if (v < minV) minV = v;
                if (v > maxV) maxV = v;
            }
        }
        if (!Float.isFinite(minV) || !Float.isFinite(maxV)) {
            minV = 0f;
            maxV = 0f;
        }
        float span = Math.max(0f, maxV - minV);
        // Keep standard 10 mm/mV when waveform fits comfortably within 56% of grid height;
        // smoothly scale down gain for tall QRS complexes so peaks never clip at the top border.
        float desiredRange = Math.max(safeHeightMm / 10f, span / 0.56f);
        float gain = Math.max(1.5f, Math.min(10f, safeHeightMm / desiredRange));
        float range = safeHeightMm / gain;
        float mid = (minV + maxV) * 0.5f;
        // Center waveform slightly below vertical middle (43% from bottom / 57% from top)
        // for generous headroom above tall R-peaks and clean margin below S-waves.
        float low = mid - range * 0.43f;
        float high = low + range;
        return new Frame(gain, low, high);
    }

    private EcgPreview() {}
}
