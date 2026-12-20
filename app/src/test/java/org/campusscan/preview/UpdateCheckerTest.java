package org.campusscan.preview;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class UpdateCheckerTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private static final byte[] APK_BYTES = "abc".getBytes(StandardCharsets.UTF_8);
    private static final String APK_SHA256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String GITHUB_URL = "https://github.com/example/repo/releases/download/v2/mj-scanner.apk";
    private static final int MAX_APK_BYTES = 40 * 1024 * 1024;
    private static final UpdateChecker.Asset ARM64 = new UpdateChecker.Asset(
        "mj-scanner-arm64-v8a.apk",
        8_912_896L,
        "a".repeat(64),
        "https://laodakebiao.top/apps/mj-scanner/mj-scanner-arm64-v8a.apk"
    );
    private static final UpdateChecker.Asset UNIVERSAL = new UpdateChecker.Asset(
        "mj-scanner-1.2.0-universal.apk",
        25_165_824L,
        "b".repeat(64),
        "https://github.com/castorice139128446-star/mj-scanner/releases/download/v1.2.0/mj-scanner-1.2.0-universal.apk"
    );

    @Test
    public void detectsNewerVersionAndPrefersArm64WhenSupported() {
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest(
            "v1.2.0", 17, "优化扫描速度", "https://laodakebiao.top/apps/mj-scanner/",
            List.of(UNIVERSAL, ARM64)
        );
        UpdateChecker.Result result = UpdateChecker.evaluate(manifest, 16, new String[]{"arm64-v8a", "armeabi-v7a"});

        assertEquals(UpdateChecker.Status.UPDATE_AVAILABLE, result.status());
        assertEquals("1.2.0", result.latestVersion());
        assertEquals(17, result.latestVersionCode());
        assertEquals(ARM64.downloadUrl(), result.downloadUrl());
        assertEquals("arm64-v8a 精简版", result.assetLabel());
        assertEquals("8.50 MB", UpdateChecker.formatSize(result.assetSize()));
        assertEquals(ARM64.sha256(), result.assetSha256());
    }

    @Test
    public void selectsUniversalForNonArm64Devices() {
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest(
            "v1.2.0", 17, "兼容老机型", "https://laodakebiao.top/apps/mj-scanner/",
            List.of(ARM64, UNIVERSAL)
        );
        UpdateChecker.Result result = UpdateChecker.evaluate(manifest, 16, new String[]{"armeabi-v7a", "x86_64"});

        assertEquals(UpdateChecker.Status.UPDATE_AVAILABLE, result.status());
        assertEquals(UNIVERSAL.downloadUrl(), result.downloadUrl());
        assertEquals("通用全架构版", result.assetLabel());
        assertEquals(UNIVERSAL.sha256(), result.assetSha256());
    }

    @Test
    public void arm64OnlyManifestOnX86FallsBackToWebsite() {
        String[] abis = {"x86_64"};
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest(
            "v1.3.2", 24, "", UpdateChecker.WEBSITE_URL, List.of(ARM64)
        );
        assertNull(UpdateChecker.selectAsset(manifest.assets(), abis));
        UpdateChecker.Result result = UpdateChecker.evaluate(manifest, 23, abis);
        assertEquals(UpdateChecker.Status.UPDATE_AVAILABLE, result.status());
        assertEquals(UpdateChecker.WEBSITE_URL, result.downloadUrl());
        assertEquals("官网下载页", result.assetLabel());
        assertEquals("", result.assetSha256());
        assertEquals(0L, result.assetSize());
    }

    @Test
    public void fallbackSkipsIncompatibleSplitsButAllowsGenericAndMatchingApks() {
        UpdateChecker.Asset generic = new UpdateChecker.Asset("scanner.apk", 1, "", GITHUB_URL);
        for (String abi : List.of("ARM64", "arm64-v8a", "armeabi-v7a", "x86_64")) {
            UpdateChecker.Asset split = new UpdateChecker.Asset("scanner-" + abi + ".apk", 1, "", GITHUB_URL);
            assertNull(UpdateChecker.selectAsset(List.of(split), null));
            assertEquals(generic, UpdateChecker.selectAsset(List.of(split, generic), new String[]{"x86"}));
        }
        UpdateChecker.Asset x86 = new UpdateChecker.Asset("scanner-x86.apk", 1, "", GITHUB_URL);
        assertNull(UpdateChecker.selectAsset(List.of(x86), new String[]{"x86_64"}));
        assertEquals(x86, UpdateChecker.selectAsset(List.of(ARM64, x86), new String[]{"x86"}));
        assertEquals(UNIVERSAL, UpdateChecker.selectAsset(List.of(x86, UNIVERSAL), new String[]{"x86"}));
    }

    @Test
    public void returnsUpToDateWhenVersionCodeNotHigher() {
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest(
            "v1.1.0", 16, "当前版本", "https://laodakebiao.top/apps/mj-scanner/",
            List.of(ARM64)
        );
        UpdateChecker.Result same = UpdateChecker.evaluate(manifest, 16, new String[]{"arm64-v8a"});
        UpdateChecker.Result older = UpdateChecker.evaluate(manifest, 18, new String[]{"arm64-v8a"});

        assertEquals(UpdateChecker.Status.UP_TO_DATE, same.status());
        assertEquals(UpdateChecker.Status.UP_TO_DATE, older.status());
    }

    @Test
    public void rejectsUntrustedDownloadUrlsAndFallsBackToOfficialWebsite() {
        UpdateChecker.Asset evil = new UpdateChecker.Asset(
            "mj-scanner-arm64-v8a.apk", 1234L, "c".repeat(64), "https://evil.example.com/fake.apk"
        );
        UpdateChecker.Asset insecure = new UpdateChecker.Asset(
            "mj-scanner-universal.apk", 1234L, "d".repeat(64), "http://laodakebiao.top/apps/mj-scanner/a.apk"
        );
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest(
            "v1.2.0", 17, "测试", "https://evil.example.com/", List.of(evil, insecure)
        );
        UpdateChecker.Result result = UpdateChecker.evaluate(manifest, 16, new String[]{"arm64-v8a"});

        assertEquals(UpdateChecker.Status.UPDATE_AVAILABLE, result.status());
        assertEquals(UpdateChecker.WEBSITE_URL, result.downloadUrl());
        assertEquals(UpdateChecker.WEBSITE_URL, result.pageUrl());
        assertFalse(UpdateChecker.isTrustedHttpsUrl("http://laodakebiao.top/apps/mj-scanner/latest.json"));
        assertFalse(UpdateChecker.isTrustedHttpsUrl("https://laodakebiao.top.evil.com/latest.json"));
        assertTrue(UpdateChecker.isTrustedHttpsUrl(UpdateChecker.PRIMARY_MANIFEST_URL));
    }

    @Test
    public void fallsBackToSecondaryManifestUrlWhenPrimaryFails() {
        AtomicInteger calls = new AtomicInteger();
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest(
            "v1.2.0", 17, "备用源生效", UpdateChecker.WEBSITE_URL, List.of(ARM64)
        );
        UpdateChecker.Result result = UpdateChecker.check(
            16,
            "1.1.0",
            new String[]{"arm64-v8a"},
            List.of(UpdateChecker.PRIMARY_MANIFEST_URL, UpdateChecker.FALLBACK_MANIFEST_URL),
            (url, ver) -> {
                if (calls.getAndIncrement() == 0) throw new IOException("Primary unreachable");
                return manifest;
            }
        );

        assertEquals(2, calls.get());
        assertEquals(UpdateChecker.Status.UPDATE_AVAILABLE, result.status());
        assertEquals("1.2.0", result.latestVersion());
    }

    @Test
    public void rejectsMalformedManifest() {
        UpdateChecker.Manifest badVersion = new UpdateChecker.Manifest(
            "not-a-version", 17, "", UpdateChecker.WEBSITE_URL, List.of(ARM64)
        );
        UpdateChecker.Result result = UpdateChecker.evaluate(badVersion, 16, new String[]{"arm64-v8a"});
        assertEquals(UpdateChecker.Status.ERROR, result.status());
    }

    @Test
    public void normalizesManifestSha256AndClearsInvalidValues() {
        assertEquals("a".repeat(64), forAssetHash(" " + "A".repeat(64) + " ").assetSha256());
        assertEquals("", forAssetHash(null).assetSha256());
        assertEquals("", forAssetHash("").assetSha256());
        assertEquals("", forAssetHash("a".repeat(63)).assetSha256());
        assertEquals("", forAssetHash("z".repeat(64)).assetSha256());
    }

    @Test
    public void generatesMirrorOnlyForOfficialPrimaryAndPreservesPathAndQuery() {
        String path = "apps/mj-scanner/mj-scanner-arm64-v8a.apk?channel=stable";
        assertEquals(List.of("https://laodakebiao.top/" + path, "https://laoda-schedule-ykflsl06.edgeone.dev/" + path),
            UpdateChecker.candidateDownloadUrls(forAssetUrl("https://laodakebiao.top/" + path, APK_SHA256)));
        assertEquals(List.of(GITHUB_URL), UpdateChecker.candidateDownloadUrls(forAssetUrl(GITHUB_URL, APK_SHA256)));
    }

    @Test
    public void matchingSha256AtomicallyReplacesDestinationAndReportsVerification() throws IOException {
        File destination = temp.newFile("update.apk");
        Files.write(destination.toPath(), new byte[]{1, 2});
        List<String> progress = new ArrayList<>();
        FakeConnection response = apkResponse(GITHUB_URL);
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), APK_SHA256, APK_BYTES.length,
            destination, new AtomicBoolean(), new UpdateChecker.ProgressListener() {
                @Override public void onProgress(long downloaded, long total) {
                    progress.add(downloaded + "/" + total);
                }

                @Override public void onVerifying() {
                    progress.add("verify");
                }
            }, url -> response);

        assertEquals(UpdateChecker.DownloadStatus.SUCCESS, result.status());
        assertEquals(List.of("0/3", "3/3", "verify"), progress);
        assertArrayEquals(APK_BYTES, Files.readAllBytes(destination.toPath()));
        assertFalse(partial(destination).exists());
        assertTrue(response.disconnected);
    }

    @Test
    public void mismatchDeletesPartialAndPreservesExistingDestination() throws IOException {
        File destination = temp.newFile("update.apk");
        byte[] existing = {7, 8, 9};
        Files.write(destination.toPath(), existing);
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), "a".repeat(64), APK_BYTES.length,
            destination, new AtomicBoolean(), (read, total) -> {}, UpdateCheckerTest::apkResponse);

        assertEquals(UpdateChecker.DownloadStatus.ERROR, result.status());
        assertEquals("安装包校验失败，请重试", result.errorMessage());
        assertArrayEquals(existing, Files.readAllBytes(destination.toPath()));
        assertFalse(partial(destination).exists());
    }

    @Test
    public void followsRelativeAndLongSignedGithubRedirectsWithAutoRedirectsDisabled() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        String intermediate = "https://github.com/download/mj-scanner.apk";
        String signed = "https://release-assets.githubusercontent.com/github-production-release-asset/file?token="
            + "a".repeat(2400);
        String[] expected = {GITHUB_URL, intermediate, signed};
        List<String> requested = new ArrayList<>();
        List<FakeConnection> responses = new ArrayList<>();
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), APK_SHA256, APK_BYTES.length,
            destination, new AtomicBoolean(), (read, total) -> {}, url -> {
                assertEquals(expected[requested.size()], url);
                requested.add(url);
                FakeConnection response = switch (requested.size()) {
                    case 1 -> redirect(url, "/download/mj-scanner.apk");
                    case 2 -> redirect(url, signed);
                    default -> apkResponse(url);
                };
                responses.add(response);
                return response;
            });

        assertEquals(UpdateChecker.DownloadStatus.SUCCESS, result.status());
        assertEquals(List.of(expected), requested);
        assertTrue(responses.stream().allMatch(response -> response.disconnected && !response.getInstanceFollowRedirects()));
    }

    @Test
    public void rejectsUntrustedRedirectWithoutOpeningIt() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        List<String> requested = new ArrayList<>();
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), APK_SHA256, APK_BYTES.length,
            destination, new AtomicBoolean(), (read, total) -> {}, url -> {
                requested.add(url);
                return redirect(url, "https://release-assets.githubusercontent.com.untrusted.example/file");
            });

        assertEquals(UpdateChecker.DownloadStatus.ERROR, result.status());
        assertEquals(List.of(GITHUB_URL), requested);
        assertFalse(destination.exists());
        assertFalse(partial(destination).exists());
    }

    @Test
    public void stopsAfterFiveRedirectHops() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        AtomicInteger calls = new AtomicInteger();
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), APK_SHA256, APK_BYTES.length,
            destination, new AtomicBoolean(), (read, total) -> {}, url ->
                redirect(url, "/hop/" + calls.incrementAndGet()));
        assertEquals(UpdateChecker.DownloadStatus.ERROR, result.status());
        assertEquals(6, calls.get());
    }

    @Test
    public void cancellationWhileStreamingCleansUpAndSkipsMirrors() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        AtomicBoolean cancelled = new AtomicBoolean();
        List<String> requested = new ArrayList<>();
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL, ARM64.downloadUrl()), APK_SHA256, 0,
            destination, cancelled, (read, total) -> {
                if (read > 0) {
                    assertTrue(partial(destination).isFile());
                    cancelled.set(true);
                }
            }, url -> {
                requested.add(url);
                return new FakeConnection(url, 200, null, -1, new ByteArrayInputStream(new byte[32 * 1024]));
            });

        assertEquals(UpdateChecker.DownloadStatus.CANCELLED, result.status());
        assertEquals(List.of(GITHUB_URL), requested);
        assertFalse(destination.exists());
        assertFalse(partial(destination).exists());
    }

    @Test
    public void rejectsOversizedContentLengthBeforeOpeningBody() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), "", 0, destination, new AtomicBoolean(),
            (read, total) -> {}, url -> new FakeConnection(url, 200, null, MAX_APK_BYTES + 1L, null));

        assertEquals(UpdateChecker.DownloadStatus.ERROR, result.status());
        assertTrue(result.errorMessage().contains("40 MB"));
        assertFalse(destination.exists());
        assertFalse(partial(destination).exists());
    }

    @Test
    public void enforcesSizeLimitEvenWithNoContentLength() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        InputStream oversized = new InputStream() {
            private int remaining = MAX_APK_BYTES + 1;

            @Override public int read() {
                throw new AssertionError("Downloader must read in chunks");
            }

            @Override public int read(byte[] buffer, int offset, int length) {
                if (remaining == 0) return -1;
                int count = Math.min(remaining, length);
                remaining -= count;
                return count;
            }
        };
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), "", 0, destination, new AtomicBoolean(),
            (read, total) -> {}, url -> new FakeConnection(url, 200, null, -1, oversized));

        assertEquals(UpdateChecker.DownloadStatus.ERROR, result.status());
        assertTrue(result.errorMessage().contains("40 MB"));
        assertFalse(destination.exists());
        assertFalse(partial(destination).exists());
    }

    @Test
    public void rejectsWrongManifestSizeEvenWithMatchingDigest() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        UpdateChecker.DownloadResult result = download(List.of(GITHUB_URL), APK_SHA256, APK_BYTES.length + 1,
            destination, new AtomicBoolean(), (read, total) -> {}, UpdateCheckerTest::apkResponse);
        assertEquals(UpdateChecker.DownloadStatus.ERROR, result.status());
        assertFalse(destination.exists());
        assertFalse(partial(destination).exists());
    }

    @Test
    public void recoversFromPrimaryFailureWithVerifiedMirrorDownload() throws IOException {
        File destination = new File(temp.getRoot(), "update.apk");
        List<String> candidates = UpdateChecker.candidateDownloadUrls(forAssetHash(APK_SHA256));
        List<String> requested = new ArrayList<>();
        UpdateChecker.DownloadResult result = download(candidates, APK_SHA256, APK_BYTES.length,
            destination, new AtomicBoolean(), (read, total) -> {}, url -> {
                requested.add(url);
                if (requested.size() == 1) throw new IOException("Primary unavailable");
                return apkResponse(url);
            });
        assertEquals(UpdateChecker.DownloadStatus.SUCCESS, result.status());
        assertEquals(candidates, requested);
        assertArrayEquals(APK_BYTES, Files.readAllBytes(destination.toPath()));
        assertFalse(partial(destination).exists());
    }

    private static UpdateChecker.Result forAssetHash(String hash) {
        return forAssetUrl(ARM64.downloadUrl(), hash);
    }

    private static UpdateChecker.Result forAssetUrl(String url, String hash) {
        UpdateChecker.Asset asset = new UpdateChecker.Asset(ARM64.name(), ARM64.size(), hash, url);
        UpdateChecker.Manifest manifest = new UpdateChecker.Manifest("v1.2.0", 19, "", UpdateChecker.WEBSITE_URL, List.of(asset));
        return UpdateChecker.evaluate(manifest, 18, new String[]{"arm64-v8a"});
    }

    private static File partial(File destination) {
        return new File(destination.getPath() + ".part");
    }

    private static UpdateChecker.DownloadResult download(List<String> urls, String hash, long size, File destination,
                                                         AtomicBoolean cancelled, UpdateChecker.ProgressListener progress,
                                                         UpdateChecker.ApkConnectionFactory connections) {
        return UpdateChecker.downloadApk(urls, hash, size, destination, "1.1.2", cancelled, progress, connections);
    }

    private static FakeConnection apkResponse(String url) throws IOException {
        return new FakeConnection(url, 200, null, APK_BYTES.length, new ByteArrayInputStream(APK_BYTES));
    }

    private static FakeConnection redirect(String from, String to) throws IOException {
        return new FakeConnection(from, 302, to, -1, null);
    }

    private static final class FakeConnection extends HttpURLConnection {
        private final int status;
        private final String location;
        private final long length;
        private final InputStream body;
        private boolean disconnected;

        FakeConnection(String url, int status, String location, long length, InputStream body) throws IOException {
            super(URI.create(url).toURL());
            this.status = status;
            this.location = location;
            this.length = length;
            this.body = body;
        }

        @Override public int getResponseCode() { return status; }
        @Override public String getHeaderField(String name) { return "Location".equals(name) ? location : null; }
        @Override public long getContentLengthLong() { return length; }
        @Override public InputStream getInputStream() {
            if (body == null) throw new AssertionError("Response body must not be opened");
            return body;
        }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
        @Override public void disconnect() { disconnected = true; }
    }
}
