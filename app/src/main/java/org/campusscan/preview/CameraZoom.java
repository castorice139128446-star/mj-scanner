package org.campusscan.preview;

final class CameraZoom {
    private CameraZoom() {}

    static float nextZoomRatio(float current, float scaleFactor, float minRatio, float maxRatio) {
        float lower = Math.min(maxRatio, Math.max(1f, minRatio));
        float upper = Math.min(maxRatio, 8f);
        float ratio = current;
        if (Float.isFinite(scaleFactor) && scaleFactor > 0f && upper > lower) {
            ratio = current * scaleFactor;
        }
        return Math.max(lower, Math.min(ratio, upper));
    }
}
