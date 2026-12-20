package org.campusscan.preview;

import android.graphics.Rect;
import android.graphics.RectF;
import com.google.mlkit.vision.barcode.common.Barcode;
import java.util.ArrayList;
import java.util.List;

final class BarcodeSelector {
    private BarcodeSelector() {}

    record Candidate(String value, Rect bounds) {}

    /** Invert PreviewView's FILL_CENTER transform into upright analysis coordinates. */
    static RectF mapViewfinderToImage(RectF viewfinderInPreview, int previewWidth, int previewHeight,
                                      int imageWidth, int imageHeight) {
        if (viewfinderInPreview == null || viewfinderInPreview.isEmpty()
                || previewWidth <= 0 || previewHeight <= 0 || imageWidth <= 0 || imageHeight <= 0) {
            return null;
        }
        float scale = Math.max((float) previewWidth / imageWidth, (float) previewHeight / imageHeight);
        float offsetX = (previewWidth - imageWidth * scale) / 2f;
        float offsetY = (previewHeight - imageHeight * scale) / 2f;
        RectF mapped = new RectF(
                (viewfinderInPreview.left - offsetX) / scale,
                (viewfinderInPreview.top - offsetY) / scale,
                (viewfinderInPreview.right - offsetX) / scale,
                (viewfinderInPreview.bottom - offsetY) / scale);
        if (mapped.isEmpty() || !mapped.intersect(0, 0, imageWidth, imageHeight)) return null;
        return mapped;
    }

    static String usableValue(Barcode code) {
        if (code == null) return null;
        String raw = code.getRawValue();
        if (hasText(raw)) return raw;
        String display = code.getDisplayValue();
        return hasText(display) ? display : null;
    }

    static String selectBest(List<Barcode> codes, int imageWidth, int imageHeight) {
        return selectBest(codes, imageWidth, imageHeight, null);
    }

    static String selectBest(List<Barcode> codes, int imageWidth, int imageHeight, RectF targetZone) {
        if (codes == null || codes.isEmpty()) return null;
        List<Candidate> candidates = new ArrayList<>(codes.size());
        for (Barcode code : codes) {
            String value = usableValue(code);
            if (value != null) candidates.add(new Candidate(value, code.getBoundingBox()));
        }
        return selectBestCandidate(candidates, imageWidth, imageHeight, targetZone);
    }

    static String selectBestCandidate(List<Candidate> candidates, int imageWidth, int imageHeight) {
        return selectBestCandidate(candidates, imageWidth, imageHeight, null);
    }

    static String selectBestCandidate(List<Candidate> candidates, int imageWidth, int imageHeight,
                                      RectF targetZone) {
        if (candidates == null) return null;
        String first = null;
        int count = 0;
        for (Candidate candidate : candidates) {
            if (!valid(candidate)) continue;
            if (imageWidth <= 0 || imageHeight <= 0) return candidate.value();
            if (count++ == 0) first = candidate.value();
        }
        if (count < 2) return first;

        boolean hasTarget = targetZone != null && !targetZone.isEmpty();
        double centerX = hasTarget ? targetZone.centerX() : imageWidth / 2.0;
        double centerY = hasTarget ? targetZone.centerY() : imageHeight / 2.0;
        double minDim = Math.min(imageWidth, imageHeight);
        double scale = hasTarget ? Math.min(targetZone.width(), targetZone.height()) : minDim;
        if (scale < 1) scale = minDim;
        double halfZone = 0.35 * minDim;
        String best = null;
        boolean bestInside = false;
        double bestDistance = Double.POSITIVE_INFINITY;
        long bestArea = 0;
        for (Candidate candidate : candidates) {
            if (!valid(candidate)) continue;
            Rect box = candidate.bounds();
            if (box == null || box.isEmpty()) continue;
            float x = box.exactCenterX();
            float y = box.exactCenterY();
            double dx = x - centerX;
            double dy = y - centerY;
            boolean inside = hasTarget ? targetZone.contains(x, y)
                    : Math.abs(dx) <= halfZone && Math.abs(dy) <= halfZone;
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
