package org.campusscan.preview;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import java.io.File;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.campusscan.preview.QrShareCard.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class QrShareCardTest {
    private static final String SN = "https://h5.qiekj.com/skip?SN=867369072153449";
    private static final String WASHER = "https://q.ujing.com.cn/ucqrc/index.html?cd=760402230903001145";
    private static final String LEGACY =
            "http://app.littleswan.com/u_download.html?type=Ujing& uuid=0000000000000A0007555202301030297106";
    private static final List<String> VALID = List.of(SN,
            "https://h5.qiekj.com/skip?NQT=11d03c1e-5bf5-4631-9fbf-c588033dbbde",
            "https://www.xiaolianhb.com/ad/xn2099583", WASHER, LEGACY, LEGACY.replace(" ", "%20"));

    @Test public void acceptsOnlyCampusStickersAndRejectsSessionData() {
        for (String raw : VALID) assertTrue(raw, isShareableCampusCode(raw));
        for (String raw : new String[]{null, "", "plain text", "WIFI:T:WPA;S:test;P:1234;;",
                "ujing://washer/orderDetail.js?orderId=12345",
                "ujing://washer/program.js?type=1&deviceId=12345678",
                "ujing://index?page=washer/orderDetail.js?orderId=12345",
                "https://example.org/?token=private", "https://q.ujing.com.cn/order?token=private",
                "https://app.littleswan.com/u_download.html?type=Ujing&orderId=123",
                SN + "&token=private", WASHER + "&session=private", LEGACY + "&order=123"}) {
            assertFalse(raw, isShareableCampusCode(raw));
            assertNull(renderQrBitmap(raw, 520));
            assertNull(renderShareCard(raw, "设备", "类别", Color.BLUE));
        }
    }

    @Test public void qrHasOnlyTwoColorsAndRoundTripsEveryStickerExactly() {
        for (String raw : VALID) {
            Bitmap qr = renderQrBitmap(raw, 520);
            assertNotNull(raw, qr);
            try {
                assertEquals(520, qr.getWidth());
                assertEquals(520, qr.getHeight());
                assertEquals(Color.WHITE, qr.getPixel(0, 0));
                int[] pixels = new int[520 * 520];
                qr.getPixels(pixels, 0, 520, 0, 0, 520, 520);
                for (int color : pixels) assertTrue(color == 0xFF0F172A || color == Color.WHITE);
                assertEquals(raw, PhotoQrDecoder.decodeWithZxing(qr));
            } finally {
                qr.recycle();
            }
        }
        assertNull(renderQrBitmap(SN, 0));
        assertNull(renderQrBitmap(SN, 10));
    }

    @Test public void fullShareCardsRoundTripEvenWithLongLabels() {
        for (String raw : VALID) {
            Bitmap card = renderShareCard(raw, "东区宿舍楼洗衣机".repeat(5), "校园设备", 0xFF047857);
            assertNotNull(raw, card);
            try {
                assertEquals(720, card.getWidth());
                assertEquals(900, card.getHeight());
                assertEquals(0xFF047857, card.getPixel(100, 5));
                assertEquals(Color.WHITE, card.getPixel(360, 230));
                assertEquals(Color.WHITE, card.getPixel(360, 760));
                assertEquals(raw, PhotoQrDecoder.decodeWithZxing(card));
            } finally {
                card.recycle();
            }
        }
    }

    @Test public void pngCacheReplacesOldImagesOnlyAndPreservesQr() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File directory = new File(context.getCacheDir(), "shared_qr");
        assertTrue(directory.mkdirs() || directory.isDirectory());
        File stale = new File(directory, "old.png");
        File keep = new File(directory, "other.txt");
        assertTrue(stale.createNewFile());
        assertTrue(keep.createNewFile());
        Bitmap card = renderShareCard(SN, "吹风机", "胖乖", Color.BLUE);
        try {
            File png = writeSharePng(context, card);
            assertEquals(directory, png.getParentFile());
            assertTrue(png.getName().matches("mj_device_qr_[0-9]+[.]png"));
            assertFalse(stale.exists());
            assertTrue(keep.exists());
            Bitmap saved = BitmapFactory.decodeFile(png.getAbsolutePath());
            assertNotNull(saved);
            try {
                assertEquals(SN, PhotoQrDecoder.decodeWithZxing(saved));
            } finally {
                saved.recycle();
            }
        } finally {
            card.recycle();
        }
    }
}
