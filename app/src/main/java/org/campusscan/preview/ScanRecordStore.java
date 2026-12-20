package org.campusscan.preview;

import android.content.Context;
import android.content.SharedPreferences;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ScanRecordStore {
    static final int MAX_RECORDS = 50;
    static final int MAX_PINNED = 3;
    static final int MAX_CUSTOM_NAME_CODE_POINTS = 24;
    private static final String KEY = "records_v1";
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cntrl}\\p{Cf}]");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT);
    private static final Comparator<ScanRecord> RECENT_FIRST =
        Comparator.comparingLong(ScanRecord::lastUsedAt).thenComparingInt(ScanRecord::useCount).reversed();

    private static final Comparator<ScanRecord> DISPLAY_ORDER = (a, b) -> {
        if (a.pinned() != b.pinned()) return a.pinned() ? -1 : 1;
        if (!a.pinned()) return RECENT_FIRST.compare(a, b);
        int order = Long.compare(a.pinnedAt(), b.pinnedAt());
        return order != 0 ? order : Long.compare(b.lastUsedAt(), a.lastUsedAt());
    };
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern SHORTCUT_ID = Pattern.compile("sc_[0-9a-f]{16}");

    enum PinStatus { PINNED, UNPINNED, LIMIT_REACHED, NOT_FOUND }
    record PinResult(PinStatus status, ScanRecord record) {}
    record RecordOutcome(ScanRecord record, boolean newlyCreated, List<ScanRecord> evicted) {
        RecordOutcome {
            evicted = List.copyOf(evicted);
        }

        RecordOutcome(ScanRecord record, boolean newlyCreated) {
            this(record, newlyCreated, List.of());
        }
    }

    enum Category { PANGGUAI, XIAOLIAN, UJING, OTHER }

    record ScanRecord(String id, Category category, String customName, String defaultName,
                      String rawCode, String codeSummary, long lastUsedAt, int useCount,
                      boolean pinned, long pinnedAt, String shortcutId) {
        String displayName() {
            return customName.isEmpty() ? defaultName : customName;
        }

        boolean hasCustomName() {
            return !customName.isEmpty();
        }

        boolean isCampusDevice() {
            return category != Category.OTHER;
        }

        private ScanRecord withMetadata(String name, int count, boolean pin, long since, String shortcut) {
            return new ScanRecord(id, category, name, defaultName, rawCode, codeSummary,
                    lastUsedAt, count, pin, pin ? since : 0L, shortcut);
        }

        private ScanRecord withPin(boolean pin, long since) {
            return withMetadata(customName, useCount, pin, since, shortcutId);
        }
    }

    private final SharedPreferences preferences;
    private String cachedJson;
    private List<ScanRecord> records = Collections.emptyList();

    ScanRecordStore(Context context) {
        preferences = context.getSharedPreferences("mj_scan_records", Context.MODE_PRIVATE);
    }

    static ScanRecord buildDraft(String raw, long nowMillis) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 2048) return null;
        DeviceCode code;
        try {
            code = DeviceCode.parse(trimmed);
        } catch (IllegalArgumentException unsupported) {
            return otherDraft(trimmed, nowMillis);
        }
        Category category = Category.valueOf(code.service.name());
        String name = switch (code.service) {
            case PANGGUAI -> "胖乖设备 · " + tail4(code.id);
            case XIAOLIAN -> "智慧笑联 · " + code.id;
            case UJING -> "U净设备 · 尾号 " + tail4(code.id);
        };
        String summary = category == Category.XIAOLIAN ? code.id : code.key + " " + compactId(code.id);
        return new ScanRecord(category + ":" + code.canonical, category, "", name,
                code.canonical, summary, nowMillis, 1, false, 0L, "");
    }

    private static ScanRecord otherDraft(String raw, long nowMillis) {
        URI uri = DeviceIntents.parseWebUrl(raw);
        String text = uri == null ? raw : uri.getHost() + uri.getRawPath();
        text = INVISIBLE.matcher(text).replaceAll("").trim();
        String name = uri == null ? snippet(text, 18) : snippet(uri.getHost(), 20);
        return new ScanRecord("OTHER:" + raw, Category.OTHER, "", name, raw, snippet(text, 36), nowMillis, 1, false, 0L, "");
    }

    private static String tail4(String id) {
        return id.substring(id.length() - 4);
    }

    private static String compactId(String id) {
        return id.length() <= 12 ? id : id.substring(0, 6) + "…" + tail4(id);
    }

    private static String snippet(String text, int limit) {
        if (text.codePointCount(0, text.length()) <= limit) return text;
        return text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…";
    }

    static String sanitizeCustomName(String name) {
        if (name == null) return "";
        String visible = INVISIBLE.matcher(name).replaceAll(" ");
        String clean = SPACES.matcher(visible).replaceAll(" ").trim();
        if (clean.codePointCount(0, clean.length()) <= MAX_CUSTOM_NAME_CODE_POINTS) return clean;
        return clean.substring(0, clean.offsetByCodePoints(0, MAX_CUSTOM_NAME_CODE_POINTS)).trim();
    }

    static String formatRelativeTime(long timestampMillis, long nowMillis) {
        if (timestampMillis >= nowMillis) return "刚刚";
        long diff = nowMillis - timestampMillis;
        if (diff >= 0 && diff < 7 * 86_400_000L) {
            if (diff < 60_000L) return "刚刚";
            if (diff < 3_600_000L) return diff / 60_000L + " 分钟前";
            if (diff < 86_400_000L) return diff / 3_600_000L + " 小时前";
            return diff / 86_400_000L + " 天前";
        }
        return MONTH_DAY.format(Instant.ofEpochMilli(timestampMillis).atZone(ZoneId.systemDefault()));
    }

    synchronized List<ScanRecord> listAll() {
        String json;
        try {
            json = preferences.getString(KEY, "[]");
        } catch (ClassCastException invalidType) {
            json = "[]";
        }
        if (!json.equals(cachedJson)) {
            records = Collections.unmodifiableList(decode(json));
            cachedJson = json;
        }
        return records;
    }

    synchronized List<ScanRecord> listByCategory(Category category) {
        if (category == null) return listAll();
        List<ScanRecord> filtered = new ArrayList<>();
        for (ScanRecord record : listAll()) {
            if (record.category() == category) filtered.add(record);
        }
        return Collections.unmodifiableList(filtered);
    }

    synchronized int count() {
        return listAll().size();
    }

    synchronized ScanRecord recordScan(String raw) {
        return recordScan(raw, System.currentTimeMillis());
    }

    synchronized ScanRecord recordScan(String raw, long nowMillis) {
        RecordOutcome outcome = recordScanWithOutcome(raw, nowMillis);
        return outcome == null ? null : outcome.record();
    }

    synchronized RecordOutcome recordScanWithOutcome(String raw) {
        return recordScanWithOutcome(raw, System.currentTimeMillis());
    }

    synchronized RecordOutcome recordScanWithOutcome(String raw, long nowMillis) {
        ScanRecord draft = buildDraft(raw, nowMillis);
        if (draft == null) return null;
        ScanRecord existing = findById(draft.id());
        List<ScanRecord> updated = new ArrayList<>(listAll());
        if (existing != null) {
            updated.remove(existing);
            int count = existing.useCount();
            draft = draft.withMetadata(existing.customName(), count == Integer.MAX_VALUE ? count : count + 1,
                    existing.pinned(), existing.pinnedAt(), existing.shortcutId());
        }
        updated.add(0, draft);
        List<ScanRecord> evicted = sortAndLimit(updated);
        save(updated);
        return new RecordOutcome(draft, existing == null, evicted);
    }

    synchronized ScanRecord findById(String id) {
        for (ScanRecord record : listAll()) if (record.id().equals(id)) return record;
        return null;
    }

    synchronized ScanRecord findByRaw(String raw) {
        ScanRecord draft = buildDraft(raw, 0);
        return draft == null ? null : findById(draft.id());
    }

    synchronized ScanRecord findByShortcutId(String shortcutId) {
        if (shortcutId == null || shortcutId.isEmpty()) return null;
        for (ScanRecord record : listAll()) if (record.shortcutId().equals(shortcutId)) return record;
        return null;
    }

    synchronized List<ScanRecord> listPinned() {
        List<ScanRecord> all = listAll();
        int end = 0;
        while (end < all.size() && all.get(end).pinned()) end++;
        return all.subList(0, end);
    }

    synchronized List<ScanRecord> listOtherUjing(String excludeRaw, int limit) {
        if (limit <= 0) return List.of();
        ScanRecord exclude = buildDraft(excludeRaw, 0);
        List<ScanRecord> others = new ArrayList<>();
        for (ScanRecord record : listAll()) {
            if (record.category() != Category.UJING) continue;
            if (exclude != null && record.id().equals(exclude.id())) continue;
            others.add(record);
        }
        // Suggestions prioritize recent use within each group, independent of pin time.
        others.sort(Comparator.comparing(ScanRecord::pinned).reversed().thenComparing(RECENT_FIRST));
        return List.copyOf(others.subList(0, Math.min(limit, others.size())));
    }

    synchronized PinResult togglePin(String id) {
        return togglePin(id, System.currentTimeMillis());
    }

    synchronized PinResult togglePin(String id, long nowMillis) {
        ScanRecord record = findById(id);
        if (record == null) return new PinResult(PinStatus.NOT_FOUND, null);
        if (!record.pinned() && listPinned().size() >= MAX_PINNED) {
            return new PinResult(PinStatus.LIMIT_REACHED, record);
        }
        ScanRecord changed = replace(record, record.withPin(!record.pinned(), nowMillis));
        return new PinResult(changed.pinned() ? PinStatus.PINNED : PinStatus.UNPINNED, changed);
    }

    synchronized ScanRecord ensureShortcutId(String id) {
        ScanRecord record = findById(id);
        if (record == null || !record.shortcutId().isEmpty()) return record;
        String shortcut;
        do {
            shortcut = String.format(Locale.ROOT, "sc_%016x", RANDOM.nextLong());
        } while (findByShortcutId(shortcut) != null);
        return replace(record, record.withMetadata(record.customName(), record.useCount(),
                record.pinned(), record.pinnedAt(), shortcut));
    }

    synchronized ScanRecord rename(String id, String newName) {
        ScanRecord record = findById(id);
        if (record == null) return null;
        return replace(record, record.withMetadata(sanitizeCustomName(newName), record.useCount(),
                record.pinned(), record.pinnedAt(), record.shortcutId()));
    }

    private ScanRecord replace(ScanRecord previous, ScanRecord changed) {
        List<ScanRecord> updated = new ArrayList<>(listAll());
        updated.set(updated.indexOf(previous), changed);
        updated.sort(DISPLAY_ORDER);
        save(updated);
        return changed;
    }

    synchronized boolean delete(String id) {
        return deleteAndReturn(id) != null;
    }

    synchronized ScanRecord deleteAndReturn(String id) {
        ScanRecord record = findById(id);
        if (record == null) return null;
        List<ScanRecord> updated = new ArrayList<>(listAll());
        updated.remove(record);
        save(updated);
        return record;
    }

    synchronized int countNonCampus() {
        return listByCategory(Category.OTHER).size();
    }

    synchronized List<ScanRecord> deleteNonCampus() {
        List<ScanRecord> removed = listByCategory(Category.OTHER);
        if (!removed.isEmpty()) {
            List<ScanRecord> updated = new ArrayList<>(listAll());
            updated.removeIf(record -> !record.isCampusDevice());
            save(updated);
        }
        return removed;
    }

    synchronized void clearAll() {
        clearAllAndReturn();
    }

    synchronized List<ScanRecord> clearAllAndReturn() {
        List<ScanRecord> previous = listAll();
        save(Collections.emptyList());
        return previous;
    }

    private static List<ScanRecord> sortAndLimit(List<ScanRecord> items) {
        items.sort(DISPLAY_ORDER);
        // Repair excess pins from imported data before applying the eviction policy.
        if (items.size() > MAX_PINNED && items.get(MAX_PINNED).pinned()) {
            for (int i = MAX_PINNED; i < items.size() && items.get(i).pinned(); i++) {
                items.set(i, items.get(i).withPin(false, 0));
            }
            items.subList(MAX_PINNED, items.size()).sort(RECENT_FIRST);
        }
        if (items.size() <= MAX_RECORDS) return List.of();
        List<ScanRecord> evicted = new ArrayList<>();
        for (int i = items.size() - 1; i >= 0 && items.size() > MAX_RECORDS; i--) {
            ScanRecord record = items.get(i);
            if (!record.pinned() && !record.hasCustomName()) evicted.add(items.remove(i));
        }
        // At most MAX_PINNED records occupy the front, so the tail is always unpinned.
        while (items.size() > MAX_RECORDS) evicted.add(items.remove(items.size() - 1));
        return evicted;
    }

    private static List<ScanRecord> decode(String json) {
        JSONArray array;
        try {
            array = new JSONArray(json);
        } catch (JSONException malformed) {
            return Collections.emptyList();
        }
        List<ScanRecord> items = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> shortcuts = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null || !(item.opt("rawCode") instanceof String raw)
                    || !(item.opt("customName") instanceof String name)
                    || !(item.opt("useCount") instanceof Integer count) || count <= 0) continue;
            Object time = item.opt("lastUsedAt");
            if (!(time instanceof Long || time instanceof Integer)) continue;
            ScanRecord draft = buildDraft(raw, ((Number) time).longValue());
            if (draft != null && ids.add(draft.id())) {
                Object since = item.opt("pinnedAt");
                boolean pinned = Boolean.TRUE.equals(item.opt("pinned"))
                        && (since instanceof Integer || since instanceof Long) && ((Number) since).longValue() >= 0;
                String shortcut = item.optString("shortcutId", "");
                if (!SHORTCUT_ID.matcher(shortcut).matches() || !shortcuts.add(shortcut)) shortcut = "";
                items.add(draft.withMetadata(sanitizeCustomName(name), count, pinned,
                        pinned ? ((Number) since).longValue() : 0L, shortcut));
            }
        }
        sortAndLimit(items);
        return items;
    }

    private synchronized void save(List<ScanRecord> updated) {
        // Rebuild identity and display fields from the original scan on load.
        JSONArray array = new JSONArray();
        try {
            for (ScanRecord record : updated) {
                JSONObject item = new JSONObject().put("rawCode", record.rawCode())
                    .put("customName", record.customName())
                    .put("lastUsedAt", record.lastUsedAt())
                    .put("useCount", record.useCount())
                    .put("pinned", record.pinned())
                    .put("pinnedAt", record.pinnedAt());
                if (!record.shortcutId().isEmpty()) item.put("shortcutId", record.shortcutId());
                array.put(item);
            }
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        String json = array.toString();
        preferences.edit().putString(KEY, json).apply();
        cachedJson = json;
        records = Collections.unmodifiableList(updated);
    }
}
