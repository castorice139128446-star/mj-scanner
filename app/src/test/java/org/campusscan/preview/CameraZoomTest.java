package org.campusscan.preview;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CameraZoomTest {
    private static final float DELTA = 0.0001f;

    @Test public void scalesUpAndBackToNormal() {
        float zoomed = CameraZoom.nextZoomRatio(1f, 1.5f, 1f, 4f);
        assertEquals(1.5f, zoomed, DELTA);
        assertEquals(1f, CameraZoom.nextZoomRatio(zoomed, 1f / 1.5f, 1f, 4f), DELTA);
    }

    @Test public void clampsToNormalZoomOrTheNearestSupportedRatio() {
        assertEquals(1f, CameraZoom.nextZoomRatio(1.5f, 0.5f, 0.6f, 4f), DELTA);
        assertEquals(0.8f, CameraZoom.nextZoomRatio(1f, 1f, 0.6f, 0.8f), DELTA);
        assertEquals(1.2f, CameraZoom.nextZoomRatio(1f, 1f, 1.2f, 4f), DELTA);
    }

    @Test public void clampsToEightOrTheCameraMaximum() {
        assertEquals(8f, CameraZoom.nextZoomRatio(4f, 3f, 1f, 10f), DELTA);
        assertEquals(4f, CameraZoom.nextZoomRatio(3f, 2f, 1f, 4f), DELTA);
    }

    @Test public void keepsFixedZoomOnCamerasWithoutZoom() {
        assertEquals(1f, CameraZoom.nextZoomRatio(1f, 3f, 1f, 1f), DELTA);
        assertEquals(1f, CameraZoom.nextZoomRatio(0.5f, 0.5f, 1f, 1f), DELTA);
    }

    @Test public void invalidScaleFactorsKeepTheCurrentRatioWithinBounds() {
        for (float factor : new float[]{Float.NaN, 0f, -1f, Float.POSITIVE_INFINITY}) {
            assertEquals(2f, CameraZoom.nextZoomRatio(2f, factor, 1f, 4f), DELTA);
            assertEquals(4f, CameraZoom.nextZoomRatio(5f, factor, 1f, 4f), DELTA);
        }
    }
}
