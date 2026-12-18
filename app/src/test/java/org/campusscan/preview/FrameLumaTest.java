package org.campusscan.preview;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.Test;

import static org.campusscan.preview.FrameLuma.sampleAverageLuma;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FrameLumaTest {
    @Test public void uniformPlanesUseUnsignedLuma() {
        byte[] pixels = new byte[640 * 480];
        for (int level : new int[]{0, 15, 180, 255}) {
            Arrays.fill(pixels, (byte) level);
            assertEquals(level, sampleAverageLuma(ByteBuffer.wrap(pixels), 640, 480, 640, 1), 0);
        }
    }

    @Test public void paddedPixelsAndRowsIgnorePaddingAndPreserveBufferState() {
        ByteBuffer buffer = ByteBuffer.allocateDirect(16);
        buffer.put(0, (byte) 10).put(2, (byte) 20).put(4, (byte) 30);
        buffer.put(8, (byte) 40).put(10, (byte) 50).put(12, (byte) 60);
        buffer.limit(13).position(3);
        assertEquals(35, sampleAverageLuma(buffer, 3, 2, 8, 2), 0);
        assertEquals(3, buffer.position());
        assertEquals(13, buffer.limit());
    }

    @Test public void samplesEvenlySpacedRowsAndColumns() {
        ByteBuffer buffer = ByteBuffer.allocate(32 * 48);
        for (int row = 0; row < 48; row += 3) {
            for (int col = 0; col < 32; col += 2) buffer.put(row * 32 + col, (byte) 99);
        }
        assertEquals(99, sampleAverageLuma(buffer.asReadOnlyBuffer(), 32, 48, 32, 1), 0);
    }

    @Test public void rejectsInvalidGeometryAndTruncatedPlanesEvenWhenLastPixelIsUnsampled() {
        ByteBuffer buffer = ByteBuffer.allocate(64);
        assertEquals(-1, sampleAverageLuma(null, 1, 1, 1, 1), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 0, 1, 1, 1), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 1, -1, 1, 1), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 1, 1, 0, 1), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 1, 1, 1, 0), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 3, 2, 4, 2), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 32, 3, 32, 1), 0);
        assertEquals(-1, sampleAverageLuma(buffer, 2, Integer.MAX_VALUE, Integer.MAX_VALUE, 1), 0);
        buffer.limit(63);
        assertEquals(-1, sampleAverageLuma(buffer, 32, 2, 32, 1), 0);
    }

    @Test public void defaultDetectorRequiresConsecutiveSamplesAcrossEachThreshold() {
        FrameLuma.DarkDetector detector = new FrameLuma.DarkDetector();
        assertFalse(detector.update(10, 0));
        assertFalse(detector.update(50, 400));
        assertFalse(detector.update(40, 800));
        assertFalse(detector.update(0, 1200));
        assertTrue(detector.update(42, 1600));
        assertTrue(detector.isDark());
        assertTrue(detector.update(120, 2000));
        assertTrue(detector.update(55, 2400));
        assertTrue(detector.update(68, 2800));
        assertFalse(detector.update(90, 3200));
        assertFalse(detector.isDark());
    }

    @Test public void throttlesInvalidFramesWithoutChangingDetectionProgress() {
        FrameLuma.DarkDetector detector = new FrameLuma.DarkDetector();
        assertTrue(detector.shouldSample(0));
        assertFalse(detector.update(20, 0));
        assertFalse(detector.shouldSample(379));
        assertTrue(detector.shouldSample(380));
        assertFalse(detector.update(-1, 380));
        assertFalse(detector.shouldSample(381));
        assertFalse(detector.update(20, 760));
        assertTrue(detector.update(20, 1140));
        assertTrue(detector.update(-1, 1520));
    }

    @Test public void resetClearsStatePendingSamplesAndThrottle() {
        FrameLuma.DarkDetector detector = new FrameLuma.DarkDetector(10, 20, 2, 1, 100);
        assertFalse(detector.update(9, 10));
        assertFalse(detector.shouldSample(109));
        assertTrue(detector.shouldSample(110));
        detector.reset();
        assertTrue(detector.shouldSample(11));
        assertFalse(detector.update(9, 11));
        assertTrue(detector.update(9, 111));
        assertFalse(detector.update(21, 211));
        assertFalse(detector.update(5, 311));
        assertTrue(detector.update(5, 411));
        detector.reset();
        assertFalse(detector.isDark());
        assertTrue(detector.shouldSample(412));
    }
}
