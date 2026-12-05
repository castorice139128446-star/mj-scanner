package org.campusscan.preview;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.UUID;

final class UjingAuthStore {
    private final SharedPreferences preferences;

    UjingAuthStore(Context context) {
        preferences = context.getSharedPreferences("ujing_auth", Context.MODE_PRIVATE);
    }

    boolean isLoggedIn() {
        return !getToken().isEmpty();
    }

    String getToken() {
        return preferences.getString("token", "");
    }

    String getMobile() {
        return preferences.getString("mobile", "");
    }

    String getMaskedMobile() {
        String mobile = getMobile();
        if (!UjingApi.isValidMobile(mobile)) return "未提供";
        return mobile.substring(0, 3) + "****" + mobile.substring(7);
    }

    String getOrCreateDeviceId() {
        String deviceId = preferences.getString("device_id", "");
        if (deviceId.isEmpty()) {
            deviceId = UUID.randomUUID().toString();
            preferences.edit().putString("device_id", deviceId).apply();
        }
        return deviceId;
    }

    void saveSession(String token, String mobile, int userId) {
        preferences.edit().putString("token", token).putString("mobile", mobile)
            .putInt("user_id", userId).apply();
    }

    void clearSession() {
        preferences.edit().remove("token").remove("mobile").remove("user_id").apply();
    }
}
