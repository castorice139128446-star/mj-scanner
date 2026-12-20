package org.campusscan.preview;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import java.util.List;
import java.util.Set;
import org.campusscan.preview.ScanRecordStore.ScanRecord;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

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
}
