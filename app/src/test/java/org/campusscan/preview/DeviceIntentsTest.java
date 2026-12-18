package org.campusscan.preview;

import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NfcAdapter;
import android.os.Parcelable;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class DeviceIntentsTest {
    private static final String ALIPAY_SCAN_ROUTE =
        "alipays://platformapi/startapp?appId=10000007&actionType=route&qrcode=";
    private static final String XIAOLIAN_CODE = "https://www.xiaolianhb.com/ad/xn12345";

    @Test public void opensOnlyBrowsableWebIntentsWithoutAnExplicitTarget() {
        String prefix = "https://example.com/";
        for (String url : new String[]{"http://example.com", "HTTPS://example.com:443/a%20b?q=1#top",
                prefix + "x".repeat(2048 - prefix.length())}) {
            assertTrue(DeviceIntents.isWebUrl(url));
            Intent intent = DeviceIntents.forWebUrl(url);
            assertEquals(Intent.ACTION_VIEW, intent.getAction());
            assertEquals(url, intent.getDataString());
            assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE));
            assertNull(intent.getPackage());
            assertNull(intent.getComponent());
        }
    }

    @Test public void rejectsUnsafeSchemesMissingHostsWhitespaceAndOversizedWebUrls() {
        for (String raw : new String[]{null, "", "  ", "javascript:alert(1)", "file:///tmp/example",
                "intent://example.com", "data:text/plain,hello", "//example.com", "https:///path",
                "http:example.com", "http://", "http://example.com/%zz", "https://example.com/a b",
                "https://example.com/\na", "https://example.com/\t", "https://example.com/\u007f",
                "https://example.com/" + "x".repeat(2029)}) {
            assertFalse(String.valueOf(raw), DeviceIntents.isWebUrl(raw));
            assertEquals("不支持的网页链接", assertThrows(IllegalArgumentException.class,
                () -> DeviceIntents.forWebUrl(raw)).getMessage());
        }
    }

    @Test public void missingPackageManagerCannotLaunchPangguai() {
        assertNull(DeviceIntents.forPangguaiApp(null));
    }

    @Test public void nfcHardwarePreservesTheExplicitNdefRoute() {
        DeviceCode code = DeviceCode.parse(XIAOLIAN_CODE);
        assertNdefRoute(DeviceIntents.forCode(code, null, true));
        assertNdefRoute(DeviceIntents.forCode(code, null));
    }

    @Test public void noNfcHardwareUsesThePackageScopedHomeRoute() {
        DeviceCode code = DeviceCode.parse(XIAOLIAN_CODE);
        assertHomeRoute(DeviceIntents.forCode(code, null, false));
        assertHomeRoute(DeviceIntents.forXiaolianHome(null));
    }

    private static void assertNdefRoute(Intent intent) {
        assertEquals(NfcAdapter.ACTION_NDEF_DISCOVERED, intent.getAction());
        assertEquals(new ComponentName("com.xiaolian.prometheus",
            "com.xiaolian.confidential_module.ui.nfc.NFCActivity"), intent.getComponent());
        assertEquals(Uri.parse(XIAOLIAN_CODE), intent.getData());
        Parcelable[] messages = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, Parcelable.class);
        assertNotNull(messages);
        assertEquals(1, messages.length);
        NdefMessage message = (NdefMessage) messages[0];
        assertEquals(1, message.getRecords().length);
        assertEquals(Uri.parse(XIAOLIAN_CODE), message.getRecords()[0].toUri());
    }

    private static void assertHomeRoute(Intent intent) {
        assertEquals(Intent.ACTION_VIEW, intent.getAction());
        assertEquals("xiaolian://com.xiaolian.prometheus/home", intent.getDataString());
        assertEquals("com.xiaolian.prometheus", intent.getPackage());
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP, intent.getFlags());
        assertNull(intent.getComponent());
        assertNull(intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, Parcelable.class));
    }

    @Test public void buildsAlipayRouteForVendingMachineQr() {
        assertEquals(ALIPAY_SCAN_ROUTE + "https%3A%2F%2Fljlapp.cofco.com%2Fstore%2F%23%2Fbox%2FZS82926091033H%2F1",
            DeviceIntents.alipayScanRouteUri("https://ljlapp.cofco.com/store/#/box/ZS82926091033H/1"));
    }

    @Test public void buildsAlipayRouteForPaymentQr() {
        assertEquals(ALIPAY_SCAN_ROUTE + "https%3A%2F%2Fqr.alipay.com%2Ffkx123456",
            DeviceIntents.alipayScanRouteUri("https://qr.alipay.com/fkx123456"));
    }

    @Test public void encodesSpacesAndReservedCharactersInsideTrimmedQr() {
        assertEquals(ALIPAY_SCAN_ROUTE + "%E6%B5%8B%20%2B%26qrcode%3Dvalue",
            DeviceIntents.alipayScanRouteUri("  测 +&qrcode=value  "));
    }

    @Test public void enforcesAlipayQrLengthAndRejectsBlankInput() {
        String maxLength = "x".repeat(2048);
        assertEquals(ALIPAY_SCAN_ROUTE + maxLength, DeviceIntents.alipayScanRouteUri(maxLength));
        for (String raw : new String[]{null, "", " \t\n ", maxLength + "x", maxLength + " "}) {
            assertThrows(IllegalArgumentException.class, () -> DeviceIntents.alipayScanRouteUri(raw));
        }
    }

    @Test public void acceptsOnlyExactSupportedRoutesAndIdLengths() {
        DeviceIntents.validateUjingLanding("ujing://washer/program.js?type=1&deviceId=abCD12_-");
        DeviceIntents.validateUjingLanding("ujing://washer/program.js?type=2&deviceId=" + "D".repeat(64));
        DeviceIntents.validateUjingLanding("ujing://washer/orderDetail.js?orderId=A1_-");
        DeviceIntents.validateUjingLanding("ujing://washer/orderDetail.js?orderId=" + "O".repeat(64));
    }

    @Test public void buildsOfficialUrisForBothProgramTypesAndOrderDetails() {
        assertEquals("ujing://index?page=washer/program.js?type=1&deviceId=5f409b8567934c549301614691baabe3",
            DeviceIntents.ujingIndexUri("ujing://washer/program.js?type=1&deviceId=5f409b8567934c549301614691baabe3"));
        assertEquals("ujing://index?page=washer/program.js?type=2&deviceId=c4639a9d532dc3022a2f3a1bcfac7f75",
            DeviceIntents.ujingIndexUri("ujing://washer/program.js?type=2&deviceId=c4639a9d532dc3022a2f3a1bcfac7f75"));
        assertEquals("ujing://index?page=washer/orderDetail.js?orderId=ord_12345",
            DeviceIntents.ujingIndexUri("ujing://washer/orderDetail.js?orderId=ord_12345"));
    }

    @Test public void rejectsOtherComponentsOrUntrustedLandingParametersBeforeCreatingIntent() {
        for (String url : new String[]{null, "", "https://washer/program.js?type=1&deviceId=abcdefgh",
            "ujing://index?page=ScanCode", "ujing://other/program.js?type=1&deviceId=abcdefgh",
            "ujing://index?page=Webview", "javascript:alert(1)",
            "ujing://washer/program.js?type=3&deviceId=abcdefgh", "ujing://washer/program.js?type=1&deviceId=abcdefg",
            "ujing://washer/program.js?type=1&deviceId=abcdefgh&other=1",
            "ujing://washer/program.js?type=1&deviceId=abcdefgh&page=Webview",
            "ujing://washer/program.js?type=1&deviceId=abcdefgh%26other", "ujing://washer/orderDetail.js?orderId=abc",
            "ujing://washer/orderDetail.js?orderId=abcd#extra", "ujing://washer/orderDetail.js?orderId=abcd\n",
            "ujing://washer/orderDetail.js?orderId=" + "O".repeat(65)}) {
            assertThrows(String.valueOf(url), IllegalArgumentException.class, () -> DeviceIntents.ujingIndexUri(url));
            assertThrows(String.valueOf(url), IllegalArgumentException.class, () -> DeviceIntents.forUjingLanding(url));
        }
    }
}
