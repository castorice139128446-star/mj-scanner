package org.campusscan.preview;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.os.Parcelable;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Never use a component or app id supplied by a QR. */
public final class DeviceIntents {
    static final String PANGGUAI_PACKAGE = "com.qiekj.user";
    static final String XIAOLIAN_PACKAGE = "com.xiaolian.prometheus";
    private static final Pattern WEB_INVALID_CHARS = Pattern.compile("[\\s\\p{Cntrl}]");
    private static final Pattern UJING_LANDING = Pattern.compile(
        "ujing://washer/(program\\.js\\?type=[12]&deviceId=[A-Za-z0-9_-]{8,64}|orderDetail\\.js\\?orderId=[A-Za-z0-9_-]{4,64})");

    private DeviceIntents() {}

    static URI parseWebUrl(String raw) {
        if (raw == null || raw.length() > 2048 || raw.trim().isEmpty()
                || WEB_INVALID_CHARS.matcher(raw).find()) return null;
        try {
            URI uri = new URI(raw);
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                return null;
            }
            return uri.getHost() == null || uri.getHost().isEmpty() ? null : uri;
        } catch (URISyntaxException invalid) {
            return null;
        }
    }

    public static boolean isWebUrl(String raw) {
        return parseWebUrl(raw) != null;
    }

    public static Intent forWebUrl(String raw) {
        if (!isWebUrl(raw)) throw new IllegalArgumentException("不支持的网页链接");
        return new Intent(Intent.ACTION_VIEW, Uri.parse(raw.trim())).addCategory(Intent.CATEGORY_BROWSABLE);
    }

    public static Intent forPangguaiApp(PackageManager packages) {
        return packages == null ? null : packages.getLaunchIntentForPackage(PANGGUAI_PACKAGE);
    }

    public static Intent forUjingLanding(String landingUrl) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(ujingIndexUri(landingUrl)))
            .setPackage("com.midea.vm.washer");
    }

    static String ujingIndexUri(String landingUrl) {
        validateUjingLanding(landingUrl);
        return "ujing://index?page=" + landingUrl.substring("ujing://".length());
    }

    static void validateUjingLanding(String landingUrl) {
        if (landingUrl == null || !UJING_LANDING.matcher(landingUrl).matches()) {
            throw new IllegalArgumentException("不支持的 U净页面链接");
        }
    }

    static String alipayScanRouteUri(String raw) {
        if (raw == null || raw.length() > 2048 || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("二维码内容无法识别");
        }
        try {
            String encoded = URLEncoder.encode(raw.trim(), StandardCharsets.UTF_8.name()).replace("+", "%20");
            return "alipays://platformapi/startapp?appId=10000007&actionType=route&qrcode=" + encoded;
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static Intent forAlipayQrRoute(String raw) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(alipayScanRouteUri(raw)))
            .setPackage("com.eg.android.AlipayGphone");
    }

    public static Intent forWeChatScanner(PackageManager packages) {
        Intent launch = packages == null ? null : packages.getLaunchIntentForPackage("com.tencent.mm");
        if (launch == null) {
            launch = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(new ComponentName("com.tencent.mm", "com.tencent.mm.ui.LauncherUI"));
        }
        return launch.putExtra("LauncherUI.From.Scaner.Shortcut", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    public static Intent forCode(DeviceCode code, PackageManager packages) {
        return forCode(code, packages, true);
    }

    public static Intent forCode(DeviceCode code, PackageManager packages, boolean nfcSupported) {
        if(code.service==DeviceCode.Service.UJING) {
            // Official scheme dispatcher opens its own scanner using the existing login.
            return new Intent(Intent.ACTION_VIEW,Uri.parse("ujing://index?page=ScanCode"))
                .setPackage("com.midea.vm.washer");
        }
        if(code.service==DeviceCode.Service.PANGGUAI) {
            return new Intent(Intent.ACTION_VIEW,Uri.parse(code.alipayDeviceUri()))
                .setPackage("com.eg.android.AlipayGphone");
        }
        if (!nfcSupported) return forXiaolianHome(packages);
        // Experimental: APK 1.5.7 exports this NFC entry for the QR's exact HTTPS host.
        // Passing a URI/NDEF message does not prove the third-party app reaches a device page.
        // No real Tag is fabricated; no start-use/payment action is sent.
        Uri uri=Uri.parse(code.canonical);
        NdefMessage message=new NdefMessage(new NdefRecord[]{NdefRecord.createUri(uri)});
        return new Intent(NfcAdapter.ACTION_NDEF_DISCOVERED,uri)
            .setComponent(new ComponentName(XIAOLIAN_PACKAGE,"com.xiaolian.confidential_module.ui.nfc.NFCActivity"))
            .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES,new Parcelable[]{message});
    }

    public static Intent forXiaolianHome(PackageManager packages) {
        Intent home = new Intent(Intent.ACTION_VIEW, Uri.parse("xiaolian://com.xiaolian.prometheus/home"))
            .setPackage(XIAOLIAN_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (packages != null && home.resolveActivity(packages) == null) {
            Intent launch = packages.getLaunchIntentForPackage(XIAOLIAN_PACKAGE);
            if (launch != null) return launch;
        }
        return home;
    }
}
