package org.campusscan.preview;

import android.content.Context;
import android.content.SharedPreferences;
import java.net.URI;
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
    static final int MAX_CUSTOM_NAME_CODE_POINTS = 24;
    private static final String KEY = "records_v1";
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cntrl}\\p{Cf}]");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT);
    private static final Comparator<ScanRecord> RECENT_FIRST =
        Comparator.comparingLong(ScanRecord::lastUsedAt).thenComparingInt(ScanRecord::useCount).reversed();

    enum Category { PANGGUAI, XIAOLIAN, UJING, OTHER }

    record ScanRecord(String id, Category category, String customName, String defaultName,
                      String rawCode, String codeSummary, long lastUsedAt, int useCount) {
        String displayName() {
            return customName.isEmpty() ? defaultName : customName;
        }

        boolean hasCustomName() {
            return !customName.isEmpty();
        }

        private ScanRecord withUsage(String name, int count) {
            return new ScanRecord(id, category, name, defaultName, rawCode, codeSummary, lastUsedAt, count);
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
        return new ScanRecord(category + ":" + code.canonical, category, "", name, trimmed, summary, nowMillis, 1);
    }

    private static ScanRecord otherDraft(String raw, long nowMillis) {
        URI uri = DeviceIntents.parseWebUrl(raw);
        String text = uri == null ? raw : uri.getHost() + uri.getRawPath();
        text = INVISIBLE.matcher(text).replaceAll("").trim();
        String name = uri == null ? snippet(text, 18) : snippet(uri.getHost(), 20);
        return new ScanRecord("OTHER:" + raw, Category.OTHER, "", name, raw, snippet(text, 36), nowMillis, 1);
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
        ScanRecord draft = buildDraft(raw, nowMillis);
        if (draft == null) return null;
        List<ScanRecord> updated = new ArrayList<>(listAll());
        for (int i = 0; i < updated.size(); i++) {
            ScanRecord existing = updated.get(i);
            if (existing.id().equals(draft.id())) {
                updated.remove(i);
                int count = existing.useCount();
                draft = draft.withUsage(existing.customName(), count == Integer.MAX_VALUE ? count : count + 1);
                break;
            }
        }
        updated.add(0, draft);
        sortAndLimit(updated);
        save(updated);
        return draft;
    }

    synchronized ScanRecord rename(String id, String newName) {
        List<ScanRecord> updated = new ArrayList<>(listAll());
        for (int i = 0; i < updated.size(); i++) {
            ScanRecord record = updated.get(i);
            if (record.id().equals(id)) {
                ScanRecord renamed = record.withUsage(sanitizeCustomName(newName), record.useCount());
                updated.set(i, renamed);
                save(updated);
                return renamed;
            }
        }
        return null;
    }

    synchronized boolean delete(String id) {
        List<ScanRecord> updated = new ArrayList<>(listAll());
        if (!updated.removeIf(record -> record.id().equals(id))) return false;
        save(updated);
        return true;
    }

    synchronized void clearAll() {
        save(Collections.emptyList());
    }

    private static void sortAndLimit(List<ScanRecord> items) {
        items.sort(RECENT_FIRST);
        for (int i = items.size() - 1; i >= 0 && items.size() > MAX_RECORDS; i--) {
            if (!items.get(i).hasCustomName()) items.remove(i);
        }
        if (items.size() > MAX_RECORDS) items.subList(MAX_RECORDS, items.size()).clear();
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
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null || !(item.opt("rawCode") instanceof String raw)
                    || !(item.opt("customName") instanceof String name)
                    || !(item.opt("useCount") instanceof Integer count) || count <= 0) continue;
            Object time = item.opt("lastUsedAt");
            if (!(time instanceof Long || time instanceof Integer)) continue;
            ScanRecord draft = buildDraft(raw, ((Number) time).longValue());
            if (draft != null && ids.add(draft.id())) {
                items.add(draft.withUsage(sanitizeCustomName(name), count));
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
                array.put(new JSONObject().put("rawCode", record.rawCode())
                    .put("customName", record.customName())
                    .put("lastUsedAt", record.lastUsedAt())
                    .put("useCount", record.useCount()));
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
