package org.campusscan.preview;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;
import java.util.ArrayList;
import java.util.List;
import org.campusscan.preview.ScanRecordStore.Category;
import org.campusscan.preview.ScanRecordStore.ScanRecord;

final class DeviceShortcutManager {
    static final String ACTION_LAUNCH_RECORD = "org.campusscan.preview.action.LAUNCH_RECORD";
    static final String EXTRA_SHORTCUT_ID = "shortcut_id";
    static final String ACTION_PIN_SUCCESS = "org.campusscan.preview.action.PIN_SHORTCUT_DONE";
    static final int MAX_DYNAMIC_SHORTCUTS = 3;

    enum PinRequestStatus { REQUESTED, UNSUPPORTED, FAILED }

    private DeviceShortcutManager() {}

    static List<ScanRecord> selectDynamicCandidates(List<ScanRecord> all, int maxCount) {
        if (maxCount <= 0 || all == null) return List.of();
        List<ScanRecord> selected = new ArrayList<>();
        // Preserve the store's display order within each priority group.
        for (int priority = 0; priority < 3; priority++) {
            for (ScanRecord record : all) {
                int group = record.pinned() ? 0 : record.isCampusDevice() ? 1 : 2;
                if (group != priority) continue;
                selected.add(record);
                if (selected.size() == maxCount) return selected;
            }
        }
        return selected;
    }

    static Intent buildLaunchIntent(Context context, String shortcutId) {
        return new Intent(context, MainActivity.class)
                .setAction(ACTION_LAUNCH_RECORD)
                .putExtra(EXTRA_SHORTCUT_ID, shortcutId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    static void syncDynamicShortcuts(Context context, ScanRecordStore store) {
        try {
            int limit = Math.min(MAX_DYNAMIC_SHORTCUTS,
                    Math.max(1, ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)));
            List<ShortcutInfoCompat> shortcuts = new ArrayList<>();
            for (ScanRecord candidate : selectDynamicCandidates(store.listAll(), limit)) {
                ScanRecord record = store.ensureShortcutId(candidate.id());
                if (record != null) shortcuts.add(buildInfo(context, record));
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts);
        } catch (RuntimeException ignored) {
            // The launcher may be unavailable or rate-limited. Keep local records usable.
        }
    }

    static boolean isPinSupported(Context context) {
        try {
            return ShortcutManagerCompat.isRequestPinShortcutSupported(context);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static PinRequestStatus requestPinShortcut(Context context, ScanRecordStore store, ScanRecord record) {
        if (!isPinSupported(context)) return PinRequestStatus.UNSUPPORTED;
        if (record == null) return PinRequestStatus.FAILED;
        try {
            ScanRecord updated = store.ensureShortcutId(record.id());
            if (updated == null) return PinRequestStatus.FAILED;
            return ShortcutManagerCompat.requestPinShortcut(context, buildInfo(context, updated), null)
                    ? PinRequestStatus.REQUESTED : PinRequestStatus.FAILED;
        } catch (RuntimeException ignored) {
            return PinRequestStatus.FAILED;
        }
    }

    static void updateShortcut(Context context, ScanRecord record) {
        if (record == null || record.shortcutId().isEmpty()) return;
        try {
            ShortcutManagerCompat.updateShortcuts(context, List.of(buildInfo(context, record)));
        } catch (RuntimeException ignored) {
            // Launcher updates are best effort.
        }
    }

    static void disableShortcuts(Context context, List<ScanRecord> removed) {
        if (removed == null) return;
        List<String> ids = new ArrayList<>();
        for (ScanRecord record : removed) {
            if (record != null && !record.shortcutId().isEmpty()) ids.add(record.shortcutId());
        }
        if (ids.isEmpty()) return;
        try {
            ShortcutManagerCompat.disableShortcuts(context, ids, "该设备记录已删除");
        } catch (RuntimeException ignored) {
            // Still attempt dynamic removal if the launcher rejects disabling pinned items.
        }
        try {
            ShortcutManagerCompat.removeDynamicShortcuts(context, ids);
        } catch (RuntimeException ignored) {
            // The next sync replaces the entire dynamic list.
        }
    }

    private static ShortcutInfoCompat buildInfo(Context context, ScanRecord record) {
        // An unnamed text record's default label may itself be a private token.
        String label = record.isCampusDevice() || record.hasCustomName() ? record.displayName() : "扫码记录";
        return new ShortcutInfoCompat.Builder(context, record.shortcutId())
                .setShortLabel(label)
                .setIcon(IconCompat.createWithAdaptiveBitmap(categoryIcon(record.category())))
                .setIntent(buildLaunchIntent(context, record.shortcutId()))
                .build();
    }

    private static Bitmap categoryIcon(Category category) {
        String mark = switch (category) {
            case PANGGUAI -> "胖";
            case XIAOLIAN -> "联";
            case UJING -> "U";
            case OTHER -> "码";
        };
        int color = switch (category) {
            case PANGGUAI -> 0xFF0369A1;
            case XIAOLIAN -> 0xFF4F46E5;
            case UJING -> 0xFF047857;
            case OTHER -> 0xFF2563EB;
        };
        Bitmap bitmap = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(color);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0x18FFFFFF);
        canvas.drawRoundRect(36, 36, 180, 180, 42, 42, paint);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(88);
        canvas.drawText(mark, 108, 108 - (paint.ascent() + paint.descent()) / 2, paint);
        return bitmap;
    }
}
