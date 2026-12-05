package org.campusscan.preview;

import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.campusscan.preview.UjingResolveResult.Outcome.*;
import static org.junit.Assert.*;

public class UjingApiTest {
    private static final String MOBILE = "13800000000";
    private static final String DEVICE = "example-device_01";
    private static final String INSTALL_ID = "test-install-id";
    private static final String TOKEN = "example.jwt.token";
    private static final String RAW_QR = "http://app.littleswan.com/u_download.html?type=Ujing& uuid=ABCDEFGH0123456789XYZ";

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
        UjingApi.Request request = UjingApi.resolveRequest(TOKEN, RAW_QR, INSTALL_ID);
        assertEquals("https://phoenix.ujing.online/api/v1/app/devices/scanWasherCode", request.url());
        assertEquals(Map.of("qrCode", RAW_QR, "scanWay", 0), request.body());
        assertEquals(Map.of("Authorization", "Bearer example.jwt.token", "Content-Type", "application/json; charset=utf-8",
            "x-app-code", "BA", "x-app-version", "1.1.5", "x-mobile-id", INSTALL_ID), request.headers());
    }

    @Test public void weexResolveUsesOnlyTheOriginalQrInTheBody() {
        UjingApi.Request request = UjingApi.weexResolveRequest(TOKEN, RAW_QR, INSTALL_ID);
        assertEquals("https://phoenix.ujing.online/api/v1/devices/scanWasherCode", request.url());
        assertEquals(Map.of("qrCode", RAW_QR), request.body());
        assertEquals(UjingApi.resolveRequest(TOKEN, RAW_QR, INSTALL_ID).headers(), request.headers());
    }

    @Test public void http404RetriesWeexBeforeParsingThePrimaryResponse() {
        List<UjingApi.Request> requests = new ArrayList<>();
        UjingResolveResult result = UjingApi.resolveWasherQr(TOKEN, RAW_QR, INSTALL_ID, request -> {
            requests.add(request);
            if (requests.size() == 1) return response(404, Map.of("code", 401));
            return response(200, Map.of("code", 0, "data", fields(Map.of("deviceId", DEVICE))));
        });

        assertEquals(List.of(UjingApi.resolveRequest(TOKEN, RAW_QR, INSTALL_ID),
            UjingApi.weexResolveRequest(TOKEN, RAW_QR, INSTALL_ID)), requests);
        assertProgram(1, result);
    }

    @Test public void weexHttp404DoesNotRetryAgain() {
        List<UjingApi.Request> requests = new ArrayList<>();
        UjingResolveResult result = UjingApi.resolveWasherQr(TOKEN, RAW_QR, INSTALL_ID, request -> {
            requests.add(request);
            assertTrue("Expected at most two requests", requests.size() <= 2);
            return new UjingApi.Response(404, null);
        });

        assertEquals(List.of(UjingApi.resolveRequest(TOKEN, RAW_QR, INSTALL_ID),
            UjingApi.weexResolveRequest(TOKEN, RAW_QR, INSTALL_ID)), requests);
        assertEquals(FALLBACK, result.outcome());
        assertEquals("U净请求失败（HTTP 404）", result.message());
    }

    @Test public void onlyHttp404RetriesWeex() {
        List<UjingApi.Response> responses = List.of(new UjingApi.Response(401, null),
            new UjingApi.Response(500, null), response(200, Map.of("code", 404)));
        for (UjingApi.Response response : responses) {
            List<UjingApi.Request> requests = new ArrayList<>();
            UjingResolveResult result = UjingApi.resolveWasherQr(TOKEN, RAW_QR, INSTALL_ID, request -> {
                requests.add(request);
                return response;
            });

            assertEquals(List.of(UjingApi.resolveRequest(TOKEN, RAW_QR, INSTALL_ID)), requests);
            assertEquals(UjingApi.parseResolve(response), result);
        }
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

    @Test public void networkFailureFallsBackWithoutExpiringSession() {
        UjingResolveResult result = UjingApi.resolveWasherQr(TOKEN, RAW_QR, INSTALL_ID, request -> {
            throw new IOException("connection failed");
        });
        assertEquals(FALLBACK, result.outcome());
        assertEquals("暂时无法连接 U净，请稍后重试", result.message());
    }

    @Test public void malformedAndBusinessFailuresFallBackWithoutExpiringSession() {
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

    @Test public void nordicBleSlotMachinesAndStatusNineUseScanner() {
        assertEquals(FALLBACK, resolve(Map.of("deviceId", DEVICE, "moduleType", 1, "isSlotMachine", true)).outcome());
        assertEquals(FALLBACK, resolve(Map.of("deviceId", DEVICE, "moduleType", 1, "status", 9)).outcome());
    }

    @Test public void nonSlotNbBleWashersOpenProgramWithSyncFlags() {
        assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", 4, "createOrderEnabled", true,
            "isSlotMachine", false, "needSync", true, "needSyncBLE", true)));
        assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", 5, "createOrderEnabled", true,
            "isSlotMachine", false, "needSyncBLE", true)));
        assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", 4, "needSync", true)));
        assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", 2, "needSync", true)));
    }

    @Test public void nbBleSlotMachinesOnlyFallBackWhenPreSyncIsRequired() {
        assertProgram(1, resolve(Map.of("deviceId", DEVICE, "moduleType", 4, "isSlotMachine", true,
            "needSyncBLE", true)));
        UjingResolveResult module4 = resolve(Map.of("deviceId", DEVICE, "moduleType", 4,
            "isSlotMachine", true, "needSync", true, "createOrderEnabled", true));
        assertEquals(FALLBACK, module4.outcome());
        assertEquals("该设备需要在 U净内同步", module4.message());

        UjingResolveResult module5 = resolve(Map.of("deviceId", DEVICE, "moduleType", 5,
            "isSlotMachine", true, "createOrderEnabled", false, "orderId", "ORD_1"));
        assertEquals(FALLBACK, module5.outcome());
        assertEquals("该设备需要在 U净内同步", module5.message());
    }

    @Test public void disabledOrdersWithValidOrderIdOpenOrderDetail() {
        UjingResolveResult order = resolve(Map.of("deviceId", DEVICE, "moduleType", 5, "needSync", true,
            "createOrderEnabled", false, "orderId", "ORD_1"));
        assertEquals(DIRECT_LANDING, order.outcome());
        assertEquals("ujing://washer/orderDetail.js?orderId=ORD_1", order.landingUrl());
        DeviceIntents.validateUjingLanding(order.landingUrl());
    }

    @Test public void disabledOrdersWithInvalidOrderIdStayInScanner() {
        UjingResolveResult result = resolve(Map.of("deviceId", DEVICE, "createOrderEnabled", false,
            "orderId", "ORD_1&other=2"));
        assertEquals(STAY_IN_SCANNER, result.outcome());
        assertNull(result.landingUrl());
        assertEquals("该设备暂不可使用", result.message());
    }

    @Test public void disabledOrdersWithoutOrderIdStayInScannerAndShowTrimmedReason() {
        UjingResolveResult result = resolve(Map.of("deviceId", DEVICE, "createOrderEnabled", false,
            "reason", "  此设备正在运行中，请使用其他设备  "));
        assertEquals(STAY_IN_SCANNER, result.outcome());
        assertNull(result.landingUrl());
        assertEquals("此设备正在运行中，请使用其他设备", result.message());
    }

    @Test public void disabledOrdersWithEmptyReasonStayInScannerAndShowDefaultMessage() {
        for (String reason : new String[]{"", " \t\n "}) {
            UjingResolveResult result = resolve(Map.of("deviceId", DEVICE, "createOrderEnabled", false,
                "reason", reason));
            assertEquals(STAY_IN_SCANNER, result.outcome());
            assertEquals("该设备暂不可使用", result.message());
        }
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
