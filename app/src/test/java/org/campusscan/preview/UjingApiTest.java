package org.campusscan.preview;

import org.junit.Test;
import java.util.Map;

import static org.campusscan.preview.UjingResolveResult.Outcome.*;
import static org.junit.Assert.*;

public class UjingApiTest {
    private static final String MOBILE = "13800000000";
    private static final String DEVICE = "example-device_01";
    private static final String INSTALL_ID = "test-install-id";

    @Test public void mobileAndCaptchaValidation() {
        assertTrue(UjingApi.isValidMobile(MOBILE));
        assertFalse(UjingApi.isValidMobile(null));
        assertFalse(UjingApi.isValidMobile("12800000000"));
        assertFalse(UjingApi.isValidMobile(MOBILE + "&type=2"));
        assertFalse(UjingApi.isValidMobile("１３８００００００００"));
        assertTrue(UjingApi.isValidCaptcha("0123"));
        assertTrue(UjingApi.isValidCaptcha("01234567"));
        assertFalse(UjingApi.isValidCaptcha(null));
        assertFalse(UjingApi.isValidCaptcha(""));
        assertFalse(UjingApi.isValidCaptcha("012"));
        assertFalse(UjingApi.isValidCaptcha("012345678"));
        assertFalse(UjingApi.isValidCaptcha("01a34"));
    }

    @Test public void captchaIsGetAndUsesAuthHeaders() {
        UjingApi.Request request = UjingApi.captchaRequest(MOBILE, INSTALL_ID, "brand", "model");
        assertEquals("https://phoenix.ujing.online/api/v1/captcha?mobile=" + MOBILE
            + "&type=1&sessionId=AFS_SWITCH_OFF&token=AFS_SWITCH_OFF&sig=AFS_SWITCH_OFF", request.url());
        assertEquals(Map.of("Content-Type", "application/json", "x-app-code", "ZA", "x-app-version", "2.4.18",
            "x-mobile-brand", "brand", "x-mobile-model", "model", "x-mobile-id", INSTALL_ID), request.headers());
        assertNull(request.body());
        assertThrows(IllegalArgumentException.class,
            () -> UjingApi.captchaRequest("123", INSTALL_ID, "brand", "model"));
    }

    @Test public void loginUsesNumericStringBodyAndAuthHeaders() {
        UjingApi.Request request = UjingApi.loginRequest(MOBILE, "012345", INSTALL_ID, "brand", "model");
        assertEquals("https://phoenix.ujing.online/api/v1/login", request.url());
        assertEquals(Map.of("mobile", MOBILE, "captcha", "012345"), request.body());
        assertEquals(UjingApi.captchaRequest(MOBILE, INSTALL_ID, "brand", "model").headers(), request.headers());
        assertThrows(IllegalArgumentException.class,
            () -> UjingApi.loginRequest(MOBILE, "0?2345", INSTALL_ID, "brand", "model"));
    }

    @Test public void resolveUsesBearerAndPreservesOriginalQr() {
        String raw = "http://app.littleswan.com/u_download.html?type=Ujing& uuid=ABCDEFGH0123456789XYZ";
        UjingApi.Request request = UjingApi.resolveRequest("example.jwt.token", raw, INSTALL_ID);
        assertEquals("https://phoenix.ujing.online/api/v1/washer/devices/scanWasherCode", request.url());
        assertEquals(Map.of("qrCode", raw, "scanWay", 0), request.body());
        assertEquals(Map.of("Authorization", "Bearer example.jwt.token", "Content-Type", "application/json; charset=utf-8",
            "x-app-code", "BA", "x-app-version", "1.1.5", "x-mobile-id", INSTALL_ID), request.headers());
    }

    @Test public void captchaRequiresBothHttpAndBusinessSuccess() {
        assertTrue(UjingApi.parseCaptcha(response(201, Map.of("code", 0))).successful());
        UjingApi.CaptchaResult error = UjingApi.parseCaptcha(response(429, Map.of("code", 0)));
        assertFalse(error.successful());
        assertTrue(error.message().contains("HTTP 429"));
        assertEquals("先等一分钟", UjingApi.parseCaptcha(response(200,
            Map.of("code", 5, "message", "先等一分钟", "msg", "other"))).message());
        assertEquals("验证码发送过于频繁", UjingApi.parseCaptcha(response(200,
            Map.of("code", 1, "msg", "验证码发送过于频繁"))).message());
        assertFalse(UjingApi.parseCaptcha(response(200, Map.of())).successful());
        assertFalse(UjingApi.parseCaptcha(response(200, Map.of("code", 0.5))).successful());
    }

    @Test public void loginReadsTokenAndAccount() {
        UjingApi.LoginResult result = UjingApi.parseLogin(response(200, Map.of("code", 0,
            "data", fields(Map.of("token", "a.b.c", "id", 42, "mobile", "13900000000")))), MOBILE);
        assertTrue(result.successful());
        assertEquals("a.b.c", result.token());
        assertEquals(42, result.userId());
        assertEquals("13900000000", result.mobile());
    }

    @Test public void loginFallsBackToInputMobileAndOptionalId() {
        UjingApi.LoginResult result = UjingApi.parseLogin(response(200, Map.of("code", "0",
            "data", fields(Map.of("token", "a.b.c")))), MOBILE);
        assertTrue(result.successful());
        assertEquals(0, result.userId());
        assertEquals(MOBILE, result.mobile());
    }

    @Test public void loginRejectsAbsentOrMalformedTokenAndNonSuccess() {
        for (String token : new String[]{"", " ", "abc\r\nmalformed"}) {
            assertFalse(UjingApi.parseLogin(response(200, Map.of("code", 0,
                "data", fields(Map.of("token", token)))), MOBILE).successful());
        }
        assertFalse(UjingApi.parseLogin(response(200, Map.of("code", 0)), MOBILE).successful());
        assertEquals("验证码错误", UjingApi.parseLogin(response(200,
            Map.of("code", 9, "msg", "验证码错误")), MOBILE).message());
        assertEquals("U净请求失败（HTTP 503）", UjingApi.parseLogin(new UjingApi.Response(503, null), MOBILE).message());
    }

    @Test public void httpAndBusinessAuthFailuresExpireSession() {
        for (int code : new int[]{401, 403}) {
            assertEquals(AUTH_EXPIRED, UjingApi.parseResolve(new UjingApi.Response(code, null)).outcome());
            assertEquals(AUTH_EXPIRED, UjingApi.parseResolve(response(200, Map.of("code", code))).outcome());
        }
        assertEquals(AUTH_EXPIRED, UjingApi.parseResolve(response(200,
            Map.of("code", 1001, "message", "JWT token is missing"))).outcome());
        assertEquals(AUTH_EXPIRED, UjingApi.parseResolve(response(200,
            Map.of("code", 1001, "msg", "登录已失效，请重新登录"))).outcome());
    }

    @Test public void networkAndBusinessFailuresFallBackWithoutExpiringSession() {
        assertEquals(FALLBACK, UjingApi.parseResolve(new UjingApi.Response(200, null)).outcome());
        assertEquals(FALLBACK, UjingApi.parseResolve(new UjingApi.Response(502, null)).outcome());
        UjingResolveResult rejected = UjingApi.parseResolve(response(200,
            Map.of("code", 5001, "message", "设备暂不可用")));
        assertEquals(FALLBACK, rejected.outcome());
        assertEquals("设备暂不可用", rejected.message());
        assertEquals(FALLBACK, UjingApi.parseResolve(response(302, Map.of("code", 0))).outcome());
    }

    @Test public void routesSupportedModulesAndAcceptsFlatData() {
        for (int module : new int[]{0, 2, 4, 5, 6, 7}) {
            assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", module)));
        }
        assertProgram(2, resolve(Map.of("deviceId", DEVICE, "moduleType", 1, "createOrderEnabled", true)));
        assertProgram(1, UjingApi.parseResolve(response(200, Map.of("code", 0,
            "data", fields(Map.of("deviceId", DEVICE))))));
    }

    @Test public void slotsAndNativeSyncFallBackForApplicableModules() {
        assertEquals(FALLBACK, resolve(Map.of("deviceId", DEVICE, "moduleType", 1, "isSlotMachine", true)).outcome());
        assertEquals(FALLBACK, resolve(Map.of("deviceId", DEVICE, "moduleType", 1, "status", 9)).outcome());
        for (int module : new int[]{4, 5}) {
            for (String flag : new String[]{"isSlotMachine", "needSync", "needSyncBLE"}) {
                assertEquals(FALLBACK, resolve(Map.of("deviceId", DEVICE, "moduleType", module, flag, true)).outcome());
            }
        }
        assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", 2, "needSync", true)));
    }

    @Test public void disabledOrdersUseSafeDetailOrFallBackBeforeProgramRouting() {
        UjingResolveResult order = resolve(Map.of("deviceId", DEVICE, "moduleType", 5, "needSync", true,
            "createOrderEnabled", false, "orderId", "ORD_1"));
        assertEquals(DIRECT_LANDING, order.outcome());
        assertEquals("ujing://washer/orderDetail.js?orderId=ORD_1", order.landingUrl());
        DeviceIntents.validateUjingLanding(order.landingUrl());
        assertEquals(FALLBACK, resolve(Map.of("deviceId", DEVICE, "createOrderEnabled", false,
            "orderId", "ORD_1&other=2")).outcome());
        UjingResolveResult noOrder = resolve(Map.of("deviceId", DEVICE, "createOrderEnabled", false,
            "reason", "设备维护中"));
        assertEquals(FALLBACK, noOrder.outcome());
        assertEquals("设备维护中", noOrder.message());
    }

    @Test public void missingOrUnsafeDeviceDoesNotOpenAnyDirectLanding() {
        for (String id : new String[]{"", "short", "a".repeat(65), "valid_id&extra=1", "8digits\n"}) {
            assertEquals(FALLBACK, resolve(Map.of("deviceId", id, "orderId", "ORD_1",
                "createOrderEnabled", false)).outcome());
        }
        assertEquals(FALLBACK, resolve(Map.of("deviceId", 12345678)).outcome());
        assertEquals(FALLBACK, UjingApi.parseResolve(response(200, Map.of("code", 0))).outcome());
    }

    private static UjingResolveResult resolve(Map<String, ?> values) {
        return UjingApi.parseResolve(response(200, Map.of("code", 0,
            "data", fields(Map.of("result", fields(values))))));
    }

    private static void assertProgram(int type, UjingResolveResult result) {
        assertEquals(DIRECT_LANDING, result.outcome());
        assertEquals("ujing://washer/program.js?type=" + type + "&deviceId=" + DEVICE, result.landingUrl());
        DeviceIntents.validateUjingLanding(result.landingUrl());
    }

    private static UjingApi.Response response(int status, Map<String, ?> values) {
        return new UjingApi.Response(status, fields(values));
    }

    private static UjingApi.Fields fields(Map<String, ?> values) {
        return values::get;
    }
}
