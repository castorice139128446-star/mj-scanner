package org.campusscan.preview;

import org.junit.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class UpdateCheckerTest {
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
}
