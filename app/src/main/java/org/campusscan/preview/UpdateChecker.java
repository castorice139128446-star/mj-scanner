package org.campusscan.preview;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UpdateChecker {
    static final String PRIMARY_MANIFEST_URL = "https://laodakebiao.top/apps/mj-scanner/latest.json";
    static final String FALLBACK_MANIFEST_URL = "https://laoda-schedule-ykflsl06.edgeone.dev/apps/mj-scanner/latest.json";
    static final String WEBSITE_URL = "https://laodakebiao.top/apps/mj-scanner/";

    private static final int CONNECT_TIMEOUT_MS = 6_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int MAX_APK_BYTES = 40 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern SHA256 = Pattern.compile("[a-fA-F0-9]{64}");
    private static final Pattern APK_ABI = Pattern.compile("arm64-v8a|arm64|armeabi-v7a|x86_64|x86");
    private static final String PRIMARY_ORIGIN = "https://laodakebiao.top/";
    private static final String FALLBACK_ORIGIN = "https://laoda-schedule-ykflsl06.edgeone.dev/";
    private static final String DOWNLOAD_ERROR = "无法下载更新，请检查网络后重试";
    private static final String VERIFY_ERROR = "安装包校验失败，请重试";
    private static final String SIZE_ERROR = "安装包超过 40 MB 下载上限";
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
        String assetSha256,
        String errorMessage
    ) implements Serializable {
        Result {
            assetSha256 = normalizeSha256(assetSha256);
        }

        static Result upToDate(String latestVersion, int latestVersionCode) {
            return new Result(Status.UP_TO_DATE, latestVersion, latestVersionCode, "", "", WEBSITE_URL, "", 0, "", "");
        }

        static Result error(String message) {
            return new Result(Status.ERROR, "", 0, "", "", WEBSITE_URL, "", 0, "", message == null ? "检查更新失败" : message);
        }
    }

    @FunctionalInterface
    interface ManifestFetcher {
        Manifest fetch(String url, String currentVersionName) throws IOException;
    }

    enum DownloadStatus { SUCCESS, CANCELLED, ERROR }

    record DownloadResult(DownloadStatus status, String errorMessage) {}

    @FunctionalInterface
    interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);

        default void onVerifying() {}
    }

    @FunctionalInterface
    interface ApkConnectionFactory {
        HttpURLConnection open(String url) throws IOException;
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
            selected != null ? selected.sha256() : "",
            ""
        );
    }

    static Asset selectAsset(List<Asset> assets, String[] supportedAbis) {
        if (assets == null || assets.isEmpty()) return null;
        Asset arm64 = null;
        Asset universal = null;
        Asset fallback = null;
        for (Asset asset : assets) {
            if (asset == null || !isTrustedHttpsUrl(asset.downloadUrl())) continue;
            String lower = asset.name() == null ? "" : asset.name().toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".apk")) continue;
            if (!matchesDeviceAbis(lower, supportedAbis)) continue;
            if (fallback == null) fallback = asset;
            if (lower.contains("arm64-v8a") && arm64 == null) arm64 = asset;
            if (lower.contains("universal") && universal == null) universal = asset;
        }
        if (arm64 != null) return arm64;
        if (universal != null) return universal;
        return fallback;
    }

    private static boolean matchesDeviceAbis(String filename, String[] supportedAbis) {
        Matcher matcher = APK_ABI.matcher(filename);
        while (matcher.find()) {
            String abi = matcher.group().equals("arm64") ? "arm64-v8a" : matcher.group();
            if (supportedAbis == null || Arrays.stream(supportedAbis).noneMatch(abi::equalsIgnoreCase)) {
                return false;
            }
        }
        return true;
    }

    static boolean isTrustedHttpsUrl(String rawUrl) {
        if (rawUrl == null) return false;
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > 8192) return false;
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

    private static String normalizeSha256(String value) {
        String trimmed = value == null ? "" : value.trim();
        return SHA256.matcher(trimmed).matches() ? trimmed.toLowerCase(Locale.ROOT) : "";
    }

    static List<String> candidateDownloadUrls(Result update) {
        String primary = update.downloadUrl();
        if (primary.startsWith(PRIMARY_ORIGIN)) {
            return List.of(primary, FALLBACK_ORIGIN + primary.substring(PRIMARY_ORIGIN.length()));
        }
        return List.of(primary);
    }

    static DownloadResult downloadApk(List<String> candidateUrls, String expectedSha256, long expectedSize,
                                      File destFile, String currentVersionName, AtomicBoolean cancelled,
                                      ProgressListener progress) {
        return downloadApk(candidateUrls, expectedSha256, expectedSize, destFile, currentVersionName,
            cancelled, progress, url -> (HttpsURLConnection) new URL(url).openConnection());
    }

    static DownloadResult downloadApk(List<String> candidateUrls, String expectedSha256, long expectedSize,
                                      File destFile, String currentVersionName, AtomicBoolean cancelled,
                                      ProgressListener progress, ApkConnectionFactory connections) {
        String expectedHash = normalizeSha256(expectedSha256);
        File target = destFile.getAbsoluteFile();
        File partial = new File(target.getPath() + ".part");
        String lastError = DOWNLOAD_ERROR;
        try {
            Files.deleteIfExists(partial.toPath());
            if (cancelled.get()) return new DownloadResult(DownloadStatus.CANCELLED, "");
            if (expectedSize > MAX_APK_BYTES) return new DownloadResult(DownloadStatus.ERROR, SIZE_ERROR);
            if (expectedSha256 != null && !expectedSha256.trim().isEmpty() && expectedHash.isEmpty()) {
                return new DownloadResult(DownloadStatus.ERROR, VERIFY_ERROR);
            }
            Files.createDirectories(target.getParentFile().toPath());
            for (String candidate : candidateUrls) {
                if (cancelled.get()) return new DownloadResult(DownloadStatus.CANCELLED, "");
                if (!isTrustedHttpsUrl(candidate)) continue;
                progress.onProgress(0, expectedSize);
                try {
                    String error = downloadFrom(candidate.trim(), expectedHash, expectedSize, partial,
                        currentVersionName, cancelled, progress, connections);
                    if (cancelled.get()) return new DownloadResult(DownloadStatus.CANCELLED, "");
                    if (error == null) {
                        Files.move(partial.toPath(), target.toPath(),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        return new DownloadResult(DownloadStatus.SUCCESS, "");
                    }
                    lastError = error;
                } catch (IOException ignored) {
                    // Try the next mirror. Keep any specific verification error from an earlier attempt.
                } finally {
                    Files.deleteIfExists(partial.toPath());
                }
            }
        } catch (IOException ignored) {
            lastError = "无法写入更新缓存，请检查可用空间后重试";
        }
        return cancelled.get() ? new DownloadResult(DownloadStatus.CANCELLED, "")
            : new DownloadResult(DownloadStatus.ERROR, lastError);
    }

    private static String downloadFrom(String url, String expectedHash, long expectedSize, File partial,
                                       String currentVersionName, AtomicBoolean cancelled,
                                       ProgressListener progress, ApkConnectionFactory connections) throws IOException {
        for (int hops = 0; hops <= MAX_REDIRECTS && !cancelled.get(); hops++) {
            HttpURLConnection connection = connections.open(url);
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setUseCaches(false);
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("User-Agent", "MjScanner/" + (currentVersionName == null ? "0" : currentVersionName));

                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    url = trustedRedirect(url, connection.getHeaderField("Location"));
                    if (url == null) throw new IOException("Untrusted APK redirect");
                    continue;
                }
                if (status != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + status);
                return streamApk(connection, expectedHash, expectedSize, partial, cancelled, progress);
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("APK request cancelled or too many redirects");
    }

    private static String trustedRedirect(String currentUrl, String location) {
        if (location == null || location.trim().isEmpty()) return null;
        try {
            String resolved = URI.create(currentUrl).resolve(location.trim()).toString();
            return isTrustedHttpsUrl(resolved) ? resolved : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String streamApk(HttpURLConnection connection, String expectedHash, long expectedSize,
                                     File partial, AtomicBoolean cancelled, ProgressListener progress) throws IOException {
        long length = connection.getContentLengthLong();
        if (length > MAX_APK_BYTES) return SIZE_ERROR;
        long total = expectedSize > 0 ? expectedSize : length;
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 unavailable", ex);
        }
        long downloaded = 0;
        byte[] buffer = new byte[16 * 1024];
        try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(partial)) {
            while (!cancelled.get()) {
                int count = in.read(buffer);
                if (count < 0 || cancelled.get()) break;
                downloaded += count;
                if (downloaded > MAX_APK_BYTES) return SIZE_ERROR;
                if (expectedSize > 0 && downloaded > expectedSize) return VERIFY_ERROR;
                out.write(buffer, 0, count);
                digest.update(buffer, 0, count);
                progress.onProgress(downloaded, total);
            }
        }
        if (cancelled.get()) return null;
        progress.onVerifying();
        if (downloaded == 0 || (total >= 0 && downloaded != total)) return VERIFY_ERROR;
        if (!expectedHash.isEmpty() && !expectedHash.equals(hexDigest(digest.digest()))) return VERIFY_ERROR;
        return null;
    }

    private static String hexDigest(byte[] digest) {
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest) {
            hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
            hex.append(Character.forDigit(value & 0xf, 16));
        }
        return hex.toString();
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
