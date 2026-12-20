package org.campusscan.preview;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextPaint;
import android.text.TextUtils;
import androidx.core.content.FileProvider;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;

final class QrShareCard {
    private static final int INK = 0xFF0F172A;
    private static final int QR_SIZE = 520;
    private static final String FOOTER = "使用 mj扫码器 扫描或直接识别 · 昌吉学院校园码";

    private QrShareCard() {}

    static boolean isShareableCampusCode(String raw) {
        try {
            DeviceCode device = DeviceCode.parse(raw);
            // Parsing for navigation ignores unrelated parameters. Sharing preserves the
            // exact input, so only allow the required fields (type + uuid on legacy U净).
            int fields = device.key.equals("uuid") ? 2 : 1;
            return raw.split("&", -1).length == fields;
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }

    static Bitmap renderQrBitmap(String raw, int sizePx) {
        if (sizePx <= 0 || !isShareableCampusCode(raw)) return null;
        BitMatrix matrix;
        try {
            matrix = new QRCodeWriter().encode(raw, BarcodeFormat.QR_CODE, sizePx, sizePx,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                            EncodeHintType.MARGIN, 2, EncodeHintType.CHARACTER_SET, "UTF-8"));
        } catch (WriterException invalid) {
            return null;
        }
        // ZXing can enlarge a request smaller than the module grid. Never resample it.
        if (matrix.getWidth() != sizePx || matrix.getHeight() != sizePx) return null;
        int[] pixels = new int[sizePx * sizePx];
        for (int y = 0; y < sizePx; y++) {
            for (int x = 0; x < sizePx; x++) {
                pixels[y * sizePx + x] = matrix.get(x, y) ? INK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888);
    }

    static Bitmap renderShareCard(String raw, String deviceTitle, String categoryLabel, int accentColor) {
        Bitmap qr = renderQrBitmap(raw, QR_SIZE);
        if (qr == null) return null;
        try {
            Bitmap card = Bitmap.createBitmap(720, 900, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(card);
            canvas.drawColor(Color.WHITE);
            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(accentColor | 0xFF000000);
            canvas.drawRect(0, 0, 720, 10, paint);

            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(26);
            String category = fit(categoryLabel, paint);
            float radius = paint.measureText(category) / 2 + 28;
            paint.setAlpha(34);
            canvas.drawRoundRect(360 - radius, 56, 360 + radius, 112, 28, 28, paint);
            paint.setColor(INK);
            canvas.drawText(category, 360, 84 - (paint.ascent() + paint.descent()) / 2, paint);

            paint.setTextSize(46);
            canvas.drawText(fit(deviceTitle, paint), 360, 188, paint);
            canvas.drawBitmap(qr, 100, 236, null);

            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(23);
            paint.setColor(0xFF475569);
            canvas.drawText(FOOTER, 360, 838, paint);
            return card;
        } finally {
            qr.recycle();
        }
    }

    private static String fit(String label, TextPaint paint) {
        return TextUtils.ellipsize(ScanRecordStore.sanitizeCustomName(label),
                paint, 616, TextUtils.TruncateAt.END).toString();
    }

    static synchronized File writeSharePng(Context context, Bitmap card) throws IOException {
        File directory = new File(context.getCacheDir(), "shared_qr");
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create QR cache");
        File[] previous = directory.listFiles(file -> file.isFile() && file.getName().endsWith(".png"));
        if (previous == null) throw new IOException("Cannot read QR cache");
        for (File file : previous) {
            if (!file.delete() && file.exists()) throw new IOException("Cannot clear old QR card");
        }
        File output = new File(directory, "mj_device_qr_" + System.currentTimeMillis() + ".png");
        try (FileOutputStream stream = new FileOutputStream(output)) {
            if (!card.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                throw new IOException("Cannot encode QR card");
            }
        } catch (IOException | RuntimeException failure) {
            output.delete();
            throw failure;
        }
        return output;
    }

    static Uri toShareUri(Context context, File file) {
        return FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", file);
    }
}
