package org.campusscan.preview;

import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.campusscan.preview.ScanRecordStore.Category;
import org.campusscan.preview.ScanRecordStore.ScanRecord;

final class DeviceShortcutManager {
    static final String ACTION_LAUNCH_RECORD = "org.campusscan.preview.action.LAUNCH_RECORD";
    static final String EXTRA_SHORTCUT_ID = "shortcut_id";
    static final String ACTION_PIN_SUCCESS = "org.campusscan.preview.action.PIN_SHORTCUT_DONE";
    static final int MAX_DYNAMIC_SHORTCUTS = 3;
    private static final int MIUI_OP_INSTALL_SHORTCUT = 10017;
    private static final String MIUI_PERMISSION_EDITOR = "miui.intent.action.APP_PERM_EDITOR";
    static final ExecutorService SHORTCUT_EXECUTOR = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "device-shortcuts");
        worker.setDaemon(true);
        return worker;
    });
    private static final AtomicBoolean syncQueued = new AtomicBoolean();

    enum PinRequestStatus { REQUESTED, ALREADY_PINNED, PERMISSION_DENIED, UNSUPPORTED, FAILED }
    record PinDispatchResult(PinRequestStatus status, ScanRecord record) {}
    enum ShortcutPermissionState { ALLOWED, DENIED, UNKNOWN }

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

    static void syncDynamicShortcutsAsync(Context context, ScanRecordStore store) {
        Context appContext = context.getApplicationContext();
        if (!syncQueued.compareAndSet(false, true)) return;
        SHORTCUT_EXECUTOR.execute(() -> {
            // Changes made while this sync is running can queue one more pass.
            syncQueued.set(false);
            syncDynamicShortcuts(appContext, store);
        });
    }

    static void updateShortcutAsync(Context context, ScanRecord record) {
        Context appContext = context.getApplicationContext();
        SHORTCUT_EXECUTOR.execute(() -> updateShortcut(appContext, record));
    }

    static void disableShortcutsAsync(Context context, List<ScanRecord> removed) {
        if (removed == null || removed.isEmpty()) return;
        Context appContext = context.getApplicationContext();
        List<ScanRecord> copy = new ArrayList<>(removed);
        SHORTCUT_EXECUTOR.execute(() -> disableShortcuts(appContext, copy));
    }

    static void requestPinShortcutAsync(Context context, ScanRecordStore store, ScanRecord record,
                                        boolean withCallback, boolean forceRepin,
                                        Consumer<PinDispatchResult> onResult) {
        Context appContext = context.getApplicationContext();
        SHORTCUT_EXECUTOR.execute(() -> {
            PinDispatchResult result = requestPinShortcutWithResult(
                    appContext, store, record, withCallback, forceRepin);
            new Handler(Looper.getMainLooper()).post(() -> onResult.accept(result));
        });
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

    static boolean isAlreadyPinned(Context context, ScanRecord record) {
        if (record == null || record.shortcutId().isEmpty()) return false;
        try {
            for (ShortcutInfoCompat shortcut : ShortcutManagerCompat.getShortcuts(
                    context, ShortcutManagerCompat.FLAG_MATCH_PINNED)) {
                if (record.shortcutId().equals(shortcut.getId())) return true;
            }
        } catch (RuntimeException ignored) {
            // The platform's dedicated lookup may still be available.
        }
        // A promoted dynamic shortcut can be in the pinned list before its flag is visible.
        try {
            ShortcutManager manager = context.getSystemService(ShortcutManager.class);
            if (manager == null) return false;
            for (ShortcutInfo shortcut : manager.getPinnedShortcuts()) {
                if (record.shortcutId().equals(shortcut.getId())) return true;
            }
        } catch (RuntimeException ignored) {
            // A failed lookup shouldn't prevent the user from requesting a pin.
        }
        return false;
    }

    static boolean isXiaomiDevice(String manufacturer, String brand) {
        return isXiaomiBrand(manufacturer) || isXiaomiBrand(brand);
    }

    private static boolean isXiaomiBrand(String value) {
        return "xiaomi".equalsIgnoreCase(value) || "redmi".equalsIgnoreCase(value)
                || "poco".equalsIgnoreCase(value);
    }

    private static boolean denied(int mode) {
        return mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED;
    }

    static ShortcutPermissionState checkShortcutPermission(Context context) {
        AppOpsManager appOps;
        String pkg;
        try {
            appOps = context.getSystemService(AppOpsManager.class);
            if (appOps == null) return ShortcutPermissionState.UNKNOWN;
            pkg = context.getPackageName();
        } catch (RuntimeException unavailable) {
            return ShortcutPermissionState.UNKNOWN;
        }
        int uid = Process.myUid();
        try {
            int mode = appOps.unsafeCheckOpNoThrow("android:request_pin_shortcut", uid, pkg);
            if (denied(mode)) return ShortcutPermissionState.DENIED;
        } catch (RuntimeException ignored) {
            // Some ROMs don't register this operation name. Still try the MIUI check.
        }
        if (!isXiaomiDevice(Build.MANUFACTURER, Build.BRAND)) return ShortcutPermissionState.UNKNOWN;
        try {
            // This numeric operation is vendor-specific. Android may restrict the overload.
            int mode = (int) AppOpsManager.class
                    .getMethod("checkOpNoThrow", int.class, int.class, String.class)
                    .invoke(appOps, MIUI_OP_INSTALL_SHORTCUT, uid, pkg);
            if (mode == AppOpsManager.MODE_ALLOWED) return ShortcutPermissionState.ALLOWED;
            if (denied(mode)) return ShortcutPermissionState.DENIED;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Unknown permission state must leave the normal launcher request available.
        }
        return ShortcutPermissionState.UNKNOWN;
    }

    static PendingIntent buildPinCallback(Context context, String shortcutId) {
        Intent intent = new Intent(ACTION_PIN_SUCCESS)
                .setPackage(context.getPackageName())
                .putExtra(EXTRA_SHORTCUT_ID, shortcutId);
        return PendingIntent.getBroadcast(context, shortcutId.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static PinRequestStatus requestPinShortcut(Context context, ScanRecordStore store, ScanRecord record) {
        return requestPinShortcut(context, store, record, true);
    }

    static PinRequestStatus requestPinShortcut(Context context, ScanRecordStore store, ScanRecord record,
                                               boolean withCallback) {
        return requestPinShortcut(context, store, record, withCallback, false);
    }

    static PinRequestStatus requestPinShortcut(Context context, ScanRecordStore store, ScanRecord record,
                                               boolean withCallback, boolean forceRepin) {
        return requestPinShortcutWithResult(context, store, record, withCallback, forceRepin).status();
    }

    private static PinDispatchResult requestPinShortcutWithResult(Context context, ScanRecordStore store,
                                                                 ScanRecord record, boolean withCallback,
                                                                 boolean forceRepin) {
        if (record == null) return new PinDispatchResult(PinRequestStatus.FAILED, null);
        if (!isPinSupported(context)) return new PinDispatchResult(PinRequestStatus.UNSUPPORTED, record);
        ScanRecord updated = record;
        try {
            updated = store.ensureShortcutId(record.id());
            if (updated == null) return new PinDispatchResult(PinRequestStatus.FAILED, null);
            if (!forceRepin && isAlreadyPinned(context, updated)) {
                updateShortcut(context, updated);
                return new PinDispatchResult(PinRequestStatus.ALREADY_PINNED, updated);
            }
            if (checkShortcutPermission(context) == ShortcutPermissionState.DENIED) {
                return new PinDispatchResult(PinRequestStatus.PERMISSION_DENIED, updated);
            }
            IntentSender callback = withCallback
                    ? buildPinCallback(context, updated.shortcutId()).getIntentSender() : null;
            boolean accepted = ShortcutManagerCompat.requestPinShortcut(context, buildInfo(context, updated), callback);
            return new PinDispatchResult(accepted ? PinRequestStatus.REQUESTED : PinRequestStatus.FAILED, updated);
        } catch (RuntimeException ignored) {
            return new PinDispatchResult(PinRequestStatus.FAILED, updated);
        }
    }

    static List<Intent> buildPermissionSettingsIntents(Context context) {
        return buildPermissionSettingsIntents(context.getPackageName(),
                isXiaomiDevice(Build.MANUFACTURER, Build.BRAND));
    }

    static List<Intent> buildPermissionSettingsIntents(String packageName, boolean xiaomi) {
        List<Intent> intents = new ArrayList<>();
        if (xiaomi) {
            for (String editor : List.of("PermissionsEditorActivity", "AppPermissionsEditorActivity")) {
                intents.add(new Intent(MIUI_PERMISSION_EDITOR)
                        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions." + editor)
                        .putExtra("extra_pkgname", packageName));
            }
            intents.add(new Intent(MIUI_PERMISSION_EDITOR).putExtra("extra_pkgname", packageName));
        }
        intents.add(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)));
        return intents;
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
