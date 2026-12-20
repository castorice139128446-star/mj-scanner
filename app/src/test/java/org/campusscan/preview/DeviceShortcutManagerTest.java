package org.campusscan.preview;

import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.net.Uri;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.campusscan.preview.ScanRecordStore.ScanRecord;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAppOpsManager;
import org.robolectric.shadows.ShadowBuild;

import static org.campusscan.preview.DeviceShortcutManager.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class DeviceShortcutManagerTest {
    private static final String SN = "https://h5.qiekj.com/skip?SN=867369072153449";
    private static final String WASHER = "https://q.ujing.com.cn/ucqrc/index.html?cd=760402230903001145";
    private Context context;
    private ScanRecordStore store;
    private ShortcutManager launcher;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        store = new ScanRecordStore(context);
        store.clearAll();
        launcher = context.getSystemService(ShortcutManager.class);
        shadowOf(launcher).setMaxShortcutCountPerActivity(4);
    }

    @Test public void stablePriorityIsPinsThenCampusThenOther() {
        ScanRecord plain = store.recordScan("plain", 100);
        ScanRecord washer = store.recordScan(WASHER, 4);
        ScanRecord device = store.recordScan(SN, 3);
        ScanRecord pinned = store.togglePin(store.recordScan("pinned", 1).id(), 5).record();
        ScanRecord pinnedDevice = store.togglePin(store.recordScan(
                "https://www.xiaolianhb.com/ad/xn2099583", 2).id(), 6).record();
        List<ScanRecord> mixed = List.of(plain, washer, pinned, device, pinnedDevice);
        assertEquals(List.of(pinned, pinnedDevice, washer), selectDynamicCandidates(mixed, 3));
        assertEquals(List.of(pinned, pinnedDevice, washer, device, plain), selectDynamicCandidates(mixed, 8));
        assertTrue(selectDynamicCandidates(mixed, 0).isEmpty());
        assertTrue(selectDynamicCandidates(List.of(), 3).isEmpty());
    }

    @Test public void launchIsExplicitAndContainsOnlyOpaqueId() {
        ScanRecord saved = store.ensureShortcutId(store.recordScan(SN).id());
        Intent intent = buildLaunchIntent(context, saved.shortcutId());
        assertEquals(new ComponentName(context, MainActivity.class), intent.getComponent());
        assertEquals(ACTION_LAUNCH_RECORD, intent.getAction());
        assertEquals(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP, intent.getFlags());
        assertNull(intent.getData());
        assertEquals(Set.of(EXTRA_SHORTCUT_ID), intent.getExtras().keySet());
        assertEquals(saved.shortcutId(), intent.getStringExtra(EXTRA_SHORTCUT_ID));
        assertFalse(intent.toUri(0).contains(saved.rawCode()));
    }

    @Test public void syncRespectsLauncherLimitAndDisableRemovesDeletedEntry() {
        shadowOf(launcher).setMaxShortcutCountPerActivity(1);
        store.recordScan(SN, 1);
        store.recordScan("private-token", 2);
        syncDynamicShortcuts(context, store);
        assertEquals(1, launcher.getDynamicShortcuts().size());
        ShortcutInfo info = launcher.getDynamicShortcuts().get(0);
        ScanRecord saved = store.findByRaw(SN);
        assertEquals(saved.shortcutId(), info.getId());
        assertEquals(info.getId(), info.getIntent().getStringExtra(EXTRA_SHORTCUT_ID));
        assertTrue(store.findByRaw("private-token").shortcutId().isEmpty());
        updateShortcut(context, store.rename(saved.id(), "东区"));
        assertEquals("东区", launcher.getDynamicShortcuts().get(0).getShortLabel().toString());
        disableShortcuts(context, List.of(store.deleteAndReturn(saved.id())));
        assertTrue(launcher.getDynamicShortcuts().isEmpty());
        disableShortcuts(context, store.clearAllAndReturn());
        syncDynamicShortcuts(context, store);
        assertTrue(launcher.getDynamicShortcuts().isEmpty());
    }

    @Test public void syncCapsAtThreeAndDoesNotPublishTextAsLabel() {
        store.recordScan(SN, 1);
        store.recordScan(WASHER, 2);
        store.recordScan("older", 3);
        store.recordScan("private-token", 4);
        syncDynamicShortcuts(context, store);
        assertEquals(3, launcher.getDynamicShortcuts().size());
        assertTrue(store.findByRaw("older").shortcutId().isEmpty());
        for (ShortcutInfo info : launcher.getDynamicShortcuts()) {
            assertNotNull(store.findByShortcutId(info.getId()));
            assertFalse(info.getShortLabel().toString().contains("private-token"));
        }
    }

    private static void awaitShortcuts() throws Exception {
        SHORTCUT_EXECUTOR.submit(() -> {}).get(10, TimeUnit.SECONDS);
    }

    @Test public void syncBurstQueuesOnePassAndLaterChangesCanSyncAgain() throws Exception {
        store.recordScan(SN);
        CompletableFuture<Void> gate = new CompletableFuture<>();
        SHORTCUT_EXECUTOR.execute(gate::join);
        try {
            syncDynamicShortcutsAsync(context, store);
            // A redundant sync after this marker would publish the second device early.
            SHORTCUT_EXECUTOR.execute(() -> store.recordScan(WASHER));
            for (int i = 0; i < 20; i++) syncDynamicShortcutsAsync(context, store);
            assertTrue(store.findByRaw(SN).shortcutId().isEmpty());
        } finally {
            gate.complete(null);
        }
        awaitShortcuts();
        assertEquals(1, launcher.getDynamicShortcuts().size());
        assertEquals(store.findByRaw(SN).shortcutId(), launcher.getDynamicShortcuts().get(0).getId());
        assertTrue(store.findByRaw(WASHER).shortcutId().isEmpty());
        syncDynamicShortcutsAsync(context, store);
        awaitShortcuts();
        assertEquals(2, launcher.getDynamicShortcuts().size());
    }

    @Test public void asyncRenameAndDisableUseSnapshotOfRemovedRecords() throws Exception {
        ScanRecord saved = store.recordScan(SN);
        syncDynamicShortcutsAsync(context, store);
        awaitShortcuts();
        updateShortcutAsync(context, store.rename(saved.id(), "东区"));
        awaitShortcuts();
        assertEquals("东区", launcher.getDynamicShortcuts().get(0).getShortLabel().toString());
        List<ScanRecord> removed = new ArrayList<>(store.clearAllAndReturn());
        CompletableFuture<Void> gate = new CompletableFuture<>();
        SHORTCUT_EXECUTOR.execute(gate::join);
        try {
            disableShortcutsAsync(context, removed);
            removed.clear();
            assertEquals(1, launcher.getDynamicShortcuts().size());
        } finally {
            gate.complete(null);
        }
        awaitShortcuts();
        assertTrue(launcher.getDynamicShortcuts().isEmpty());
    }

    @Test public void forceRepinSendsAnotherLauncherRequestForExistingPin() {
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        ScanRecord original = store.recordScan(SN);
        assertEquals(PinRequestStatus.REQUESTED, requestPinShortcut(context, store, original));
        assertEquals(PinRequestStatus.ALREADY_PINNED, requestPinShortcut(context, store, original, true, false));
        assertEquals(1, pinCallbacks().size());
        assertEquals(PinRequestStatus.REQUESTED, requestPinShortcut(context, store, original, true, true));
        assertEquals(2, pinCallbacks().size());
        assertEquals(store.findByRaw(SN).shortcutId(), pinCallbacks().get(1).getStringExtra(EXTRA_SHORTCUT_ID));
    }

    @Test public void asyncPinPostsUpdatedRecordAndForcedRetryToMainThread() throws Exception {
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        ScanRecord original = store.recordScan(SN);
        List<PinDispatchResult> results = new ArrayList<>();
        for (boolean force : List.of(false, true)) {
            requestPinShortcutAsync(context, store, original, false, force, result -> {
                assertSame(Looper.getMainLooper().getThread(), Thread.currentThread());
                results.add(result);
            });
            awaitShortcuts();
            assertTrue(results.isEmpty());
            shadowOf(Looper.getMainLooper()).idle();
            ScanRecord updated = store.findByRaw(SN);
            assertFalse(updated.shortcutId().isEmpty());
            assertEquals(List.of(new PinDispatchResult(PinRequestStatus.REQUESTED, updated)), results);
            assertTrue(isAlreadyPinned(context, updated));
            assertTrue(pinCallbacks().isEmpty());
            results.clear();
        }
    }

    @Test public void pinReportsUnsupportedMissingAndAcceptedRequests() {
        ScanRecord record = store.recordScan(SN);
        shadowOf(launcher).setIsRequestPinShortcutSupported(false);
        assertFalse(isPinSupported(context));
        assertEquals(PinRequestStatus.UNSUPPORTED, requestPinShortcut(context, store, record));
        assertTrue(store.findByRaw(SN).shortcutId().isEmpty());
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        assertTrue(isPinSupported(context));
        assertEquals(PinRequestStatus.REQUESTED, requestPinShortcut(context, store, record));
        ScanRecord removed = store.deleteAndReturn(record.id());
        assertEquals(removed.shortcutId(), launcher.getPinnedShortcuts().get(0).getId());
        assertEquals(PinRequestStatus.FAILED, requestPinShortcut(context, store, record));
        disableShortcuts(context, List.of(removed));
    }

    @Test public void xiaomiDetectionUsesEitherFieldAndIgnoresCase() {
        for (String brand : List.of("XiaoMi", "REDMI", "pOcO")) {
            assertTrue(isXiaomiDevice(brand, null));
            assertTrue(isXiaomiDevice("Other", brand));
        }
        assertFalse(isXiaomiDevice("Google", "Pixel"));
        assertFalse(isXiaomiDevice("Samsung", "samsung"));
        assertFalse(isXiaomiDevice(null, null));
        assertFalse(isXiaomiDevice(null, "NotXiaomi"));
    }

    @Test public void xiaomiEditorsAreOrderedBeforeTheUniversalFallback() {
        String pkg = context.getPackageName();
        ShadowBuild.setBrand("Redmi");
        List<Intent> intents = buildPermissionSettingsIntents(context);
        assertEquals(4, intents.size());
        assertEquals(new ComponentName("com.miui.securitycenter",
                "com.miui.permcenter.permissions.PermissionsEditorActivity"), intents.get(0).getComponent());
        assertEquals(new ComponentName("com.miui.securitycenter",
                "com.miui.permcenter.permissions.AppPermissionsEditorActivity"), intents.get(1).getComponent());
        assertNull(intents.get(2).getComponent());
        for (Intent editor : intents.subList(0, 3)) {
            assertEquals("miui.intent.action.APP_PERM_EDITOR", editor.getAction());
            assertEquals(pkg, editor.getStringExtra("extra_pkgname"));
        }
        assertAppDetails(intents.get(3), pkg);
    }

    @Test public void otherManufacturersOnlyUseAppDetails() {
        List<Intent> intents = buildPermissionSettingsIntents("org.example.test", false);
        assertEquals(1, intents.size());
        assertAppDetails(intents.get(0), "org.example.test");
    }

    private static void assertAppDetails(Intent intent, String pkg) {
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.getAction());
        assertEquals(Uri.parse("package:" + pkg), intent.getData());
        assertNull(intent.getComponent());
    }

    @Test public void pinCallbackIsImmutablePackageScopedAndContainsOnlyTheOpaqueId() {
        String id = store.ensureShortcutId(store.recordScan(SN).id()).shortcutId();
        PendingIntent callback = buildPinCallback(context, id);
        assertTrue(callback.isImmutable());
        assertTrue(callback.isBroadcast());
        assertEquals(id.hashCode(), shadowOf(callback).getRequestCode());
        assertEquals(PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT,
                shadowOf(callback).getFlags());
        Intent intent = shadowOf(callback).getSavedIntent();
        assertEquals(ACTION_PIN_SUCCESS, intent.getAction());
        assertEquals(context.getPackageName(), intent.getPackage());
        assertEquals(Set.of(EXTRA_SHORTCUT_ID), intent.getExtras().keySet());
        assertEquals(id, intent.getStringExtra(EXTRA_SHORTCUT_ID));
        assertNull(intent.getData());
    }

    private static List<Intent> pinCallbacks() {
        return shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents().stream()
                .filter(intent -> ACTION_PIN_SUCCESS.equals(intent.getAction())).toList();
    }

    @Test public void firstRequestSendsSuccessAndRepeatUpdatesWithoutAnotherCallback() {
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        ScanRecord original = store.recordScan(SN);
        assertFalse(isAlreadyPinned(context, null));
        assertFalse(isAlreadyPinned(context, original));
        assertEquals(PinRequestStatus.REQUESTED, requestPinShortcut(context, store, original));
        ScanRecord saved = store.findByRaw(SN);
        assertTrue(isAlreadyPinned(context, saved));
        assertFalse(isAlreadyPinned(context, store.ensureShortcutId(store.recordScan(WASHER).id())));
        assertEquals(1, pinCallbacks().size());
        assertEquals(saved.shortcutId(), pinCallbacks().get(0).getStringExtra(EXTRA_SHORTCUT_ID));
        store.rename(saved.id(), "宿舍饮水机");
        // The sheet can still hold a snapshot from before the shortcut ID was assigned.
        assertEquals(PinRequestStatus.ALREADY_PINNED, requestPinShortcut(context, store, original));
        assertEquals(1, pinCallbacks().size());
        assertEquals(1, launcher.getPinnedShortcuts().size());
        assertEquals("宿舍饮水机", launcher.getPinnedShortcuts().get(0).getShortLabel().toString());
    }

    @Test public void dynamicOnlyIsNotPinnedAndCallbackCanBeDisabled() {
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        store.recordScan(SN);
        syncDynamicShortcuts(context, store);
        ScanRecord saved = store.findByRaw(SN);
        assertFalse(isAlreadyPinned(context, saved));
        assertEquals(PinRequestStatus.REQUESTED, requestPinShortcut(context, store, saved, false));
        assertTrue(pinCallbacks().isEmpty());
        assertEquals(saved.shortcutId(), launcher.getPinnedShortcuts().get(0).getId());
        assertTrue(isAlreadyPinned(context, saved));
        assertEquals(PinRequestStatus.ALREADY_PINNED, requestPinShortcut(context, store, saved));
        assertTrue(pinCallbacks().isEmpty());
    }

    @Test public void nullRecordFailsEvenWhenPinningIsUnsupported() {
        shadowOf(launcher).setIsRequestPinShortcutSupported(false);
        assertEquals(PinRequestStatus.FAILED, requestPinShortcut(context, store, null));
    }

    // Robolectric's standard Android image has no MIUI operation table.
    @Implements(AppOpsManager.class)
    public static class ShortcutAppOps extends ShadowAppOpsManager {
        Integer namedMode = AppOpsManager.MODE_ALLOWED;
        Integer miuiMode = AppOpsManager.MODE_DEFAULT;
        int miuiCalls;

        @Implementation
        @Override public int unsafeCheckOpNoThrow(String op, int uid, String pkg) {
            assertEquals("android:request_pin_shortcut", op);
            checkCaller(uid, pkg);
            if (namedMode == null) throw new IllegalArgumentException("Unknown operation");
            return namedMode;
        }

        @Implementation
        @Override public int checkOpNoThrow(int op, int uid, String pkg) {
            miuiCalls++;
            assertEquals(10017, op);
            checkCaller(uid, pkg);
            if (miuiMode == null) throw new SecurityException("Unavailable operation");
            return miuiMode;
        }

        private static void checkCaller(int uid, String pkg) {
            assertEquals(Process.myUid(), uid);
            assertEquals(RuntimeEnvironment.getApplication().getPackageName(), pkg);
        }
    }

    private ShortcutAppOps shortcutOps() {
        return (ShortcutAppOps) shadowOf(context.getSystemService(AppOpsManager.class));
    }

    @Test @Config(shadows = ShortcutAppOps.class)
    public void explicitNamedDenialStopsBeforeVendorCheckAndLauncher() {
        ShadowBuild.setManufacturer("Xiaomi");
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        ScanRecord record = store.recordScan(SN);
        ShortcutAppOps ops = shortcutOps();
        for (int mode : List.of(AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED)) {
            ops.namedMode = mode;
            assertEquals(PinRequestStatus.PERMISSION_DENIED, requestPinShortcut(context, store, record));
        }
        assertEquals(0, ops.miuiCalls);
        assertTrue(launcher.getPinnedShortcuts().isEmpty());
        assertTrue(pinCallbacks().isEmpty());
    }

    @Test @Config(shadows = ShortcutAppOps.class)
    public void miuiCanDenyAnAllowedNamedCheckOrAllowAnUnknownOne() {
        ShadowBuild.setBrand("POCO");
        ShortcutAppOps ops = shortcutOps();
        for (int mode : List.of(AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED)) {
            ops.miuiMode = mode;
            assertEquals(ShortcutPermissionState.DENIED, checkShortcutPermission(context));
        }
        ops.namedMode = null;
        ops.miuiMode = AppOpsManager.MODE_ALLOWED;
        assertEquals(ShortcutPermissionState.ALLOWED, checkShortcutPermission(context));
        assertEquals(3, ops.miuiCalls);
    }

    @Test @Config(shadows = ShortcutAppOps.class)
    public void restrictedMiuiCheckStillAllowsRequestsAndExistingPinsTakePriority() {
        ShadowBuild.setManufacturer("Xiaomi");
        shadowOf(launcher).setIsRequestPinShortcutSupported(true);
        ScanRecord record = store.recordScan(SN);
        ShortcutAppOps ops = shortcutOps();
        assertEquals(ShortcutPermissionState.UNKNOWN, checkShortcutPermission(context));
        ops.miuiMode = null;
        assertEquals(ShortcutPermissionState.UNKNOWN, checkShortcutPermission(context));
        assertEquals(PinRequestStatus.REQUESTED, requestPinShortcut(context, store, record));
        ops.namedMode = AppOpsManager.MODE_ERRORED;
        assertEquals(PinRequestStatus.ALREADY_PINNED, requestPinShortcut(context, store, record));
    }

    @Test @Config(shadows = ShortcutAppOps.class)
    public void otherManufacturersNeverQueryMiuiOperation() {
        ShadowBuild.setManufacturer("Google");
        ShadowBuild.setBrand("Pixel");
        ShortcutAppOps ops = shortcutOps();
        ops.miuiMode = AppOpsManager.MODE_ERRORED;
        assertEquals(ShortcutPermissionState.UNKNOWN, checkShortcutPermission(context));
        ops.namedMode = null;
        assertEquals(ShortcutPermissionState.UNKNOWN, checkShortcutPermission(context));
        assertEquals(0, ops.miuiCalls);
    }
}
