package org.campusscan.preview;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.Image;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.*;
import androidx.camera.core.Camera;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.content.IntentCompat;
import androidx.core.os.BundleCompat;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.*;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class MainActivity extends ComponentActivity {
    // Harmonized with laoda-site ("晨光浅色 / 午夜靛蓝" twin palette)
    private static final int BG = 0xFF090F1D;
    private static final int BG_ALT = 0xFF101A33;
    private static final int SURFACE = 0xEB121C32;
    private static final int SURFACE_SOLID = 0xFF131E35;
    private static final int SURFACE_ELEVATED = 0xFF1B2845;
    private static final int SURFACE_WELL = 0xFF0B1222;
    private static final int ACCENT = 0xFF3B7CF6;
    private static final int ACCENT_DEEP = 0xFF2563EB;
    private static final int ACCENT_GLOW = 0xFF60A5FA;
    private static final int ACCENT_LIGHT = 0xFF93C5FD;
    private static final int ACCENT_SOFT = 0x293B7CF6;
    private static final int OK = 0xFF10B981;
    private static final int OK_DEEP = 0xFF059669;
    private static final int OK_SOFT = 0x2610B981;
    private static final int AMBER = 0xFFF59E0B;
    private static final int AMBER_BRIGHT = 0xFFFBBF24;
    private static final int SKY_DOT = 0xFF38BDF8;
    private static final int INDIGO_DOT = 0xFF818CF8;
    private static final int DANGER = 0xFFF87171;
    private static final int DANGER_BG = 0xFF2B1822;
    private static final int DANGER_LINE = 0x55F87171;
    private static final int FG = 0xFFF8FAFC;
    private static final int FG_2 = 0xFFCBD5E1;
    private static final int MUTED = 0xFF94A3B8;
    private static final int LINE = 0xFF243352;
    private static final int LINE_STRONG = 0xFF334973;

    private static final String DEFAULT_FOCUS_HINT = "自动对焦 · 轻点对焦 · 双击缩放";
    private static final String DARK_FOCUS_HINT = "光线较暗，可点右下角开灯";
    private static final String FEEDBACK_URL = "https://laodakebiao.top/apps/mj-scanner/#askForm";
    private static final String UPDATE_PREFS = "mj_updates";
    private static final String KEY_IGNORED_VERSION = "ignored_version_code";
    private static final String KEY_INSTALL_PERMISSION_UPDATE = "install_permission_update";
    private static final String KEY_PENDING_PHOTO_URI = "pending_photo_uri";
    private static final String KEY_PENDING_PHOTO_ERROR = "pending_photo_error";
    private static final String KEY_MULTI_QR_VALUES = "multi_qr_values";
    private static final String KEY_SHORTCUT_GUIDE_RECORD_ID = "shortcut_guide_record_id";
    private static final String KEY_SHORTCUT_GUIDE_RETURNED = "shortcut_guide_returned";
    private static final String KEY_SHORTCUT_GUIDE_MODE = "shortcut_guide_mode";
    private static final String KEY_SHORTCUT_GUIDE_FORCE = "shortcut_guide_force";
    private static final String IN_APP_UPDATE_PREFIX = "mj-scanner-update-";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    // Share a queue across Activity recreation so cleanup and downloads cannot race.
    private static final Executor UPDATE_FILES = Executors.newSingleThreadExecutor();

    private enum Tone { IDLE, ACCENT, OK, WARN }
    private record ScanLayout(RectF box, int width, int height) {}

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService photoExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService ujingExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService updateExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean processing = new AtomicBoolean(false);
    private final BarcodeScanner scanner = BarcodeScanning.getClient(
        new BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build());
    private final ScanGate gate = new ScanGate();
    private volatile FrameLuma.DarkDetector darkDetector = new FrameLuma.DarkDetector();

    private FrameLayout rootView;
    private PreviewView preview;
    private FinderView finder;
    private FocusView focusView;
    private LinearLayout scanHintRow;
    private TextView status, focusHint, zoomPill;
    private View statusDot;
    private IconButton cameraButton;
    private DockTile recordsTile, torchTile;
    private LinearLayout pinnedBar, quickTagBar, ujingBusyBar, recovery, ujingChip;
    private TextView ujingChipText;
    private View ujingChipDot;
    private LinearLayout updateBadge;
    private TextView updateBadgeText;
    private View updateBadgeDot;

    private Camera camera;
    private ProcessCameraProvider provider;
    private UseCase boundPreview, boundAnalysis;
    private volatile ScanLayout scanLayout;
    private DeviceCode recoveryCode;
    private String recoveryRaw;
    private DeviceCode busyUjingCode;
    private String busyUjingRaw;
    private String returnNotice;
    private UjingAuthStore ujingAuth;
    // A queued shortcut task can outlive its Activity. Keep all writes on one store lock.
    private static ScanRecordStore recordStore;
    private SharedPreferences updatePrefs;
    private AlertDialog ujingDialog, otherQrDialog, multiQrDialog, renameDialog, deleteRecordDialog,
        clearRecordsDialog, qrShareDialog, shortcutPermissionDialog, feedbackDialog;
    private RecordsSheet recordsSheet;
    private UpdateDownloadDialog updateDialog;
    private UjingLoginForm ujingForm;
    private UpdateChecker.Result pendingUpdate;
    private boolean updateChecking;
    private boolean captchaInFlight;
    private long captchaReadyAt;
    private volatile boolean paused, foreground, hasFlashUnit, darkEnvironment;
    private volatile boolean torch;
    private boolean starting, returningFromTarget, askedPermission;
    private volatile int photoGeneration;
    private Uri activePhotoUri;
    private Runnable deferredPhotoResult;
    private String activePhotoReadError;
    private ArrayList<String> activeMultiQrValues;
    private String pendingQuickTagRecordId;
    private String pendingShortcutId;
    private int pinRequestGeneration;
    private String dispatchingPinRecordId;
    private String pendingPinShortcutId;
    private boolean pendingForceRepin;
    private boolean pinLeftForeground;
    private boolean pinFromRecordsSheet;
    private String shortcutGuideRecordId;
    private String shortcutGuideMode;
    private boolean shortcutGuideForce;
    private boolean shortcutGuideReturnedFromSettings;
    private TextView shortcutGuideMessage;
    private Button shortcutGuidePrimary;
    private Runnable shortcutGuideRetry;
    private boolean pinReceiverRegistered;
    private int statusRevision;
    private boolean ignoreTapForScale;
    private boolean focusHintBusy;
    private int focusGeneration;
    private int bottomSystemInset;
    private int currentVersionCode = 24;
    private String currentVersionName = "1.3.2";

    private final BroadcastReceiver pinSuccessReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isDestroyed() || isFinishing() || intent == null) return;
            String id = intent.getStringExtra(DeviceShortcutManager.EXTRA_SHORTCUT_ID);
            if (id == null || id.isEmpty()) return;
            // A launcher can send its broadcast before the worker posts REQUESTED.
            if (!id.equals(pendingPinShortcutId)) {
                if (dispatchingPinRecordId == null) return;
                ScanRecordStore.ScanRecord pinned = recordStore.findByShortcutId(id);
                if (pinned == null || !dispatchingPinRecordId.equals(pinned.id())) return;
            }
            finishShortcutPin(id);
        }
    };

    private final ActivityResultLauncher<Intent> shortcutPermissionLauncher = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), ignored -> {
            shortcutGuideReturnedFromSettings = true;
            applyShortcutGuideReturnedState();
        });

    private final ActivityResultLauncher<Intent> installPermissionLauncher = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), ignored -> {
            if (updateDialog != null && updateDialog.waitingForPermission) {
                updateDialog.onPermissionReturned();
            }
        });

    private final ActivityResultLauncher<String> permission = registerForActivityResult(
        new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) {
                startCamera();
            } else {
                setStatus("相机权限未开启，也可以从相册识别", Tone.WARN);
                cameraButton.setLabel("开启相机权限");
                setFocusHint("轻点上方按钮，允许使用相机", Tone.IDLE);
            }
        });

    private final ActivityResultLauncher<String[]> photo = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null) {
                resumeScanning();
                return;
            }
            scanPhoto(uri, "图片无法读取，请换一张照片");
        });

    private final ActivityResultLauncher<PickVisualMediaRequest> visualMedia = registerForActivityResult(
        new ActivityResultContracts.PickVisualMedia(), uri -> {
            if (uri == null) {
                resumeScanning();
                return;
            }
            scanPhoto(uri, "图片无法读取，请换一张照片");
        });

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        askedPermission = state != null && state.getBoolean("askedCamera");
        captchaReadyAt = state == null ? 0 : state.getLong("captchaReadyAt");
        ujingAuth = new UjingAuthStore(this);
        if (recordStore == null) recordStore = new ScanRecordStore(getApplicationContext());
        updatePrefs = getSharedPreferences(UPDATE_PREFS, MODE_PRIVATE);
        loadPackageVersion();
        File updatesDir = new File(getCacheDir(), "updates");
        int installedVersion = currentVersionCode;
        UPDATE_FILES.execute(() -> clearStaleUpdates(updatesDir, installedVersion));

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);

        buildUi();
        ContextCompat.registerReceiver(this, pinSuccessReceiver,
            new IntentFilter(DeviceShortcutManager.ACTION_PIN_SUCCESS), ContextCompat.RECEIVER_NOT_EXPORTED);
        pinReceiverRegistered = true;
        boolean restoredBlockingFlow = false;
        if (state != null) {
            UpdateChecker.Result awaitingPermission = BundleCompat.getSerializable(
                state, KEY_INSTALL_PERMISSION_UPDATE, UpdateChecker.Result.class);
            if (awaitingPermission != null && awaitingPermission.latestVersionCode() > currentVersionCode) {
                pendingUpdate = awaitingPermission;
                refreshUpdateBadge(false);
                showUpdateDialog(awaitingPermission);
                if (updateDialog != null) updateDialog.showPermissionPrompt();
                restoredBlockingFlow = true;
            }
            ArrayList<String> savedMulti = state.getStringArrayList(KEY_MULTI_QR_VALUES);
            String savedPhoto = state.getString(KEY_PENDING_PHOTO_URI);
            String savedGuideRecordId = state.getString(KEY_SHORTCUT_GUIDE_RECORD_ID);
            boolean savedGuideReturned = state.getBoolean(KEY_SHORTCUT_GUIDE_RETURNED);
            if (!restoredBlockingFlow && savedMulti != null && savedMulti.size() > 1) {
                showMultiQrPicker(savedMulti);
                restoredBlockingFlow = true;
            } else if (!restoredBlockingFlow && savedPhoto != null && !savedPhoto.isEmpty()) {
                String savedError = state.getString(KEY_PENDING_PHOTO_ERROR, "图片无法读取，请重新选择照片");
                scanPhoto(Uri.parse(savedPhoto), savedError);
                restoredBlockingFlow = true;
            } else if (!restoredBlockingFlow && savedGuideRecordId != null && !savedGuideRecordId.isEmpty()) {
                ScanRecordStore.ScanRecord rec = recordStore.findById(savedGuideRecordId);
                if (rec != null) {
                    String mode = state.getString(KEY_SHORTCUT_GUIDE_MODE, "permission");
                    if ("pinned".equals(mode)) {
                        showAlreadyPinnedDialog(rec);
                    } else {
                        showShortcutPermissionDialog(rec, "unsupported".equals(mode),
                            state.getBoolean(KEY_SHORTCUT_GUIDE_FORCE));
                    }
                    if (savedGuideReturned && "permission".equals(mode)) {
                        shortcutGuideReturnedFromSettings = true;
                        applyShortcutGuideReturnedState();
                    }
                    restoredBlockingFlow = true;
                }
            }
        }
        boolean handledDirectLaunch = state == null && handleLaunchIntent(getIntent());
        if (!handledDirectLaunch && !restoredBlockingFlow
                && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        }
        DeviceShortcutManager.syncDynamicShortcutsAsync(this, recordStore);
        if (!handledDirectLaunch && !restoredBlockingFlow) checkForUpdates(false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    private boolean handleLaunchIntent(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (DeviceShortcutManager.ACTION_LAUNCH_RECORD.equals(action)) {
            String shortcutId = intent.getStringExtra(DeviceShortcutManager.EXTRA_SHORTCUT_ID);
            intent.setAction(Intent.ACTION_MAIN);
            intent.removeExtra(DeviceShortcutManager.EXTRA_SHORTCUT_ID);
            if (shortcutId == null || shortcutId.isEmpty()) return false;
            prepareDirectLaunch();
            // onNewIntent is followed by onResume. Route there so that the initial
            // resume isn't mistaken for a return from the target app.
            pendingShortcutId = shortcutId;
            return true;
        }
        if (Intent.ACTION_SEND.equals(action)) {
            String type = intent.getType();
            if (type == null || !type.startsWith("image/")) return false;
            Uri uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri.class);
            if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
                uri = intent.getClipData().getItemAt(0).getUri();
            }
            // Consume once so configuration changes never re-trigger the same shared image.
            intent.setAction(Intent.ACTION_MAIN);
            intent.removeExtra(Intent.EXTRA_STREAM);
            intent.setClipData(null);
            if (uri == null) return false;
            prepareDirectLaunch();
            scanPhoto(uri, "分享的图片无法读取，请重试");
            return true;
        }
        return false;
    }

    private void prepareDirectLaunch() {
        ++photoGeneration;
        deferredPhotoResult = null;
        activePhotoUri = null;
        activePhotoReadError = null;
        activeMultiQrValues = null;
        paused = true;
        pendingShortcutId = null;
        pendingQuickTagRecordId = null;
        returningFromTarget = false;
        returnNotice = null;
        recoveryCode = null;
        recoveryRaw = null;
        recovery.setVisibility(View.GONE);
        hideInlineBanners();
        dismissBlockingDialogs();
        if (updateDialog != null) {
            updateDialog.cancelDownload();
            updateDialog.dialog.dismiss();
            updateDialog = null;
        }
    }

    private void dismissBlockingDialogs() {
        // Dismiss callbacks are posted. They must not resume live scanning over the next request.
        invalidatePinRequest();
        if (recordsSheet != null) recordsSheet.dismiss();
        recordsSheet = null;
        if (otherQrDialog != null) otherQrDialog.dismiss();
        otherQrDialog = null;
        if (multiQrDialog != null) multiQrDialog.dismiss();
        multiQrDialog = null;
        activeMultiQrValues = null;
        if (ujingDialog != null) ujingDialog.dismiss();
        ujingDialog = null;
        if (ujingForm != null) ujingForm.cancelTimer();
        ujingForm = null;
        if (renameDialog != null) renameDialog.dismiss();
        renameDialog = null;
        if (deleteRecordDialog != null) deleteRecordDialog.dismiss();
        if (clearRecordsDialog != null) clearRecordsDialog.dismiss();
        if (qrShareDialog != null) qrShareDialog.dismiss();
        qrShareDialog = null;
        if (shortcutPermissionDialog != null) shortcutPermissionDialog.dismiss();
        shortcutPermissionDialog = null;
        shortcutGuideRecordId = null;
        shortcutGuideReturnedFromSettings = false;
        shortcutGuideMessage = null;
        shortcutGuidePrimary = null;
        shortcutGuideRetry = null;
        if (feedbackDialog != null) feedbackDialog.dismiss();
        feedbackDialog = null;
    }

    private void resumeScanning() {
        paused = false;
        ensureCameraStarted();
    }

    private void ensureCameraStarted() {
        if (isDestroyed() || isFinishing() || camera != null || starting || preview == null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        }
    }

    private boolean hasBlockingModal() {
        return ujingDialog != null || otherQrDialog != null || multiQrDialog != null
            || recordsSheet != null || renameDialog != null || shortcutPermissionDialog != null
            || updateDialog != null || feedbackDialog != null;
    }

    private void loadPackageVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            currentVersionCode = (int) info.getLongVersionCode();
            if (info.versionName != null && !info.versionName.trim().isEmpty()) {
                currentVersionName = info.versionName.trim();
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // Use the bundled version defaults.
        }
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[]{BG, BG_ALT, BG}));
        setContentView(root);

        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        preview.setContentDescription("相机取景画面，轻点可对焦，双击或双指可缩放");
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        finder = new FinderView(this);
        root.addView(finder, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout safe = new LinearLayout(this);
        safe.setOrientation(LinearLayout.VERTICAL);
        root.addView(safe, new FrameLayout.LayoutParams(-1, -1));
        safe.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bottomSystemInset = bars.bottom;
            safe.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        // ── 顶部信息栏 ──────────────────────────────────────────────
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(20), dp(16));
        header.setBackground(null);
        safe.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.app_icon_art);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setBackground(shape(ACCENT, 13, 0x5560A5FA));
        icon.setClipToOutline(true);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(42), dp(42));
        iconParams.rightMargin = dp(12);
        header.addView(icon, iconParams);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

        TextView title = text("mj扫码器", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setLetterSpacing(-0.02f);
        titleCol.addView(title);

        TextView subtitle = text("扫一扫，连接校园日常", 12, MUTED);
        subtitle.setPadding(0, dp(2), 0, 0);
        titleCol.addView(subtitle);

        // 右上角版本与更新检测胶囊
        updateBadge = new LinearLayout(this);
        updateBadge.setOrientation(LinearLayout.HORIZONTAL);
        updateBadge.setGravity(Gravity.CENTER_VERTICAL);
        updateBadge.setPadding(dp(11), dp(7), dp(12), dp(7));
        updateBadge.setContentDescription("检查应用更新");
        updateBadgeDot = dotView(7, OK);
        LinearLayout.LayoutParams uDotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        uDotLp.rightMargin = dp(6);
        updateBadge.addView(updateBadgeDot, uDotLp);
        updateBadgeText = text("v" + currentVersionName, 11.5f, FG_2);
        updateBadgeText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        updateBadge.addView(updateBadgeText);
        updateBadge.setOnClickListener(v -> onUpdateBadgeClick());
        refreshUpdateBadge(false);
        header.addView(updateBadge, new LinearLayout.LayoutParams(-2, -2));

        // ── 中央取景区 ─────────────────────────────────────────────
        FrameLayout scanArea = new FrameLayout(this);
        safe.addView(scanArea, new LinearLayout.LayoutParams(-1, 0, 1));

        cameraButton = new IconButton("开启相机", R.drawable.ic_camera, FG,
            gradientButtonBg(ACCENT, ACCENT_DEEP, 0x44FFFFFF));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
            dp(168), dp(52), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        scanArea.addView(cameraButton, cp);
        cameraButton.setOnClickListener(v -> requestCamera());

        // 取景框下方：提示胶囊 + 单手一键 1×/2× 变焦胶囊
        scanHintRow = new LinearLayout(this);
        scanHintRow.setOrientation(LinearLayout.HORIZONTAL);
        scanHintRow.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams fh = new FrameLayout.LayoutParams(
            -2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fh.setMargins(dp(16), 0, dp(16), 0);
        scanArea.addView(scanHintRow, fh);

        focusHint = text("允许相机权限，开始扫码", 11.5f, FG_2);
        focusHint.setGravity(Gravity.CENTER);
        focusHint.setPadding(dp(13), dp(6), dp(13), dp(6));
        focusHint.setSingleLine(true);
        focusHint.setEllipsize(TextUtils.TruncateAt.END);
        focusHint.setBackground(shape(0xB80B1222, 999, 0x3394A3B8));
        scanHintRow.addView(focusHint, new LinearLayout.LayoutParams(-2, -2));

        zoomPill = text("1×", 11.5f, ACCENT_LIGHT);
        zoomPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        zoomPill.setGravity(Gravity.CENTER);
        zoomPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomPill.setMinWidth(dp(44));
        zoomPill.setBackground(ripplePill(0xCC14213B, 0x663B7CF6));
        zoomPill.setContentDescription("单手切换缩放倍率");
        zoomPill.setVisibility(View.GONE);
        zoomPill.setOnClickListener(v -> toggleQuickZoom());
        LinearLayout.LayoutParams zp = new LinearLayout.LayoutParams(-2, -2);
        zp.leftMargin = dp(8);
        scanHintRow.addView(zoomPill, zp);

        scanArea.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int top = safe.getTop() + t;
            finder.setScanBounds(safe.getLeft() + l, top, safe.getLeft() + r, safe.getTop() + b);
            if (finder.box.isEmpty()) {
                scanLayout = null;
                return;
            }
            scanLayout = new ScanLayout(new RectF(finder.box), preview.getWidth(), preview.getHeight());
            setScanControlTop(scanHintRow, Math.round(finder.box.bottom - top) + dp(14));
            setScanControlTop(cameraButton, Math.round(finder.box.centerY() - top) - dp(26));
        });

        // ── 底部悬浮控制卡片 ────────────────────────────────────────
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(14), dp(17), dp(14), dp(14));
        card.setBackground(shape(SURFACE, 28, 0xFF283A5C));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.setMargins(dp(16), dp(6), dp(16), 0);
        safe.addView(card, cardParams);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER);
        statusRow.setPadding(dp(6), 0, dp(6), 0);
        statusDot = dotView(8, ACCENT_GLOW);
        LinearLayout.LayoutParams sDotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        sDotLp.rightMargin = dp(8);
        statusRow.addView(statusDot, sDotLp);
        status = text("对准二维码开始识别", 14.5f, FG);
        status.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        status.setGravity(Gravity.CENTER);
        statusRow.addView(status, new LinearLayout.LayoutParams(-2, -2));
        card.addView(statusRow, new LinearLayout.LayoutParams(-1, -2));

        // 校园服务快捷芯片条（三个芯片均可点击）
        LinearLayout providers = new LinearLayout(this);
        providers.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.setMargins(0, dp(12), 0, dp(14));
        card.addView(providers, pp);

        LinearLayout pangguaiChip = serviceChip("胖乖生活 ›", SKY_DOT, "打开胖乖生活");
        pangguaiChip.setOnClickListener(v -> openPangguaiShortcut());
        providers.addView(pangguaiChip, chipMargins());

        LinearLayout xiaolianChip = serviceChip("智慧笑联 ›", INDIGO_DOT, "打开智慧笑联");
        xiaolianChip.setOnClickListener(v -> openXiaolianShortcut());
        providers.addView(xiaolianChip, chipMargins());

        ujingChip = new LinearLayout(this);
        ujingChip.setOrientation(LinearLayout.HORIZONTAL);
        ujingChip.setGravity(Gravity.CENTER_VERTICAL);
        ujingChip.setPadding(dp(10), dp(6), dp(9), dp(6));
        ujingChipDot = dotView(6, ACCENT_GLOW);
        LinearLayout.LayoutParams uChipDotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        uChipDotLp.rightMargin = dp(5);
        ujingChip.addView(ujingChipDot, uChipDotLp);
        ujingChipText = text("U净 · 未登录 ›", 11.5f, ACCENT_LIGHT);
        ujingChipText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ujingChip.addView(ujingChipText);
        ujingChip.setOnClickListener(v -> showUjingLogin());
        providers.addView(ujingChip, chipMargins());
        updateUjingChip();

        // 置顶设备快捷直达条（最多 3 台，有置顶时自动显示）
        pinnedBar = new LinearLayout(this);
        pinnedBar.setOrientation(LinearLayout.HORIZONTAL);
        pinnedBar.setGravity(Gravity.CENTER);
        pinnedBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams pinBarLp = new LinearLayout.LayoutParams(-1, -2);
        pinBarLp.bottomMargin = dp(10);
        card.addView(pinnedBar, pinBarLp);

        // 首次扫码返回后的轻提示条（命名 / 置顶，可随时忽略）
        quickTagBar = new LinearLayout(this);
        quickTagBar.setOrientation(LinearLayout.HORIZONTAL);
        quickTagBar.setGravity(Gravity.CENTER_VERTICAL);
        quickTagBar.setPadding(dp(11), dp(8), dp(8), dp(8));
        quickTagBar.setBackground(shape(SURFACE_WELL, 14, 0x553B7CF6));
        quickTagBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams qtLp = new LinearLayout.LayoutParams(-1, -2);
        qtLp.bottomMargin = dp(10);
        card.addView(quickTagBar, qtLp);

        // U净忙碌时「重新查询 / 试试隔壁洗衣机」快捷条
        ujingBusyBar = new LinearLayout(this);
        ujingBusyBar.setOrientation(LinearLayout.HORIZONTAL);
        ujingBusyBar.setGravity(Gravity.CENTER);
        ujingBusyBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams ubLp = new LinearLayout.LayoutParams(-1, -2);
        ubLp.bottomMargin = dp(10);
        card.addView(ujingBusyBar, ubLp);

        recovery = new LinearLayout(this);
        recovery.setVisibility(View.GONE);
        LinearLayout.LayoutParams recLp = new LinearLayout.LayoutParams(-1, -2);
        recLp.bottomMargin = dp(8);
        card.addView(recovery, recLp);
        Button retry = secondaryButton("重试");
        Button official = secondaryButton("打开原应用");
        addAction(recovery, retry, 46);
        addAction(recovery, official, 46);
        retry.setOnClickListener(v -> {
            if (recoveryCode != null && !paused) openDevice(recoveryCode, recoveryRaw);
        });
        official.setOnClickListener(v -> {
            if (recoveryCode != null) openOfficial(recoveryCode);
        });

        // 底部四格高颜值操作砖（设备记录 · 相册识图 · 粘贴识别 · 手电筒）
        LinearLayout actions = new LinearLayout(this);
        card.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        recordsTile = new DockTile("设备记录", R.drawable.ic_history, ACCENT_LIGHT, secondaryTileBg());
        DockTile albumTile = new DockTile("相册识图", R.drawable.ic_photo, ACCENT_LIGHT, secondaryTileBg());
        DockTile pasteTile = new DockTile("粘贴识别", R.drawable.ic_paste, ACCENT_LIGHT, secondaryTileBg());
        torchTile = new DockTile("手电筒", R.drawable.ic_flash, ACCENT_LIGHT, secondaryTileBg());
        addDockTile(actions, recordsTile);
        addDockTile(actions, albumTile);
        addDockTile(actions, pasteTile);
        addDockTile(actions, torchTile);

        recordsTile.setOnClickListener(v -> showRecordsSheet());
        refreshRecordsUi(false);

        albumTile.setOnClickListener(v -> launchGalleryPicker());
        pasteTile.setOnClickListener(v -> scanClipboard());
        torchTile.setEnabled(false);
        torchTile.setAlpha(0.45f);
        torchTile.setOnClickListener(v -> toggleTorch());

        // 底部隐私提示条 + 反馈建议入口
        LinearLayout footerRow = new LinearLayout(this);
        footerRow.setOrientation(LinearLayout.HORIZONTAL);
        footerRow.setGravity(Gravity.CENTER);
        footerRow.setPadding(dp(12), dp(11), dp(12), dp(11));
        TextView privacy = text("本机离线识别  ·  记录仅存本机  ·  ", 11, MUTED);
        footerRow.addView(privacy);
        TextView feedbackBtn = text("反馈建议 ›", 11, ACCENT_LIGHT);
        feedbackBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        feedbackBtn.setPadding(dp(4), dp(4), dp(4), dp(4));
        feedbackBtn.setClickable(true);
        feedbackBtn.setFocusable(true);
        feedbackBtn.setContentDescription("反馈新设备码或提出改进建议");
        feedbackBtn.setOnClickListener(v -> showFeedbackDialog());
        footerRow.addView(feedbackBtn);
        safe.addView(footerRow, new LinearLayout.LayoutParams(-1, -2));

        focusView = new FocusView(this);
        root.addView(focusView, new FrameLayout.LayoutParams(-1, -1));
        installPreviewGestures();
        preview.getPreviewStreamState().observe(this, state ->
            finder.setRunning(state == PreviewView.StreamState.STREAMING));
        safe.requestApplyInsets();
    }

    private void setScanControlTop(View control, int top) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) control.getLayoutParams();
        if (params.topMargin == top) return;
        params.topMargin = top;
        // The listener runs after the children have been laid out for this frame.
        if (control.getVisibility() != View.GONE) control.offsetTopAndBottom(top - control.getTop());
        control.setLayoutParams(params);
    }

    private LinearLayout.LayoutParams chipMargins() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(3), 0, dp(3), 0);
        return p;
    }

    private LinearLayout serviceChip(String label, int dotColor, String contentDesc) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setPadding(dp(10), dp(6), dp(9), dp(6));
        chip.setBackground(ripplePill(0xFF17233B, 0x55334973));
        chip.setContentDescription(contentDesc);
        View dot = dotView(6, dotColor);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dlp.rightMargin = dp(5);
        chip.addView(dot, dlp);
        chip.addView(text(label, 11.5f, FG_2));
        return chip;
    }

    private void openPangguaiShortcut() {
        if (paused) return;
        Intent intent = DeviceIntents.forPangguaiApp(getPackageManager());
        if (intent == null) {
            setStatus("未安装胖乖生活，可直接扫码通过支付宝使用", Tone.WARN);
            return;
        }
        try {
            paused = true;
            returningFromTarget = true;
            setStatus("正在打开胖乖生活…", Tone.ACCENT);
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ex) {
            returningFromTarget = false;
            resumeScanning();
            setStatus("无法打开胖乖生活，请检查安装状态", Tone.WARN);
        }
    }

    private void openXiaolianShortcut() {
        if (paused) return;
        PackageManager packages = getPackageManager();
        Intent home = DeviceIntents.forXiaolianHome(packages);
        paused = true;
        returningFromTarget = true;
        setStatus("正在打开智慧笑联…", Tone.ACCENT);
        if (tryStartScannerRoute(home)) return;
        if (Intent.ACTION_VIEW.equals(home.getAction())) {
            Intent launch = packages.getLaunchIntentForPackage(DeviceIntents.XIAOLIAN_PACKAGE);
            if (launch != null && tryStartScannerRoute(launch)) return;
        }
        returningFromTarget = false;
        resumeScanning();
        setStatus("未安装智慧笑联，请检查安装状态", Tone.WARN);
    }

    private void refreshRecordsUi(boolean syncShortcuts) {
        if (recordStore == null) return;
        if (recordsTile != null) recordsTile.setBadgeCount(recordStore.count());
        rebuildPinnedBar();
        if (syncShortcuts) DeviceShortcutManager.syncDynamicShortcutsAsync(this, recordStore);
    }

    private void rebuildPinnedBar() {
        if (pinnedBar == null || recordStore == null) return;
        List<ScanRecordStore.ScanRecord> pinned = recordStore.listPinned();
        pinnedBar.removeAllViews();
        if (pinned.isEmpty()) {
            pinnedBar.setVisibility(View.GONE);
            return;
        }
        pinnedBar.setVisibility(View.VISIBLE);
        for (int i = 0; i < pinned.size(); i++) {
            ScanRecordStore.ScanRecord record = pinned.get(i);
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER);
            pill.setClickable(true);
            pill.setFocusable(true);
            pill.setPadding(dp(9), dp(7), dp(10), dp(7));
            pill.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x38FBBF24),
                shape(0xFF172542, 13, 0x66F59E0B),
                shape(Color.WHITE, 13, 0)));
            pill.setContentDescription("直达置顶设备 " + record.displayName());

            View dot = dotView(6, categoryColor(record.category()));
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(6), dp(6));
            dLp.rightMargin = dp(5);
            pill.addView(dot, dLp);

            TextView label = text(record.displayName(), 11.5f, FG);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            pill.addView(label);

            pill.setOnClickListener(v -> {
                if (!paused) dispatchScannedRaw(record.rawCode(), false);
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, -2, 1f);
            pLp.setMargins(dp(3), 0, dp(3), 0);
            pinnedBar.addView(pill, pLp);
        }
    }

    private void launchGalleryPicker() {
        if (paused) return;
        paused = true;
        try {
            visualMedia.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
        } catch (ActivityNotFoundException | SecurityException ex) {
            try {
                photo.launch(new String[]{"image/*"});
            } catch (ActivityNotFoundException | SecurityException fallbackEx) {
                resumeScanning();
                setStatus("未能打开系统相册", Tone.WARN);
            }
        }
    }

    private void scanClipboard() {
        if (paused) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null || !clipboard.hasPrimaryClip()) {
            setStatus("剪贴板里还没有链接或二维码内容", Tone.WARN);
            return;
        }
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            setStatus("剪贴板里还没有链接或二维码内容", Tone.WARN);
            return;
        }
        // Never open a clipboard content provider on the UI thread.
        ClipData.Item item = clip.getItemAt(0);
        CharSequence rawSeq = item.getText();
        if (rawSeq == null && item.getUri() != null && DeviceIntents.isWebUrl(item.getUri().toString())) {
            rawSeq = item.getUri().toString();
        }
        String text = rawSeq == null ? "" : rawSeq.toString().trim();
        if (text.isEmpty()) {
            setStatus("剪贴板里还没有链接或二维码内容", Tone.WARN);
            return;
        }
        if (text.length() > 2048) {
            setStatus("剪贴板内容过长，无法作为二维码识别", Tone.WARN);
            return;
        }
        setStatus("已读取剪贴板内容", Tone.OK);
        handleCode(text);
    }

    private void hideInlineBanners() {
        if (quickTagBar != null) quickTagBar.setVisibility(View.GONE);
        if (ujingBusyBar != null) ujingBusyBar.setVisibility(View.GONE);
        busyUjingCode = null;
        busyUjingRaw = null;
    }

    private void showQuickTagPrompt(ScanRecordStore.ScanRecord record) {
        if (quickTagBar == null || record == null) return;
        quickTagBar.removeAllViews();
        quickTagBar.setVisibility(View.VISIBLE);

        TextView msg = text("已保存 " + record.displayName(), 11.5f, FG_2);
        msg.setSingleLine(true);
        msg.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, -2, 1f);
        mLp.rightMargin = dp(6);
        quickTagBar.addView(msg, mLp);

        TextView nameBtn = text("命名", 11.5f, ACCENT_LIGHT);
        nameBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        nameBtn.setPadding(dp(9), dp(5), dp(9), dp(5));
        nameBtn.setBackground(ripplePill(ACCENT_SOFT, 0x663B7CF6));
        nameBtn.setOnClickListener(v -> {
            quickTagBar.setVisibility(View.GONE);
            ScanRecordStore.ScanRecord latest = recordStore.findById(record.id());
            if (latest != null) {
                showRenameRecordDialog(latest, null);
            }
        });
        quickTagBar.addView(nameBtn);

        TextView pinBtn = text(record.pinned() ? "已置顶" : "置顶", 11.5f, AMBER_BRIGHT);
        pinBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        pinBtn.setPadding(dp(9), dp(5), dp(9), dp(5));
        pinBtn.setBackground(ripplePill(0xFF282218, 0x66F59E0B));
        pinBtn.setOnClickListener(v -> {
            quickTagBar.setVisibility(View.GONE);
            toggleRecordPin(record, null);
        });
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(-2, -2);
        pLp.leftMargin = dp(5);
        quickTagBar.addView(pinBtn, pLp);

        TextView dismissBtn = text("✕", 11.5f, MUTED);
        dismissBtn.setGravity(Gravity.CENTER);
        dismissBtn.setPadding(dp(7), dp(5), dp(7), dp(5));
        dismissBtn.setContentDescription("关闭提示");
        dismissBtn.setOnClickListener(v -> quickTagBar.setVisibility(View.GONE));
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(-2, -2);
        xLp.leftMargin = dp(2);
        quickTagBar.addView(dismissBtn, xLp);
    }

    private void showUjingBusyAlternatives(DeviceCode currentCode, String currentRaw) {
        if (ujingBusyBar == null) return;
        busyUjingCode = currentCode;
        busyUjingRaw = currentRaw;
        ujingBusyBar.removeAllViews();
        List<ScanRecordStore.ScanRecord> others = recordStore.listOtherUjing(currentRaw, 2);

        Button requery = tintedButton("重新查询", SURFACE_ELEVATED, FG, LINE_STRONG);
        requery.setTextSize(12);
        requery.setPadding(dp(10), 0, dp(10), 0);
        requery.setOnClickListener(v -> {
            if (!paused) openDevice(currentCode, currentRaw);
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        rLp.setMargins(dp(3), 0, dp(3), 0);
        ujingBusyBar.addView(requery, rLp);

        for (ScanRecordStore.ScanRecord alt : others) {
            final String altId = alt.id();
            Button tryAlt = tintedButton(ujingBusyAltLabel(alt),
                0xFF122C2A, 0xFF6EE7B7, 0x6610B981);
            tryAlt.setTextSize(12);
            tryAlt.setSingleLine(true);
            tryAlt.setEllipsize(TextUtils.TruncateAt.END);
            tryAlt.setPadding(dp(10), 0, dp(10), 0);
            tryAlt.setOnClickListener(v -> {
                if (paused) return;
                ScanRecordStore.ScanRecord fresh = recordStore.findById(altId);
                if (fresh == null) {
                    refreshUjingBusyBarIfVisible();
                    setStatus("该设备记录已删除", Tone.WARN);
                    return;
                }
                dispatchScannedRaw(fresh.rawCode(), false);
            });
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            aLp.setMargins(dp(3), 0, dp(3), 0);
            ujingBusyBar.addView(tryAlt, aLp);
        }
        ujingBusyBar.setVisibility(View.VISIBLE);
    }

    private void refreshUjingBusyBarIfVisible() {
        if (ujingBusyBar != null && ujingBusyBar.getVisibility() == View.VISIBLE && busyUjingCode != null) {
            showUjingBusyAlternatives(busyUjingCode, busyUjingRaw);
        }
    }

    private static String ujingBusyAltLabel(ScanRecordStore.ScanRecord alt) {
        if (alt.hasCustomName()) {
            return "试试 " + briefMessage(alt.displayName(), 9);
        }
        try {
            DeviceCode parsed = DeviceCode.parse(alt.rawCode());
            String id = parsed.id;
            if (id.length() >= 4) return "试试 " + id.substring(id.length() - 4);
        } catch (IllegalArgumentException ignored) {
            // Fallback below.
        }
        String name = alt.displayName();
        return name.length() >= 4 ? "试试 " + name.substring(name.length() - 4) : "试试 " + name;
    }

    private void toggleRecordPin(ScanRecordStore.ScanRecord record, Runnable onChanged) {
        if (record == null) return;
        ScanRecordStore.PinResult res = recordStore.togglePin(record.id());
        if (res.status() == ScanRecordStore.PinStatus.LIMIT_REACHED) {
            Toast.makeText(this, "最多可置顶 3 台设备，请先取消其他置顶", Toast.LENGTH_SHORT).show();
            setStatus("最多可置顶 3 台设备", Tone.WARN);
            return;
        }
        if (res.status() == ScanRecordStore.PinStatus.PINNED) {
            setStatus("已置顶 " + res.record().displayName() + "，可在首页一键直达", Tone.OK);
        } else if (res.status() == ScanRecordStore.PinStatus.UNPINNED) {
            setStatus("已取消置顶", Tone.IDLE);
        }
        refreshRecordsUi(true);
        if (onChanged != null) onChanged.run();
    }

    private void invalidatePinRequest() {
        ++pinRequestGeneration;
        dispatchingPinRecordId = null;
        pendingPinShortcutId = null;
        pendingForceRepin = false;
        pinLeftForeground = false;
    }

    private void finishShortcutPin(String id) {
        boolean repin = pendingForceRepin;
        invalidatePinRequest();
        ScanRecordStore.ScanRecord current = recordStore.findByShortcutId(id);
        if (current == null) return;
        if (shortcutPermissionDialog != null) shortcutPermissionDialog.dismiss();
        // Android can acknowledge an existing pin before the new confirmation UI is accepted.
        String message = repin ? "已向当前桌面发送「" + current.displayName() + "」的添加请求"
            : "已将「" + current.displayName() + "」添加到桌面";
        setStatus(message, repin ? Tone.IDLE : Tone.OK);
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void pinRecordToHomeScreen(ScanRecordStore.ScanRecord record) {
        pinRecordToHomeScreen(record, false);
    }

    private void pinRecordToHomeScreen(ScanRecordStore.ScanRecord record, boolean forceRepin) {
        if (record == null || isDestroyed() || isFinishing()) return;
        invalidatePinRequest();
        final int generation = pinRequestGeneration;
        dispatchingPinRecordId = record.id();
        pendingForceRepin = forceRepin;
        pinFromRecordsSheet = recordsSheet != null && recordsSheet.dialog.isShowing();

        DeviceShortcutManager.requestPinShortcutAsync(this, recordStore, record, true, forceRepin, dispatch -> {
            if (isDestroyed() || isFinishing() || generation != pinRequestGeneration) return;
            dispatchingPinRecordId = null;
            ScanRecordStore.ScanRecord updated = recordStore.findById(record.id());
            if (updated == null) return;
            if (dispatch.record() != null && !dispatch.record().shortcutId().isEmpty()
                    && !updated.shortcutId().equals(dispatch.record().shortcutId())) return;

            switch (dispatch.status()) {
                case ALREADY_PINNED -> showAlreadyPinnedDialog(updated);
                case PERMISSION_DENIED, FAILED -> showShortcutPermissionDialog(updated, false, forceRepin);
                case UNSUPPORTED -> showShortcutPermissionDialog(updated, true, false);
                case REQUESTED -> {
                    pendingPinShortcutId = updated.shortcutId();
                    // A previous launcher's pin cannot confirm the new request.
                    if (forceRepin) return;
                    // 小米澎湃OS / ColorOS / OriginOS 未开「桌面快捷方式」权限时会静默吞掉请求而不弹窗；
                    // 延迟核查是否弹出过系统框、收到回调或已静默写入，避免用户误以为按钮无反应。
                    if (rootView != null) {
                        rootView.postDelayed(() -> verifyShortcutPinOutcome(generation), 850);
                    }
                }
            }
        });
    }

    private void showAlreadyPinnedDialog(ScanRecordStore.ScanRecord record) {
        if (isDestroyed() || isFinishing()) return;
        if (shortcutPermissionDialog != null) shortcutPermissionDialog.dismiss();
        boolean standalone = recordsSheet == null;
        if (standalone) paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("已在桌面", OK_SOFT, 0xFF6EE7B7, 0x5510B981));

        TextView title = text("「" + record.displayName() + "」已在桌面", 19, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);
        addDialogText(content, "系统记录显示该快捷方式已添加。如果你更换了手机桌面或找不到图标，可以点「仍然添加」向当前桌面再发一次请求。", MUTED);

        AlertDialog dialog = createStyledDialog(content, 0x5510B981);
        shortcutPermissionDialog = dialog;
        shortcutGuideRecordId = record.id();
        shortcutGuideMode = "pinned";
        shortcutGuideForce = false;
        shortcutGuideReturnedFromSettings = false;

        LinearLayout actions = new LinearLayout(this);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        Button close = secondaryButton("知道了");
        Button repin = primaryButton("仍然添加");
        addAction(actions, close, 48);
        addAction(actions, repin, 48);
        close.setOnClickListener(v -> dialog.dismiss());
        repin.setOnClickListener(v -> {
            dialog.dismiss();
            ScanRecordStore.ScanRecord latest = recordStore.findById(record.id());
            if (latest != null) pinRecordToHomeScreen(latest, true);
        });
        dialog.setOnDismissListener(ignored -> {
            if (shortcutPermissionDialog == dialog) {
                shortcutPermissionDialog = null;
                if (standalone && recordsSheet == null && !returningFromTarget && !hasBlockingModal()) {
                    resumeScanning();
                }
            }
        });
        dialog.show();
    }

    private void verifyShortcutPinOutcome(int generation) {
        if (isDestroyed() || isFinishing() || generation != pinRequestGeneration) return;
        ScanRecordStore.ScanRecord record = recordStore.findByShortcutId(pendingPinShortcutId);
        if (record == null) {
            invalidatePinRequest();
            return;
        }
        if (pinFromRecordsSheet && (recordsSheet == null || !recordsSheet.dialog.isShowing())) {
            invalidatePinRequest();
            return;
        }
        Context appContext = getApplicationContext();
        DeviceShortcutManager.SHORTCUT_EXECUTOR.execute(() -> {
            boolean pinnedNow = DeviceShortcutManager.isAlreadyPinned(appContext, record);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || generation != pinRequestGeneration) return;
                if (pinnedNow) {
                    finishShortcutPin(record.shortcutId());
                    return;
                }
                if (pinFromRecordsSheet && (recordsSheet == null || !recordsSheet.dialog.isShowing())) {
                    invalidatePinRequest();
                    return;
                }
                // 如果已弹出系统确认页（Activity 进入过后台）则交由系统确认页处理，不误弹权限引导。
                if (pinLeftForeground || !foreground) return;
                if (pinFromRecordsSheet) {
                    Window sheetWindow = recordsSheet.dialog.getWindow();
                    if (sheetWindow == null || !sheetWindow.getDecorView().hasWindowFocus()) return;
                } else if (!hasWindowFocus()) {
                    return;
                }
                // Keep the ID so a delayed launcher success can still dismiss the guide.
                showShortcutPermissionDialog(record, false, false);
            });
        });
    }

    private void applyShortcutGuideReturnedState() {
        AlertDialog guide = shortcutPermissionDialog;
        if (guide != null && guide.isShowing() && shortcutGuideMessage != null && shortcutGuidePrimary != null) {
            shortcutGuideMessage.setText("已从系统设置返回。如已将「桌面快捷方式」设为允许，点下方「重试添加到桌面」即可创建图标。");
            shortcutGuideMessage.setTextColor(0xFF6EE7B7);
            shortcutGuidePrimary.setText("重试添加到桌面");
            shortcutGuidePrimary.setOnClickListener(v -> {
                if (guide != shortcutPermissionDialog || !guide.isShowing()) return;
                Runnable retry = shortcutGuideRetry;
                guide.dismiss();
                if (retry != null) retry.run();
            });
        }
    }

    private void showShortcutPermissionDialog(ScanRecordStore.ScanRecord record, boolean unsupported,
                                               boolean forceRepin) {
        if (isDestroyed() || isFinishing()) return;
        if (shortcutPermissionDialog != null) shortcutPermissionDialog.dismiss();
        boolean standalone = recordsSheet == null;
        if (standalone) paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill(
            unsupported ? "桌面限制" : "需要桌面权限",
            0x2AF59E0B, AMBER_BRIGHT, 0x66F59E0B));

        TextView title = text(
            unsupported ? "当前桌面不支持添加图标" : "未弹出桌面添加确认框", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);

        String body = unsupported
            ? "当前手机桌面未开放创建独立快捷方式接口。\n\n你可以把「" + record.displayName()
                + "」点亮右侧「★ 置顶」，就能在扫码首页一键直达，或长按桌面「mj扫码器」图标直接进入。"
            : "部分小米澎湃OS / MIUI、OPPO、vivo 手机可能会拦截创建桌面图标的请求。\n\n请点下方「去开启权限」，在权限列表中查找「桌面快捷方式」。如有此选项，请设为允许，然后返回重试添加「"
                + record.displayName() + "」。";
        TextView msgView = text(body, 13.5f, FG_2);
        msgView.setLineSpacing(dp(3), 1f);
        msgView.setPadding(0, dp(6), 0, dp(10));
        content.addView(msgView);

        if (!unsupported) {
            TextView tipBox = text("小贴士：不开权限也能把设备点亮「★ 置顶」，直接展示在首页并同步到长按 App 图标菜单。", 12, MUTED);
            tipBox.setLineSpacing(dp(2), 1f);
            tipBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            tipBox.setBackground(shape(SURFACE_WELL, 14, LINE));
            LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(-1, -2);
            tipLp.bottomMargin = dp(14);
            content.addView(tipBox, tipLp);
        }

        AlertDialog dialog = createStyledDialog(content, 0x66F59E0B);
        shortcutPermissionDialog = dialog;
        shortcutGuideRecordId = record.id();
        shortcutGuideMode = unsupported ? "unsupported" : "permission";
        shortcutGuideForce = forceRepin;
        shortcutGuideReturnedFromSettings = false;

        LinearLayout actions = new LinearLayout(this);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        if (unsupported) {
            Button ok = primaryButton("知道了");
            addAction(actions, ok, 48);
            ok.setOnClickListener(v -> dialog.dismiss());
            shortcutGuideMessage = null;
            shortcutGuidePrimary = null;
            shortcutGuideRetry = null;
        } else {
            Button cancel = secondaryButton("暂不开启");
            Button openSettings = primaryButton("去开启权限");
            addAction(actions, cancel, 48);
            addAction(actions, openSettings, 48);
            shortcutGuideMessage = msgView;
            shortcutGuidePrimary = openSettings;
            shortcutGuideRetry = () -> {
                ScanRecordStore.ScanRecord latest = recordStore.findById(record.id());
                if (latest != null) pinRecordToHomeScreen(latest, forceRepin);
            };
            cancel.setOnClickListener(v -> dialog.dismiss());
            openSettings.setOnClickListener(v -> openShortcutPermissionSettings());
        }

        dialog.setOnDismissListener(ignored -> {
            if (shortcutPermissionDialog == dialog) {
                shortcutPermissionDialog = null;
                shortcutGuideRecordId = null;
                shortcutGuideReturnedFromSettings = false;
                shortcutGuideMessage = null;
                shortcutGuidePrimary = null;
                shortcutGuideRetry = null;
                if (standalone && recordsSheet == null && !returningFromTarget && !hasBlockingModal()) {
                    resumeScanning();
                }
            }
        });
        dialog.show();
    }

    private void openShortcutPermissionSettings() {
        for (Intent intent : DeviceShortcutManager.buildPermissionSettingsIntents(this)) {
            try {
                shortcutPermissionLauncher.launch(intent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Try the next settings screen candidate.
            }
        }
        Toast.makeText(this, "请手动打开系统设置 → 应用管理 → mj扫码器 → 权限 → 桌面快捷方式", Toast.LENGTH_LONG).show();
    }

    private View dotView(int sizeDp, int color) {
        View dot = new View(this);
        dot.setBackground(shape(color, 999, 0));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }

    private void setStatus(String message, Tone tone) {
        statusRevision++;
        status.setText(message);
        int dotColor = switch (tone) {
            case IDLE -> ACCENT_GLOW;
            case ACCENT -> ACCENT;
            case OK -> OK;
            case WARN -> AMBER;
        };
        statusDot.setBackground(shape(dotColor, 999, 0));
    }

    private void setFocusHint(String message, Tone tone) {
        focusHint.setText(message);
        int bg = switch (tone) {
            case ACCENT -> 0xD9102142;
            case OK -> 0xD90E2922;
            case WARN -> 0xD92B2110;
            case IDLE -> 0xB80B1222;
        };
        int border = switch (tone) {
            case ACCENT -> 0x883B7CF6;
            case OK -> 0x8810B981;
            case WARN -> 0x88F59E0B;
            case IDLE -> 0x3394A3B8;
        };
        int fg = switch (tone) {
            case ACCENT -> ACCENT_LIGHT;
            case OK -> 0xFF6EE7B7;
            case WARN -> 0xFFFDE68A;
            case IDLE -> FG_2;
        };
        focusHint.setBackground(shape(bg, 999, border));
        focusHint.setTextColor(fg);
    }

    private void refreshUpdateBadge(boolean checking) {
        if (updateBadge == null) return;
        if (checking) {
            updateBadgeDot.setBackground(shape(ACCENT_GLOW, 999, 0));
            updateBadgeText.setText(R.string.update_checking);
            updateBadgeText.setTextColor(ACCENT_LIGHT);
            updateBadge.setBackground(ripplePill(0xCC162542, 0x663B7CF6));
            return;
        }
        if (pendingUpdate != null && pendingUpdate.status() == UpdateChecker.Status.UPDATE_AVAILABLE) {
            updateBadgeDot.setBackground(shape(AMBER_BRIGHT, 999, 0));
            updateBadgeText.setText(getString(R.string.update_available_badge, pendingUpdate.latestVersion()));
            updateBadgeText.setTextColor(FG);
            updateBadge.setBackground(ripplePill(0xE62563EB, 0x9993C5FD));
            return;
        }
        updateBadgeDot.setBackground(shape(OK, 999, 0));
        updateBadgeText.setText("v" + currentVersionName);
        updateBadgeText.setTextColor(FG_2);
        updateBadge.setBackground(ripplePill(0xB8142038, 0x44334973));
    }

    private void onUpdateBadgeClick() {
        if (paused) return;
        if (pendingUpdate != null && pendingUpdate.status() == UpdateChecker.Status.UPDATE_AVAILABLE) {
            showUpdateDialog(pendingUpdate);
            return;
        }
        checkForUpdates(true);
    }

    private void checkForUpdates(boolean userInitiated) {
        if (updateChecking) return;
        updateChecking = true;
        if (userInitiated) {
            refreshUpdateBadge(true);
        }
        final int verCode = currentVersionCode;
        final String verName = currentVersionName;
        final String[] abis = Build.SUPPORTED_ABIS;
        updateExecutor.execute(() -> {
            UpdateChecker.Result result = UpdateChecker.check(verCode, verName, abis);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                updateChecking = false;
                if (result.status() == UpdateChecker.Status.UPDATE_AVAILABLE) {
                    pendingUpdate = result;
                    refreshUpdateBadge(false);
                    int ignoredVersion = updatePrefs.getInt(KEY_IGNORED_VERSION, 0);
                    boolean canPopup = foreground && !paused && !hasBlockingModal();
                    if (canPopup && (userInitiated || result.latestVersionCode() != ignoredVersion)) {
                        showUpdateDialog(result);
                    }
                    return;
                }
                refreshUpdateBadge(false);
                if (userInitiated) {
                    if (result.status() == UpdateChecker.Status.UP_TO_DATE) {
                        setStatus(getString(R.string.update_up_to_date, currentVersionName), Tone.OK);
                    } else {
                        setStatus(result.errorMessage(), Tone.WARN);
                    }
                }
            });
        });
    }

    private void showUpdateDialog(UpdateChecker.Result update) {
        if (isDestroyed() || isFinishing() || updateDialog != null) return;
        paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("发现新版本", OK_SOFT, 0xFF6EE7B7, 0x5510B981));

        TextView title = text("mj扫码器 v" + update.latestVersion(), 21, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);

        String sizeText = UpdateChecker.formatSize(update.assetSize());
        String meta = sizeText.isEmpty()
            ? update.assetLabel() + " · 覆盖安装保留 U净登录态"
            : update.assetLabel() + " · " + sizeText + " · 覆盖安装不丢配置";
        TextView subtitle = text(meta, 13, MUTED);
        subtitle.setPadding(0, 0, 0, dp(14));
        content.addView(subtitle);

        // 更新日志内嵌区
        String notes = update.changelog().isEmpty()
            ? "包含体验优化与问题修复，推荐升级至最新版本。"
            : formatChangelog(update.changelog());
        TextView notesView = text(notes, 13.5f, FG_2);
        notesView.setLineSpacing(dp(3), 1f);
        notesView.setPadding(dp(14), dp(12), dp(14), dp(12));
        notesView.setBackground(shape(SURFACE_WELL, 16, LINE));
        LinearLayout.LayoutParams notesLp = new LinearLayout.LayoutParams(-1, -2);
        notesLp.bottomMargin = dp(16);
        content.addView(notesView, notesLp);

        updateDialog = new UpdateDownloadDialog(update, content);
        updateDialog.dialog.show();
    }

    private static void clearStaleUpdates(File directory, int installedVersion) {
        File[] files = directory.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
        for (File file : files) {
            if (!file.isFile()) continue;
            String name = file.getName();
            if (name.endsWith(".part") || name.equals(IN_APP_UPDATE_PREFIX + installedVersion + ".apk")
                    || file.lastModified() < cutoff) {
                try {
                    Files.deleteIfExists(file.toPath());
                } catch (IOException ignored) {
                    // Cache cleanup must not interrupt update checks.
                }
            }
        }
    }

    private final class UpdateDownloadDialog {
        private final UpdateChecker.Result update;
        private final AlertDialog dialog;
        private final LinearLayout progressPanel;
        private final ProgressBar progressBar;
        private final TextView message;
        private final Button later, download, browser;
        private AtomicBoolean cancellation;
        private boolean waitingForPermission;
        private File readyApk;

        UpdateDownloadDialog(UpdateChecker.Result update, LinearLayout content) {
            this.update = update;
            progressPanel = new LinearLayout(MainActivity.this);
            progressPanel.setOrientation(LinearLayout.VERTICAL);
            progressPanel.setPadding(dp(4), 0, dp(4), dp(12));
            progressPanel.setVisibility(View.GONE);
            content.addView(progressPanel, new LinearLayout.LayoutParams(-1, -2));

            progressBar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
            progressBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
            progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
            progressBar.setMax(100);
            progressBar.setVisibility(View.GONE);
            progressPanel.addView(progressBar, new LinearLayout.LayoutParams(-1, dp(8)));

            message = text("", 13, FG_2);
            message.setPadding(0, dp(6), 0, 0);
            message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            progressPanel.addView(message, new LinearLayout.LayoutParams(-1, -2));

            LinearLayout actions = new LinearLayout(MainActivity.this);
            content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
            later = secondaryButton(getString(R.string.update_later));
            download = primaryButton("立即下载更新");
            addAction(actions, later, 48);
            addAction(actions, download, 48);

            browser = tintedButton("改用浏览器下载", Color.TRANSPARENT, ACCENT_LIGHT, 0);
            browser.setVisibility(View.GONE);
            content.addView(browser, new LinearLayout.LayoutParams(-1, dp(48)));
            dialog = createStyledDialog(content, LINE_STRONG);

            later.setOnClickListener(v -> {
                if (cancellation == null) {
                    updatePrefs.edit().putInt(KEY_IGNORED_VERSION, update.latestVersionCode()).apply();
                }
                cancelDownload();
                dialog.dismiss();
            });
            download.setOnClickListener(v -> requestInstallPermission());
            browser.setOnClickListener(v -> {
                if (openUpdateDownload(update)) {
                    dialog.dismiss();
                } else {
                    showMessage("未能打开浏览器，请手动访问 laodakebiao.top", true);
                }
            });
            dialog.setOnDismissListener(ignored -> {
                waitingForPermission = false;
                cancelDownload();
                if (updateDialog != this) return;
                updateDialog = null;
                if (!returningFromTarget) resumeScanning();
            });
        }

        private void requestInstallPermission() {
            if (getPackageManager().canRequestPackageInstalls()) {
                startDownload();
                return;
            }
            showPermissionPrompt();
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", getPackageName(), null));
            try {
                installPermissionLauncher.launch(intent);
            } catch (ActivityNotFoundException | SecurityException ex) {
                waitingForPermission = false;
                showError("无法打开安装权限设置，请在系统设置中开启后重试", true);
            }
        }

        private void showPermissionPrompt() {
            waitingForPermission = true;
            dialog.setCancelable(false);
            later.setEnabled(false);
            download.setEnabled(false);
            browser.setVisibility(View.GONE);
            showMessage("请先开启「允许来自此来源的应用」，授权后返回将自动开始下载", false);
        }

        private void onPermissionReturned() {
            waitingForPermission = false;
            if (getPackageManager().canRequestPackageInstalls()) {
                startDownload();
            } else {
                showError("未开启安装未知应用权限，请开启后重试", false);
            }
        }

        private void startDownload() {
            if (update.assetSha256().isEmpty()) {
                showError("更新清单缺少有效的安装包校验值，请改用浏览器下载", true);
                return;
            }
            AtomicBoolean token = new AtomicBoolean();
            cancellation = token;
            dialog.setCancelable(false);
            later.setEnabled(true);
            later.setText(R.string.update_cancel_download);
            download.setEnabled(false);
            download.setText(R.string.update_downloading);
            browser.setVisibility(View.GONE);
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setIndeterminate(true);
            showMessage("正在连接下载服务器…", false);

            File apk = new File(new File(getCacheDir(), "updates"),
                IN_APP_UPDATE_PREFIX + update.latestVersionCode() + ".apk");
            UPDATE_FILES.execute(() -> downloadUpdate(apk, token));
        }

        private void downloadUpdate(File apk, AtomicBoolean token) {
            UpdateChecker.DownloadResult result = UpdateChecker.downloadApk(
                UpdateChecker.candidateDownloadUrls(update), update.assetSha256(), update.assetSize(),
                apk, currentVersionName, token, new UpdateChecker.ProgressListener() {
                    private long lastPaintAt;

                    @Override
                    public void onProgress(long downloadedBytes, long totalBytes) {
                        long now = SystemClock.elapsedRealtime();
                        if (downloadedBytes > 0 && downloadedBytes != totalBytes && now - lastPaintAt < 120) return;
                        lastPaintAt = now;
                        runOnUiThread(() -> {
                            if (isActive(token)) showProgress(downloadedBytes, totalBytes);
                        });
                    }

                    @Override
                    public void onVerifying() {
                        runOnUiThread(() -> {
                            if (!isActive(token)) return;
                            progressBar.setIndeterminate(true);
                            showMessage("正在校验安装包…", false);
                        });
                    }
                });

            String error = result.errorMessage();
            if (result.status() == UpdateChecker.DownloadStatus.SUCCESS && !token.get()) {
                PackageInfo archive = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                if (archive == null || !getPackageName().equals(archive.packageName)
                        || archive.getLongVersionCode() != update.latestVersionCode()) {
                    error = "安装包与更新版本不匹配，请重试";
                    try {
                        Files.deleteIfExists(apk.toPath());
                    } catch (IOException ignored) {
                        // The installer never receives an invalid archive.
                    }
                }
            }
            String failure = error;
            runOnUiThread(() -> {
                if (!isActive(token)) return;
                if (!failure.isEmpty()) {
                    showError(failure, true);
                } else if (result.status() == UpdateChecker.DownloadStatus.SUCCESS) {
                    readyApk = apk;
                    installWhenForeground();
                }
            });
        }

        private boolean isActive(AtomicBoolean token) {
            return updateDialog == this && cancellation == token && !token.get()
                && !isDestroyed() && !isFinishing();
        }

        private void showProgress(long downloaded, long total) {
            if (downloaded == 0) {
                progressBar.setIndeterminate(true);
                showMessage("正在连接下载服务器…", false);
            } else if (total <= 0) {
                progressBar.setIndeterminate(true);
                showMessage("正在下载更新… " + UpdateChecker.formatSize(downloaded), false);
            } else {
                int percent = (int) Math.min(100, downloaded * 100 / total);
                progressBar.setIndeterminate(false);
                progressBar.setProgress(percent);
                showMessage(String.format(Locale.US, "正在下载更新… %d%% · %.1f / %.1f MB",
                    percent, downloaded / (1024.0 * 1024), total / (1024.0 * 1024)), false);
            }
        }

        private void installWhenForeground() {
            if (readyApk == null || !foreground || cancellation == null || !isActive(cancellation)) return;
            if (!getPackageManager().canRequestPackageInstalls()) {
                showError("未开启安装未知应用权限，请开启后重试", true);
                return;
            }
            try {
                Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", readyApk);
                Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                returningFromTarget = true;
                startActivity(intent);
                setStatus("已准备安装 v" + update.latestVersion(), Tone.OK);
                dialog.dismiss();
            } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ex) {
                returningFromTarget = false;
                showError("无法打开系统安装器，请重试", true);
            }
        }

        private void cancelDownload() {
            if (cancellation != null) cancellation.set(true);
            readyApk = null;
        }

        private void showError(String error, boolean allowBrowser) {
            cancelDownload();
            cancellation = null;
            dialog.setCancelable(true);
            progressBar.setVisibility(View.GONE);
            later.setEnabled(true);
            later.setText(R.string.update_later);
            download.setEnabled(true);
            download.setText(R.string.update_retry_download);
            browser.setVisibility(allowBrowser ? View.VISIBLE : View.GONE);
            showMessage(error, true);
        }

        private void showMessage(String value, boolean warning) {
            progressPanel.setVisibility(View.VISIBLE);
            message.setTextColor(warning ? AMBER_BRIGHT : FG_2);
            message.setText(value);
        }
    }

    private boolean openUpdateDownload(UpdateChecker.Result update) {
        String primary = update.downloadUrl();
        String fallback = update.pageUrl();
        if (launchBrowserUrl(primary) || (!primary.equals(fallback) && launchBrowserUrl(fallback))) {
            setStatus("已打开浏览器下载 v" + update.latestVersion(), Tone.ACCENT);
            return true;
        }
        return false;
    }

    private boolean launchBrowserUrl(String url) {
        if (!UpdateChecker.isTrustedHttpsUrl(url)) return false;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            returningFromTarget = true;
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ex) {
            returningFromTarget = false;
            return false;
        }
    }

    private static String formatChangelog(String body) {
        String[] lines = body.split("\\r?\\n");
        StringBuilder sb = new StringBuilder();
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            if (line.startsWith("【") || line.startsWith("•") || line.startsWith("-")) {
                sb.append(line);
            } else {
                sb.append("• ").append(line);
            }
        }
        return sb.toString();
    }

    private void installPreviewGestures() {
        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScaleBegin(ScaleGestureDetector detector) {
                    ignoreTapForScale = true;
                    return camera != null && !paused && foreground;
                }

                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    ignoreTapForScale = true;
                    Camera active = camera;
                    if (active == null || paused || !foreground) return false;
                    ZoomState zoomState = active.getCameraInfo().getZoomState().getValue();
                    if (zoomState == null) return false;

                    float current = zoomState.getZoomRatio();
                    float target = CameraZoom.nextZoomRatio(current, detector.getScaleFactor(),
                        zoomState.getMinZoomRatio(), zoomState.getMaxZoomRatio());
                    if (target != current && !applyZoomRatio(active, target)) return false;

                    focusGeneration++;
                    focusHintBusy = true;
                    setFocusHint(String.format(Locale.US, "画面缩放 %.1fx", target), Tone.ACCENT);
                    updateZoomPill(target);
                    return true;
                }

                @Override
                public void onScaleEnd(ScaleGestureDetector detector) {
                    restoreFocusHint(focusGeneration);
                }
            });
        scaleDetector.setQuickScaleEnabled(false);
        scaleDetector.setStylusScaleEnabled(false);

        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent event) {
                return camera != null && !paused && foreground;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent event) {
                if (ignoreTapForScale || scaleDetector.isInProgress()) return false;
                preview.performClick();
                focusAt(event.getX(), event.getY(), true);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent event) {
                if (ignoreTapForScale || scaleDetector.isInProgress()) return false;
                toggleQuickZoom();
                return true;
            }
        });
        preview.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && event.getPointerCount() == 1) {
                ignoreTapForScale = false;
            }
            if (event.getPointerCount() > 1) ignoreTapForScale = true;
            scaleDetector.onTouchEvent(event);
            return gestures.onTouchEvent(event) || ignoreTapForScale;
        });
    }

    private void toggleQuickZoom() {
        Camera active = camera;
        if (active == null || paused || !foreground) return;
        ZoomState zoomState = active.getCameraInfo().getZoomState().getValue();
        if (zoomState == null) return;
        float minZoom = zoomState.getMinZoomRatio();
        float maxZoom = zoomState.getMaxZoomRatio();
        if (maxZoom <= 1.05f) return;

        float current = zoomState.getZoomRatio();
        float desired = current >= 1.5f ? 1f : Math.min(2f, maxZoom);
        float target = CameraZoom.nextZoomRatio(desired, 1f, minZoom, maxZoom);
        if (!applyZoomRatio(active, target)) return;

        if (rootView != null) rootView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        focusGeneration++;
        focusHintBusy = true;
        setFocusHint(String.format(Locale.US, "画面缩放 %.1fx", target), Tone.ACCENT);
        updateZoomPill(target);
        restoreFocusHint(focusGeneration);
    }

    private void updateZoomPill(float ratio) {
        if (zoomPill == null) return;
        boolean zoomed = ratio >= 1.15f;
        String label = Math.abs(ratio - Math.round(ratio)) < 0.05f
            ? Math.round(ratio) + "×"
            : String.format(Locale.US, "%.1f×", ratio);
        zoomPill.setText(label);
        zoomPill.setTextColor(zoomed ? FG : ACCENT_LIGHT);
        zoomPill.setBackground(ripplePill(
            zoomed ? 0xE62563EB : 0xCC14213B,
            zoomed ? 0xAA93C5FD : 0x663B7CF6));
    }

    private static boolean applyZoomRatio(Camera camera, float ratio) {
        try {
            camera.getCameraControl().setZoomRatio(ratio);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void updateUjingChip() {
        boolean loggedIn = ujingAuth.isLoggedIn();
        ujingChipText.setText(loggedIn ? "U净 · 已登录 ›" : "U净 · 未登录 ›");
        ujingChipText.setTextColor(loggedIn ? 0xFF6EE7B7 : ACCENT_LIGHT);
        ujingChipDot.setBackground(shape(loggedIn ? OK : ACCENT_GLOW, 999, 0));
        ujingChip.setBackground(ripplePill(
            loggedIn ? 0xFF122C2A : 0xFF162542,
            loggedIn ? 0x6610B981 : 0x663B7CF6));
    }

    private void showUjingLogin() {
        if (paused || hasBlockingModal()) return;
        paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill(
            ujingAuth.isLoggedIn() ? "直达模式已开启" : "校园洗衣直达",
            ujingAuth.isLoggedIn() ? OK_SOFT : ACCENT_SOFT,
            ujingAuth.isLoggedIn() ? 0xFF6EE7B7 : ACCENT_LIGHT,
            ujingAuth.isLoggedIn() ? 0x5510B981 : 0x553B7CF6));

        TextView title = text(ujingAuth.isLoggedIn() ? "U净账号" : "登录 U净账号", 21, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(6));
        content.addView(title);

        AlertDialog dialog = createStyledDialog(content, LINE_STRONG);
        ujingDialog = dialog;

        if (ujingAuth.isLoggedIn()) {
            LinearLayout accountBox = new LinearLayout(this);
            accountBox.setOrientation(LinearLayout.HORIZONTAL);
            accountBox.setGravity(Gravity.CENTER_VERTICAL);
            accountBox.setPadding(dp(14), dp(14), dp(14), dp(14));
            accountBox.setBackground(shape(SURFACE_WELL, 16, 0x5510B981));
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(-1, -2);
            abLp.topMargin = dp(6);
            abLp.bottomMargin = dp(10);
            content.addView(accountBox, abLp);

            View dot = dotView(9, OK);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(9), dp(9));
            dLp.rightMargin = dp(10);
            accountBox.addView(dot, dLp);

            LinearLayout accInfo = new LinearLayout(this);
            accInfo.setOrientation(LinearLayout.VERTICAL);
            accountBox.addView(accInfo, new LinearLayout.LayoutParams(0, -2, 1));
            TextView phone = text(ujingAuth.getMaskedMobile(), 16, FG);
            phone.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            accInfo.addView(phone);
            accInfo.addView(text("扫码将直接进入原 App 程序选择页", 12, MUTED));

            addDialogText(content, "凭据仅保存在本机。如与官方 U净产生登录冲突，随时退出本机登录即可，不会影响原 App。", MUTED);

            LinearLayout actions = new LinearLayout(this);
            LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
            actLp.topMargin = dp(8);
            content.addView(actions, actLp);
            Button close = secondaryButton("关闭");
            Button logout = dangerButton("退出登录");
            addAction(actions, close, 48);
            addAction(actions, logout, 48);
            logout.setOnClickListener(v -> {
                ujingAuth.clearSession();
                updateUjingChip();
                setStatus("U净已退出本机登录", Tone.IDLE);
                dialog.dismiss();
            });
            close.setOnClickListener(v -> dialog.dismiss());
        } else {
            ujingForm = new UjingLoginForm(dialog, content);
            ujingForm.refreshCaptchaTimer();
        }

        dialog.setOnDismissListener(ignored -> {
            if (ujingDialog != dialog) return;
            if (ujingForm != null) ujingForm.cancelTimer();
            ujingForm = null;
            ujingDialog = null;
            resumeScanning();
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        content.requestFocus();
    }

    private void addDialogText(LinearLayout content, String value, int color) {
        TextView description = text(value, 13.5f, color);
        description.setLineSpacing(dp(2.5f), 1f);
        description.setPadding(0, dp(6), 0, dp(10));
        content.addView(description);
    }

    private EditText ujingInput(String hint, int inputType, int maxLength) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        field.setTextColor(FG);
        field.setHintTextColor(MUTED);
        field.setTextSize(15);
        field.setPadding(dp(14), 0, dp(14), 0);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, shape(SURFACE_WELL, 14, ACCENT));
        bg.addState(new int[]{}, shape(SURFACE_WELL, 14, LINE_STRONG));
        field.setBackground(bg);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }

    private final class UjingLoginForm {
        private final AlertDialog dialog;
        private final EditText mobile, captcha;
        private final TextView feedback;
        private final Button send, login, cancel;
        private CountDownTimer timer;
        private boolean loggingIn;

        UjingLoginForm(AlertDialog dialog, LinearLayout content) {
            this.dialog = dialog;
            addDialogText(content, "登录后扫 U净设备码可自动查询状态并直达原 App 程序页；不登录也可直接打开 U净扫一扫。凭据仅保存在本机。", MUTED);

            mobile = ujingInput("请输入 11 位手机号", InputType.TYPE_CLASS_PHONE, 11);
            LinearLayout.LayoutParams mobileLp = new LinearLayout.LayoutParams(-1, dp(50));
            mobileLp.topMargin = dp(4);
            content.addView(mobile, mobileLp);

            LinearLayout captchaRow = new LinearLayout(MainActivity.this);
            LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
            row.topMargin = dp(10);
            content.addView(captchaRow, row);

            captcha = ujingInput("短信验证码", InputType.TYPE_CLASS_NUMBER, 6);
            captchaRow.addView(captcha, new LinearLayout.LayoutParams(0, dp(50), 1));

            send = tintedButton("获取验证码", ACCENT_SOFT, ACCENT_LIGHT, 0x663B7CF6);
            LinearLayout.LayoutParams sendLayout = new LinearLayout.LayoutParams(-2, dp(50));
            sendLayout.leftMargin = dp(8);
            captchaRow.addView(send, sendLayout);

            feedback = text("", 13, ACCENT_LIGHT);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            feedback.setPadding(dp(2), dp(10), dp(2), dp(6));
            content.addView(feedback);

            LinearLayout actions = new LinearLayout(MainActivity.this);
            LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
            actLp.topMargin = dp(6);
            content.addView(actions, actLp);
            cancel = secondaryButton("取消");
            login = primaryButton("登录");
            addAction(actions, cancel, 48);
            addAction(actions, login, 48);
            cancel.setOnClickListener(v -> dialog.dismiss());
            send.setOnClickListener(v -> sendCaptcha());
            login.setOnClickListener(v -> login());
        }

        private void sendCaptcha() {
            String number = mobile.getText().toString().trim();
            if (!UjingApi.isValidMobile(number)) {
                feedback.setTextColor(AMBER_BRIGHT);
                feedback.setText("请输入有效的 11 位手机号");
                return;
            }
            captchaInFlight = true;
            captchaReadyAt = SystemClock.elapsedRealtime() + 60_000;
            refreshCaptchaTimer();
            feedback.setTextColor(ACCENT_LIGHT);
            feedback.setText(R.string.ujing_sending_captcha);
            String deviceId = ujingAuth.getOrCreateDeviceId();
            ujingExecutor.execute(() -> {
                UjingApi.CaptchaResult result = UjingApi.sendCaptcha(number, deviceId);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    captchaInFlight = false;
                    captchaReadyAt = result.successful() ? SystemClock.elapsedRealtime() + 60_000 : 0;
                    if (ujingForm != null) ujingForm.refreshCaptchaTimer();
                    if (ujingForm == this) {
                        feedback.setTextColor(result.successful() ? 0xFF6EE7B7 : AMBER_BRIGHT);
                        feedback.setText(result.message());
                    }
                });
            });
        }

        private void login() {
            String number = mobile.getText().toString().trim();
            String code = captcha.getText().toString();
            if (!UjingApi.isValidMobile(number)) {
                feedback.setTextColor(AMBER_BRIGHT);
                feedback.setText("请输入有效的 11 位手机号");
                return;
            }
            if (!UjingApi.isValidCaptcha(code)) {
                feedback.setTextColor(AMBER_BRIGHT);
                feedback.setText("请输入有效的短信验证码");
                return;
            }
            loggingIn = true;
            dialog.setCancelable(false);
            mobile.setEnabled(false);
            captcha.setEnabled(false);
            cancel.setEnabled(false);
            refreshCaptchaTimer();
            feedback.setTextColor(ACCENT_LIGHT);
            feedback.setText(R.string.ujing_logging_in);
            String deviceId = ujingAuth.getOrCreateDeviceId();
            ujingExecutor.execute(() -> {
                UjingApi.LoginResult result = UjingApi.login(number, code, deviceId);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || ujingForm != this) return;
                    if (result.successful()) {
                        ujingAuth.saveSession(result.token(), result.mobile(), result.userId());
                        updateUjingChip();
                        setStatus("U净已登录，扫码可直达设备页", Tone.OK);
                        dialog.dismiss();
                        return;
                    }
                    loggingIn = false;
                    dialog.setCancelable(true);
                    mobile.setEnabled(true);
                    captcha.setEnabled(true);
                    cancel.setEnabled(true);
                    refreshCaptchaTimer();
                    feedback.setTextColor(AMBER_BRIGHT);
                    feedback.setText(result.message());
                });
            });
        }

        void refreshCaptchaTimer() {
            cancelTimer();
            login.setEnabled(!captchaInFlight && !loggingIn);
            login.setAlpha(login.isEnabled() ? 1f : 0.6f);
            long remaining = captchaReadyAt - SystemClock.elapsedRealtime();
            send.setEnabled(!captchaInFlight && !loggingIn && remaining <= 0);
            send.setAlpha(send.isEnabled() ? 1f : 0.55f);
            if (captchaInFlight) {
                send.setText("发送中…");
            } else if (remaining > 0) {
                timer = new CountDownTimer(remaining, 1000) {
                    @Override
                    public void onTick(long millis) {
                        send.setText(getString(R.string.ujing_captcha_countdown, (millis + 999) / 1000));
                    }

                    @Override
                    public void onFinish() { refreshCaptchaTimer(); }
                }.start();
            } else {
                send.setText("获取验证码");
            }
        }

        void cancelTimer() {
            if (timer != null) {
                timer.cancel();
                timer = null;
            }
        }
    }

    private void requestCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
            return;
        }
        if (askedPermission && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            startActivity(new Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
            return;
        }
        askedPermission = true;
        permission.launch(Manifest.permission.CAMERA);
    }

    private void startCamera() {
        if (starting || camera != null || isDestroyed()) return;
        starting = true;
        setStatus("正在连接相机…", Tone.ACCENT);
        int connectingRevision = statusRevision;
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (isDestroyed()) return;
            try {
                provider = future.get();
                CameraSelector selector = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
                Preview pv = new Preview.Builder().build();
                pv.setSurfaceProvider(preview.getSurfaceProvider());
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                analysis.setAnalyzer(executor, this::analyze);
                camera = provider.bindToLifecycle(this, selector, pv, analysis);
                boundPreview = pv;
                boundAnalysis = analysis;
                camera.getCameraControl().cancelFocusAndMetering();
                cameraButton.setVisibility(View.GONE);
                boolean flash = camera.getCameraInfo().hasFlashUnit();
                hasFlashUnit = flash;
                torchTile.setEnabled(flash);
                torchTile.setAlpha(flash ? 1f : 0.45f);
                if (!flash) torchTile.setContentDescription("手电筒，当前设备不支持闪光灯");
                applyTorchStyle(false);
                camera.getCameraInfo().getZoomState().observe(this, zs -> {
                    if (zs == null || zoomPill == null) return;
                    boolean canZoom = zs.getMaxZoomRatio() > 1.05f;
                    zoomPill.setVisibility(canZoom ? View.VISIBLE : View.GONE);
                    if (canZoom) updateZoomPill(zs.getZoomRatio());
                });
                focusHintBusy = false;
                applyIdleFocusHint();
                if (!paused && connectingRevision == statusRevision && recovery.getVisibility() != View.VISIBLE) {
                    setStatus("对准二维码开始识别", Tone.IDLE);
                }
            } catch (Exception ex) {
                camera = null;
                if (connectingRevision == statusRevision) setStatus("相机暂不可用，可以从相册识别", Tone.WARN);
                cameraButton.setVisibility(View.VISIBLE);
                cameraButton.setLabel("重试开启相机");
            } finally {
                starting = false;
            }
        }, getMainExecutor());
    }

    private void focusAt(float x, float y, boolean manual) {
        if (camera == null || paused || !foreground || preview.getWidth() == 0 || preview.getHeight() == 0) return;
        final Camera active = camera;
        final int generation = ++focusGeneration;
        MeteringPoint point = preview.getMeteringPointFactory().createPoint(x, y, 0.15f);
        FocusMeteringAction af = new FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
            .setAutoCancelDuration(3, TimeUnit.SECONDS).build();
        boolean autofocus = active.getCameraInfo().isFocusMeteringSupported(af);
        FocusMeteringAction action = new FocusMeteringAction.Builder(
            point, autofocus ? FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE : FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(3, TimeUnit.SECONDS).build();
        if (manual) {
            focusHintBusy = true;
            focusView.show(x, y);
            setFocusHint(autofocus ? "正在对焦…" : "当前镜头不支持定点对焦", autofocus ? Tone.ACCENT : Tone.IDLE);
        }
        if (!active.getCameraInfo().isFocusMeteringSupported(action)) {
            if (manual) restoreFocusHint(generation);
            return;
        }
        try {
            ListenableFuture<FocusMeteringResult> result = active.getCameraControl().startFocusAndMetering(action);
            result.addListener(() -> {
                if (isDestroyed() || camera != active || generation != focusGeneration) return;
                try {
                    boolean success = result.get().isFocusSuccessful();
                    if (manual && autofocus) {
                        setFocusHint(success ? "对焦完成" : "请稍微移动手机再试", success ? Tone.OK : Tone.WARN);
                    }
                } catch (Exception ignored) {
                    // New taps, lifecycle changes and scan navigation can cancel AF.
                }
                if (manual) restoreFocusHint(generation);
            }, getMainExecutor());
        } catch (RuntimeException ignored) {
            if (manual) restoreFocusHint(generation);
        }
    }

    private void restoreFocusHint(int generation) {
        focusHint.postDelayed(() -> {
            if (!isDestroyed() && generation == focusGeneration) {
                focusHintBusy = false;
                applyIdleFocusHint();
            }
        }, 1800);
    }

    private void applyIdleFocusHint() {
        if (focusHintBusy || camera == null) return;
        if (darkEnvironment && !torch && hasFlashUnit) {
            setFocusHint(DARK_FOCUS_HINT, Tone.WARN);
        } else {
            setFocusHint(DEFAULT_FOCUS_HINT, Tone.IDLE);
        }
    }

    private void applyDarkHint(boolean dark) {
        darkEnvironment = dark;
        if (!torch) applyTorchStyle(false);
        applyIdleFocusHint();
    }

    private void toggleTorch() {
        if (camera == null || !camera.getCameraInfo().hasFlashUnit()) return;
        torch = !torch;
        camera.getCameraControl().enableTorch(torch);
        if (torch) {
            darkDetector = new FrameLuma.DarkDetector();
            darkEnvironment = false;
        }
        applyTorchStyle(torch);
        applyIdleFocusHint();
    }

    private void applyTorchStyle(boolean active) {
        if (torchTile == null) return;
        if (active) {
            torchTile.setLabel("关闭灯光");
            torchTile.setBackground(gradientTileBg(AMBER_BRIGHT, AMBER, 0x44FFFFFF));
            torchTile.setLabelColor(BG);
            torchTile.setIconTint(BG);
        } else if (darkEnvironment && hasFlashUnit) {
            torchTile.setLabel("开手电筒");
            torchTile.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x38FBBF24),
                shape(0xFF282218, 18, 0xAAFAB005),
                shape(Color.WHITE, 18, 0)));
            torchTile.setLabelColor(0xFFFDE68A);
            torchTile.setIconTint(AMBER_BRIGHT);
        } else {
            torchTile.setLabel("手电筒");
            torchTile.setBackground(secondaryTileBg());
            torchTile.setLabelColor(FG);
            torchTile.setIconTint(ACCENT_LIGHT);
        }
    }

    @androidx.annotation.OptIn(markerClass = androidx.camera.core.ExperimentalGetImage.class)
    private void analyze(ImageProxy proxy) {
        if (paused || !foreground || isDestroyed() || !processing.compareAndSet(false, true)) {
            proxy.close();
            return;
        }
        Image mediaImage = proxy.getImage();
        if (mediaImage == null) {
            proxy.close();
            processing.set(false);
            return;
        }
        long nowMs = SystemClock.elapsedRealtime();
        FrameLuma.DarkDetector detector = darkDetector;
        if (!torch && hasFlashUnit && detector.shouldSample(nowMs)) {
            Image.Plane[] planes = mediaImage.getPlanes();
            if (planes.length > 0) {
                Image.Plane y = planes[0];
                double luma = FrameLuma.sampleAverageLuma(
                    y.getBuffer(), mediaImage.getWidth(), mediaImage.getHeight(),
                    y.getRowStride(), y.getPixelStride());
                boolean prevDark = detector.isDark();
                boolean nextDark = detector.update(luma, nowMs);
                if (nextDark != prevDark) {
                    runOnUiThread(() -> {
                        if (foreground && !torch && detector == darkDetector && !isFinishing()) applyDarkHint(nextDark);
                    });
                }
            }
        }
        int rotation = proxy.getImageInfo().getRotationDegrees();
        int uprightW = (rotation == 90 || rotation == 270) ? mediaImage.getHeight() : mediaImage.getWidth();
        int uprightH = (rotation == 90 || rotation == 270) ? mediaImage.getWidth() : mediaImage.getHeight();
        ScanLayout layout = scanLayout;
        RectF targetZone = layout == null ? null : BarcodeSelector.mapViewfinderToImage(
            layout.box(), layout.width(), layout.height(), uprightW, uprightH);
        try {
            scanner.process(InputImage.fromMediaImage(mediaImage, rotation))
                .addOnSuccessListener(codes -> {
                    if (!paused && foreground && !isDestroyed()) {
                        String raw = BarcodeSelector.selectBest(codes, uprightW, uprightH, targetZone);
                        if (gate.observe(raw, SystemClock.elapsedRealtime())) handleCode(raw);
                    }
                })
                .addOnCompleteListener(task -> {
                    proxy.close();
                    processing.set(false);
                });
        } catch (Exception ex) {
            proxy.close();
            processing.set(false);
        }
    }

    private void scanPhoto(Uri uri, String readError) {
        int generation = ++photoGeneration;
        deferredPhotoResult = null;
        activePhotoUri = uri;
        activePhotoReadError = readError;
        paused = true;
        recoveryCode = null;
        recovery.setVisibility(View.GONE);
        hideInlineBanners();
        setStatus("正在识别图片…", Tone.ACCENT);
        photoExecutor.execute(() -> {
            PhotoQrDecoder.DecodeResult result = PhotoQrDecoder.decodeUri(
                getApplicationContext(), uri, scanner,
                () -> isDestroyed() || isFinishing() || generation != photoGeneration);
            Runnable deliver = () -> {
                if (isDestroyed() || isFinishing() || generation != photoGeneration) return;
                activePhotoUri = null;
                activePhotoReadError = null;
                if (result.status() == PhotoQrDecoder.Status.CANCELLED) {
                    resumeScanning();
                    setStatus("已取消图片识别", Tone.IDLE);
                } else if (result.status() == PhotoQrDecoder.Status.FOUND) {
                    if (result.hasMultiple()) {
                        setStatus("识别到 " + result.rawValues().size() + " 个二维码，请选择", Tone.OK);
                        showMultiQrPicker(result.rawValues());
                    } else {
                        setStatus("已识别图片中的二维码", Tone.OK);
                        handleCode(result.rawValue());
                    }
                } else if (result.status() == PhotoQrDecoder.Status.UNREADABLE) {
                    resumeScanning();
                    setStatus(readError, Tone.WARN);
                } else {
                    resumeScanning();
                    setStatus("未识别到二维码，可裁剪放大二维码区域后再试", Tone.WARN);
                }
            };
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || generation != photoGeneration) return;
                // Keep the URI restorable while paused. Only a resumed Activity may open a target.
                if (foreground) deliver.run();
                else deferredPhotoResult = deliver;
            });
        });
    }

    private void handleCode(String raw) {
        if (isDestroyed() || isFinishing()) return;
        gate.block(raw);
        dispatchScannedRaw(raw, true);
    }

    private void launchFromRecord(ScanRecordStore.ScanRecord record) {
        if (isDestroyed() || isFinishing() || record == null) return;
        invalidatePinRequest();
        if (recordsSheet != null) recordsSheet.dismiss();
        recordsSheet = null;
        dispatchScannedRaw(record.rawCode(), false);
    }

    private void dispatchScannedRaw(String raw, boolean fromLiveScan) {
        paused = true;
        recovery.setVisibility(View.GONE);
        hideInlineBanners();
        recoveryCode = null;
        recoveryRaw = null;
        DeviceCode code;
        try {
            code = DeviceCode.parse(raw);
        } catch (IllegalArgumentException ex) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty() || trimmed.length() > 2048) {
                resumeScanning();
                setStatus(ex.getMessage(), Tone.WARN);
            } else {
                // 隐私保护：外部二维码不再默认自动入库，仅从已有记录启动时刷新使用次数
                if (!fromLiveScan && recordStore.findByRaw(trimmed) != null) {
                    recordStore.recordScan(trimmed);
                    refreshRecordsUi(true);
                }
                triggerScanHaptic(fromLiveScan);
                showOtherQrChooser(trimmed);
            }
            return;
        }
        pendingQuickTagRecordId = null;
        ScanRecordStore.RecordOutcome outcome = recordStore.recordScanWithOutcome(raw);
        if (outcome != null && !outcome.evicted().isEmpty()) {
            DeviceShortcutManager.disableShortcutsAsync(this, outcome.evicted());
        }
        refreshRecordsUi(true);
        if (fromLiveScan && outcome != null && outcome.newlyCreated() && !outcome.record().hasCustomName()) {
            pendingQuickTagRecordId = outcome.record().id();
        }
        triggerScanHaptic(fromLiveScan);
        openDevice(code, code.canonical);
    }

    private void triggerScanHaptic(boolean strongConfirm) {
        if (rootView == null) return;
        rootView.performHapticFeedback(
            strongConfirm ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.CLOCK_TICK);
    }

    private void showOtherQrChooser(String raw) {
        if (otherQrDialog != null) otherQrDialog.dismiss();
        paused = true;

        LinearLayout content = dialogContainer();
        boolean webUrl = DeviceIntents.isWebUrl(raw);
        content.addView(dialogPill(webUrl ? "网页二维码" : "外部二维码", ACCENT_SOFT, ACCENT_LIGHT, 0x553B7CF6));

        TextView title = text("选择识别方式", 21, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(10));
        content.addView(title);

        TextView previewBox = text(briefMessage(raw.replaceAll("\\p{Cf}+", ""), 110), 13, ACCENT_LIGHT);
        previewBox.setLineSpacing(dp(2), 1f);
        previewBox.setPadding(dp(14), dp(11), dp(14), dp(11));
        previewBox.setBackground(shape(SURFACE_WELL, 14, LINE));
        content.addView(previewBox, new LinearLayout.LayoutParams(-1, -2));

        addDialogText(content, webUrl
            ? "支付宝识别将直接解析打开；微信识别将跳转微信扫一扫；也可以直接复制或用浏览器打开。"
            : "支付宝识别将直接解析打开；微信识别将跳转微信扫一扫；也可以直接复制内容。", MUTED);

        AlertDialog dialog = createStyledDialog(content, 0x773B7CF6);
        otherQrDialog = dialog;

        LinearLayout actions = new LinearLayout(this);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.topMargin = dp(4);
        content.addView(actions, actLp);
        Button wechat = emeraldButton("微信识别");
        Button alipay = primaryButton("支付宝识别");
        addAction(actions, wechat, 48);
        addAction(actions, alipay, 48);

        wechat.setOnClickListener(v -> openOtherQrTarget(dialog,
            () -> DeviceIntents.forWeChatScanner(getPackageManager()),
            "正在打开微信扫一扫…", "未能打开微信，请检查安装状态"));
        alipay.setOnClickListener(v -> openOtherQrTarget(dialog,
            () -> DeviceIntents.forAlipayQrRoute(raw),
            "正在打开支付宝…", "未能打开支付宝，请检查安装状态"));

        // 实用工具行：复制内容 +（网页链接时）浏览器打开
        LinearLayout utilRow = new LinearLayout(this);
        LinearLayout.LayoutParams utilLp = new LinearLayout.LayoutParams(-1, -2);
        utilLp.topMargin = dp(6);
        content.addView(utilRow, utilLp);
        IconButton copyBtn = new IconButton("复制内容", R.drawable.ic_copy, ACCENT_LIGHT, secondaryButtonBg());
        addAction(utilRow, copyBtn, 46);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("mj扫码器二维码内容", raw));
                otherQrDialog = null;
                resumeScanning();
                setStatus("已复制二维码内容", Tone.OK);
                dialog.dismiss();
            } else {
                setStatus("当前无法访问剪贴板", Tone.WARN);
            }
        });
        if (webUrl) {
            IconButton browserBtn = new IconButton("浏览器打开", R.drawable.ic_browser, ACCENT_LIGHT, secondaryButtonBg());
            addAction(utilRow, browserBtn, 46);
            browserBtn.setOnClickListener(v -> openOtherQrTarget(dialog,
                () -> DeviceIntents.forWebUrl(raw),
                "正在打开浏览器…", "未能打开浏览器，请检查安装状态"));
        }

        // 手动收藏到记录（外部码默认不自动保存，避免敏感内容与一次性码污染记录）
        boolean alreadySaved = recordStore.findByRaw(raw) != null;
        LinearLayout saveRow = new LinearLayout(this);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-1, -2);
        saveLp.topMargin = dp(6);
        content.addView(saveRow, saveLp);
        IconButton bookmarkBtn = new IconButton(
            alreadySaved ? "已收藏到设备记录" : "收藏到设备记录",
            R.drawable.ic_bookmark,
            alreadySaved ? 0xFF6EE7B7 : AMBER_BRIGHT,
            secondaryButtonBg());
        addAction(saveRow, bookmarkBtn, 44);
        bookmarkBtn.setOnClickListener(v -> {
            if (recordStore.findByRaw(raw) != null) {
                Toast.makeText(this, "这条二维码已经在设备记录里了", Toast.LENGTH_SHORT).show();
                return;
            }
            ScanRecordStore.RecordOutcome saved = recordStore.recordScanWithOutcome(raw);
            if (saved == null || recordStore.findByRaw(raw) == null) {
                Toast.makeText(this, "记录已满，请先删除一条记录再收藏", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!saved.evicted().isEmpty()) {
                DeviceShortcutManager.disableShortcutsAsync(this, saved.evicted());
            }
            refreshRecordsUi(true);
            bookmarkBtn.setLabel("已收藏到设备记录");
            bookmarkBtn.setIconTint(0xFF6EE7B7);
            setStatus("已收藏到设备记录", Tone.OK);
        });

        LinearLayout cancelRow = new LinearLayout(this);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
        cancelLp.topMargin = dp(6);
        content.addView(cancelRow, cancelLp);
        Button cancel = tintedButton("取消", Color.TRANSPARENT, MUTED, 0);
        addAction(cancelRow, cancel, 42);
        cancel.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (otherQrDialog != dialog) return;
            otherQrDialog = null;
            if (!returningFromTarget) {
                resumeScanning();
                setStatus("移开二维码后，可继续扫描", Tone.IDLE);
            }
        });
        dialog.show();
        content.requestFocus();
    }

    private void showMultiQrPicker(List<String> rawValues) {
        if (multiQrDialog != null) multiQrDialog.dismiss();
        activeMultiQrValues = new ArrayList<>(rawValues);
        paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("多码识别", ACCENT_SOFT, ACCENT_LIGHT, 0x553B7CF6));

        TextView title = text("检测到 " + rawValues.size() + " 个二维码", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);
        addDialogText(content, "图片中包含多个二维码，点选你要识别的一个：", MUTED);

        AlertDialog dialog = createStyledDialog(content, 0x773B7CF6);
        multiQrDialog = dialog;

        for (int i = 0; i < rawValues.size(); i++) {
            String raw = rawValues.get(i);
            ScanRecordStore.ScanRecord existing = recordStore.findByRaw(raw);
            ScanRecordStore.ScanRecord info = existing != null ? existing : ScanRecordStore.buildDraft(raw, 0);
            if (info == null) continue;

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setClickable(true);
            item.setFocusable(true);
            item.setPadding(dp(12), dp(11), dp(12), dp(11));
            item.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x3360A5FA),
                shape(SURFACE_WELL, 16, LINE_STRONG),
                shape(Color.WHITE, 16, 0)));

            TextView emblem = text(categoryMonogram(info.category()), 15, categoryColor(info.category()));
            emblem.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            emblem.setGravity(Gravity.CENTER);
            emblem.setBackground(shape(categorySoftBg(info.category()), 11, categorySoftStroke(info.category())));
            emblem.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(dp(38), dp(38));
            emLp.rightMargin = dp(10);
            item.addView(emblem, emLp);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            item.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView name = text(info.displayName(), 14.5f, FG);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(name);

            String sub = info.codeSummary().isEmpty()
                ? categoryName(info.category())
                : categoryName(info.category()) + " · " + info.codeSummary();
            TextView subView = text(sub, 12, MUTED);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            subView.setPadding(0, dp(2), 0, 0);
            textCol.addView(subView);

            TextView arrow = text("›", 18, ACCENT_LIGHT);
            arrow.setPadding(dp(8), 0, dp(2), 0);
            item.addView(arrow);

            item.setOnClickListener(v -> {
                multiQrDialog = null;
                activeMultiQrValues = null;
                dialog.dismiss();
                handleCode(raw);
            });

            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) itemLp.topMargin = dp(8);
            content.addView(item, itemLp);
        }

        LinearLayout cancelRow = new LinearLayout(this);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
        cancelLp.topMargin = dp(10);
        content.addView(cancelRow, cancelLp);
        Button cancel = tintedButton("取消", Color.TRANSPARENT, MUTED, 0);
        addAction(cancelRow, cancel, 42);
        cancel.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (multiQrDialog != dialog) return;
            multiQrDialog = null;
            activeMultiQrValues = null;
            if (!returningFromTarget && !hasBlockingModal()) {
                resumeScanning();
                setStatus("对准二维码开始识别", Tone.IDLE);
            }
        });
        dialog.show();
        content.requestFocus();
    }

    private void openOtherQrTarget(AlertDialog dialog, Supplier<Intent> target, String opening, String failure) {
        if (otherQrDialog != dialog || returningFromTarget) return;
        returningFromTarget = true;
        setStatus(opening, Tone.ACCENT);
        try {
            startActivity(target.get());
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ignored) {
            returningFromTarget = false;
            otherQrDialog = null;
            resumeScanning();
            setStatus(failure, Tone.WARN);
        }
        dialog.dismiss();
    }

    private void openDevice(DeviceCode code, String raw) {
        recoveryCode = code;
        recoveryRaw = raw;
        recovery.setVisibility(View.GONE);
        hideInlineBanners();
        paused = true;
        if (code.service == DeviceCode.Service.UJING && ujingAuth.isLoggedIn()) {
            setStatus("正在查询 U净设备…", Tone.ACCENT);
            String token = ujingAuth.getToken();
            String deviceId = ujingAuth.getOrCreateDeviceId();
            ujingExecutor.execute(() -> {
                UjingResolveResult result = UjingApi.resolveWasherQr(token, raw, deviceId);
                runOnUiThread(() -> finishUjingLookup(code, result));
            });
            return;
        }
        if (code.service != DeviceCode.Service.XIAOLIAN) {
            setStatus(code.service == DeviceCode.Service.PANGGUAI ? "正在打开支付宝…" : "正在打开 U净扫一扫…",
                Tone.ACCENT);
        }
        openScannerRoute(code);
    }

    private void finishUjingLookup(DeviceCode code, UjingResolveResult result) {
        if (isDestroyed() || isFinishing() || recoveryCode != code) return;
        if (result.outcome() == UjingResolveResult.Outcome.STAY_IN_SCANNER) {
            returningFromTarget = false;
            returnNotice = null;
            pendingQuickTagRecordId = null;
            recovery.setVisibility(View.GONE);
            String brief = briefMessage(result.message(), 48);
            setStatus(brief.isEmpty() ? "该设备暂不可使用" : brief, Tone.WARN);
            showUjingBusyAlternatives(code, recoveryRaw);
            resumeScanning();
            return;
        }
        if (result.outcome() == UjingResolveResult.Outcome.AUTH_EXPIRED) {
            ujingAuth.clearSession();
            updateUjingChip();
        }
        if (!foreground) {
            resumeScanning();
            setStatus(result.outcome() == UjingResolveResult.Outcome.AUTH_EXPIRED
                ? "U净登录已失效，请重新扫码" : "请重新扫描 U净设备码", Tone.WARN);
            return;
        }
        String fallbackReason = result.message();
        if (result.outcome() == UjingResolveResult.Outcome.DIRECT_LANDING) {
            setStatus("正在打开 U净设备页…", Tone.OK);
            try {
                startActivity(DeviceIntents.forUjingLanding(result.landingUrl()));
                returningFromTarget = true;
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                fallbackReason = "原 App 未开放直达入口";
            }
        }
        if (result.outcome() == UjingResolveResult.Outcome.AUTH_EXPIRED) {
            returnNotice = "U净登录已失效，已打开原 App 扫一扫";
        } else {
            String brief = briefMessage(fallbackReason, 40);
            returnNotice = brief.isEmpty() ? "未能直达，已打开 U净扫一扫"
                : "未能直达（" + brief + "），已打开 U净扫一扫";
        }
        setStatus(returnNotice, Tone.WARN);
        openScannerRoute(code);
    }

    private static String briefMessage(String message, int maxCodePoints) {
        String brief = message == null ? "" : message.replaceAll("[\\p{Cntrl}\\p{Z}]+", " ").trim();
        if (brief.codePointCount(0, brief.length()) > maxCodePoints) {
            return brief.substring(0, brief.offsetByCodePoints(0, maxCodePoints - 1)) + "…";
        }
        return brief;
    }

    private boolean hasNfcHardware() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_NFC)
            && NfcAdapter.getDefaultAdapter(this) != null;
    }

    private void openScannerRoute(DeviceCode code) {
        returningFromTarget = true;
        PackageManager packages = getPackageManager();
        boolean opened = code.service == DeviceCode.Service.XIAOLIAN
            ? openXiaolian(code, packages) : tryStartScannerRoute(DeviceIntents.forCode(code, packages));
        if (opened) return;
        returningFromTarget = false;
        returnNotice = null;
        resumeScanning();
        recovery.setVisibility(View.VISIBLE);
        setStatus(switch (code.service) {
            case PANGGUAI -> "未能打开支付宝，请检查安装状态";
            case XIAOLIAN -> "未能打开智慧笑联，请检查安装状态";
            case UJING -> "未能打开 U净，请检查安装状态";
        }, Tone.WARN);
    }

    private boolean openXiaolian(DeviceCode code, PackageManager packages) {
        if (hasNfcHardware()) {
            setStatus("正在打开智慧笑联…", Tone.ACCENT);
            if (tryStartScannerRoute(DeviceIntents.forCode(code, packages, true))) return true;
            setStatus("NFC 入口不可用，正在打开智慧笑联首页…", Tone.ACCENT);
            returnNotice = "NFC 入口不可用，已打开智慧笑联首页";
        } else {
            setStatus("本机无 NFC，正在打开智慧笑联首页…", Tone.ACCENT);
            returnNotice = "本机无 NFC，已打开智慧笑联首页";
        }
        Intent home = DeviceIntents.forXiaolianHome(packages);
        if (tryStartScannerRoute(home)) return true;
        if (!Intent.ACTION_VIEW.equals(home.getAction())) return false;
        Intent launch = packages.getLaunchIntentForPackage(DeviceIntents.XIAOLIAN_PACKAGE);
        return launch != null && tryStartScannerRoute(launch);
    }

    private boolean tryStartScannerRoute(Intent route) {
        try {
            startActivity(route);
            return true;
        } catch (ActivityNotFoundException | SecurityException ex) {
            return false;
        }
    }

    private void openOfficial(DeviceCode code) {
        String pkg = switch (code.service) {
            case PANGGUAI -> "com.qiekj.user";
            case XIAOLIAN -> DeviceIntents.XIAOLIAN_PACKAGE;
            case UJING -> "com.midea.vm.washer";
        };
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) {
            setStatus("没有找到对应应用，请先安装官方应用", Tone.WARN);
            return;
        }
        try {
            paused = true;
            returningFromTarget = true;
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ex) {
            returningFromTarget = false;
            paused = false;
            setStatus("无法打开对应应用，请检查安装状态", Tone.WARN);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        foreground = true;
        finder.setRunning(preview.getPreviewStreamState().getValue() == PreviewView.StreamState.STREAMING);
        if (deferredPhotoResult != null) {
            Runnable deliver = deferredPhotoResult;
            deferredPhotoResult = null;
            deliver.run();
        } else if (pendingShortcutId != null) {
            ScanRecordStore.ScanRecord record = recordStore.findByShortcutId(pendingShortcutId);
            pendingShortcutId = null;
            if (record == null) {
                DeviceShortcutManager.syncDynamicShortcutsAsync(this, recordStore);
                resumeScanning();
                setStatus("该设备记录已删除，请重新扫码", Tone.WARN);
            } else {
                dispatchScannedRaw(record.rawCode(), false);
            }
        } else if (returningFromTarget) {
            returningFromTarget = false;
            paused = false;
            setStatus(returnNotice == null ? "移开二维码后，可继续扫描" : returnNotice,
                returnNotice == null ? Tone.IDLE : Tone.WARN);
            returnNotice = null;
            if (pendingQuickTagRecordId != null) {
                ScanRecordStore.ScanRecord newlySaved = recordStore.findById(pendingQuickTagRecordId);
                pendingQuickTagRecordId = null;
                if (newlySaved != null && newlySaved.isCampusDevice() && !newlySaved.hasCustomName()) {
                    showQuickTagPrompt(newlySaved);
                }
            }
            if (camera != null) {
                ZoomState zoomState = camera.getCameraInfo().getZoomState().getValue();
                if (zoomState != null) {
                    float normal = CameraZoom.nextZoomRatio(1f, 1f,
                        zoomState.getMinZoomRatio(), zoomState.getMaxZoomRatio());
                    applyZoomRatio(camera, normal);
                }
            }
        }
        if (preview != null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (camera == null) {
                if (!paused) startCamera();
            } else {
                camera.getCameraControl().cancelFocusAndMetering();
                focusHintBusy = false;
                applyIdleFocusHint();
            }
        }
        refreshRecordsUi(false);
        if (updateDialog != null) updateDialog.installWhenForeground();
    }

    @Override
    public void onPause() {
        foreground = false;
        if (dispatchingPinRecordId != null || pendingPinShortcutId != null) pinLeftForeground = true;
        super.onPause();
        focusGeneration++;
        focusHintBusy = false;
        darkDetector = new FrameLuma.DarkDetector();
        darkEnvironment = false;
        if (finder != null) finder.setRunning(false);
        if (focusView != null) focusView.clear();
        if (camera != null) {
            camera.getCameraControl().enableTorch(false);
            camera.getCameraControl().cancelFocusAndMetering();
        }
        torch = false;
        applyTorchStyle(false);
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("askedCamera", askedPermission);
        state.putLong("captchaReadyAt", captchaReadyAt);
        if (updateDialog != null && updateDialog.waitingForPermission) {
            state.putSerializable(KEY_INSTALL_PERMISSION_UPDATE, updateDialog.update);
        }
        if (multiQrDialog != null && activeMultiQrValues != null && activeMultiQrValues.size() > 1) {
            state.putStringArrayList(KEY_MULTI_QR_VALUES, new ArrayList<>(activeMultiQrValues));
        } else if (activePhotoUri != null) {
            state.putString(KEY_PENDING_PHOTO_URI, activePhotoUri.toString());
            if (activePhotoReadError != null) {
                state.putString(KEY_PENDING_PHOTO_ERROR, activePhotoReadError);
            }
        }
        if (shortcutPermissionDialog != null && shortcutGuideRecordId != null) {
            state.putString(KEY_SHORTCUT_GUIDE_RECORD_ID, shortcutGuideRecordId);
            state.putString(KEY_SHORTCUT_GUIDE_MODE, shortcutGuideMode);
            state.putBoolean(KEY_SHORTCUT_GUIDE_FORCE, shortcutGuideForce);
            state.putBoolean(KEY_SHORTCUT_GUIDE_RETURNED, shortcutGuideReturnedFromSettings);
        }
    }

    @Override
    public void onDestroy() {
        if (pinReceiverRegistered) {
            pinReceiverRegistered = false;
            unregisterReceiver(pinSuccessReceiver);
        }
        dismissBlockingDialogs();
        if (updateDialog != null) {
            updateDialog.cancelDownload();
            updateDialog.dialog.dismiss();
        }
        ++photoGeneration;
        photoExecutor.shutdownNow();
        ujingExecutor.shutdownNow();
        updateExecutor.shutdownNow();
        if (provider != null && boundPreview != null && boundAnalysis != null) {
            provider.unbind(boundPreview, boundAnalysis);
        }
        boundPreview = null;
        boundAnalysis = null;
        scanner.close();
        executor.shutdown();
        super.onDestroy();
    }

    // ── 常用设备记录底部抽屉与重命名 ───────────────────────────────

    private void showRecordsSheet() {
        if (isDestroyed() || isFinishing() || recordsSheet != null) return;
        if (paused || hasBlockingModal()) return;
        paused = true;
        recordsSheet = new RecordsSheet();
        recordsSheet.show();
    }

    private final class RecordsSheet {
        private final Dialog dialog;
        private final TextView countPill;
        private final TextView clearBtn;
        private final HorizontalScrollView filterScroll;
        private final LinearLayout filterRow;
        private final LinearLayout listContainer;
        private ScanRecordStore.Category activeFilter;

        RecordsSheet() {
            dialog = new Dialog(MainActivity.this);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            LinearLayout sheet = new LinearLayout(MainActivity.this);
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.setPadding(dp(18), dp(12), dp(18), Math.max(dp(18), bottomSystemInset + dp(14)));
            sheet.setBackground(topRoundedShape(0xFA10182B, 28, 0xFF2D4168));

            // 顶部拖拽指示条
            View handle = new View(MainActivity.this);
            handle.setBackground(shape(0xFF3E5278, 999, 0));
            handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(40), dp(4));
            hLp.gravity = Gravity.CENTER_HORIZONTAL;
            hLp.bottomMargin = dp(14);
            sheet.addView(handle, hLp);

            // 头部标题行
            LinearLayout headerRow = new LinearLayout(MainActivity.this);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            sheet.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));

            TextView title = text("常用设备记录", 19, FG);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            headerRow.addView(title, new LinearLayout.LayoutParams(-2, -2));

            countPill = text("", 11, ACCENT_LIGHT);
            countPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            countPill.setPadding(dp(9), dp(3), dp(9), dp(3));
            countPill.setBackground(shape(ACCENT_SOFT, 999, 0x553B7CF6));
            LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(-2, -2);
            cpLp.leftMargin = dp(8);
            headerRow.addView(countPill, cpLp);

            View spacer = new View(MainActivity.this);
            headerRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));

            clearBtn = text("清空", 12, DANGER);
            clearBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            clearBtn.setPadding(dp(11), dp(6), dp(11), dp(6));
            clearBtn.setBackground(ripplePill(DANGER_BG, DANGER_LINE));
            clearBtn.setOnClickListener(v -> showClearRecordsConfirm(this::refresh));
            LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(-2, -2);
            clrLp.rightMargin = dp(8);
            headerRow.addView(clearBtn, clrLp);

            TextView closeBtn = text("✕", 13.5f, MUTED);
            closeBtn.setGravity(Gravity.CENTER);
            closeBtn.setBackground(ripplePill(SURFACE_ELEVATED, LINE_STRONG));
            closeBtn.setContentDescription("关闭设备记录");
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            headerRow.addView(closeBtn, new LinearLayout.LayoutParams(dp(32), dp(32)));

            TextView subtitle = text("点卡片直接进入 · 点星标置顶到首页与桌面快捷菜单", 12, MUTED);
            subtitle.setPadding(0, dp(5), 0, dp(12));
            sheet.addView(subtitle, new LinearLayout.LayoutParams(-1, -2));

            // 分类筛选横条
            filterScroll = new HorizontalScrollView(MainActivity.this);
            filterScroll.setHorizontalScrollBarEnabled(false);
            filterRow = new LinearLayout(MainActivity.this);
            filterRow.setOrientation(LinearLayout.HORIZONTAL);
            filterScroll.addView(filterRow);
            LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams(-1, -2);
            fsLp.bottomMargin = dp(12);
            sheet.addView(filterScroll, fsLp);

            // 记录卡片滚动区（限定合理最大高度）
            int maxListH = Math.min(dp(390),
                Math.round(getResources().getDisplayMetrics().heightPixels * 0.50f));
            ScrollView scroll = new ScrollView(MainActivity.this) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    super.onMeasure(widthMeasureSpec,
                        MeasureSpec.makeMeasureSpec(maxListH, MeasureSpec.AT_MOST));
                }
            };
            scroll.setVerticalScrollBarEnabled(false);
            listContainer = new LinearLayout(MainActivity.this);
            listContainer.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(listContainer, new FrameLayout.LayoutParams(-1, -2));
            sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

            dialog.setContentView(sheet);
            dialog.setCanceledOnTouchOutside(true);
            dialog.setOnDismissListener(ignored -> {
                if (recordsSheet != this) return;
                invalidatePinRequest();
                recordsSheet = null;
                if (!returningFromTarget && !hasBlockingModal()) {
                    resumeScanning();
                }
            });
            refresh();
        }

        void show() {
            dialog.show();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT);
                window.setGravity(Gravity.BOTTOM);
                window.setDimAmount(0.68f);
                window.setWindowAnimations(android.R.style.Animation_InputMethod);
            }
        }

        void dismiss() {
            dialog.dismiss();
        }

        void refresh() {
            List<ScanRecordStore.ScanRecord> all = recordStore.listAll();
            int total = all.size();
            countPill.setText(getString(R.string.records_count_pill, total));
            countPill.setVisibility(total > 0 ? View.VISIBLE : View.GONE);
            clearBtn.setVisibility(total > 0 ? View.VISIBLE : View.GONE);

            if (activeFilter != null && recordStore.listByCategory(activeFilter).isEmpty()) {
                activeFilter = null;
            }
            rebuildFilters(all);

            List<ScanRecordStore.ScanRecord> shown = recordStore.listByCategory(activeFilter);
            listContainer.removeAllViews();
            if (shown.isEmpty()) {
                listContainer.addView(buildEmptyRecordsView());
            } else {
                long now = System.currentTimeMillis();
                for (int i = 0; i < shown.size(); i++) {
                    View card = buildRecordCard(shown.get(i), now);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    if (i > 0) lp.topMargin = dp(9);
                    listContainer.addView(card, lp);
                }
            }
            refreshRecordsUi(false);
        }

        private void rebuildFilters(List<ScanRecordStore.ScanRecord> all) {
            filterRow.removeAllViews();
            if (all.isEmpty()) {
                filterScroll.setVisibility(View.GONE);
                return;
            }
            int distinctCategories = 0;
            for (ScanRecordStore.Category cat : ScanRecordStore.Category.values()) {
                for (ScanRecordStore.ScanRecord r : all) {
                    if (r.category() == cat) {
                        distinctCategories++;
                        break;
                    }
                }
            }
            if (distinctCategories <= 1) {
                filterScroll.setVisibility(View.GONE);
                return;
            }
            filterScroll.setVisibility(View.VISIBLE);
            filterRow.addView(filterChip("全部", null, 0), filterChipMargins(true));
            for (ScanRecordStore.Category cat : ScanRecordStore.Category.values()) {
                if (!recordStore.listByCategory(cat).isEmpty()) {
                    filterRow.addView(filterChip(categoryName(cat), cat, categoryColor(cat)),
                        filterChipMargins(false));
                }
            }
        }

        private LinearLayout.LayoutParams filterChipMargins(boolean first) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (!first) lp.leftMargin = dp(7);
            return lp;
        }

        private LinearLayout filterChip(String label, ScanRecordStore.Category cat, int dotColor) {
            boolean selected = activeFilter == cat;
            LinearLayout chip = new LinearLayout(MainActivity.this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setBackground(ripplePill(
                selected ? ACCENT : 0xFF17233B,
                selected ? 0x8893C5FD : 0x55334973));
            if (dotColor != 0 && !selected) {
                View dot = dotView(6, dotColor);
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(6), dp(6));
                dLp.rightMargin = dp(6);
                chip.addView(dot, dLp);
            }
            TextView tv = text(label, 12, selected ? FG : FG_2);
            tv.setTypeface(Typeface.create("sans-serif-medium", selected ? Typeface.BOLD : Typeface.NORMAL));
            chip.addView(tv);
            chip.setOnClickListener(v -> {
                activeFilter = cat;
                refresh();
            });
            return chip;
        }

        private View buildRecordCard(ScanRecordStore.ScanRecord record, long now) {
            int brandColor = categoryColor(record.category());
            int emblemBg = categorySoftBg(record.category());
            int emblemStroke = categorySoftStroke(record.category());

            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(shape(0xFF172440, 18, record.pinned() ? 0x77F59E0B : 0xFF283C63));

            // 上半区：可点击主卡片（直接进入设备）+ 右侧一键星标置顶
            LinearLayout topArea = new LinearLayout(MainActivity.this);
            topArea.setOrientation(LinearLayout.HORIZONTAL);
            topArea.setGravity(Gravity.CENTER_VERTICAL);
            topArea.setClickable(true);
            topArea.setFocusable(true);
            topArea.setPadding(dp(12), dp(11), dp(10), dp(10));
            topArea.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x3360A5FA),
                null,
                shape(Color.WHITE, 18, 0)));
            topArea.setOnClickListener(v -> launchFromRecord(record));
            card.addView(topArea, new LinearLayout.LayoutParams(-1, -2));

            TextView emblem = text(categoryMonogram(record.category()), 16, brandColor);
            emblem.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            emblem.setGravity(Gravity.CENTER);
            emblem.setBackground(shape(emblemBg, 13, emblemStroke));
            emblem.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(dp(40), dp(40));
            emLp.rightMargin = dp(11);
            topArea.addView(emblem, emLp);

            LinearLayout info = new LinearLayout(MainActivity.this);
            info.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1f);
            infoLp.rightMargin = dp(8);
            topArea.addView(info, infoLp);

            LinearLayout topLine = new LinearLayout(MainActivity.this);
            topLine.setOrientation(LinearLayout.HORIZONTAL);
            topLine.setGravity(Gravity.CENTER_VERTICAL);
            info.addView(topLine, new LinearLayout.LayoutParams(-1, -2));

            String titleText = record.displayName().isEmpty() ? "二维码" : record.displayName();
            TextView nameView = text(titleText, 15, FG);
            nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            topLine.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1f));

            if (record.pinned()) {
                TextView pinTag = text("置顶", 10, AMBER_BRIGHT);
                pinTag.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                pinTag.setPadding(dp(6), dp(2), dp(6), dp(2));
                pinTag.setBackground(shape(0x2AF59E0B, 999, 0x66F59E0B));
                LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(-2, -2);
                ptLp.leftMargin = dp(6);
                topLine.addView(pinTag, ptLp);
            }
            if (record.hasCustomName()) {
                TextView tag = text(categoryShortName(record.category()), 10, brandColor);
                tag.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tag.setPadding(dp(6), dp(2), dp(6), dp(2));
                tag.setBackground(shape(emblemBg, 999, emblemStroke));
                LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
                tagLp.leftMargin = dp(5);
                topLine.addView(tag, tagLp);
            }

            String relTime = ScanRecordStore.formatRelativeTime(record.lastUsedAt(), now);
            String summary = record.codeSummary().isEmpty() ? "" : record.codeSummary() + " · ";
            String usage = record.useCount() > 1 ? " · " + record.useCount() + "次" : "";
            TextView metaView = text(summary + relTime + usage, 11.5f, MUTED);
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            metaView.setPadding(0, dp(3), 0, 0);
            info.addView(metaView, new LinearLayout.LayoutParams(-1, -2));

            ImageView pinBtn = cardIconAction(
                record.pinned() ? R.drawable.ic_star_filled : R.drawable.ic_star,
                record.pinned() ? AMBER_BRIGHT : MUTED,
                record.pinned() ? "取消置顶 " + titleText : "置顶 " + titleText);
            if (record.pinned()) {
                pinBtn.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x38FBBF24),
                    shape(0xFF282218, 11, 0x66F59E0B),
                    shape(Color.WHITE, 11, 0)));
            }
            pinBtn.setOnClickListener(v -> toggleRecordPin(record, this::refresh));
            topArea.addView(pinBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

            // 细分隔线
            View divider = new View(MainActivity.this);
            divider.setBackgroundColor(0x2694A3B8);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.6f)));
            divLp.setMargins(dp(12), 0, dp(12), 0);
            card.addView(divider, divLp);

            // 下半区：带文字标签的清晰小操作栏（命名 · 桌面 · 分享码 · 删除）
            LinearLayout footBar = new LinearLayout(MainActivity.this);
            footBar.setOrientation(LinearLayout.HORIZONTAL);
            footBar.setGravity(Gravity.CENTER_VERTICAL);
            footBar.setPadding(dp(8), dp(6), dp(8), dp(7));
            card.addView(footBar, new LinearLayout.LayoutParams(-1, -2));

            View editAction = cardMiniAction("命名", R.drawable.ic_edit, ACCENT_LIGHT, "重命名 " + titleText);
            editAction.setOnClickListener(v -> showRenameRecordDialog(record, this::refresh));
            footBar.addView(editAction, new LinearLayout.LayoutParams(0, dp(32), 1f));

            View shortcutAction = cardMiniAction("桌面", R.drawable.ic_shortcut, FG_2, "添加桌面图标 " + titleText);
            shortcutAction.setOnClickListener(v -> pinRecordToHomeScreen(record));
            footBar.addView(shortcutAction, new LinearLayout.LayoutParams(0, dp(32), 1f));

            if (QrShareCard.isShareableCampusCode(record.rawCode())) {
                View shareAction = cardMiniAction("分享码", R.drawable.ic_qr_share, 0xFF6EE7B7, "生成二维码分享 " + titleText);
                shareAction.setOnClickListener(v -> showQrShareDialog(record));
                footBar.addView(shareAction, new LinearLayout.LayoutParams(0, dp(32), 1f));
            }

            View deleteAction = cardMiniAction("删除", R.drawable.ic_delete, DANGER, "删除 " + titleText);
            deleteAction.setOnClickListener(v -> showDeleteRecordConfirm(record, this::refresh));
            footBar.addView(deleteAction, new LinearLayout.LayoutParams(0, dp(32), 1f));

            return card;
        }

        private LinearLayout cardMiniAction(String label, int iconRes, int tint, String desc) {
            LinearLayout btn = new LinearLayout(MainActivity.this);
            btn.setOrientation(LinearLayout.HORIZONTAL);
            btn.setGravity(Gravity.CENTER);
            btn.setClickable(true);
            btn.setFocusable(true);
            btn.setContentDescription(desc);
            btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x3060A5FA),
                null,
                shape(Color.WHITE, 10, 0)));

            ImageView iv = new ImageView(MainActivity.this);
            iv.setImageResource(iconRes);
            iv.setImageTintList(ColorStateList.valueOf(tint));
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(14), dp(14));
            iLp.rightMargin = dp(4);
            btn.addView(iv, iLp);

            TextView tv = text(label, 11.5f, tint);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setSingleLine(true);
            tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            btn.addView(tv);
            return btn;
        }

        private ImageView cardIconAction(int iconRes, int tint, String desc) {
            ImageView btn = new ImageView(MainActivity.this);
            btn.setImageResource(iconRes);
            btn.setImageTintList(ColorStateList.valueOf(tint));
            btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            btn.setPadding(dp(9), dp(9), dp(9), dp(9));
            btn.setClickable(true);
            btn.setFocusable(true);
            btn.setContentDescription(desc);
            btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x3860A5FA),
                shape(0xFF203052, 11, 0x553B527E),
                shape(Color.WHITE, 11, 0)));
            return btn;
        }

        private View buildEmptyRecordsView() {
            LinearLayout box = new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(dp(20), dp(30), dp(20), dp(26));
            box.setBackground(shape(SURFACE_WELL, 20, LINE));

            ImageView ico = new ImageView(MainActivity.this);
            ico.setImageResource(R.drawable.ic_history);
            ico.setImageTintList(ColorStateList.valueOf(ACCENT_GLOW));
            ico.setPadding(dp(14), dp(14), dp(14), dp(14));
            ico.setBackground(shape(ACCENT_SOFT, 999, 0x553B7CF6));
            ico.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(54), dp(54));
            iLp.bottomMargin = dp(14);
            box.addView(ico, iLp);

            TextView t = text("还没有常用设备记录", 15.5f, FG);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            box.addView(t);

            TextView sub = text("扫过的饮水机、洗衣机、吹风机等会自动保存在本机\n下次点击卡片就能直达，还能自定义起名", 12.5f, MUTED);
            sub.setGravity(Gravity.CENTER);
            sub.setLineSpacing(dp(3), 1f);
            sub.setPadding(0, dp(7), 0, 0);
            box.addView(sub);
            return box;
        }
    }

    private void showRenameRecordDialog(ScanRecordStore.ScanRecord record, Runnable onChanged) {
        if (renameDialog != null) renameDialog.dismiss();
        boolean standalone = recordsSheet == null;
        if (standalone) paused = true;

        LinearLayout content = dialogContainer();
        int brandColor = categoryColor(record.category());
        content.addView(dialogPill(
            categoryName(record.category()),
            categorySoftBg(record.category()),
            brandColor,
            categorySoftStroke(record.category())));

        TextView title = text("为设备命名", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);

        String subInfo = record.codeSummary().isEmpty() ? record.defaultName() : record.codeSummary();
        TextView subtitle = text("设备标识：" + subInfo, 12.5f, MUTED);
        subtitle.setPadding(0, 0, 0, dp(12));
        content.addView(subtitle);

        int limit = ScanRecordStore.MAX_CUSTOM_NAME_CODE_POINTS;
        EditText input = ujingInput("例如：3号楼2层饮水机", InputType.TYPE_CLASS_TEXT, limit);
        // LengthFilter counts UTF-16 units, while stored names are capped in Unicode code points.
        input.setFilters(new InputFilter[]{(source, start, end, dest, dstart, dend) -> {
            int remaining = limit - Character.codePointCount(dest, 0, dstart)
                - Character.codePointCount(dest, dend, dest.length());
            if (remaining <= 0) return "";
            if (Character.codePointCount(source, start, end) <= remaining) return null;
            return source.subSequence(start, Character.offsetByCodePoints(source, start, remaining));
        }});
        input.setText(record.customName());
        input.setSelection(input.getText().length());
        content.addView(input, new LinearLayout.LayoutParams(-1, dp(50)));

        // 快捷命名标签，单手一点即填
        HorizontalScrollView presetScroll = new HorizontalScrollView(this);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetScroll.addView(presetRow);
        LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(-1, -2);
        psLp.topMargin = dp(10);
        psLp.bottomMargin = dp(14);
        content.addView(presetScroll, psLp);

        String[] presets = switch (record.category()) {
            case XIAOLIAN -> new String[]{"楼层饮水机", "宿舍热水", "1号饮水机", "澡堂水控"};
            case UJING -> new String[]{"1号洗衣机", "2号洗衣机", "烘干机", "洗鞋机"};
            case PANGGUAI -> new String[]{"走廊吹风机", "宿舍饮水机", "宿舍吹风机", "热水机"};
            case OTHER -> new String[]{"楼下贩卖机", "食堂收款码", "常用链接", "快捷码"};
        };
        for (int i = 0; i < presets.length; i++) {
            String preset = presets[i];
            TextView chip = text(preset, 11.5f, FG_2);
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            chip.setBackground(ripplePill(0xFF17233B, 0x55334973));
            chip.setOnClickListener(v -> {
                input.setText(preset);
                input.setSelection(preset.length());
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) cLp.leftMargin = dp(6);
            presetRow.addView(chip, cLp);
        }
        if (record.hasCustomName()) {
            TextView reset = text("恢复默认", 11.5f, AMBER_BRIGHT);
            reset.setPadding(dp(10), dp(5), dp(10), dp(5));
            reset.setBackground(ripplePill(0xFF282218, 0x66F59E0B));
            reset.setOnClickListener(v -> input.setText(""));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-2, -2);
            rLp.leftMargin = dp(6);
            presetRow.addView(reset, rLp);
        }

        AlertDialog dialog = createStyledDialog(content, LINE_STRONG);
        renameDialog = dialog;

        LinearLayout actions = new LinearLayout(this);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        Button cancel = secondaryButton("取消");
        Button save = primaryButton("保存名称");
        addAction(actions, cancel, 48);
        addAction(actions, save, 48);
        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> {
            ScanRecordStore.ScanRecord updated = recordStore.rename(record.id(), input.getText().toString());
            if (updated != null) DeviceShortcutManager.updateShortcutAsync(this, updated);
            refreshRecordsUi(true);
            refreshUjingBusyBarIfVisible();
            if (onChanged != null) onChanged.run();
            dialog.dismiss();
        });

        dialog.setOnDismissListener(ignored -> {
            if (renameDialog != dialog) return;
            renameDialog = null;
            if (standalone && recordsSheet == null && !returningFromTarget && !hasBlockingModal()) {
                resumeScanning();
            }
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        input.requestFocus();
    }

    private void showDeleteRecordConfirm(ScanRecordStore.ScanRecord record, Runnable onDeleted) {
        if (record == null) return;
        if (deleteRecordDialog != null) deleteRecordDialog.dismiss();

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("确认删除", DANGER_BG, DANGER, DANGER_LINE));

        TextView title = text("删除这条设备记录？", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(8));
        content.addView(title);

        // 展示即将删除的目标记录卡片，防止手滑删错常用设备
        int brandColor = categoryColor(record.category());
        LinearLayout previewBox = new LinearLayout(this);
        previewBox.setOrientation(LinearLayout.HORIZONTAL);
        previewBox.setGravity(Gravity.CENTER_VERTICAL);
        previewBox.setPadding(dp(12), dp(11), dp(12), dp(11));
        previewBox.setBackground(shape(SURFACE_WELL, 16, LINE));
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-1, -2);
        pbLp.bottomMargin = dp(4);
        content.addView(previewBox, pbLp);

        TextView emblem = text(categoryMonogram(record.category()), 15, brandColor);
        emblem.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        emblem.setGravity(Gravity.CENTER);
        emblem.setBackground(shape(categorySoftBg(record.category()), 11, categorySoftStroke(record.category())));
        emblem.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        emLp.rightMargin = dp(10);
        previewBox.addView(emblem, emLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        previewBox.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        String displayName = record.displayName().isEmpty() ? "二维码" : record.displayName();
        TextView nameView = text(displayName, 14.5f, FG);
        nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(nameView);

        String sub = record.codeSummary().isEmpty()
            ? categoryName(record.category())
            : categoryName(record.category()) + " · " + record.codeSummary();
        TextView subView = text(sub, 12, MUTED);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        subView.setPadding(0, dp(2), 0, 0);
        info.addView(subView);

        addDialogText(content, "删除后无法恢复，下次扫码仍可重新保存。", MUTED);

        AlertDialog dialog = createStyledDialog(content, DANGER_LINE);
        deleteRecordDialog = dialog;

        LinearLayout actions = new LinearLayout(this);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.topMargin = dp(6);
        content.addView(actions, actLp);
        Button cancel = secondaryButton("取消");
        Button confirm = dangerButton("确认删除");
        addAction(actions, cancel, 48);
        addAction(actions, confirm, 48);
        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            ScanRecordStore.ScanRecord removed = recordStore.deleteAndReturn(record.id());
            if (removed != null) DeviceShortcutManager.disableShortcutsAsync(this, List.of(removed));
            refreshRecordsUi(true);
            refreshUjingBusyBarIfVisible();
            if (onDeleted != null) onDeleted.run();
            setStatus("已删除记录", Tone.IDLE);
            dialog.dismiss();
        });
        dialog.setOnDismissListener(ignored -> {
            if (deleteRecordDialog == dialog) deleteRecordDialog = null;
        });
        dialog.show();
    }

    private void showClearRecordsConfirm(Runnable onCleared) {
        if (clearRecordsDialog != null) clearRecordsDialog.dismiss();
        LinearLayout content = dialogContainer();
        content.addView(dialogPill("确认操作", DANGER_BG, DANGER, DANGER_LINE));

        TextView title = text("清空设备记录？", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);
        addDialogText(content, "将删除本机保存的扫码记录、置顶和自定义名称，删除后无法恢复。", MUTED);

        AlertDialog dialog = createStyledDialog(content, DANGER_LINE);
        clearRecordsDialog = dialog;

        int nonCampus = recordStore.countNonCampus();
        if (nonCampus > 0 && nonCampus < recordStore.count()) {
            Button clearOther = secondaryButton("仅清除非校园记录（" + nonCampus + " 条）");
            LinearLayout.LayoutParams coLp = new LinearLayout.LayoutParams(-1, dp(46));
            coLp.topMargin = dp(4);
            coLp.bottomMargin = dp(8);
            content.addView(clearOther, coLp);
            clearOther.setOnClickListener(v -> {
                List<ScanRecordStore.ScanRecord> removed = recordStore.deleteNonCampus();
                DeviceShortcutManager.disableShortcutsAsync(this, removed);
                refreshRecordsUi(true);
                refreshUjingBusyBarIfVisible();
                if (onCleared != null) onCleared.run();
                setStatus("已清除 " + removed.size() + " 条非校园记录", Tone.IDLE);
                dialog.dismiss();
            });
        }

        LinearLayout actions = new LinearLayout(this);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.topMargin = dp(4);
        content.addView(actions, actLp);
        Button cancel = secondaryButton("取消");
        Button confirm = dangerButton("确认清空全部");
        addAction(actions, cancel, 48);
        addAction(actions, confirm, 48);
        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            List<ScanRecordStore.ScanRecord> removed = recordStore.clearAllAndReturn();
            DeviceShortcutManager.disableShortcutsAsync(this, removed);
            refreshRecordsUi(true);
            refreshUjingBusyBarIfVisible();
            if (onCleared != null) onCleared.run();
            setStatus("已清空全部设备记录", Tone.IDLE);
            dialog.dismiss();
        });
        dialog.setOnDismissListener(ignored -> {
            if (clearRecordsDialog == dialog) clearRecordsDialog = null;
        });
        dialog.show();
    }

    private void showQrShareDialog(ScanRecordStore.ScanRecord record) {
        if (record == null || !QrShareCard.isShareableCampusCode(record.rawCode())) return;
        if (qrShareDialog != null) qrShareDialog.dismiss();

        Bitmap card = QrShareCard.renderShareCard(
            record.rawCode(), record.displayName(),
            categoryName(record.category()), categoryColor(record.category()));
        if (card == null) {
            Toast.makeText(this, "当前设备码暂不支持生成分享图", Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("分享给室友", OK_SOFT, 0xFF6EE7B7, 0x5510B981));

        TextView title = text(record.displayName(), 19, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);
        addDialogText(content, "室友可直接扫此二维码，或点下方按钮发到微信/QQ。", MUTED);

        ImageView previewImg = new ImageView(this);
        previewImg.setImageBitmap(card);
        previewImg.setAdjustViewBounds(true);
        previewImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewImg.setBackground(shape(Color.WHITE, 16, LINE_STRONG));
        previewImg.setClipToOutline(true);
        previewImg.setContentDescription(record.displayName() + " 分享二维码");
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(-1, -2);
        imgLp.bottomMargin = dp(14);
        content.addView(previewImg, imgLp);

        AlertDialog dialog = createStyledDialog(content, 0x6610B981);
        qrShareDialog = dialog;

        LinearLayout actions = new LinearLayout(this);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        Button close = secondaryButton("关闭");
        Button share = primaryButton("分享图片");
        addAction(actions, close, 48);
        addAction(actions, share, 48);
        close.setOnClickListener(v -> dialog.dismiss());
        share.setOnClickListener(v -> {
            share.setEnabled(false);
            share.setText("生成中…");
            Bitmap snapshot = card.copy(Bitmap.Config.ARGB_8888, false);
            if (snapshot == null) {
                share.setEnabled(true);
                share.setText("分享图片");
                Toast.makeText(this, "生成分享图片失败", Toast.LENGTH_SHORT).show();
                return;
            }
            photoExecutor.execute(() -> {
                Uri shareUri = null;
                try {
                    File png = QrShareCard.writeSharePng(getApplicationContext(), snapshot);
                    shareUri = QrShareCard.toShareUri(getApplicationContext(), png);
                } catch (IOException | RuntimeException ignored) {
                    // Handled on UI thread.
                } finally {
                    snapshot.recycle();
                }
                Uri readyUri = shareUri;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || qrShareDialog != dialog || !dialog.isShowing()) return;
                    share.setEnabled(true);
                    share.setText("分享图片");
                    if (readyUri == null) {
                        Toast.makeText(this, "生成分享图片失败，请重试", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Intent send = new Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, readyUri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try {
                        startActivity(Intent.createChooser(send, "分享校园设备二维码"));
                    } catch (ActivityNotFoundException | SecurityException ex) {
                        Toast.makeText(this, "没有找到可分享的应用", Toast.LENGTH_SHORT).show();
                    }
                });
            });
        });

        dialog.setOnDismissListener(ignored -> {
            previewImg.setImageDrawable(null);
            card.recycle();
            if (qrShareDialog == dialog) qrShareDialog = null;
        });
        dialog.show();
    }

    private void showFeedbackDialog() {
        if (paused || hasBlockingModal()) return;
        paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("反馈与适配", ACCENT_SOFT, ACCENT_LIGHT, 0x553B7CF6));

        TextView title = text("反馈新设备码或建议", 20, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        content.addView(title);
        addDialogText(content, "在昌吉学院遇到暂未适配的设备码、识图异常，或想要更顺手的功能，可前往官网直接匿名留言（绝不自动上传任何二维码内容）。", MUTED);

        String envInfo = "mj扫码器 v" + currentVersionName + " (" + currentVersionCode + ") · Android "
            + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MANUFACTURER + " " + Build.MODEL;
        TextView envBox = text(envInfo, 12, ACCENT_LIGHT);
        envBox.setLineSpacing(dp(2), 1f);
        envBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        envBox.setBackground(shape(SURFACE_WELL, 14, LINE));
        LinearLayout.LayoutParams envLp = new LinearLayout.LayoutParams(-1, -2);
        envLp.bottomMargin = dp(14);
        content.addView(envBox, envLp);

        AlertDialog dialog = createStyledDialog(content, LINE_STRONG);
        feedbackDialog = dialog;

        LinearLayout actions = new LinearLayout(this);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        Button copyEnv = secondaryButton("复制机型信息");
        Button goWeb = primaryButton("去官网留言");
        addAction(actions, copyEnv, 48);
        addAction(actions, goWeb, 48);
        copyEnv.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("mj扫码器设备信息", envInfo));
                Toast.makeText(this, "已复制机型信息", Toast.LENGTH_SHORT).show();
            }
        });
        goWeb.setOnClickListener(v -> {
            if (launchBrowserUrl(FEEDBACK_URL)) {
                setStatus("已打开官网反馈箱", Tone.ACCENT);
                dialog.dismiss();
            } else {
                Toast.makeText(this, "未能打开浏览器，请访问 laodakebiao.top", Toast.LENGTH_SHORT).show();
            }
        });

        LinearLayout closeRow = new LinearLayout(this);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(-1, -2);
        closeLp.topMargin = dp(6);
        content.addView(closeRow, closeLp);
        Button close = tintedButton("关闭", Color.TRANSPARENT, MUTED, 0);
        addAction(closeRow, close, 42);
        close.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (feedbackDialog != dialog) return;
            feedbackDialog = null;
            if (!returningFromTarget && !hasBlockingModal()) resumeScanning();
        });
        dialog.show();
    }

    private static String categoryName(ScanRecordStore.Category category) {
        return switch (category) {
            case PANGGUAI -> "胖乖生活";
            case XIAOLIAN -> "智慧笑联";
            case UJING -> "U净洗衣";
            case OTHER -> "其他二维码";
        };
    }

    private static String categoryShortName(ScanRecordStore.Category category) {
        return switch (category) {
            case PANGGUAI -> "胖乖";
            case XIAOLIAN -> "笑联";
            case UJING -> "U净";
            case OTHER -> "其他";
        };
    }

    private static String categoryMonogram(ScanRecordStore.Category category) {
        return switch (category) {
            case PANGGUAI -> "胖";
            case XIAOLIAN -> "联";
            case UJING -> "U";
            case OTHER -> "码";
        };
    }

    private static int categoryColor(ScanRecordStore.Category category) {
        return switch (category) {
            case PANGGUAI -> SKY_DOT;
            case XIAOLIAN -> 0xFFA5B4FC;
            case UJING -> 0xFF34D399;
            case OTHER -> AMBER_BRIGHT;
        };
    }

    private static int categorySoftBg(ScanRecordStore.Category category) {
        return switch (category) {
            case PANGGUAI -> 0x2238BDF8;
            case XIAOLIAN -> 0x26818CF8;
            case UJING -> 0x2410B981;
            case OTHER -> 0x24F59E0B;
        };
    }

    private static int categorySoftStroke(ScanRecordStore.Category category) {
        return switch (category) {
            case PANGGUAI -> 0x5538BDF8;
            case XIAOLIAN -> 0x55818CF8;
            case UJING -> 0x5510B981;
            case OTHER -> 0x55F59E0B;
        };
    }

    private GradientDrawable topRoundedShape(int color, int radiusDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        float r = dp(radiusDp);
        d.setColor(color);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private RippleDrawable secondaryTileBg() {
        return new RippleDrawable(
            ColorStateList.valueOf(0x3860A5FA),
            shape(SURFACE_ELEVATED, 18, LINE_STRONG),
            shape(Color.WHITE, 18, 0));
    }

    private RippleDrawable gradientTileBg(int topColor, int bottomColor, int rippleColor) {
        GradientDrawable grad = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
        grad.setCornerRadius(dp(18));
        grad.setStroke(dp(1), 0x33FFFFFF);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), grad, shape(Color.WHITE, 18, 0));
    }

    // ── UI 组件工具 ────────────────────────────────────────────────

    private LinearLayout dialogContainer() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22), dp(22), dp(22), dp(18));
        content.setFocusableInTouchMode(true);
        return content;
    }

    private AlertDialog createStyledDialog(LinearLayout content, int borderColor) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).create();
        dialog.setOnShowListener(ignored -> {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(shape(SURFACE_SOLID, 26, borderColor));
                window.setDimAmount(0.68f);
            }
        });
        return dialog;
    }

    private TextView dialogPill(String label, int bg, int fg, int stroke) {
        TextView pill = text(label, 11.5f, fg);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pill.setBackground(shape(bg, 999, stroke));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        pill.setLayoutParams(lp);
        return pill;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, float size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setFontFeatureSettings("kern");
        return t;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private RippleDrawable ripplePill(int bg, int stroke) {
        return new RippleDrawable(
            ColorStateList.valueOf(0x4060A5FA),
            shape(bg, 999, stroke),
            shape(Color.WHITE, 999, 0));
    }

    private RippleDrawable gradientButtonBg(int topColor, int bottomColor, int rippleColor) {
        GradientDrawable grad = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
        grad.setCornerRadius(dp(15));
        grad.setStroke(dp(1), 0x33FFFFFF);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), grad, shape(Color.WHITE, 15, 0));
    }

    private RippleDrawable secondaryButtonBg() {
        return new RippleDrawable(
            ColorStateList.valueOf(0x3860A5FA),
            shape(SURFACE_ELEVATED, 15, LINE_STRONG),
            shape(Color.WHITE, 15, 0));
    }

    private Button primaryButton(String label) {
        return baseButton(label, FG, gradientButtonBg(ACCENT, ACCENT_DEEP, 0x44FFFFFF));
    }

    private Button emeraldButton(String label) {
        return baseButton(label, FG, gradientButtonBg(OK, OK_DEEP, 0x44FFFFFF));
    }

    private Button secondaryButton(String label) {
        return baseButton(label, FG, secondaryButtonBg());
    }

    private Button dangerButton(String label) {
        return baseButton(label, DANGER, new RippleDrawable(
            ColorStateList.valueOf(0x38F87171),
            shape(DANGER_BG, 15, DANGER_LINE),
            shape(Color.WHITE, 15, 0)));
    }

    private Button tintedButton(String label, int bg, int fg, int stroke) {
        return baseButton(label, fg, new RippleDrawable(
            ColorStateList.valueOf(0x3860A5FA),
            shape(bg, 14, stroke),
            shape(Color.WHITE, 14, 0)));
    }

    private Button baseButton(String label, int textColor, Drawable bg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setTextColor(textColor);
        b.setBackground(bg);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setElevation(0);
        b.setStateListAnimator(null);
        return b;
    }

    private void addAction(LinearLayout row, View button, int heightDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(heightDp), 1);
        p.setMargins(dp(4), dp(2), dp(4), dp(2));
        row.addView(button, p);
    }

    private void addDockTile(LinearLayout row, View tile) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(60), 1);
        p.setMargins(dp(3), dp(2), dp(3), dp(2));
        row.addView(tile, p);
    }

    private final class IconButton extends LinearLayout {
        private final ImageView icon;
        private final TextView label;

        IconButton(String value, int iconRes, int iconTint, RippleDrawable background) {
            super(MainActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setClickable(true);
            setFocusable(true);
            setBackground(background);
            setPadding(dp(8), 0, dp(8), 0);

            icon = new ImageView(getContext());
            icon.setImageResource(iconRes);
            setIconTint(iconTint);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(19), dp(19));
            iconParams.setMarginEnd(dp(8));
            addView(icon, iconParams);

            label = text(value, 14, FG);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label, new LinearLayout.LayoutParams(-2, -2));
            setContentDescription(value);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }

        void setLabel(String value) {
            label.setText(value);
            setContentDescription(value);
        }

        void setLabelColor(int color) {
            label.setTextColor(color);
        }

        void setIconTint(int color) {
            icon.setImageTintList(ColorStateList.valueOf(color));
        }
    }

    /** 底部三格精致操作砖（图标在上 + 标签在下 + 可选右上角数量角标） */
    private final class DockTile extends FrameLayout {
        private final ImageView icon;
        private final TextView label;
        private final TextView badge;

        DockTile(String value, int iconRes, int iconTint, RippleDrawable background) {
            super(MainActivity.this);
            setClickable(true);
            setFocusable(true);
            setBackground(background);

            LinearLayout inner = new LinearLayout(getContext());
            inner.setOrientation(LinearLayout.VERTICAL);
            inner.setGravity(Gravity.CENTER);
            inner.setPadding(dp(4), dp(7), dp(4), dp(7));
            addView(inner, new FrameLayout.LayoutParams(-1, -1));

            icon = new ImageView(getContext());
            icon.setImageResource(iconRes);
            setIconTint(iconTint);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            iconLp.bottomMargin = dp(5);
            inner.addView(icon, iconLp);

            label = text(value, 11.5f, FG);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            inner.addView(label, new LinearLayout.LayoutParams(-2, -2));

            badge = text("", 10, FG);
            badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(dp(18));
            badge.setPadding(dp(5), dp(1), dp(5), dp(1));
            badge.setBackground(shape(ACCENT, 999, 0x5593C5FD));
            badge.setVisibility(GONE);
            badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(-2, dp(18), Gravity.TOP | Gravity.END);
            bLp.setMargins(0, dp(6), dp(7), 0);
            addView(badge, bLp);

            setContentDescription(value);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }

        void setLabel(String value) {
            label.setText(value);
            setContentDescription(value);
        }

        void setLabelColor(int color) {
            label.setTextColor(color);
        }

        void setIconTint(int color) {
            icon.setImageTintList(ColorStateList.valueOf(color));
        }

        void setBadgeCount(int count) {
            if (count <= 0) {
                badge.setVisibility(GONE);
                setContentDescription(label.getText());
            } else {
                badge.setText(count > 99 ? "99+" : String.valueOf(count));
                badge.setVisibility(VISIBLE);
                setContentDescription(label.getText() + "，共 " + count + " 条");
            }
        }
    }

    // ── 自定义绘制视图 ─────────────────────────────────────────────

    private final class FinderView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path corners = new Path();
        private final RectF box = new RectF();
        private final float trailHeight = dp(34);
        private final LinearGradient scanVeilDown = new LinearGradient(
            0, -trailHeight, 0, 0, 0x003B7CF6, 0x3D3B7CF6, Shader.TileMode.CLAMP);
        private final LinearGradient scanVeilUp = new LinearGradient(
            0, 0, 0, trailHeight, 0x3D3B7CF6, 0x003B7CF6, Shader.TileMode.CLAMP);
        private LinearGradient scrimGradient;
        private LinearGradient scanLineGradient;
        private LinearGradient cornerGradient;
        private float cornerRadius;
        private float beamInset;
        private boolean hasScanBounds;
        private ValueAnimator scan;
        private float fraction = 0.5f;
        private boolean movingDown = true;

        FinderView(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w <= 0 || h <= 0) return;
            scrimGradient = new LinearGradient(0, 0, 0, h,
                new int[]{0xD4090F1D, 0xB0090F1D, 0xD8090F1D}, null, Shader.TileMode.CLAMP);
            if (!hasScanBounds) updateScanWindow(0, 0, w, h);
        }

        void setScanBounds(int left, int top, int right, int bottom) {
            hasScanBounds = true;
            updateScanWindow(left, top, right, bottom);
        }

        private void updateScanWindow(int left, int top, int right, int bottom) {
            int boundsW = right - left;
            int boundsH = bottom - top;
            float side = Math.max(dp(120), Math.min(Math.min(boundsW - dp(60), boundsH - dp(84)), dp(288)));
            // Keep the aperture inside the scan area in compact windows.
            side = Math.min(side, Math.min(boundsW, boundsH - dp(38)));
            if (side <= 0) {
                box.setEmpty();
                path.rewind();
                invalidate();
                return;
            }
            float x = left + (boundsW - side) / 2f;
            float y = top + (boundsH - side - dp(38)) / 2f;
            if (box.left == x && box.top == y && box.right == x + side && box.bottom == y + side) return;
            box.set(x, y, x + side, y + side);
            cornerRadius = Math.min(dp(28), side / 2f);
            path.rewind();
            path.addRoundRect(box, cornerRadius, cornerRadius, Path.Direction.CW);
            buildCorners(Math.min(dp(40), side / 2f));
            beamInset = Math.min(dp(14), side / 4f);
            scanLineGradient = new LinearGradient(
                box.left + beamInset, 0, box.right - beamInset, 0,
                new int[]{0x0060A5FA, 0xCC60A5FA, 0xFFF8FAFC, 0xCC60A5FA, 0x0060A5FA},
                new float[]{0f, 0.22f, 0.5f, 0.78f, 1f},
                Shader.TileMode.CLAMP);
            cornerGradient = new LinearGradient(
                box.left, box.top, box.right, box.bottom,
                new int[]{0xFFFFFFFF, 0xFFBAE6FD, 0xFF60A5FA},
                null,
                Shader.TileMode.CLAMP);
            invalidate();
        }

        private void buildCorners(float length) {
            float l = box.left, t = box.top, r = box.right, b = box.bottom;
            float diameter = 2 * cornerRadius;
            corners.rewind();
            corners.moveTo(l, t + length);
            corners.arcTo(l, t, l + diameter, t + diameter, 180, 90, false);
            corners.lineTo(l + length, t);

            corners.moveTo(r - length, t);
            corners.arcTo(r - diameter, t, r, t + diameter, 270, 90, false);
            corners.lineTo(r, t + length);

            corners.moveTo(r, b - length);
            corners.arcTo(r - diameter, b - diameter, r, b, 0, 90, false);
            corners.lineTo(r - length, b);

            corners.moveTo(l + length, b);
            corners.arcTo(l, b - diameter, l + diameter, b, 90, 90, false);
            corners.lineTo(l, b - length);
        }

        void setRunning(boolean running) {
            if (running && scan == null) {
                scan = ValueAnimator.ofFloat(0.10f, 0.90f);
                scan.setDuration(2200);
                scan.setInterpolator(new LinearInterpolator());
                scan.setRepeatCount(ValueAnimator.INFINITE);
                scan.setRepeatMode(ValueAnimator.REVERSE);
                scan.addUpdateListener(a -> {
                    float next = (float) a.getAnimatedValue();
                    movingDown = next >= fraction;
                    fraction = next;
                    invalidate();
                });
                scan.start();
            } else if (!running && scan != null) {
                scan.cancel();
                scan = null;
                invalidate();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            setRunning(false);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (scrimGradient == null) return;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            paint.setShader(scrimGradient);
            canvas.save();
            canvas.clipOutPath(path);
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            canvas.restore();
            if (box.isEmpty()) return;

            if (scan != null) {
                float y = box.top + box.height() * fraction;
                canvas.save();
                canvas.clipPath(path);
                canvas.translate(0, y);

                paint.setShader(movingDown ? scanVeilDown : scanVeilUp);
                canvas.drawRect(box.left, movingDown ? -trailHeight : 0f,
                    box.right, movingDown ? 0f : trailHeight, paint);

                paint.setShader(scanLineGradient);
                paint.setShadowLayer(dp(10), 0, 0, ACCENT_GLOW);
                canvas.drawRoundRect(box.left + beamInset, -dp(1),
                    box.right - beamInset, dp(1.2f), dp(2), dp(2), paint);
                paint.clearShadowLayer();
                canvas.restore();
            }

            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0x4060A5FA);
            canvas.drawRoundRect(box, cornerRadius, cornerRadius, paint);

            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(7));
            paint.setColor(0xCC090F1D);
            canvas.drawPath(corners, paint);

            paint.setStrokeWidth(dp(4));
            paint.setColor(Color.WHITE);
            paint.setShader(cornerGradient);
            canvas.drawPath(corners, paint);
            paint.setShader(null);
        }
    }

    private final class FocusView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float x, y;
        private ValueAnimator animator;
        private float progress = 1f;

        FocusView(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void show(float x, float y) {
            clear();
            this.x = x;
            this.y = y;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(1050);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        void clear() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            progress = 1f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (progress >= 1f) return;
            float scale = 1.22f - 0.22f * Math.min(progress * 4.5f, 1f);
            float r = dp(28) * scale;
            int alpha = Math.round(255 * Math.min(1f, (1f - progress) * 3.2f));
            paint.setColor(ACCENT_LIGHT);
            paint.setAlpha(alpha);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.8f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawRoundRect(x - r, y - r, x + r, y + r, dp(12), dp(12), paint);

            float tick = dp(5);
            canvas.drawLine(x - tick, y, x + tick, y, paint);
            canvas.drawLine(x, y - tick, x, y + tick, paint);
        }
    }
}
