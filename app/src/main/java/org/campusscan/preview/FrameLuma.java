package org.campusscan.preview;

import java.nio.ByteBuffer;

final class FrameLuma {
    private FrameLuma() {}

    static double sampleAverageLuma(ByteBuffer yPlane, int width, int height, int rowStride, int pixelStride) {
        if (yPlane == null || width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0) {
            return -1.0;
        }
        // The final row may omit its trailing padding. Validate even pixels the grid skips.
        long lastColumn = (long) (width - 1) * pixelStride;
        long lastIndex = (long) (height - 1) * rowStride + lastColumn;
        if (lastColumn >= rowStride || lastIndex >= yPlane.limit()) return -1.0;

        int stepX = Math.max(1, width / 16);
        int stepY = Math.max(1, height / 16);
        int sum = 0;
        int samples = 0;
        for (long y = 0; y < height; y += stepY) {
            long row = y * rowStride;
            for (long x = 0; x < width; x += stepX) {
                sum += yPlane.get((int) (row + x * pixelStride)) & 0xff;
                samples++;
            }
        }
        return (double) sum / samples;
    }

    static final class DarkDetector {
        private final double darkThreshold;
        private final double brightThreshold;
        private final int requiredDarkSamples;
        private final int requiredBrightSamples;
        private final long minSampleIntervalMs;
        private long lastSampleMs = Long.MIN_VALUE;
        private boolean dark;
        private int consecutiveSamples;

        DarkDetector() {
            this(42.0, 68.0, 3, 2, 380L);
        }

        DarkDetector(double darkThreshold, double brightThreshold, int requiredDarkSamples,
                     int requiredBrightSamples, long minSampleIntervalMs) {
            this.darkThreshold = darkThreshold;
            this.brightThreshold = brightThreshold;
            this.requiredDarkSamples = requiredDarkSamples;
            this.requiredBrightSamples = requiredBrightSamples;
            this.minSampleIntervalMs = minSampleIntervalMs;
        }

        boolean shouldSample(long nowMs) {
            return lastSampleMs == Long.MIN_VALUE || nowMs - lastSampleMs >= minSampleIntervalMs;
        }

        boolean update(double luma, long nowMs) {
            lastSampleMs = nowMs;
            if (luma < 0 || Double.isNaN(luma)) return dark;
            boolean crossing = dark ? luma >= brightThreshold : luma <= darkThreshold;
            consecutiveSamples = crossing ? consecutiveSamples + 1 : 0;
            if (consecutiveSamples >= (dark ? requiredBrightSamples : requiredDarkSamples)) {
                dark = !dark;
                consecutiveSamples = 0;
            }
            return dark;
        }

        boolean isDark() {
            return dark;
        }

        void reset() {
            dark = false;
            consecutiveSamples = 0;
            lastSampleMs = Long.MIN_VALUE;
        }
    }
}
