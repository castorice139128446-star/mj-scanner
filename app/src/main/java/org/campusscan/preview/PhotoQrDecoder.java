package org.campusscan.preview;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.net.Uri;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.DecodeHintType;
import com.google.zxing.FormatException;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class PhotoQrDecoder {
    private static final int MAX_DECODE_LONG_EDGE = 2400;
    private static final int STANDARD_EDGE = 1280;
    private static final int COMPACT_EDGE = 720;
    private static final Map<DecodeHintType, Boolean> HINTS = Map.of(
            DecodeHintType.TRY_HARDER, true, DecodeHintType.ALSO_INVERTED, true);

    enum Status { FOUND, NOT_FOUND, UNREADABLE, CANCELLED }

    record DecodeResult(Status status, List<String> rawValues) {
        DecodeResult {
            rawValues = rawValues == null ? Collections.emptyList() : List.copyOf(rawValues);
        }

        String rawValue() { return rawValues.isEmpty() ? null : rawValues.get(0); }
        boolean hasMultiple() { return rawValues.size() > 1; }
        static DecodeResult found(String value) { return foundAll(List.of(value)); }
        static DecodeResult foundAll(List<String> values) { return new DecodeResult(Status.FOUND, values); }
        static DecodeResult notFound() { return new DecodeResult(Status.NOT_FOUND, List.of()); }
        static DecodeResult unreadable() { return new DecodeResult(Status.UNREADABLE, List.of()); }
        static DecodeResult cancelled() { return new DecodeResult(Status.CANCELLED, List.of()); }
    }

    @FunctionalInterface
    interface MultiBitmapScanner {
        List<String> scanAll(Bitmap bitmap) throws Exception;
    }

    @FunctionalInterface
    interface BitmapScanner {
        String scan(Bitmap bitmap) throws Exception;
    }

    private final Bitmap source;
    private final BooleanSupplier cancelled;

    private PhotoQrDecoder(Bitmap source, BooleanSupplier cancelled) {
        this.source = source;
        this.cancelled = cancelled;
    }

    /** Blocking. Call on a background thread. The caller retains ownership of the scanner. */
    static DecodeResult decodeUri(Context context, Uri uri, BarcodeScanner mlKitScanner,
                                  BooleanSupplier cancelled) {
        Bitmap base = null;
        try {
            if (isCancelled(cancelled)) return DecodeResult.cancelled();
            if (context == null || uri == null) return DecodeResult.unreadable();
            base = loadBitmap(context.getContentResolver(), uri);
            return decodeBitmapMulti(base, mlKitScanner == null ? null : new MlKitPass(mlKitScanner), cancelled);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return DecodeResult.unreadable();
        } finally {
            if (base != null) base.recycle();
        }
    }

    /** The caller owns source. Each scanner borrows its candidate only for the duration of scan. */
    static DecodeResult decodeBitmap(Bitmap source, BitmapScanner primaryScanner,
                                     BooleanSupplier cancelled) {
        return decodeBitmapMulti(source, primaryScanner == null ? null
                : bitmap -> Collections.singletonList(primaryScanner.scan(bitmap)), cancelled);
    }

    static DecodeResult decodeBitmapMulti(Bitmap source, MultiBitmapScanner primaryScanner,
                                          BooleanSupplier cancelled) {
        try {
            if (isCancelled(cancelled)) return DecodeResult.cancelled();
            if (source == null || source.isRecycled()) return DecodeResult.unreadable();
            PhotoQrDecoder decoder = new PhotoQrDecoder(source, cancelled);
            List<String> values = decoder.runPasses(primaryScanner);
            return values.isEmpty() ? DecodeResult.notFound() : DecodeResult.foundAll(values);
        } catch (CancellationException e) {
            return DecodeResult.cancelled();
        } catch (RuntimeException | OutOfMemoryError e) {
            return DecodeResult.unreadable();
        }
    }

    private static boolean isCancelled(BooleanSupplier cancelled) {
        return Thread.currentThread().isInterrupted() || (cancelled != null && cancelled.getAsBoolean());
    }

    private void checkCancelled() {
        if (isCancelled(cancelled)) throw new CancellationException();
    }

    private List<String> runPasses(MultiBitmapScanner primary) {
        int edge = Math.max(source.getWidth(), source.getHeight());
        List<String> values;
        if (primary != null) {
            values = scanPadded(primary, null, STANDARD_EDGE);
            if (!values.isEmpty()) return values;

            // Only a full-frame miss warrants the remaining scales and crops.
            if (edge > 800) {
                values = scanPadded(primary, null, COMPACT_EDGE);
                if (!values.isEmpty()) return values;
            }
            if (edge > 1400) {
                values = scanPadded(primary, null, MAX_DECODE_LONG_EDGE);
                if (!values.isEmpty()) return values;
            }
        }

        List<Rect> crops = computeCropRects(source.getWidth(), source.getHeight());
        if (primary != null) {
            for (Rect crop : crops) {
                values = scanPadded(primary, crop, STANDARD_EDGE);
                if (!values.isEmpty()) return values;
            }
            values = scanEnhanced(primary, null, true);
            if (!values.isEmpty()) return values;
            if (!crops.isEmpty()) {
                values = scanEnhanced(primary, crops.get(0), true);
                if (!values.isEmpty()) return values;
            }
        }

        MultiBitmapScanner zxing = bitmap -> decodeAllWithZxing(bitmap, cancelled);
        values = scanPadded(zxing, null, STANDARD_EDGE);
        if (!values.isEmpty()) return values;
        // ZXing already tries both polarities on each bitmap.
        values = scanEnhanced(zxing, null, false);
        if (!values.isEmpty()) return values;
        if (edge > 800) {
            values = scanPadded(zxing, null, COMPACT_EDGE);
            if (!values.isEmpty()) return values;
        }
        for (Rect crop : crops) {
            values = scanPadded(zxing, crop, STANDARD_EDGE);
            if (!values.isEmpty()) return values;
        }
        // Even a slight resample can destroy a two-pixel module. Only retry tiles
        // that were downscaled above, bounded by the largest 62% camera quadrant.
        for (Rect crop : crops) {
            int cropEdge = Math.max(crop.width(), crop.height());
            if (cropEdge > STANDARD_EDGE && cropEdge <= Math.round(MAX_DECODE_LONG_EDGE * 0.62f)) {
                values = scanPadded(zxing, crop, cropEdge);
                if (!values.isEmpty()) return values;
            }
        }
        return List.of();
    }

    private List<String> scanPadded(MultiBitmapScanner scanner, Rect region, int edge) {
        checkCancelled();
        return scanOwned(scanner, padOnWhite(source, region, edge));
    }

    private List<String> scanEnhanced(MultiBitmapScanner scanner, Rect region, boolean tryInverted) {
        checkCancelled();
        Bitmap padded = padOnWhite(source, region, STANDARD_EDGE);
        try {
            List<String> values = scanOwned(scanner, toContrastGrayscale(padded, false));
            if (!values.isEmpty() || !tryInverted) return values;
            checkCancelled();
            return scanOwned(scanner, toContrastGrayscale(padded, true));
        } finally {
            padded.recycle();
        }
    }

    private List<String> scanOwned(MultiBitmapScanner scanner, Bitmap candidate) {
        try {
            checkCancelled();
            List<String> values;
            try {
                values = scanner.scanAll(candidate);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException();
            } catch (Exception ignored) {
                // A failed pass (including a timeout) leaves the remaining passes available.
                values = List.of();
            }
            checkCancelled();
            return scanner instanceof MlKitPass ? values : distinctValues(values);
        } finally {
            if (scanner instanceof MlKitPass mlKit) mlKit.release(candidate);
            else candidate.recycle();
        }
    }

    private static final class MlKitPass implements MultiBitmapScanner {
        private final BarcodeScanner scanner;
        private Task<List<Barcode>> pending;

        MlKitPass(BarcodeScanner scanner) {
            this.scanner = scanner;
        }

        @Override public List<String> scanAll(Bitmap bitmap) throws Exception {
            pending = scanner.process(InputImage.fromBitmap(bitmap, 0));
            return scanAllWithMlKit(pending);
        }

        void release(Bitmap bitmap) {
            // A timed-out or interrupted await does not stop ML Kit from reading its input.
            if (pending != null && !pending.isComplete()) {
                pending.addOnCompleteListener(Runnable::run, ignored -> bitmap.recycle());
            } else {
                bitmap.recycle();
            }
            pending = null;
        }
    }

    private static List<String> scanAllWithMlKit(Task<List<Barcode>> task) throws Exception {
        List<String> values = new ArrayList<>();
        for (Barcode code : Tasks.await(task, 5, TimeUnit.SECONDS)) {
            values.add(BarcodeSelector.usableValue(code));
        }
        return distinctValues(values);
    }

    private static List<String> distinctValues(List<String> values) {
        if (values == null || values.isEmpty()) return List.of();
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null) continue;
            String trimmed = value.trim();
            if (!trimmed.isEmpty()) distinct.add(trimmed);
        }
        return List.copyOf(distinct);
    }

    static List<Rect> computeCropRects(int width, int height) {
        List<Rect> crops = new ArrayList<>();
        if (width < 240 || height < 240) return crops;

        int w = Math.round(width * 0.60f);
        int h = Math.round(height * 0.60f);
        int x = (width - w) / 2;
        int y = (height - h) / 2;
        crops.add(new Rect(x, y, x + w, y + h));

        int longer = Math.max(width, height);
        int shorter = Math.min(width, height);
        if (longer > shorter * 1.45) {
            int window = Math.min(longer, Math.round(shorter * 1.15f));
            int span = longer - window;
            int steps = Math.min(5, (int) Math.ceil(span / Math.floor(window * 0.55)));
            for (int i = 0; i <= steps; i++) {
                int start = (int) Math.round((double) span * i / steps);
                crops.add(height > width ? new Rect(0, start, width, start + window)
                        : new Rect(start, 0, start + window, height));
            }
        } else {
            w = Math.round(width * 0.62f);
            h = Math.round(height * 0.62f);
            crops.add(new Rect(0, 0, w, h));
            crops.add(new Rect(width - w, 0, width, h));
            crops.add(new Rect(0, height - h, w, height));
            crops.add(new Rect(width - w, height - h, width, height));
        }
        // At the minimum size the distinct offsets above already exclude full-frame duplicates.
        return crops;
    }

    static Bitmap padOnWhite(Bitmap source, int maxLongEdge) {
        return padOnWhite(source, null, maxLongEdge);
    }

    // Draw from the original region directly to avoid allocating a separate crop bitmap.
    private static Bitmap padOnWhite(Bitmap source, Rect region, int maxLongEdge) {
        int width = region == null ? source.getWidth() : region.width();
        int height = region == null ? source.getHeight() : region.height();
        double scale = Math.min(1.0, (double) maxLongEdge / Math.max(width, height));
        int w = Math.max(1, (int) Math.round(width * scale));
        int h = Math.max(1, (int) Math.round(height * scale));
        int pad = Math.max(24, Math.min(96, Math.round(Math.min(w, h) * 0.08f)));
        Bitmap result = Bitmap.createBitmap(w + 2 * pad, h + 2 * pad, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(result);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(source, region, new Rect(pad, pad, pad + w, pad + h),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            return result;
        } catch (RuntimeException | OutOfMemoryError e) {
            result.recycle();
            throw e;
        }
    }

    static Bitmap toContrastGrayscale(Bitmap source, boolean invert) {
        int width = source.getWidth();
        int height = source.getHeight();
        int[] pixels = new int[width * height];
        source.getPixels(pixels, 0, width, 0, 0, width, height);
        int[] histogram = new int[256];
        for (int i = 0; i < pixels.length; i++) {
            int c = pixels[i];
            int luma = (77 * Color.red(c) + 150 * Color.green(c) + 29 * Color.blue(c)) >> 8;
            histogram[luma]++;
            pixels[i] = luma;
        }
        int low = percentile(histogram, pixels.length, 2);
        int high = percentile(histogram, pixels.length, 98);
        for (int i = 0; i < pixels.length; i++) {
            int v = pixels[i];
            if (high - low >= 8) v = Math.max(0, Math.min(255, (v - low) * 255 / (high - low)));
            if (invert) v = 255 - v;
            pixels[i] = Color.rgb(v, v, v);
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    private static int percentile(int[] histogram, int count, int percent) {
        long remaining = (count * (long) percent + 99) / 100;
        for (int i = 0; i < histogram.length; i++) {
            remaining -= histogram[i];
            if (remaining <= 0) return i;
        }
        return 255;
    }

    static String decodeWithZxing(Bitmap bitmap) {
        List<String> values = decodeAllWithZxing(bitmap, null);
        return values.isEmpty() ? null : values.get(0);
    }

    static List<String> decodeAllWithZxing(Bitmap bitmap, BooleanSupplier cancelled) {
        if (isCancelled(cancelled)) return List.of();
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        LuminanceSource luma = new RGBLuminanceSource(width, height, pixels);
        // Reuse the binarized images if multi detection misses every code.
        List<BinaryBitmap> images = new ArrayList<>(4);
        for (LuminanceSource input : new LuminanceSource[]{luma, luma.invert()}) {
            images.add(new BinaryBitmap(new HybridBinarizer(input)));
            images.add(new BinaryBitmap(new GlobalHistogramBinarizer(input)));
        }
        QRCodeMultiReader multi = new QRCodeMultiReader();
        List<String> hits = new ArrayList<>();
        for (BinaryBitmap image : images) {
            if (isCancelled(cancelled)) return List.of();
            try {
                for (Result result : multi.decodeMultiple(image, HINTS)) hits.add(result.getText());
            } catch (NotFoundException ignored) {
                // Other thresholds or the opposite polarity may reveal additional codes.
            } finally {
                multi.reset();
            }
        }
        List<String> values = distinctValues(hits);
        if (!values.isEmpty()) return values;

        QRCodeReader reader = new QRCodeReader();
        for (BinaryBitmap image : images) {
            if (isCancelled(cancelled)) return List.of();
            try {
                String text = reader.decode(image, HINTS).getText();
                if (text != null && !text.trim().isEmpty()) return List.of(text.trim());
            } catch (NotFoundException | ChecksumException | FormatException ignored) {
                // Try the next binarizer or polarity.
            } finally {
                reader.reset();
            }
        }
        return List.of();
    }

    private static Bitmap loadBitmap(ContentResolver resolver, Uri uri) throws IOException {
        try {
            ImageDecoder.Source input = ImageDecoder.createSource(resolver, uri);
            return normalize(ImageDecoder.decodeBitmap(input, (decoder, info, ignored) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_DEFAULT);
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                int edge = Math.max(width, height);
                if (edge > MAX_DECODE_LONG_EDGE) {
                    double scale = (double) MAX_DECODE_LONG_EDGE / edge;
                    decoder.setTargetSize(Math.max(1, (int) Math.round(width * scale)),
                            Math.max(1, (int) Math.round(height * scale)));
                }
            }));
        } catch (SecurityException e) {
            throw e;
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            return loadSampled(resolver, uri);
        }
    }

    private static Bitmap normalize(Bitmap bitmap) throws IOException {
        if (bitmap == null) throw new IOException("Cannot decode image");
        if (bitmap.getConfig() == Bitmap.Config.ARGB_8888) return bitmap;
        try {
            Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) throw new IOException("Cannot convert image");
            return copy;
        } finally {
            bitmap.recycle();
        }
    }

    private static Bitmap loadSampled(ContentResolver resolver, Uri uri) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = resolver.openInputStream(uri)) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid bounds");
        int edge = Math.max(options.outWidth, options.outHeight);
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
        options.inSampleSize = 1;
        while (edge / options.inSampleSize > 3200) options.inSampleSize *= 2;
        int orientation = readOrientation(resolver, uri);
        try {
            return decodeSampled(resolver, uri, options, orientation);
        } catch (OutOfMemoryError ignored) {
            options.inSampleSize *= 2;
            return decodeSampled(resolver, uri, options, orientation);
        }
    }

    private static int readOrientation(ContentResolver resolver, Uri uri) {
        try (InputStream stream = resolver.openInputStream(uri)) {
            return new ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
        } catch (SecurityException e) {
            throw e;
        } catch (IOException | RuntimeException ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static Bitmap decodeSampled(ContentResolver resolver, Uri uri,
                                         BitmapFactory.Options options, int orientation) throws IOException {
        Bitmap decoded = null;
        Bitmap result = null;
        try {
            try (InputStream stream = resolver.openInputStream(uri)) {
                decoded = normalize(BitmapFactory.decodeStream(stream, null, options));
            }
            int width = decoded.getWidth();
            int height = decoded.getHeight();
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1, 1);
                case ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180);
                case ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1, -1);
                case ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90);
                    matrix.postScale(-1, 1);
                }
                case ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90);
                case ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(90);
                    matrix.postScale(1, -1);
                }
                case ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270);
            }
            // Fold any remaining downscale into the EXIF transform to bound peak memory.
            int edge = Math.max(width, height);
            if (edge > MAX_DECODE_LONG_EDGE) {
                float scale = (float) MAX_DECODE_LONG_EDGE / edge;
                matrix.preScale(Math.max(1, Math.round(width * scale)) / (float) width,
                        Math.max(1, Math.round(height * scale)) / (float) height);
            }
            result = matrix.isIdentity() ? decoded
                    : Bitmap.createBitmap(decoded, 0, 0, width, height, matrix, true);
            return result;
        } finally {
            if (decoded != null && decoded != result) decoded.recycle();
        }
    }
}
