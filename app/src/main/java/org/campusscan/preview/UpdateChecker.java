package org.campusscan.preview;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class UpdateChecker {
    static final String PRIMARY_MANIFEST_URL = "https://laodakebiao.top/apps/mj-scanner/latest.json";
    static final String FALLBACK_MANIFEST_URL = "https://laoda-schedule-ykflsl06.edgeone.dev/apps/mj-scanner/latest.json";
    static final String WEBSITE_URL = "https://laodakebiao.top/apps/mj-scanner/";

    private static final int CONNECT_TIMEOUT_MS = 6_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final Set<String> TRUSTED_HOSTS = Set.of(
        "laodakebiao.top",
        "laoda-schedule-ykflsl06.edgeone.dev",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    );

    private UpdateChecker() {}

    enum Status { UPDATE_AVAILABLE, UP_TO_DATE, ERROR }

    record Asset(String name, long size, String sha256, String downloadUrl) {}

    record Manifest(String tagName, int versionCode, String body, String htmlUrl, List<Asset> assets) {}

    record Result(
        Status status,
        String latestVersion,
        int latestVersionCode,
        String changelog,
        String downloadUrl,
        String pageUrl,
        String assetLabel,
        long assetSize,
        String errorMessage
    ) {
        static Result upToDate(String latestVersion, int latestVersionCode) {
            return new Result(Status.UP_TO_DATE, latestVersion, latestVersionCode, "", "", WEBSITE_URL, "", 0, "");
        }

        static Result error(String message) {
            return new Result(Status.ERROR, "", 0, "", "", WEBSITE_URL, "", 0, message == null ? "检查更新失败" : message);
        }
    }

    @FunctionalInterface
    interface ManifestFetcher {
        Manifest fetch(String url, String currentVersionName) throws IOException;
    }

    static Result check(int currentVersionCode, String currentVersionName, String[] supportedAbis) {
        return check(
            currentVersionCode,
            currentVersionName,
            supportedAbis,
            List.of(PRIMARY_MANIFEST_URL, FALLBACK_MANIFEST_URL),
            UpdateChecker::fetchManifest
        );
    }

    static Result check(
        int currentVersionCode,
        String currentVersionName,
        String[] supportedAbis,
        List<String> manifestUrls,
        ManifestFetcher fetcher
    ) {
        String lastError = "暂时无法连接更新服务，请稍后重试";
        for (String manifestUrl : manifestUrls) {
            if (!isTrustedHttpsUrl(manifestUrl)) continue;
            try {
                Manifest manifest = fetcher.fetch(manifestUrl, currentVersionName);
                Result evaluated = evaluate(manifest, currentVersionCode, supportedAbis);
                if (evaluated.status() != Status.ERROR) {
                    return evaluated;
                }
                lastError = evaluated.errorMessage();
            } catch (IOException ex) {
                lastError = "暂时无法连接更新服务，请稍后重试";
            }
        }
        return Result.error(lastError);
    }

    static Result evaluate(Manifest manifest, int currentVersionCode, String[] supportedAbis) {
        if (manifest == null || manifest.versionCode() <= 0) {
            return Result.error("更新清单格式无效");
        }
        String cleanVersion = normalizeVersion(manifest.tagName());
        if (cleanVersion.isEmpty()) {
            return Result.error("更新清单缺少版本号");
        }
        if (manifest.versionCode() <= currentVersionCode) {
            return Result.upToDate(cleanVersion, manifest.versionCode());
        }

        String safePageUrl = isTrustedHttpsUrl(manifest.htmlUrl()) ? manifest.htmlUrl().trim() : WEBSITE_URL;
        Asset selected = selectAsset(manifest.assets(), supportedAbis);
        String downloadUrl = selected != null ? selected.downloadUrl().trim() : safePageUrl;
        String label = selected != null ? describeAsset(selected.name()) : "官网下载页";
        long size = selected != null ? Math.max(0L, selected.size()) : 0L;
        String notes = manifest.body() == null ? "" : manifest.body().trim();
        return new Result(
            Status.UPDATE_AVAILABLE,
            cleanVersion,
            manifest.versionCode(),
            notes,
            downloadUrl,
            safePageUrl,
            label,
            size,
            ""
        );
    }

    static Asset selectAsset(List<Asset> assets, String[] supportedAbis) {
        if (assets == null || assets.isEmpty()) return null;
        boolean supportsArm64 = supportedAbis != null
            && Arrays.stream(supportedAbis).anyMatch("arm64-v8a"::equalsIgnoreCase);

        Asset arm64 = null;
        Asset universal = null;
        Asset fallback = null;
        for (Asset asset : assets) {
            if (asset == null || !isTrustedHttpsUrl(asset.downloadUrl())) continue;
            String lower = asset.name() == null ? "" : asset.name().toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".apk")) continue;
            if (fallback == null) fallback = asset;
            if (lower.contains("arm64-v8a") && arm64 == null) arm64 = asset;
            if (lower.contains("universal") && universal == null) universal = asset;
        }
        if (supportsArm64 && arm64 != null) return arm64;
        if (universal != null) return universal;
        if (supportsArm64 && fallback != null) return fallback;
        return fallback;
    }

    static boolean isTrustedHttpsUrl(String rawUrl) {
        if (rawUrl == null) return false;
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > 1024) return false;
        try {
            URI uri = URI.create(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            if (uri.getUserInfo() != null) return false;
            String host = uri.getHost();
            return host != null && TRUSTED_HOSTS.contains(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static String normalizeVersion(String tagName) {
        if (tagName == null) return "";
        String trimmed = tagName.trim();
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed.matches("\\d+(?:\\.\\d+){0,3}") ? trimmed : "";
    }

    static String describeAsset(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.contains("arm64-v8a")) return "arm64-v8a 精简版";
        if (lower.contains("universal")) return "通用全架构版";
        return "安卓安装包";
    }

    static String formatSize(long bytes) {
        if (bytes <= 0) return "";
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.2f MB", mb);
    }

    private static Manifest fetchManifest(String url, String currentVersionName) throws IOException {
        String requestUrl = url + (url.contains("?") ? "&" : "?") + "t=" + (System.currentTimeMillis() / 1000L);
        HttpsURLConnection connection = (HttpsURLConnection) new URL(requestUrl).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Cache-Control", "no-cache");
        connection.setRequestProperty("User-Agent", "MjScanner/" + (currentVersionName == null ? "0" : currentVersionName));
        try {
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status);
            }
            String body = readBoundedUtf8(connection.getInputStream());
            return parseJsonManifest(body);
        } finally {
            connection.disconnect();
        }
    }

    private static String readBoundedUtf8(InputStream stream) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    throw new IOException("Response too large");
                }
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static Manifest parseJsonManifest(String raw) throws IOException {
        try {
            JSONObject root = new JSONObject(raw);
            String tagName = root.optString("tag_name", "");
            int versionCode = root.optInt("versionCode", 0);
            String body = root.optString("body", "");
            String htmlUrl = root.optString("html_url", "");
            List<Asset> assets = new ArrayList<>();
            JSONArray array = root.optJSONArray("assets");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item == null) continue;
                    assets.add(new Asset(
                        item.optString("name", ""),
                        item.optLong("size", 0L),
                        item.optString("sha256", ""),
                        item.optString("browser_download_url", "")
                    ));
                }
            }
            return new Manifest(tagName, versionCode, body, htmlUrl, assets);
        } catch (JSONException ex) {
            throw new IOException("Invalid JSON manifest", ex);
        }
    }
}
