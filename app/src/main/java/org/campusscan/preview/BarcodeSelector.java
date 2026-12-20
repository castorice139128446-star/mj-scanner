package org.campusscan.preview;

import android.graphics.Rect;
import com.google.mlkit.vision.barcode.common.Barcode;
import java.util.ArrayList;
import java.util.List;

final class BarcodeSelector {
    private BarcodeSelector() {}

    record Candidate(String value, Rect bounds) {}

    static String usableValue(Barcode code) {
        if (code == null) return null;
        String raw = code.getRawValue();
        if (hasText(raw)) return raw;
        String display = code.getDisplayValue();
        return hasText(display) ? display : null;
    }

    static String selectBest(List<Barcode> codes, int imageWidth, int imageHeight) {
        if (codes == null || codes.isEmpty()) return null;
        List<Candidate> candidates = new ArrayList<>(codes.size());
        for (Barcode code : codes) {
            String value = usableValue(code);
            if (value != null) candidates.add(new Candidate(value, code.getBoundingBox()));
        }
        return selectBestCandidate(candidates, imageWidth, imageHeight);
    }

    static String selectBestCandidate(List<Candidate> candidates, int imageWidth, int imageHeight) {
        if (candidates == null) return null;
        String first = null;
        int count = 0;
        for (Candidate candidate : candidates) {
            if (!valid(candidate)) continue;
            if (imageWidth <= 0 || imageHeight <= 0) return candidate.value();
            if (count++ == 0) first = candidate.value();
        }
        if (count < 2) return first;

        double scale = Math.min(imageWidth, imageHeight);
        double halfZone = 0.35 * scale;
        String best = null;
        boolean bestInside = false;
        double bestDistance = Double.POSITIVE_INFINITY;
        long bestArea = 0;
        for (Candidate candidate : candidates) {
            if (!valid(candidate)) continue;
            Rect box = candidate.bounds();
            if (box == null || box.isEmpty()) continue;
            double dx = box.exactCenterX() - imageWidth / 2.0;
            double dy = box.exactCenterY() - imageHeight / 2.0;
            boolean inside = Math.abs(dx) <= halfZone && Math.abs(dy) <= halfZone;
            double distance = (dx * dx + dy * dy) / (scale * scale);
            long area = (long) box.width() * box.height();
            if (best == null || (inside && !bestInside)
                    || (inside == bestInside && (distance < bestDistance
                    || (distance == bestDistance && area > bestArea)))) {
                best = candidate.value();
                bestInside = inside;
                bestDistance = distance;
                bestArea = area;
            }
        }
        return best == null ? first : best;
    }

    private static boolean valid(Candidate candidate) {
        return candidate != null && hasText(candidate.value());
    }

    // String.isBlank() requires API 33. Also ignore non-breaking spaces.
    private static boolean hasText(String value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c > ' ' && !Character.isWhitespace(c) && !Character.isSpaceChar(c)) return true;
        }
        return false;
    }
}
