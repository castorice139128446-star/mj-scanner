package org.campusscan.preview;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class DeviceIntentsTest {
    private static final String ALIPAY_SCAN_ROUTE =
        "alipays://platformapi/startapp?appId=10000007&actionType=route&qrcode=";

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
