package org.campusscan.preview;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.mlkit.common.internal.CommonComponentRegistrar;
import com.google.mlkit.common.sdkinternal.MlKitContext;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.barcode.common.internal.BarcodeSource;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.common.internal.VisionCommonRegistrar;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.campusscan.preview.PhotoQrDecoder.DecodeResult;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.campusscan.preview.PhotoQrDecoder.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PhotoQrDecoderTest {
    private static final String TEXT = "https://example.org/qr/12345";

    private static Bitmap qr(int moduleSize, int margin, int ink, int paper) throws WriterException {
        return qr(TEXT, moduleSize, margin, ink, paper);
    }

    private static Bitmap qr(String text, int moduleSize, int margin, int ink, int paper) throws WriterException {
        BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 1, 1,
                Map.of(EncodeHintType.MARGIN, margin));
        int size = matrix.getWidth() * moduleSize;
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels[y * size + x] = matrix.get(x / moduleSize, y / moduleSize) ? ink : paper;
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    private static Bitmap solid(int width, int height, int color) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        return bitmap;
    }

    private static void assertFallback(Bitmap source) {
        try {
            assertEquals(DecodeResult.found(TEXT), decodeBitmap(source, null, () -> false));
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void standardPhotoHasCenteredFocusAndOverlappingQuadrants() {
        assertEquals(List.of(new Rect(320, 240, 1280, 960),
                new Rect(0, 0, 992, 744), new Rect(608, 0, 1600, 744),
                new Rect(0, 456, 992, 1200), new Rect(608, 456, 1600, 1200)),
                computeCropRects(1600, 1200));
    }

    @Test public void stripsCoverTallAndWideScreenshotsWithOverlap() {
        List<Rect> tall = computeCropRects(1080, 2400);
        List<Rect> wide = computeCropRects(2400, 1080);
        assertEquals(new Rect(216, 480, 864, 1920), tall.get(0));
        assertEquals(4, tall.size());
        assertEquals(tall.size(), wide.size());
        assertEquals(0, tall.get(1).top);
        assertEquals(2400, tall.get(tall.size() - 1).bottom);
        for (int i = 0; i < tall.size(); i++) {
            Rect r = tall.get(i);
            assertEquals(new Rect(r.top, r.left, r.bottom, r.right), wide.get(i));
            if (i == 0) continue;
            assertEquals(1080, r.width());
            assertEquals(1242, r.height());
            if (i > 1) {
                int step = r.top - tall.get(i - 1).top;
                assertTrue(step > 0 && step <= r.height() * 0.55f);
            }
        }
    }

    @Test public void longScreenshotsCapAtSixStripsPlusCenter() {
        List<Rect> crops = computeCropRects(300, 2400);
        assertEquals(7, crops.size());
        assertEquals(crops.size(), new HashSet<>(crops).size());
        assertEquals(0, crops.get(1).top);
        assertEquals(2400, crops.get(6).bottom);
    }

    @Test public void tinyImagesSkipCrops() {
        assertTrue(computeCropRects(239, 1080).isEmpty());
        assertTrue(computeCropRects(1080, 239).isEmpty());
        assertEquals(5, computeCropRects(240, 240).size());
    }

    @Test public void paddingCompositesAlphaOnOpaqueWhiteWithoutUpscaling() {
        Bitmap source = solid(96, 64, Color.TRANSPARENT);
        source.setPixel(0, 0, Color.BLACK);
        source.setPixel(95, 63, Color.BLACK);
        Bitmap padded = padOnWhite(source, 1280);
        try {
            assertEquals(Bitmap.Config.ARGB_8888, padded.getConfig());
            assertEquals(144, padded.getWidth());
            assertEquals(112, padded.getHeight());
            assertEquals(Color.WHITE, padded.getPixel(23, 24));
            assertEquals(Color.BLACK, padded.getPixel(24, 24));
            assertEquals(Color.WHITE, padded.getPixel(50, 50));
            assertEquals(Color.BLACK, padded.getPixel(119, 87));
            assertEquals(Color.WHITE, padded.getPixel(120, 87));
            assertEquals(Color.TRANSPARENT, source.getPixel(26, 26));
        } finally {
            padded.recycle();
            source.recycle();
        }
    }

    @Test public void contrastClipsOutliersAndInvertsStretchedLuma() {
        Bitmap source = solid(100, 1, 0xff666666);
        source.setPixel(0, 0, Color.BLACK);
        source.setPixel(1, 0, 0xff878787);
        for (int x = 50; x < 99; x++) source.setPixel(x, 0, 0xffa8a8a8);
        source.setPixel(99, 0, Color.WHITE);
        Bitmap gray = toContrastGrayscale(source, false);
        Bitmap inverted = toContrastGrayscale(source, true);
        try {
            assertEquals(Color.BLACK, gray.getPixel(2, 0));
            assertEquals(Color.WHITE, gray.getPixel(50, 0));
            assertEquals(0xff7f7f7f, gray.getPixel(1, 0));
            assertEquals(0xff808080, inverted.getPixel(1, 0));
        } finally {
            inverted.recycle();
            gray.recycle();
            source.recycle();
        }
    }

    @Test public void contrastRetainsRec601LumaForFlatImage() {
        Bitmap source = solid(10, 10, Color.RED);
        Bitmap gray = toContrastGrayscale(source, false);
        try {
            assertEquals(Color.rgb(76, 76, 76), gray.getPixel(0, 0));
        } finally {
            gray.recycle();
            source.recycle();
        }
    }

    @Test public void zxingFallbackFindsBothCodesWithoutPrimaryScanner() throws Exception {
        assertTwoCodes(Color.BLACK, Color.WHITE);
        assertTwoCodes(Color.WHITE, Color.BLACK);
    }

    private static void assertTwoCodes(int ink, int paper) throws Exception {
        String second = "https://example.org/qr/67890";
        Bitmap left = qr(8, 4, Color.BLACK, Color.WHITE);
        Bitmap right = qr(second, 8, 4, ink, paper);
        Bitmap photo = solid(760, 400, Color.WHITE);
        try {
            Canvas canvas = new Canvas(photo);
            canvas.drawBitmap(left, 30, 30, null);
            canvas.drawBitmap(right, 440, 80, null);
            DecodeResult result = decodeBitmap(photo, null, () -> false);
            assertEquals(Status.FOUND, result.status());
            assertTrue(result.hasMultiple());
            assertEquals(2, result.rawValues().size());
            assertTrue(result.rawValues().containsAll(List.of(TEXT, second)));
            assertEquals(result.rawValue(), decodeWithZxing(photo));
        } finally {
            photo.recycle();
            left.recycle();
            right.recycle();
        }
    }

    @Test public void standardQr() throws Exception {
        assertFallback(qr(8, 4, Color.BLACK, Color.WHITE));
    }

    @Test public void zeroQuietZone() throws Exception {
        assertFallback(qr(8, 0, Color.BLACK, Color.WHITE));
    }

    @Test public void transparentQr() throws Exception {
        assertFallback(qr(8, 4, Color.BLACK, Color.TRANSPARENT));
    }

    @Test public void darkModeQr() throws Exception {
        assertFallback(qr(8, 4, Color.WHITE, 0xff111827));
    }

    @Test public void washedOutQr() throws Exception {
        assertFallback(qr(8, 4, 0xff666666, 0xffa8a8a8));
    }

    private static Bitmap withSmallCode(int width, int height, int x, int y) throws Exception {
        Bitmap photo = solid(width, height, Color.WHITE);
        Bitmap code = qr(2, 4, Color.BLACK, Color.WHITE);
        try {
            new Canvas(photo).drawBitmap(code, null,
                    new Rect(x, y, x + code.getWidth(), y + code.getHeight()), null);
            return photo;
        } finally {
            code.recycle();
        }
    }

    @Test public void smallCodeNearPhotoEdge() throws Exception {
        assertFallback(withSmallCode(2200, 1600, 2050, 88));
    }

    @Test public void smallCodeAtBottomOfScreenshot() throws Exception {
        assertFallback(withSmallCode(1080, 2400, 48, 2280));
    }

    @Test public void firstPrimaryHitStopsImmediatelyAndRecyclesOnlyCandidate() throws Exception {
        Bitmap source = qr(8, 4, Color.BLACK, Color.WHITE);
        List<Bitmap> seen = new ArrayList<>();
        try {
            assertEquals(DecodeResult.found("primary"), decodeBitmap(source, bitmap -> {
                seen.add(bitmap);
                return "primary";
            }, () -> false));
            assertEquals(1, seen.size());
            assertTrue(seen.get(0).isRecycled());
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void primaryTriesScalesThenCropsThenBothEnhancementsInOrder() {
        Bitmap source = solid(1600, 1200, Color.RED);
        List<Bitmap> seen = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        try {
            DecodeResult result = decodeBitmap(source, bitmap -> {
                if (!seen.isEmpty()) assertTrue(seen.get(seen.size() - 1).isRecycled());
                seen.add(bitmap);
                widths.add(bitmap.getWidth());
                colors.add(bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));
                return seen.size() == 12 ? "last" : "";
            }, () -> false);
            assertEquals(DecodeResult.found("last"), result);
            assertEquals(List.of(1434, 806, 1792, 1076, 1112, 1112, 1112, 1112,
                    1434, 1434, 1076, 1076), widths);
            assertEquals(List.of(Color.BLACK, Color.WHITE, Color.BLACK, Color.WHITE),
                    colors.subList(8, 12));
            assertTrue(seen.get(11).isRecycled());
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void cancellationBeforeStartSkipsPrimaryAndFallback() throws Exception {
        Bitmap source = qr(8, 4, Color.BLACK, Color.WHITE);
        try {
            assertEquals(DecodeResult.cancelled(), decodeBitmap(source, bitmap -> {
                fail("Primary must not be called");
                return null;
            }, () -> true));
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void cancellationDuringScanDiscardsStaleHit() {
        Bitmap source = solid(64, 64, Color.WHITE);
        List<Bitmap> seen = new ArrayList<>();
        try {
            assertEquals(DecodeResult.cancelled(), decodeBitmap(source, bitmap -> {
                seen.add(bitmap);
                return "stale";
            }, () -> !seen.isEmpty()));
            assertEquals(1, seen.size());
            assertTrue(seen.get(0).isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void interruptionCancelsAndRestoresFlag() {
        Bitmap source = solid(64, 64, Color.WHITE);
        try {
            assertEquals(DecodeResult.cancelled(), decodeBitmap(source, bitmap -> {
                throw new InterruptedException();
            }, () -> false));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            source.recycle();
        }
    }

    @Test public void invalidBitmapsAreUnreadable() {
        assertEquals(DecodeResult.unreadable(), decodeBitmap(null, null, () -> false));
        Bitmap source = solid(64, 64, Color.WHITE);
        source.recycle();
        assertEquals(DecodeResult.unreadable(), decodeBitmap(source, null, () -> false));
    }

    @Test public void blankImageReturnsNotFound() {
        Bitmap source = solid(320, 320, Color.WHITE);
        try {
            assertEquals(DecodeResult.notFound(), decodeBitmap(source, null, () -> false));
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void primaryExceptionsStillAllowZxingFallback() throws Exception {
        Bitmap source = qr(4, 4, Color.BLACK, Color.WHITE);
        AtomicInteger attempts = new AtomicInteger();
        try {
            assertEquals(DecodeResult.found(TEXT), decodeBitmap(source, bitmap -> {
                attempts.incrementAndGet();
                throw new IOException("scanner failed");
            }, () -> false));
            assertEquals(3, attempts.get());
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void outOfMemoryReturnsUnreadableAndRecyclesCandidate() {
        Bitmap source = solid(64, 64, Color.WHITE);
        List<Bitmap> seen = new ArrayList<>();
        try {
            assertEquals(DecodeResult.unreadable(), decodeBitmap(source, bitmap -> {
                seen.add(bitmap);
                throw new OutOfMemoryError("simulated");
            }, () -> false));
            assertTrue(seen.get(0).isRecycled());
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    private static Uri registerPng(Context context) throws Exception {
        Uri uri = Uri.parse("content://org.campusscan.test/qr.png");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Bitmap source = qr(8, 0, Color.BLACK, Color.TRANSPARENT);
        try {
            assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        } finally {
            source.recycle();
        }
        Shadows.shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,
                () -> new ByteArrayInputStream(bytes.toByteArray()));
        return uri;
    }

    @Test public void contentUriDecodesGeneratedPng() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertEquals(DecodeResult.found(TEXT), decodeUri(context, registerPng(context), null, () -> false));
    }

    @Test public void interruptedAwaitKeepsMlKitInputAliveUntilTaskCompletes() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        // Config.NONE omits ML Kit's manifest initializer and component discovery.
        MlKitContext.initializeIfNeeded(context, List.of(new CommonComponentRegistrar(), new VisionCommonRegistrar()));
        Uri uri = registerPng(context);
        TaskCompletionSource<List<Barcode>> pending = new TaskCompletionSource<>();
        AtomicReference<Bitmap> input = new AtomicReference<>();
        BarcodeScanner scanner = (BarcodeScanner) Proxy.newProxyInstance(
                BarcodeScanner.class.getClassLoader(), new Class<?>[]{BarcodeScanner.class},
                (proxy, method, args) -> {
                    assertEquals("process", method.getName());
                    input.set(((InputImage) args[0]).getBitmapInternal());
                    Thread.currentThread().interrupt();
                    return pending.getTask();
                });
        FutureTask<DecodeResult> decode = new FutureTask<>(() -> decodeUri(context, uri, scanner, () -> false));
        new Thread(decode).start();
        try {
            assertEquals(DecodeResult.cancelled(), decode.get(10, TimeUnit.SECONDS));
            assertNotNull(input.get());
            assertFalse(input.get().isRecycled());
        } finally {
            pending.setResult(List.of());
        }
        assertTrue(input.get().isRecycled());
    }

    @Test public void multipleValuesTrimAndDeduplicateInOrderAndStopAfterFirstPass() {
        Bitmap source = solid(1600, 1200, Color.WHITE);
        AtomicInteger calls = new AtomicInteger();
        try {
            DecodeResult result = decodeBitmapMulti(source, bitmap -> {
                calls.incrementAndGet();
                assertEquals(1434, bitmap.getWidth());
                return java.util.Arrays.asList(null, "  B ", "A", "B", "  ", "A");
            }, () -> false);
            assertEquals(1, calls.get());
            assertEquals(Status.FOUND, result.status());
            assertTrue(result.hasMultiple());
            assertEquals(List.of("B", "A"), result.rawValues());
            assertEquals("B", result.rawValue());
            assertThrows(UnsupportedOperationException.class, () -> result.rawValues().clear());
            assertFalse(source.isRecycled());
        } finally {
            source.recycle();
        }
    }

    @Test public void duplicatesProduceOneSinglePassHit() {
        Bitmap source = solid(400, 400, Color.WHITE);
        AtomicInteger calls = new AtomicInteger();
        try {
            DecodeResult result = decodeBitmapMulti(source, bitmap -> {
                calls.incrementAndGet();
                return List.of(TEXT, " " + TEXT, TEXT);
            }, null);
            assertEquals(1, calls.get());
            assertFalse(result.hasMultiple());
            assertEquals(DecodeResult.found(TEXT), result);
            assertEquals(TEXT, result.rawValue());
        } finally {
            source.recycle();
        }
    }

    @Test public void emptyFastPassAllowsMultiHitOnCompactPass() {
        Bitmap source = solid(1600, 1200, Color.WHITE);
        List<Integer> widths = new ArrayList<>();
        try {
            DecodeResult result = decodeBitmapMulti(source, bitmap -> {
                widths.add(bitmap.getWidth());
                return widths.size() == 1 ? List.of() : List.of("one", "two");
            }, null);
            assertEquals(List.of(1434, 806), widths);
            assertEquals(DecodeResult.foundAll(List.of("one", "two")), result);
        } finally {
            source.recycle();
        }
    }

    @Test public void blankMultiPassStillFallsBackToZxing() throws Exception {
        Bitmap source = qr(8, 4, Color.BLACK, Color.WHITE);
        try {
            assertEquals(DecodeResult.found(TEXT), decodeBitmapMulti(source, bitmap -> List.of(" "), null));
        } finally {
            source.recycle();
        }
    }

    @Test public void resultCopiesCallerListAndHandlesAbsentValues() {
        List<String> values = new ArrayList<>(List.of("a", "b"));
        DecodeResult result = DecodeResult.foundAll(values);
        values.clear();
        assertEquals(List.of("a", "b"), result.rawValues());
        assertEquals(DecodeResult.notFound(), new DecodeResult(Status.NOT_FOUND, null));
        assertNull(DecodeResult.unreadable().rawValue());
        assertFalse(DecodeResult.cancelled().hasMultiple());
    }

    private static Barcode barcode(String raw, String display, Rect box) {
        BarcodeSource source = (BarcodeSource) Proxy.newProxyInstance(
                BarcodeSource.class.getClassLoader(), new Class<?>[]{BarcodeSource.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getRawValue" -> raw;
                    case "getDisplayValue" -> display;
                    case "getBoundingBox" -> box;
                    case "getFormat" -> Barcode.FORMAT_QR_CODE;
                    case "getValueType" -> Barcode.TYPE_TEXT;
                    default -> null;
                });
        return new Barcode(source);
    }

    @Test public void uriUsesAllMlKitValuesWhileLiveCameraUsesBestBox() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        MlKitContext.initializeIfNeeded(context, List.of(new CommonComponentRegistrar(), new VisionCommonRegistrar()));
        Uri uri = registerPng(context);
        List<Barcode> codes = List.of(
                barcode(" first ", "ignored", new Rect(0, 0, 10, 10)),
                barcode("  ", "second", new Rect(40, 40, 60, 60)),
                barcode(null, "first", null),
                barcode(null, " ", null));
        assertEquals("second", BarcodeSelector.selectBest(codes, 100, 100));
        assertEquals(" first ", BarcodeSelector.selectBest(codes, 100, 100, new RectF(0, 0, 15, 15)));
        TaskCompletionSource<List<Barcode>> task = new TaskCompletionSource<>();
        task.setResult(codes);
        AtomicInteger calls = new AtomicInteger();
        BarcodeScanner scanner = (BarcodeScanner) Proxy.newProxyInstance(
                BarcodeScanner.class.getClassLoader(), new Class<?>[]{BarcodeScanner.class},
                (proxy, method, args) -> {
                    assertEquals("process", method.getName());
                    calls.incrementAndGet();
                    return task.getTask();
                });
        FutureTask<DecodeResult> decode = new FutureTask<>(() -> decodeUri(context, uri, scanner, () -> false));
        new Thread(decode).start();
        assertEquals(DecodeResult.foundAll(List.of("first", "second")), decode.get(10, TimeUnit.SECONDS));
        assertEquals(1, calls.get());
    }
}
