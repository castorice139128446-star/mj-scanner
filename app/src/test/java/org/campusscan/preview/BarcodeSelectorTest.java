package org.campusscan.preview;

import android.graphics.Rect;
import android.graphics.RectF;
import java.util.Arrays;
import java.util.List;
import org.campusscan.preview.BarcodeSelector.Candidate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.campusscan.preview.BarcodeSelector.mapViewfinderToImage;
import static org.campusscan.preview.BarcodeSelector.selectBestCandidate;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class BarcodeSelectorTest {
    private static Candidate at(String value, int x, int y, int radius) {
        return new Candidate(value, new Rect(x - radius, y - radius, x + radius, y + radius));
    }

    @Test public void highViewfinderBeatsFrameCenterAfterHorizontalCrop() {
        RectF finder = new RectF(55, 182.5f, 305, 432.5f);
        RectF target = mapViewfinderToImage(finder, 360, 800, 480, 640);
        assertEquals(new RectF(140, 146, 340, 346), target);
        List<Candidate> codes = List.of(at("frame", 240, 320, 40), at("finder", 240, 246, 10));
        assertEquals("finder", selectBestCandidate(codes, 480, 640, target));
        assertEquals("frame", selectBestCandidate(codes, 480, 640, null));
        assertEquals("frame", selectBestCandidate(codes, 480, 640, new RectF()));
    }

    @Test public void insideCornerBeatsCloserCodeOnExcludedRightEdge() {
        RectF target = new RectF(10, 20, 50, 100);
        assertEquals("inside", selectBestCandidate(List.of(at("edge", 50, 60, 10),
                at("inside", 10, 20, 2)), 100, 120, target));
    }

    @Test public void mappingHandlesVerticalCropClippingAndInvalidInputs() {
        RectF box = new RectF(-20, 0, 220, 100);
        assertEquals(new RectF(0, 75, 100, 125), mapViewfinderToImage(box, 200, 100, 100, 200));
        assertEquals(new RectF(-20, 0, 220, 100), box);
        assertNull(mapViewfinderToImage(new RectF(200, 0, 300, 100), 200, 100, 100, 200));
        assertNull(mapViewfinderToImage(null, 200, 100, 100, 200));
        assertNull(mapViewfinderToImage(new RectF(), 200, 100, 100, 200));
        assertNull(mapViewfinderToImage(box, 0, 100, 100, 200));
        assertNull(mapViewfinderToImage(box, 200, -1, 100, 200));
        assertNull(mapViewfinderToImage(box, 200, 100, 0, 200));
        assertNull(mapViewfinderToImage(box, 200, 100, 100, -1));
    }

    @Test public void centerBeatsEarlierLargeEdgeAndNearCenterCodes() {
        assertEquals("middle", selectBestCandidate(List.of(at("edge", 80, 100, 80),
                at("near", 401, 301, 60), at("middle", 400, 300, 10)), 800, 600));
    }

    @Test public void shorterDimensionDefinesInclusiveZoneEvenWhenOutsideCodeIsCloser() {
        assertEquals("corner", selectBestCandidate(List.of(at("outside", 471, 100, 10),
                at("corner", 470, 170, 10)), 800, 200));
    }

    @Test public void equalDistanceUsesAreaThenInputOrder() {
        assertEquals("large", selectBestCandidate(List.of(at("small", 40, 50, 5),
                at("large", 60, 50, 8), at("same", 50, 60, 8)), 100, 100));
    }

    @Test public void nullAndEmptyBoundsAreFallbackOnly() {
        Candidate missing = new Candidate("missing", null);
        Candidate empty = new Candidate("empty", new Rect(50, 50, 50, 50));
        assertEquals("edge", selectBestCandidate(List.of(missing, empty, at("edge", 5, 5, 3)), 100, 100));
        assertEquals("missing", selectBestCandidate(List.of(missing, empty), 100, 100));
        assertEquals("empty", selectBestCandidate(List.of(empty), 100, 100));
    }

    @Test public void invalidDimensionsReturnFirstUsableValue() {
        List<Candidate> codes = List.of(new Candidate(" ", null), new Candidate("first", null),
                at("last", 50, 50, 10));
        assertEquals("first", selectBestCandidate(codes, 0, 100));
        assertEquals("first", selectBestCandidate(codes, 100, -1));
    }

    @Test public void emptyAndBlankValuesAreIgnored() {
        assertNull(BarcodeSelector.selectBest(List.of(), 100, 100));
        assertNull(selectBestCandidate(null, 100, 100));
        assertNull(selectBestCandidate(Arrays.asList(null, at(null, 50, 50, 5),
                at("", 50, 50, 4), at("\u3000", 50, 50, 6), at(" \t", 50, 50, 6)), 100, 100));
        assertEquals("valid", selectBestCandidate(List.of(at(" ", 50, 50, 4),
                new Candidate("valid", null)), 100, 100));
    }
}
