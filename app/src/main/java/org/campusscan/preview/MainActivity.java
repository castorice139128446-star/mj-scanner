package org.campusscan.preview;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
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
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.*;
import androidx.camera.core.Camera;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.FileProvider;
import androidx.core.os.BundleCompat;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.*;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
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

    private static final String DEFAULT_FOCUS_HINT = "自动对焦 · 轻点对焦 · 双指缩放";
    private static final String UPDATE_PREFS = "mj_updates";
    private static final String KEY_IGNORED_VERSION = "ignored_version_code";
    private static final String KEY_INSTALL_PERMISSION_UPDATE = "install_permission_update";
    private static final String IN_APP_UPDATE_PREFIX = "mj-scanner-update-";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    // Share a queue across Activity recreation so cleanup and downloads cannot race.
    private static final Executor UPDATE_FILES = Executors.newSingleThreadExecutor();

    private enum Tone { IDLE, ACCENT, OK, WARN }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService ujingExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService updateExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean processing = new AtomicBoolean(false);
    private final BarcodeScanner scanner = BarcodeScanning.getClient(
        new BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build());
    private final ScanGate gate = new ScanGate();

    private PreviewView preview;
    private FinderView finder;
    private FocusView focusView;
    private TextView status, focusHint;
    private View statusDot;
    private IconButton cameraButton, torchButton;
    private LinearLayout recovery, ujingChip;
    private TextView ujingChipText;
    private View ujingChipDot;
    private LinearLayout updateBadge;
    private TextView updateBadgeText;
    private View updateBadgeDot;

    private Camera camera;
    private ProcessCameraProvider provider;
    private DeviceCode recoveryCode;
    private String recoveryRaw;
    private String returnNotice;
    private UjingAuthStore ujingAuth;
    private SharedPreferences updatePrefs;
    private AlertDialog ujingDialog, otherQrDialog;
    private UpdateDownloadDialog updateDialog;
    private UjingLoginForm ujingForm;
    private UpdateChecker.Result pendingUpdate;
    private boolean updateChecking;
    private boolean captchaInFlight;
    private long captchaReadyAt;
    private volatile boolean paused, foreground;
    private boolean starting, torch, returningFromTarget, askedPermission;
    private boolean ignoreTapForScale;
    private int focusGeneration;
    private int currentVersionCode = 19;
    private String currentVersionName = "1.1.3";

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
                paused = false;
                return;
            }
            paused = true;
            recovery.setVisibility(View.GONE);
            try {
                scanPhoto(InputImage.fromFilePath(this, uri));
            } catch (Exception ex) {
                paused = false;
                setStatus("图片无法读取，请换一张照片", Tone.WARN);
            }
        });

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        askedPermission = state != null && state.getBoolean("askedCamera");
        captchaReadyAt = state == null ? 0 : state.getLong("captchaReadyAt");
        ujingAuth = new UjingAuthStore(this);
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
        if (state != null) {
            UpdateChecker.Result awaitingPermission = BundleCompat.getSerializable(
                state, KEY_INSTALL_PERMISSION_UPDATE, UpdateChecker.Result.class);
            if (awaitingPermission != null && awaitingPermission.latestVersionCode() > currentVersionCode) {
                pendingUpdate = awaitingPermission;
                refreshUpdateBadge(false);
                showUpdateDialog(awaitingPermission);
                if (updateDialog != null) updateDialog.showPermissionPrompt();
            }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        }
        checkForUpdates(false);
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
        root.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[]{BG, BG_ALT, BG}));
        setContentView(root);

        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        preview.setContentDescription("相机取景画面，轻点可对焦，双指可缩放");
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        finder = new FinderView(this);
        root.addView(finder, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout safe = new LinearLayout(this);
        safe.setOrientation(LinearLayout.VERTICAL);
        root.addView(safe, new FrameLayout.LayoutParams(-1, -1));
        safe.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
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

        focusHint = text("允许相机权限，开始扫码", 12, FG_2);
        focusHint.setGravity(Gravity.CENTER);
        focusHint.setPadding(dp(14), dp(6), dp(14), dp(6));
        focusHint.setSingleLine(true);
        focusHint.setEllipsize(TextUtils.TruncateAt.END);
        focusHint.setBackground(shape(0xB80B1222, 999, 0x3394A3B8));
        FrameLayout.LayoutParams fh = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fh.setMargins(dp(20), 0, dp(20), 0);
        scanArea.addView(focusHint, fh);
        scanArea.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int top = safe.getTop() + t;
            finder.setScanBounds(safe.getLeft() + l, top, safe.getLeft() + r, safe.getTop() + b);
            if (finder.box.isEmpty()) return;
            setScanControlTop(focusHint, Math.round(finder.box.bottom - top) + dp(16));
            setScanControlTop(cameraButton, Math.round(finder.box.centerY() - top) - dp(26));
        });

        // ── 底部悬浮控制卡片 ────────────────────────────────────────
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(16), dp(18), dp(16), dp(15));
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

        // 校园服务标识条（与 laoda-site 圆点芯片一致）
        LinearLayout providers = new LinearLayout(this);
        providers.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.setMargins(0, dp(13), 0, dp(16));
        card.addView(providers, pp);

        providers.addView(serviceChip("胖乖生活", SKY_DOT), chipMargins());
        providers.addView(serviceChip("智慧笑联", INDIGO_DOT), chipMargins());

        ujingChip = new LinearLayout(this);
        ujingChip.setOrientation(LinearLayout.HORIZONTAL);
        ujingChip.setGravity(Gravity.CENTER_VERTICAL);
        ujingChip.setPadding(dp(11), dp(6), dp(10), dp(6));
        ujingChipDot = dotView(6, ACCENT_GLOW);
        LinearLayout.LayoutParams uChipDotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        uChipDotLp.rightMargin = dp(6);
        ujingChip.addView(ujingChipDot, uChipDotLp);
        ujingChipText = text("U净 · 未登录 ›", 11.5f, ACCENT_LIGHT);
        ujingChipText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ujingChip.addView(ujingChipText);
        ujingChip.setOnClickListener(v -> showUjingLogin());
        providers.addView(ujingChip, chipMargins());
        updateUjingChip();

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

        LinearLayout actions = new LinearLayout(this);
        card.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        IconButton album = new IconButton("相册识别", R.drawable.ic_photo, ACCENT_LIGHT, secondaryButtonBg());
        torchButton = new IconButton("手电筒", R.drawable.ic_flash, ACCENT_LIGHT, secondaryButtonBg());
        addAction(actions, album, 52);
        addAction(actions, torchButton, 52);
        album.setOnClickListener(v -> {
            if (!paused) {
                paused = true;
                photo.launch(new String[]{"image/*"});
            }
        });
        torchButton.setEnabled(false);
        torchButton.setAlpha(0.45f);
        torchButton.setOnClickListener(v -> toggleTorch());

        // 底部隐私提示条
        TextView privacy = text("本机离线识别  ·  不保存扫码记录", 11, MUTED);
        privacy.setGravity(Gravity.CENTER);
        privacy.setPadding(0, dp(14), 0, dp(14));
        privacy.setBackground(null);
        safe.addView(privacy, new LinearLayout.LayoutParams(-1, -2));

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
        p.setMargins(dp(4), 0, dp(4), 0);
        return p;
    }

    private LinearLayout serviceChip(String label, int dotColor) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), dp(6), dp(11), dp(6));
        chip.setBackground(shape(0xFF17233B, 999, 0x44334973));
        View dot = dotView(6, dotColor);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dlp.rightMargin = dp(6);
        chip.addView(dot, dlp);
        chip.addView(text(label, 11.5f, FG_2));
        return chip;
    }

    private View dotView(int sizeDp, int color) {
        View dot = new View(this);
        dot.setBackground(shape(color, 999, 0));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }

    private void setStatus(String message, Tone tone) {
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
                    boolean canPopup = foreground && !paused
                        && ujingDialog == null && otherQrDialog == null && updateDialog == null;
                    if (userInitiated || (canPopup && result.latestVersionCode() != ignoredVersion)) {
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
                if (!returningFromTarget) paused = false;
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
                    setFocusHint(String.format(Locale.US, "画面缩放 %.1fx", target), Tone.ACCENT);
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
            public boolean onSingleTapUp(MotionEvent event) {
                if (ignoreTapForScale || scaleDetector.isInProgress()) return false;
                preview.performClick();
                focusAt(event.getX(), event.getY(), true);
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
        if (paused || otherQrDialog != null || updateDialog != null) return;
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
            if (ujingForm != null) ujingForm.cancelTimer();
            ujingForm = null;
            ujingDialog = null;
            paused = false;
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
                camera.getCameraControl().cancelFocusAndMetering();
                cameraButton.setVisibility(View.GONE);
                boolean flash = camera.getCameraInfo().hasFlashUnit();
                torchButton.setEnabled(flash);
                torchButton.setAlpha(flash ? 1f : 0.45f);
                if (!flash) torchButton.setContentDescription("手电筒，当前设备不支持闪光灯");
                setFocusHint(DEFAULT_FOCUS_HINT, Tone.IDLE);
                setStatus("对准二维码开始识别", Tone.IDLE);
            } catch (Exception ex) {
                camera = null;
                setStatus("相机暂不可用，可以从相册识别", Tone.WARN);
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
                setFocusHint(DEFAULT_FOCUS_HINT, Tone.IDLE);
            }
        }, 1800);
    }

    private void toggleTorch() {
        if (camera == null || !camera.getCameraInfo().hasFlashUnit()) return;
        torch = !torch;
        camera.getCameraControl().enableTorch(torch);
        applyTorchStyle(torch);
    }

    private void applyTorchStyle(boolean active) {
        if (torchButton == null) return;
        torchButton.setLabel(active ? "关闭灯光" : "手电筒");
        if (active) {
            torchButton.setBackground(gradientButtonBg(AMBER_BRIGHT, AMBER, 0x44FFFFFF));
            torchButton.setLabelColor(BG);
            torchButton.setIconTint(BG);
        } else {
            torchButton.setBackground(secondaryButtonBg());
            torchButton.setLabelColor(FG);
            torchButton.setIconTint(ACCENT_LIGHT);
        }
    }

    @androidx.annotation.OptIn(markerClass = androidx.camera.core.ExperimentalGetImage.class)
    private void analyze(ImageProxy proxy) {
        if (paused || !foreground || isDestroyed() || !processing.compareAndSet(false, true)) {
            proxy.close();
            return;
        }
        if (proxy.getImage() == null) {
            proxy.close();
            processing.set(false);
            return;
        }
        try {
            scanner.process(InputImage.fromMediaImage(proxy.getImage(), proxy.getImageInfo().getRotationDegrees()))
                .addOnSuccessListener(codes -> {
                    if (!paused && foreground && !isDestroyed()) {
                        String raw = firstCode(codes);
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

    private void scanPhoto(InputImage image) {
        setStatus("正在识别图片…", Tone.ACCENT);
        scanner.process(image)
            .addOnSuccessListener(codes -> {
                if (isDestroyed()) return;
                String raw = firstCode(codes);
                if (raw == null) {
                    paused = false;
                    setStatus("没有识别到二维码，请选择更清晰的照片", Tone.WARN);
                } else {
                    handleCode(raw);
                }
            })
            .addOnFailureListener(ex -> {
                if (!isDestroyed()) {
                    paused = false;
                    setStatus("图片识别失败，请换一张照片", Tone.WARN);
                }
            });
    }

    private static String firstCode(List<Barcode> codes) {
        for (Barcode code : codes) if (code.getRawValue() != null) return code.getRawValue();
        return null;
    }

    private void handleCode(String raw) {
        if (isDestroyed() || isFinishing()) return;
        gate.block(raw);
        paused = true;
        recovery.setVisibility(View.GONE);
        recoveryCode = null;
        recoveryRaw = null;
        DeviceCode code;
        try {
            code = DeviceCode.parse(raw);
        } catch (IllegalArgumentException ex) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty() || trimmed.length() > 2048) {
                paused = false;
                setStatus(ex.getMessage(), Tone.WARN);
            } else {
                showOtherQrChooser(trimmed);
            }
            return;
        }
        openDevice(code, raw);
    }

    private void showOtherQrChooser(String raw) {
        if (otherQrDialog != null) otherQrDialog.dismiss();
        paused = true;

        LinearLayout content = dialogContainer();
        content.addView(dialogPill("外部二维码", ACCENT_SOFT, ACCENT_LIGHT, 0x553B7CF6));

        TextView title = text("选择识别方式", 21, FG);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(10));
        content.addView(title);

        TextView previewBox = text(briefMessage(raw.replaceAll("\\p{Cf}+", ""), 110), 13, ACCENT_LIGHT);
        previewBox.setLineSpacing(dp(2), 1f);
        previewBox.setPadding(dp(14), dp(11), dp(14), dp(11));
        previewBox.setBackground(shape(SURFACE_WELL, 14, LINE));
        content.addView(previewBox, new LinearLayout.LayoutParams(-1, -2));

        addDialogText(content, "支付宝识别将直接解析打开；微信识别将跳转微信扫一扫。", MUTED);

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

        LinearLayout cancelRow = new LinearLayout(this);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
        cancelLp.topMargin = dp(6);
        content.addView(cancelRow, cancelLp);
        Button cancel = secondaryButton("取消");
        addAction(cancelRow, cancel, 46);
        cancel.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (otherQrDialog != dialog) return;
            otherQrDialog = null;
            if (!returningFromTarget) {
                paused = false;
                setStatus("移开二维码后，可继续扫描", Tone.IDLE);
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
            paused = false;
            setStatus(failure, Tone.WARN);
        }
        dialog.dismiss();
    }

    private void openDevice(DeviceCode code, String raw) {
        recoveryCode = code;
        recoveryRaw = raw;
        recovery.setVisibility(View.GONE);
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
        if (isDestroyed() || isFinishing()) return;
        if (result.outcome() == UjingResolveResult.Outcome.STAY_IN_SCANNER) {
            paused = false;
            returningFromTarget = false;
            returnNotice = null;
            recovery.setVisibility(View.GONE);
            String brief = briefMessage(result.message(), 48);
            setStatus(brief.isEmpty() ? "该设备暂不可使用" : brief, Tone.WARN);
            return;
        }
        if (result.outcome() == UjingResolveResult.Outcome.AUTH_EXPIRED) {
            ujingAuth.clearSession();
            updateUjingChip();
        }
        if (!foreground) {
            paused = false;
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
        paused = false;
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
        if (returningFromTarget) {
            returningFromTarget = false;
            paused = false;
            setStatus(returnNotice == null ? "移开二维码后，可继续扫描" : returnNotice,
                returnNotice == null ? Tone.IDLE : Tone.WARN);
            returnNotice = null;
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
                startCamera();
            } else {
                camera.getCameraControl().cancelFocusAndMetering();
                setFocusHint(DEFAULT_FOCUS_HINT, Tone.IDLE);
            }
        }
        if (updateDialog != null) updateDialog.installWhenForeground();
    }

    @Override
    public void onPause() {
        foreground = false;
        super.onPause();
        focusGeneration++;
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
    }

    @Override
    public void onDestroy() {
        if (otherQrDialog != null) otherQrDialog.dismiss();
        if (ujingDialog != null) ujingDialog.dismiss();
        if (updateDialog != null) {
            updateDialog.cancelDownload();
            updateDialog.dialog.dismiss();
        }
        ujingExecutor.shutdownNow();
        updateExecutor.shutdownNow();
        if (provider != null) provider.unbindAll();
        scanner.close();
        executor.shutdown();
        super.onDestroy();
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
