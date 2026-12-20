package org.campusscan.preview;

import android.content.Context;
import android.content.SharedPreferences;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.campusscan.preview.ScanRecordStore.Category;
import org.campusscan.preview.ScanRecordStore.PinStatus;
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
        assertEquals(legacy, shoe.rawCode());
        assertEquals(legacy, buildDraft(legacy + "&session=private", 3).rawCode());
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

    @Test public void campusParametersAreRemovedBeforeWritingJson() throws Exception {
        String raw = SN + "&token=secret&session=private";
        ScanRecord saved = store.recordScan(raw);
        assertEquals(SN, saved.rawCode());
        String json = preferences.getString("records_v1", "");
        assertFalse(json.contains("token=secret"));
        assertFalse(json.contains("session=private"));
        assertEquals(SN, new JSONArray(json).getJSONObject(0).getString("rawCode"));
        assertEquals(saved, new ScanRecordStore(context).findByRaw(raw));
    }

    @Test public void rescanRefreshesTimeAndKeepsCanonicalCodeNameAndUsageAcrossReload() {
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
        assertEquals(SN, repeated.rawCode());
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

    @Test public void fiftyFirstScanReportsEvictedRecordWithItsShortcutId() {
        ScanRecord oldest = store.ensureShortcutId(store.recordScan(SN, 0).id());
        for (int i = 1; i < ScanRecordStore.MAX_RECORDS; i++) {
            assertTrue(store.recordScanWithOutcome("code" + i, i).evicted().isEmpty());
        }
        ScanRecordStore.RecordOutcome outcome = store.recordScanWithOutcome(XIAOLIAN, 51);
        assertEquals(List.of(oldest), outcome.evicted());
        assertThrows(UnsupportedOperationException.class, () -> outcome.evicted().clear());
        assertNull(store.findByShortcutId(oldest.shortcutId()));
        assertEquals(50, store.count());
        assertTrue(store.recordScanWithOutcome(XIAOLIAN, 52).evicted().isEmpty());
    }

    @Test public void fullNamedHistoryEvictsOnlyTheNewUnnamedScan() {
        for (int i = 0; i < 50; i++) {
            ScanRecord record = store.recordScan("code" + i, i);
            store.rename(record.id(), "设备" + i);
        }
        List<ScanRecord> before = store.listAll();
        ScanRecordStore.RecordOutcome outcome = store.recordScanWithOutcome("extra", 100);
        assertEquals(List.of(outcome.record()), outcome.evicted());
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

    @Test public void pinsHaveStableOrderAndResolveTiesByLastUse() {
        ScanRecord a = store.recordScan("a", 10);
        ScanRecord b = store.recordScan("b", 20);
        ScanRecord c = store.recordScan("c", 30);
        ScanRecord d = store.recordScan("d", 40);
        assertEquals(PinStatus.PINNED, store.togglePin(a.id(), 100).status());
        ScanRecord first = store.togglePin(b.id(), 50).record();
        ScanRecord second = store.togglePin(c.id(), 100).record();
        assertEquals(List.of(first, second, store.findByRaw("a")), store.listPinned());
        ScanRecord recent = store.recordScan("a", 500);
        assertEquals(List.of(first, recent, second, d), new ScanRecordStore(context).listAll());
        assertThrows(UnsupportedOperationException.class, () -> store.listPinned().clear());
    }

    @Test public void pinLimitDoesNotWriteAndUnpinFreesSlot() {
        assertEquals(PinStatus.NOT_FOUND, store.togglePin("missing").status());
        for (int i = 1; i <= 3; i++) store.togglePin(store.recordScan("p" + i, i).id(), i);
        ScanRecord fourth = store.recordScan("fourth", 10);
        String before = preferences.getString("records_v1", null);
        assertEquals(PinStatus.LIMIT_REACHED, store.togglePin(fourth.id()).status());
        assertEquals(before, preferences.getString("records_v1", null));
        ScanRecordStore.PinResult result = store.togglePin(store.findByRaw("p1").id());
        assertEquals(PinStatus.UNPINNED, result.status());
        assertFalse(result.record().pinned());
        assertEquals(0, result.record().pinnedAt());
        assertEquals(PinStatus.PINNED, store.togglePin(fourth.id()).status());
        assertEquals(3, new ScanRecordStore(context).listPinned().size());
    }

    @Test public void oldestUnnamedPinSurvivesEvictionAlongsideNamedRecord() {
        ScanRecord pin = store.togglePin(store.recordScan("old", 1).id(), 2).record();
        ScanRecord named = store.rename(store.recordScan(SN, 2).id(), "常用");
        for (int i = 3; i <= 60; i++) store.recordScan("other" + i, i);
        ScanRecordStore reloaded = new ScanRecordStore(context);
        assertEquals(50, reloaded.count());
        assertEquals(List.of(pin), reloaded.listPinned());
        assertEquals(named, reloaded.findByRaw(SN));
        assertNull(reloaded.findByRaw("other12"));
        assertNotNull(reloaded.findByRaw("other13"));
    }

    @Test public void legacyJsonMigratesWithDefaultsAndKeepsNameAndUsage() throws Exception {
        JSONObject old = new JSONObject().put("rawCode", SN).put("customName", "旧设备")
                .put("lastUsedAt", 42).put("useCount", 7);
        preferences.edit().putString("records_v1", new JSONArray().put(old).toString()).apply();
        ScanRecord previous = store.findByRaw(SN);
        assertFalse(previous.pinned());
        assertEquals(0L, previous.pinnedAt());
        assertEquals("", previous.shortcutId());
        ScanRecord current = store.recordScan(SN, 43);
        assertEquals("旧设备", current.displayName());
        assertEquals(8, current.useCount());
        JSONObject json = new JSONArray(preferences.getString("records_v1", "")).getJSONObject(0);
        assertFalse(json.getBoolean("pinned"));
        assertEquals(0L, json.getLong("pinnedAt"));
        assertFalse(json.has("shortcutId"));
        assertEquals(current, new ScanRecordStore(context).findById(previous.id()));
    }

    @Test public void reloadKeepsOnlyEarliestValidPinsEvenWhenAllRecordsAreNamed() throws Exception {
        JSONArray array = new JSONArray();
        for (int i = 0; i < 52; i++) {
            array.put(new JSONObject().put("rawCode", "item" + i).put("customName", "设备" + i)
                    .put("lastUsedAt", i).put("useCount", 1).put("pinned", i < 5)
                    .put("pinnedAt", i == 1 ? "bad" : i == 0 ? 1 : 100 - i));
        }
        preferences.edit().putString("records_v1", array.toString()).apply();
        assertEquals(50, store.count());
        assertEquals(List.of(store.findByRaw("item0"), store.findByRaw("item4"), store.findByRaw("item3")),
                store.listPinned());
        assertNull(store.findByRaw("item1"));
        assertNull(store.findByRaw("item2"));
    }

    @Test public void outcomeUsesCanonicalIdentityAndRescanKeepsAllMetadata() {
        assertNull(store.recordScanWithOutcome("  "));
        ScanRecordStore.RecordOutcome created = store.recordScanWithOutcome(SN);
        assertTrue(created.newlyCreated());
        String id = created.record().id();
        store.togglePin(id, 123);
        String shortcut = store.ensureShortcutId(id).shortcutId();
        store.rename(id, "东区");
        ScanRecordStore.RecordOutcome repeated = store.recordScanWithOutcome(SN + "&from=photo", 456);
        assertFalse(repeated.newlyCreated());
        ScanRecord record = new ScanRecordStore(context).findByRaw(SN);
        assertEquals(repeated.record(), record);
        assertEquals("东区", record.customName());
        assertTrue(record.isCampusDevice());
        assertTrue(record.pinned());
        assertEquals(123, record.pinnedAt());
        assertEquals(shortcut, record.shortcutId());
        assertEquals(2, record.useCount());
    }

    @Test public void shortcutIdsAreOpaqueUniqueStableAndNeverMatchEmptyInput() {
        assertNull(store.ensureShortcutId("missing"));
        ScanRecord first = store.recordScan(SN, 1);
        assertNull(store.findByShortcutId(""));
        assertNull(store.findByShortcutId(null));
        ScanRecord saved = store.ensureShortcutId(first.id());
        assertTrue(saved.shortcutId().matches("sc_[0-9a-f]{16}"));
        assertEquals(saved, store.ensureShortcutId(first.id()));
        String second = store.ensureShortcutId(store.recordScan(XIAOLIAN).id()).shortcutId();
        assertNotEquals(saved.shortcutId(), second);
        ScanRecordStore reloaded = new ScanRecordStore(context);
        assertEquals(saved, reloaded.findByShortcutId(saved.shortcutId()));
        assertNull(reloaded.findByShortcutId(SN));
        assertEquals(saved, reloaded.deleteAndReturn(saved.id()));
        assertNull(reloaded.findByShortcutId(saved.shortcutId()));
        assertNull(reloaded.deleteAndReturn(saved.id()));
        assertNotEquals(saved.shortcutId(), reloaded.ensureShortcutId(reloaded.recordScan(SN).id()).shortcutId());
    }

    @Test public void otherUjingExcludesCanonicalIdAndHonorsPinOrderAndLimit() {
        String prefix = "https://q.ujing.com.cn/ucqrc/index.html?cd=76040223090300114";
        ScanRecord old = store.togglePin(store.recordScan(prefix + "1", 1).id(), 10).record();
        ScanRecord next = store.recordScan(prefix + "2", 2);
        ScanRecord recent = store.recordScan(prefix + "3", 3);
        store.recordScan(prefix + "4", 4);
        store.recordScan(SN, 5);
        assertEquals(List.of(old, recent, next), store.listOtherUjing(prefix + "4&from=x", 8));
        assertEquals(List.of(old, recent), store.listOtherUjing(prefix + "4", 2));
        assertTrue(store.listOtherUjing(null, 0).isEmpty());
        assertEquals(4, store.listOtherUjing(null, 10).size());
    }

    @Test public void bulkRemovalReturnsSnapshotsIncludingShortcutIds() {
        ScanRecord device = store.ensureShortcutId(store.recordScan(SN, 1).id());
        ScanRecord other = store.recordScan("text", 2);
        store.togglePin(other.id(), 10);
        ScanRecord pinned = store.ensureShortcutId(other.id());
        ScanRecord web = store.recordScan("https://example.com/", 3);
        assertFalse(web.isCampusDevice());
        assertEquals(2, store.countNonCampus());
        assertEquals(List.of(pinned, web), store.deleteNonCampus());
        assertEquals(0, store.countNonCampus());
        assertTrue(store.deleteNonCampus().isEmpty());
        assertEquals(List.of(device), new ScanRecordStore(context).listAll());
        assertEquals(List.of(device), store.clearAllAndReturn());
        assertTrue(new ScanRecordStore(context).listAll().isEmpty());
    }

    @Test public void washerSuggestionsRankPinnedDevicesByRecencyBeforeTruncating() {
        String prefix = "https://q.ujing.com.cn/ucqrc/index.html?cd=76040223090300114";
        ScanRecord first = store.togglePin(store.recordScan(prefix + "1", 1).id(), 10).record();
        ScanRecord second = store.togglePin(store.recordScan(prefix + "2", 2).id(), 20).record();
        store.recordScan(prefix + "3", 3);
        assertEquals(List.of(first, second), store.listPinned());
        assertEquals(List.of(second), store.listOtherUjing(null, 1));
    }
}
