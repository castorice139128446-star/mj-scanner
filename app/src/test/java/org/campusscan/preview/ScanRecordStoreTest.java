package org.campusscan.preview;

import android.content.Context;
import android.content.SharedPreferences;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.campusscan.preview.ScanRecordStore.Category;
import org.campusscan.preview.ScanRecordStore.ScanRecord;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.campusscan.preview.ScanRecordStore.buildDraft;
import static org.campusscan.preview.ScanRecordStore.formatRelativeTime;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class ScanRecordStoreTest {
    private static final String PANGGUAI = "https://h5.qiekj.com/skip?";
    private static final String SN = PANGGUAI + "SN=867369072153449";
    private static final String XIAOLIAN = "https://www.xiaolianhb.com/ad/xn2099583";
    private Context context;
    private SharedPreferences preferences;
    private ScanRecordStore store;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        preferences = context.getSharedPreferences("mj_scan_records", Context.MODE_PRIVATE);
        preferences.edit().clear().apply();
        store = new ScanRecordStore(context);
    }

    @Test public void pangguaiUsesCanonicalIdentityAndCompactIdentifier() {
        String nqt = PANGGUAI + "NQT=11d03c1e-5bf5-4631-9fbf-c588033dbbde";
        ScanRecord record = buildDraft(nqt + "&from=photo", 100);
        assertEquals(Category.PANGGUAI, record.category());
        assertEquals("PANGGUAI:" + nqt, record.id());
        assertEquals("胖乖设备 · bbde", record.displayName());
        assertEquals("NQT 11d03c…bbde", record.codeSummary());
        ScanRecord sn = buildDraft(SN, 200);
        assertEquals("PANGGUAI:" + SN, sn.id());
        assertEquals("胖乖设备 · 3449", sn.defaultName());
        assertEquals("SN 867369…3449", sn.codeSummary());
    }

    @Test public void xiaolianKeepsFullDeviceNumber() {
        ScanRecord record = buildDraft(XIAOLIAN, 123);
        assertEquals(Category.XIAOLIAN, record.category());
        assertEquals("XIAOLIAN:" + XIAOLIAN, record.id());
        assertEquals("智慧笑联 · xn2099583", record.defaultName());
        assertEquals("xn2099583", record.codeSummary());
    }

    @Test public void ujingRecognizesBothStickerTypesIncludingLegacySpace() {
        String modern = "https://q.ujing.com.cn/ucqrc/index.html?cd=760402230903001145";
        String legacy = "http://app.littleswan.com/u_download.html?type=Ujing& uuid=0000000000000A0007555202301030297106";
        ScanRecord washer = buildDraft(modern, 1);
        assertEquals(Category.UJING, washer.category());
        assertEquals("UJING:" + modern, washer.id());
        assertEquals("U净设备 · 尾号 1145", washer.defaultName());
        assertEquals("cd 760402…1145", washer.codeSummary());
        ScanRecord shoe = buildDraft(legacy, 2);
        assertEquals(Category.UJING, shoe.category());
        assertEquals("UJING:" + legacy, shoe.id());
        assertEquals("U净设备 · 尾号 7106", shoe.defaultName());
        assertEquals("uuid 000000…7106", shoe.codeSummary());
    }

    @Test public void webSummaryOmitsQueryAndFragmentAndLimitsLongHostsAndPaths() {
        String url = "http://example.com/store?q=private#fragment";
        ScanRecord record = buildDraft(" " + url + " ", 10);
        assertEquals(Category.OTHER, record.category());
        assertEquals("OTHER:" + url, record.id());
        assertEquals(url, record.rawCode());
        assertEquals("example.com", record.defaultName());
        assertEquals("example.com/store", record.codeSummary());
        ScanRecord longUrl = buildDraft("https://very-long-host-name.example.com/" + "码".repeat(40), 2);
        assertEquals(20, longUrl.defaultName().length());
        assertEquals(36, longUrl.codeSummary().length());
    }

    @Test public void textKeepsOriginalCodeButStripsInvisibleCharactersFromDisplayOnly() {
        String text = "洗\n衣\u202e房\u0007一";
        ScanRecord record = buildDraft("\t" + text + " ", 1);
        assertEquals("OTHER:" + text, record.id());
        assertEquals(text, record.rawCode());
        assertEquals("洗衣房一", record.displayName());
        assertEquals("洗衣房一", record.codeSummary());
        ScanRecord emoji = buildDraft("😀".repeat(40), 2);
        assertEquals("😀".repeat(17) + "…", emoji.defaultName());
        assertEquals("😀".repeat(35) + "…", emoji.codeSummary());
    }

    @Test public void rejectsBlankAndOversizedTrimmedScans() {
        for (String raw : new String[]{null, "", " \t\n ", "x".repeat(2049)}) {
            assertNull(store.recordScan(raw));
        }
        assertEquals(0, store.count());
        assertNotNull(store.recordScan(" " + "x".repeat(2048) + " "));
        assertEquals(1, store.count());
    }

    @Test public void rescanRefreshesRawCodeAndTimeWhileKeepingNameAndUsageAcrossReload() {
        ScanRecord first = store.recordScan(SN, 100);
        assertEquals(1, first.useCount());
        store.rename(first.id(), "东区三号");
        store.recordScan(XIAOLIAN, 200);
        List<ScanRecord> before = store.listAll();
        String latest = SN + "&from=photo";
        ScanRecord repeated = store.recordScan(latest, 1_700_000_000_000L);
        assertEquals(first.id(), repeated.id());
        assertEquals("东区三号", repeated.displayName());
        assertEquals(2, repeated.useCount());
        assertEquals(1_700_000_000_000L, repeated.lastUsedAt());
        assertEquals(latest, repeated.rawCode());
        assertEquals(XIAOLIAN, before.get(0).rawCode());
        ScanRecordStore reloaded = new ScanRecordStore(context);
        assertEquals(2, reloaded.count());
        assertEquals(repeated, reloaded.listAll().get(0));
    }

    @Test public void renameCleansWhitespaceCapsCodePointsAndRevertsToDefault() {
        ScanRecord record = store.recordScan(SN, 1);
        assertNull(store.rename("missing", "name"));
        assertEquals("", ScanRecordStore.sanitizeCustomName(null));
        ScanRecord renamed = store.rename(record.id(), "  东区\t\n一楼\u200b\u3000洗衣机  ");
        assertTrue(renamed.hasCustomName());
        assertEquals("东区 一楼 洗衣机", renamed.displayName());
        assertEquals("😀".repeat(24), store.rename(record.id(), "😀".repeat(25)).customName());
        ScanRecord cleared = store.rename(record.id(), " \t\u200e ");
        assertFalse(cleared.hasCustomName());
        assertEquals(record.defaultName(), cleared.displayName());
        assertEquals(record, new ScanRecordStore(context).listAll().get(0));
    }

    @Test public void sortedSnapshotsAreImmutableAndFilterByCategory() {
        store.recordScan("first", 1);
        ScanRecord frequent = store.recordScan("first", 2);
        ScanRecord second = store.recordScan("second", 2);
        ScanRecord device = store.recordScan(SN, 3);
        assertEquals(List.of(device, frequent, second), store.listAll());
        assertEquals(store.listAll(), store.listByCategory(null));
        assertEquals(List.of(frequent, second), store.listByCategory(Category.OTHER));
        assertTrue(store.listByCategory(Category.UJING).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> store.listAll().clear());
        assertThrows(UnsupportedOperationException.class, () -> store.listByCategory(Category.OTHER).clear());
    }

    @Test public void deletionAndClearPersist() {
        ScanRecord device = store.recordScan(SN, 1);
        store.recordScan(XIAOLIAN, 2);
        assertTrue(store.delete(device.id()));
        assertFalse(store.delete(device.id()));
        assertEquals(1, new ScanRecordStore(context).count());
        store.clearAll();
        assertEquals(0, new ScanRecordStore(context).count());
    }

    @Test public void overflowPreservesOldNamedRecordsAndDropsOldestUnnamed() {
        ScanRecord oldest = store.recordScan(SN, 0);
        ScanRecord named = store.rename(oldest.id(), "常用");
        for (int i = 1; i <= 50; i++) store.recordScan("code" + i, i);
        List<ScanRecord> records = new ScanRecordStore(context).listAll();
        assertEquals(50, records.size());
        assertEquals(named, records.get(49));
        assertEquals("code2", records.get(48).rawCode());
        assertEquals("code50", records.get(0).rawCode());
    }

    @Test public void fullNamedHistoryEvictsOnlyTheNewUnnamedScan() {
        for (int i = 0; i < 50; i++) {
            ScanRecord record = store.recordScan("code" + i, i);
            store.rename(record.id(), "设备" + i);
        }
        List<ScanRecord> before = store.listAll();
        assertNotNull(store.recordScan("extra", 100));
        assertEquals(before, new ScanRecordStore(context).listAll());
    }

    @Test public void oversizedNamedHistoryFallsBackToEvictingOldestOverall() throws Exception {
        JSONArray array = new JSONArray();
        for (int i = 0; i <= 50; i++) {
            array.put(new JSONObject().put("rawCode", "code" + i).put("customName", "设备" + i)
                .put("lastUsedAt", i).put("useCount", 1));
        }
        preferences.edit().putString("records_v1", array.toString()).apply();
        assertEquals(50, store.count());
        assertEquals("设备50", store.listAll().get(0).displayName());
        assertEquals("设备1", store.listAll().get(49).displayName());
    }

    @Test public void malformedPreferencesRecoverWithoutBlockingNewWrites() {
        preferences.edit().putString("records_v1", "broken [").apply();
        assertTrue(store.listAll().isEmpty());
        preferences.edit().putInt("records_v1", 123).apply();
        assertEquals(0, store.count());
        store.recordScan(SN, 10);
        assertEquals(1, new ScanRecordStore(context).count());
    }

    @Test public void malformedEntriesAreSkippedIndividually() throws Exception {
        ScanRecord good = store.recordScan(SN, 1);
        JSONArray array = new JSONArray(preferences.getString("records_v1", ""));
        array.put(new JSONObject()).put(42).put("bad");
        array.put(new JSONObject().put("rawCode", "zero").put("customName", "")
            .put("lastUsedAt", 10).put("useCount", 0));
        array.put(new JSONObject().put("rawCode", "wrong type").put("customName", 3)
            .put("lastUsedAt", 10).put("useCount", 2));
        preferences.edit().putString("records_v1", array.toString()).apply();
        assertEquals(List.of(good), store.listAll());
    }

    @Test public void relativeTimeUsesLocalDateStartingAtSevenDays() {
        long then = LocalDate.of(2026, 12, 18).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        assertEquals("刚刚", formatRelativeTime(then, then - 1));
        assertEquals("刚刚", formatRelativeTime(then, then + 59_999));
        assertEquals("1 分钟前", formatRelativeTime(then, then + 60_000));
        assertEquals("59 分钟前", formatRelativeTime(then, then + 3_599_999));
        assertEquals("1 小时前", formatRelativeTime(then, then + 3_600_000));
        assertEquals("23 小时前", formatRelativeTime(then, then + 86_399_999));
        assertEquals("1 天前", formatRelativeTime(then, then + 86_400_000));
        assertEquals("6 天前", formatRelativeTime(then, then + 7 * 86_400_000L - 1));
        assertEquals("12-18", formatRelativeTime(then, then + 7 * 86_400_000L));
    }
}
