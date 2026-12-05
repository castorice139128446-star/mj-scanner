package org.campusscan.preview;

import android.os.Build;
import org.json.JSONException;
import org.json.JSONObject;

import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static java.net.HttpURLConnection.HTTP_NOT_FOUND;

final class UjingApi {
    private static final String BASE_URL = "https://phoenix.ujing.online/api/";
    private static final String RESOLVE_URL = BASE_URL + "v1/app/devices/scanWasherCode";
    private static final Pattern MOBILE = Pattern.compile("1[3-9][0-9]{9}");
    private static final Pattern CAPTCHA = Pattern.compile("[0-9]{4,8}");
    private static final Pattern DEVICE_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final Pattern ORDER_ID = Pattern.compile("[A-Za-z0-9_-]{4,64}");
    private static final String NETWORK_ERROR = "暂时无法连接 U净，请稍后重试";
    private static final String BAD_RESPONSE = "U净返回了无法识别的响应";

    private UjingApi() {}

    record CaptchaResult(boolean successful, String message) {}

    record LoginResult(String token, String mobile, int userId, String message) {
        boolean successful() { return token != null; }
    }

    record Request(String url, Map<String, String> headers, Map<String, ?> body) {}

    record Response(int status, Fields json) {
        boolean successful() {
            return status >= 200 && status < 300 && integer(json, "code", -1) == 0;
        }
    }

    // The Android JSON adapter and JVM fixtures both expose the same response fields.
    interface Fields {
        Object get(String key);
    }

    @FunctionalInterface
    interface RequestExchange {
        Response execute(Request request) throws IOException;
    }

    static boolean isValidMobile(String mobile) {
        return mobile != null && MOBILE.matcher(mobile).matches();
    }

    static boolean isValidCaptcha(String captcha) {
        return captcha != null && CAPTCHA.matcher(captcha).matches();
    }

    static CaptchaResult sendCaptcha(String mobile, String deviceId) {
        if (!isValidMobile(mobile)) return new CaptchaResult(false, "请输入有效的 11 位手机号");
        try {
            return parseCaptcha(exchange(captchaRequest(mobile, deviceId, Build.BRAND, Build.MODEL)));
        } catch (IOException e) {
            return new CaptchaResult(false, NETWORK_ERROR);
        }
    }

    static LoginResult login(String mobile, String captcha, String deviceId) {
        if (!isValidMobile(mobile)) return loginFailure("请输入有效的 11 位手机号");
        if (!isValidCaptcha(captcha)) return loginFailure("请输入有效的短信验证码");
        try {
            return parseLogin(exchange(loginRequest(mobile, captcha, deviceId, Build.BRAND, Build.MODEL)), mobile);
        } catch (IOException e) {
            return loginFailure(NETWORK_ERROR);
        }
    }

    static UjingResolveResult resolveWasherQr(String token, String rawQrCode, String deviceId) {
        return resolveWasherQr(token, rawQrCode, deviceId, UjingApi::exchange);
    }

    static UjingResolveResult resolveWasherQr(String token, String rawQrCode, String deviceId,
                                            RequestExchange requestExchange) {
        if (token == null || token.trim().isEmpty()) return UjingResolveResult.authExpired();
        if (rawQrCode == null || rawQrCode.trim().isEmpty() || rawQrCode.length() > 2048) {
            return UjingResolveResult.fallback("无法读取 U净二维码");
        }
        try {
            Response response = requestExchange.execute(resolveRequest(token, rawQrCode, deviceId));
            if (response.status() == HTTP_NOT_FOUND) {
                response = requestExchange.execute(weexResolveRequest(token, rawQrCode, deviceId));
            }
            return parseResolve(response);
        } catch (IOException e) {
            return UjingResolveResult.fallback(NETWORK_ERROR);
        }
    }

    static Request captchaRequest(String mobile, String deviceId, String brand, String model) {
        if (!isValidMobile(mobile)) throw new IllegalArgumentException("请输入有效的 11 位手机号");
        return new Request(BASE_URL + "v1/captcha?mobile=" + mobile
            + "&type=1&sessionId=AFS_SWITCH_OFF&token=AFS_SWITCH_OFF&sig=AFS_SWITCH_OFF",
            authHeaders(deviceId, brand, model), null);
    }

    static Request loginRequest(String mobile, String captcha, String deviceId, String brand, String model) {
        if (!isValidMobile(mobile) || !isValidCaptcha(captcha)) {
            throw new IllegalArgumentException("手机号或短信验证码格式无效");
        }
        return new Request(BASE_URL + "v1/login", authHeaders(deviceId, brand, model),
            Map.of("mobile", mobile, "captcha", captcha));
    }

    static Request resolveRequest(String token, String rawQrCode, String deviceId) {
        return new Request(RESOLVE_URL, resolveHeaders(token, deviceId), Map.of("qrCode", rawQrCode, "scanWay", 0));
    }

    static Request weexResolveRequest(String token, String rawQrCode, String deviceId) {
        return new Request(BASE_URL + "v1/devices/scanWasherCode", resolveHeaders(token, deviceId),
            Map.of("qrCode", rawQrCode));
    }

    private static Map<String, String> resolveHeaders(String token, String deviceId) {
        return Map.of(
            "Authorization", "Bearer " + token,
            "Content-Type", "application/json; charset=utf-8",
            "x-app-code", "BA", "x-app-version", "1.1.5", "x-mobile-id", deviceId);
    }

    private static Map<String, String> authHeaders(String deviceId, String brand, String model) {
        return Map.of("Content-Type", "application/json", "x-app-code", "ZA", "x-app-version", "2.4.18",
            "x-mobile-brand", brand, "x-mobile-model", model, "x-mobile-id", deviceId);
    }

    private static Response exchange(Request request) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(request.url()).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(6000);
            request.headers().forEach(connection::setRequestProperty);
            if (request.body() != null) {
                byte[] body = new JSONObject(request.body()).toString().getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            int status = connection.getResponseCode();
            if (request.headers().containsKey("Authorization") && isAuthCode(status)) {
                return new Response(status, null);
            }
            if (status == HTTP_NOT_FOUND && RESOLVE_URL.equals(request.url())) {
                // A primary-route 404 triggers Weex regardless of its response body.
                return new Response(status, null);
            }
            try (InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                if (input == null) return new Response(status, null);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int read; (read = input.read(buffer)) != -1; ) {
                    if (bytes.size() + read > 128 * 1024) return new Response(status, null);
                    bytes.write(buffer, 0, read);
                }
                JSONObject json = new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
                return new Response(status, fields(json));
            } catch (JSONException e) {
                return new Response(status, null);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static Fields fields(JSONObject json) {
        return key -> {
            Object value = json.opt(key);
            return value instanceof JSONObject object ? fields(object) : value;
        };
    }

    static CaptchaResult parseCaptcha(Response response) {
        return response.successful() ? new CaptchaResult(true, "验证码已发送")
            : new CaptchaResult(false, responseError(response));
    }

    static LoginResult parseLogin(Response response, String inputMobile) {
        if (!response.successful()) return loginFailure(responseError(response));
        Fields data = object(response.json(), "data");
        String token = string(data, "token");
        if (token.isEmpty() || token.chars().anyMatch(character -> character <= 32 || character >= 127)) {
            return loginFailure("U净登录响应缺少有效凭据，请重试");
        }
        String mobile = string(data, "mobile");
        return new LoginResult(token, isValidMobile(mobile) ? mobile : inputMobile, integer(data, "id", 0), "");
    }

    private static LoginResult loginFailure(String message) {
        return new LoginResult(null, null, 0, message);
    }

    static UjingResolveResult parseResolve(Response response) {
        if (isAuthCode(response.status())) return UjingResolveResult.authExpired();
        if (!response.successful()) {
            if (isAuthCode(integer(response.json(), "code", -1))
                || indicatesExpiredToken(message(response.json()))) return UjingResolveResult.authExpired();
            return UjingResolveResult.fallback(responseError(response));
        }

        Fields data = object(response.json(), "data");
        Fields result = object(data, "result");
        if (result == null) result = data;
        String deviceId = string(result, "deviceId");
        if (!DEVICE_ID.matcher(deviceId).matches()) {
            return UjingResolveResult.fallback("U净未返回有效的设备编号");
        }
        int moduleType = integer(result, "moduleType", 0);
        boolean slotMachine = Boolean.TRUE.equals(result.get("isSlotMachine"));
        boolean needSync = Boolean.TRUE.equals(result.get("needSync"));
        if (slotMachine && (moduleType == 5 || (moduleType == 4 && needSync))) {
            return UjingResolveResult.fallback("该设备需要在 U净内同步");
        }

        if (Boolean.FALSE.equals(result.get("createOrderEnabled"))) {
            String orderId = string(result, "orderId");
            if (ORDER_ID.matcher(orderId).matches()) {
                return UjingResolveResult.directLanding("ujing://washer/orderDetail.js?orderId=" + orderId);
            }
            String reason = string(result, "reason").trim();
            return UjingResolveResult.stayInScanner(reason.isEmpty() ? "该设备暂不可使用" : reason);
        }

        if (moduleType == 1) {
            if (slotMachine || integer(result, "status", 0) == 9) {
                return UjingResolveResult.fallback("该设备需要使用 U净扫一扫");
            }
            return UjingResolveResult.directLanding("ujing://washer/program.js?type=2&deviceId=" + deviceId);
        }
        return UjingResolveResult.directLanding("ujing://washer/program.js?type=1&deviceId=" + deviceId);
    }

    private static boolean isAuthCode(int code) {
        return code == 401 || code == 403;
    }

    private static boolean indicatesExpiredToken(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        return ((lower.contains("token") || lower.contains("jwt"))
            && (lower.contains("expired") || lower.contains("invalid") || lower.contains("missing")
                || lower.contains("过期") || lower.contains("失效") || lower.contains("无效")))
            || lower.contains("登录已过期") || lower.contains("登录已失效") || lower.contains("请重新登录");
    }

    private static String responseError(Response response) {
        String message = message(response.json());
        if (!message.isEmpty()) return message;
        if (response.status() < 200 || response.status() >= 300) return "U净请求失败（HTTP " + response.status() + "）";
        int code = integer(response.json(), "code", 0);
        return code == 0 ? BAD_RESPONSE : "U净请求失败（代码 " + code + "）";
    }

    private static String message(Fields json) {
        String message = string(json, "message").trim();
        if (message.isEmpty()) message = string(json, "msg").trim();
        return message.length() <= 100 ? message : message.substring(0, 100) + "…";
    }

    private static Fields object(Fields fields, String key) {
        Object value = fields == null ? null : fields.get(key);
        return value instanceof Fields object ? object : null;
    }

    private static String string(Fields fields, String key) {
        Object value = fields == null ? null : fields.get(key);
        return value instanceof String text ? text : "";
    }

    private static int integer(Fields fields, String key, int fallback) {
        Object value = fields == null ? null : fields.get(key);
        if (value instanceof Integer number) return number;
        if (value instanceof Number || value instanceof String) {
            try {
                return Integer.parseInt(value.toString());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
