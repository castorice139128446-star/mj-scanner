package org.campusscan.preview;

import android.graphics.Rect;
import java.util.Arrays;
import java.util.List;
import org.campusscan.preview.BarcodeSelector.Candidate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.campusscan.preview.BarcodeSelector.selectBestCandidate;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class BarcodeSelectorTest {
    private static Candidate at(String value, int x, int y, int radius) {
        return new Candidate(value, new Rect(x - radius, y - radius, x + radius, y + radius));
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
