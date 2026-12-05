package org.campusscan.preview;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.*;
import androidx.camera.core.Camera;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.*;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class MainActivity extends ComponentActivity {
    private static final int BG=0xFF080B12, SURFACE=0xF2141923, ACCENT=0xFF86C8FF, MUTED=0xFF929DAF;
    private static final String DEFAULT_FOCUS_HINT = "自动对焦 · 轻点对焦 · 双指缩放";
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final ExecutorService ujingExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean processing=new AtomicBoolean(false);
    private final BarcodeScanner scanner=BarcodeScanning.getClient(new BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build());
    private final ScanGate gate=new ScanGate();
    private PreviewView preview;
    private FinderView finder;
    private FocusView focusView;
    private ChromeView chrome;
    private TextView status,focusHint;
    private Button cameraButton,torchButton;
    private LinearLayout recovery;
    private Camera camera;
    private ProcessCameraProvider provider;
    private DeviceCode recoveryCode;
    private String recoveryRaw;
    private String returnNotice;
    private UjingAuthStore ujingAuth;
    private TextView ujingChip;
    private AlertDialog ujingDialog, otherQrDialog;
    private UjingLoginForm ujingForm;
    private boolean captchaInFlight;
    private long captchaReadyAt;
    private volatile boolean paused,foreground;
    private boolean starting,torch,returningFromTarget,askedPermission;
    private boolean ignoreTapForScale;
    private int focusGeneration;

    private final ActivityResultLauncher<String> permission=registerForActivityResult(new ActivityResultContracts.RequestPermission(),granted->{
        if(granted) startCamera();
        else {
            status.setText("相机权限未开启，也可以从相册识别");
            cameraButton.setText("开启相机权限");
            focusHint.setText("轻点下方按钮，允许使用相机");
        }
    });
    private final ActivityResultLauncher<String[]> photo=registerForActivityResult(new ActivityResultContracts.OpenDocument(),uri->{
        if (uri == null) { paused = false; return; }
        paused=true;recovery.setVisibility(View.GONE);
        try{scanPhoto(InputImage.fromFilePath(this,uri));}
        catch(Exception ex){paused=false;status.setText("图片无法读取，请换一张照片");}
    });

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        askedPermission=state!=null&&state.getBoolean("askedCamera");
        captchaReadyAt = state == null ? 0 : state.getLong("captchaReadyAt");
        ujingAuth = new UjingAuthStore(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        buildUi();
        if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)startCamera();
    }

    private void buildUi(){
        FrameLayout root=new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{BG,0xFF141C2C,BG}));
        setContentView(root);
        preview=new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        preview.setContentDescription("相机取景画面，轻点可对焦，双指可缩放");
        root.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        chrome=new ChromeView(this);root.addView(chrome,new FrameLayout.LayoutParams(-1,-1));

        LinearLayout safe=new LinearLayout(this);safe.setOrientation(LinearLayout.VERTICAL);
        root.addView(safe,new FrameLayout.LayoutParams(-1,-1));
        safe.setOnApplyWindowInsetsListener((v,insets)->{
            Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            safe.setPadding(bars.left,bars.top,bars.right,bars.bottom);chrome.top=bars.top;chrome.bottom=bars.bottom;chrome.invalidate();return insets;
        });

        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(24),dp(22),dp(24),dp(18));
        header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xF5080B12,0xD9080B12}));
        safe.addView(header,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout brand=new LinearLayout(this);brand.setGravity(Gravity.CENTER_VERTICAL);header.addView(brand);
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.app_icon_art);icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setBackground(shape(0xFF008BFF,12,0));icon.setClipToOutline(true);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(dp(40),dp(40));ip.rightMargin=dp(12);brand.addView(icon,ip);
        TextView title=text("mj扫码器",25,Color.WHITE);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        brand.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView local=text("本机识别",11,0xFFD2DEED);local.setPadding(dp(12),dp(7),dp(12),dp(7));local.setBackground(shape(0x801C2534,20,0x404D6079));brand.addView(local);
        TextView subtitle=text("扫一扫，连接校园日常",13,MUTED);subtitle.setPadding(0,dp(13),0,0);header.addView(subtitle);

        FrameLayout scanArea=new FrameLayout(this);safe.addView(scanArea,new LinearLayout.LayoutParams(-1,0,1));
        finder=new FinderView(this);scanArea.addView(finder,new FrameLayout.LayoutParams(-1,-1));
        cameraButton=button("开启相机",true,R.drawable.ic_camera);
        FrameLayout.LayoutParams cp=new FrameLayout.LayoutParams(dp(160),dp(52),Gravity.CENTER);cp.bottomMargin=dp(18);scanArea.addView(cameraButton,cp);
        cameraButton.setOnClickListener(v->requestCamera());
        focusHint=text("允许相机权限，开始扫码",12,0xFFBEC8D8);focusHint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams fh=new FrameLayout.LayoutParams(-1,dp(36),Gravity.BOTTOM);fh.setMargins(dp(20),0,dp(20),0);scanArea.addView(focusHint,fh);
        finder.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)focusHint.getLayoutParams();
            p.gravity=Gravity.TOP;p.topMargin=Math.round(finder.box.bottom)+dp(16);focusHint.setLayoutParams(p);
        });

        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(18),dp(20),dp(18),dp(16));card.setBackground(shape(SURFACE,26,0xFF2B3445));
        LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,-2);cardParams.setMargins(dp(20),dp(8),dp(20),0);safe.addView(card,cardParams);
        status=text("对准二维码开始识别",14,0xFFF1F5FB);status.setGravity(Gravity.CENTER);card.addView(status,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout providers=new LinearLayout(this);providers.setGravity(Gravity.CENTER);LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,-2);pp.setMargins(0,dp(14),0,dp(19));card.addView(providers,pp);
        for(String name:new String[]{"胖乖生活","智慧笑联","U净"}){
            TextView chip=text(name,11,0xFFADB9CC);chip.setPadding(dp(11),dp(5),dp(11),dp(5));chip.setBackground(shape(0xFF1C2330,10,0));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.setMargins(dp(4),0,dp(4),0);providers.addView(chip,p);
            if (name.equals("U净")) {
                ujingChip = chip;
                chip.setOnClickListener(v -> showUjingLogin());
                updateUjingChip();
            }
        }
        recovery=new LinearLayout(this);recovery.setVisibility(View.GONE);card.addView(recovery,new LinearLayout.LayoutParams(-1,-2));
        Button retry=button("重试",false,0),official=button("打开原应用",false,0);
        addAction(recovery,retry);addAction(recovery,official);
        retry.setOnClickListener(v->{if(recoveryCode!=null&&!paused)openDevice(recoveryCode,recoveryRaw);});
        official.setOnClickListener(v->{if(recoveryCode!=null)openOfficial(recoveryCode);});
        LinearLayout actions=new LinearLayout(this);card.addView(actions,new LinearLayout.LayoutParams(-1,-2));
        Button album=button("相册识别",false,R.drawable.ic_photo);torchButton=button("手电筒",false,R.drawable.ic_flash);
        addAction(actions,album);addAction(actions,torchButton);
        album.setOnClickListener(v -> {
            if (!paused) {
                paused = true;
                photo.launch(new String[]{"image/*"});
            }
        });
        torchButton.setEnabled(false);torchButton.setAlpha(.45f);torchButton.setOnClickListener(v->toggleTorch());
        TextView privacy=text("本机识别  ·  不保存扫码记录",11,0xFF9AA7BB);privacy.setGravity(Gravity.CENTER);privacy.setPadding(0,dp(17),0,dp(16));privacy.setBackgroundColor(0xE6080B12);safe.addView(privacy,new LinearLayout.LayoutParams(-1,-2));

        focusView=new FocusView(this);root.addView(focusView,new FrameLayout.LayoutParams(-1,-1));
        installPreviewGestures();
        preview.getPreviewStreamState().observe(this,state->{
            if(state==PreviewView.StreamState.STREAMING)finder.setRunning(true);
            else finder.setRunning(false);
        });
        safe.requestApplyInsets();
    }

    private void installPreviewGestures() {
        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                    ignoreTapForScale = true;
                    return camera != null && !paused && foreground;
                }

                @Override public boolean onScale(ScaleGestureDetector detector) {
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
                    focusHint.setText(String.format(Locale.US, "缩放 %.1fx", target));
                    return true;
                }

                @Override public void onScaleEnd(ScaleGestureDetector detector) {
                    restoreFocusHint(focusGeneration);
                }
            });
        scaleDetector.setQuickScaleEnabled(false);
        scaleDetector.setStylusScaleEnabled(false);

        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) {
                return camera != null && !paused && foreground;
            }

            @Override public boolean onSingleTapUp(MotionEvent event) {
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
        ujingChip.setText(loggedIn ? "U净 · 已登录" : "U净 · 未登录");
        ujingChip.setTextColor(ACCENT);
        ujingChip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4086C8FF),
            shape(loggedIn ? 0xFF20364A : 0xFF192532, 10, 0xFF527594), null));
    }

    private void showUjingLogin() {
        if (paused || otherQrDialog != null) return;
        paused = true;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(20), dp(20), dp(14));
        content.setFocusableInTouchMode(true);
        TextView title = text("U净登录", 20, Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        content.addView(title);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).create();
        ujingDialog = dialog;
        if (ujingAuth.isLoggedIn()) {
            addDialogText(content, "当前账号：" + ujingAuth.getMaskedMobile(), ACCENT);
            addDialogText(content, "扫描 U净设备码将尝试直达原 App 程序页；如遇异常将自动打开 U净扫一扫。若与原 App 登录冲突，可随时退出本页登录。", MUTED);
            LinearLayout actions = new LinearLayout(this);
            content.addView(actions);
            Button logout = button("退出登录", true, 0);
            Button close = button("关闭", false, 0);
            addAction(actions, close);
            addAction(actions, logout);
            logout.setOnClickListener(v -> {
                ujingAuth.clearSession();
                updateUjingChip();
                status.setText("U净已退出本机登录");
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
            window.setBackgroundDrawable(shape(SURFACE, 22, 0xFF35465A));
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        content.requestFocus();
    }

    private void addDialogText(LinearLayout content, String value, int color) {
        TextView description = text(value, 14, color);
        description.setPadding(0, dp(10), 0, dp(10));
        content.addView(description);
    }

    private EditText ujingInput(String hint, int inputType, int maxLength) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        field.setTextColor(Color.WHITE);
        field.setHintTextColor(MUTED);
        field.setTextSize(15);
        field.setPadding(dp(12), 0, dp(12), 0);
        field.setBackground(shape(BG, 12, 0xFF425570));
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
            addDialogText(content, "登录后扫 U净码将自动查询设备并直达原 App 程序页；不登录仍可打开 U净扫一扫。凭据仅保存在本机。", MUTED);
            mobile = ujingInput("手机号", InputType.TYPE_CLASS_PHONE, 11);
            content.addView(mobile, new LinearLayout.LayoutParams(-1, dp(48)));

            LinearLayout captchaRow = new LinearLayout(MainActivity.this);
            LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
            row.topMargin = dp(10);
            content.addView(captchaRow, row);
            captcha = ujingInput("短信验证码", InputType.TYPE_CLASS_NUMBER, 6);
            captchaRow.addView(captcha, new LinearLayout.LayoutParams(0, dp(48), 1));
            send = button("获取验证码", false, 0);
            LinearLayout.LayoutParams sendLayout = new LinearLayout.LayoutParams(-2, dp(48));
            sendLayout.leftMargin = dp(8);
            captchaRow.addView(send, sendLayout);

            feedback = text("", 13, ACCENT);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            feedback.setPadding(0, dp(8), 0, 0);
            content.addView(feedback);

            LinearLayout actions = new LinearLayout(MainActivity.this);
            content.addView(actions);
            cancel = button("取消", false, 0);
            login = button("登录", true, 0);
            addAction(actions, cancel);
            addAction(actions, login);
            cancel.setOnClickListener(v -> dialog.dismiss());
            send.setOnClickListener(v -> sendCaptcha());
            login.setOnClickListener(v -> login());
        }

        private void sendCaptcha() {
            String number = mobile.getText().toString().trim();
            if (!UjingApi.isValidMobile(number)) {
                feedback.setText("请输入有效的 11 位手机号");
                return;
            }
            captchaInFlight = true;
            captchaReadyAt = SystemClock.elapsedRealtime() + 60_000;
            refreshCaptchaTimer();
            feedback.setText(R.string.ujing_sending_captcha);
            String deviceId = ujingAuth.getOrCreateDeviceId();
            ujingExecutor.execute(() -> {
                UjingApi.CaptchaResult result = UjingApi.sendCaptcha(number, deviceId);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    captchaInFlight = false;
                    captchaReadyAt = result.successful() ? SystemClock.elapsedRealtime() + 60_000 : 0;
                    if (ujingForm != null) ujingForm.refreshCaptchaTimer();
                    if (ujingForm == this) feedback.setText(result.message());
                });
            });
        }

        private void login() {
            String number = mobile.getText().toString().trim();
            String code = captcha.getText().toString();
            if (!UjingApi.isValidMobile(number)) {
                feedback.setText("请输入有效的 11 位手机号");
                return;
            }
            if (!UjingApi.isValidCaptcha(code)) {
                feedback.setText("请输入有效的短信验证码");
                return;
            }
            loggingIn = true;
            dialog.setCancelable(false);
            mobile.setEnabled(false);
            captcha.setEnabled(false);
            cancel.setEnabled(false);
            refreshCaptchaTimer();
            feedback.setText(R.string.ujing_logging_in);
            String deviceId = ujingAuth.getOrCreateDeviceId();
            ujingExecutor.execute(() -> {
                UjingApi.LoginResult result = UjingApi.login(number, code, deviceId);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || ujingForm != this) return;
                    if (result.successful()) {
                        ujingAuth.saveSession(result.token(), result.mobile(), result.userId());
                        updateUjingChip();
                        status.setText("U净已登录，扫码可直达设备页");
                        dialog.dismiss();
                        return;
                    }
                    loggingIn = false;
                    dialog.setCancelable(true);
                    mobile.setEnabled(true);
                    captcha.setEnabled(true);
                    cancel.setEnabled(true);
                    refreshCaptchaTimer();
                    feedback.setText(result.message());
                });
            });
        }

        void refreshCaptchaTimer() {
            cancelTimer();
            login.setEnabled(!captchaInFlight && !loggingIn);
            long remaining = captchaReadyAt - SystemClock.elapsedRealtime();
            send.setEnabled(!captchaInFlight && !loggingIn && remaining <= 0);
            send.setAlpha(send.isEnabled() ? 1f : .65f);
            if (captchaInFlight) {
                send.setText("发送中…");
            } else if (remaining > 0) {
                timer = new CountDownTimer(remaining, 1000) {
                    @Override public void onTick(long millis) {
                        send.setText(getString(R.string.ujing_captcha_countdown, (millis + 999) / 1000));
                    }

                    @Override public void onFinish() { refreshCaptchaTimer(); }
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

    private void requestCamera(){
        if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){startCamera();return;}
        if(askedPermission&&!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)){
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));return;
        }
        askedPermission=true;permission.launch(Manifest.permission.CAMERA);
    }

    private void startCamera(){
        if(starting||camera!=null||isDestroyed())return;
        starting=true;status.setText("正在连接相机…");
        ListenableFuture<ProcessCameraProvider> future=ProcessCameraProvider.getInstance(this);
        future.addListener(()->{
            if(isDestroyed())return;
            try{
                provider=future.get();
                CameraSelector selector=provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)?CameraSelector.DEFAULT_BACK_CAMERA:CameraSelector.DEFAULT_FRONT_CAMERA;
                Preview pv=new Preview.Builder().build();pv.setSurfaceProvider(preview.getSurfaceProvider());
                ImageAnalysis analysis=new ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();analysis.setAnalyzer(executor,this::analyze);
                camera=provider.bindToLifecycle(this,selector,pv,analysis);
                // CameraX manages continuous AF. Metering scans auto-cancel back to that mode.
                camera.getCameraControl().cancelFocusAndMetering();
                cameraButton.setVisibility(View.GONE);
                boolean flash=camera.getCameraInfo().hasFlashUnit();torchButton.setEnabled(flash);torchButton.setAlpha(flash?1f:.45f);
                if(!flash)torchButton.setContentDescription("手电筒，当前设备不支持闪光灯");
                focusHint.setText(DEFAULT_FOCUS_HINT);status.setText("对准二维码开始识别");
            }catch(Exception ex){camera=null;status.setText("相机暂不可用，可以从相册识别");cameraButton.setVisibility(View.VISIBLE);cameraButton.setText("重试开启相机");}
            finally{starting=false;}
        },getMainExecutor());
    }

    private void focusAt(float x,float y,boolean manual){
        if(camera==null||paused||!foreground||preview.getWidth()==0||preview.getHeight()==0)return;
        final Camera active=camera;
        final int generation=++focusGeneration;
        MeteringPoint point=preview.getMeteringPointFactory().createPoint(x,y,.15f);
        FocusMeteringAction af=new FocusMeteringAction.Builder(point,FocusMeteringAction.FLAG_AF).setAutoCancelDuration(3,TimeUnit.SECONDS).build();
        boolean autofocus=active.getCameraInfo().isFocusMeteringSupported(af);
        FocusMeteringAction action=new FocusMeteringAction.Builder(point,autofocus?FocusMeteringAction.FLAG_AF|FocusMeteringAction.FLAG_AE:FocusMeteringAction.FLAG_AE).setAutoCancelDuration(3,TimeUnit.SECONDS).build();
        if(manual){focusView.show(x,y);focusHint.setText(autofocus?"正在对焦…":"当前镜头不支持定点对焦");}
        if(!active.getCameraInfo().isFocusMeteringSupported(action)){if(manual)restoreFocusHint(generation);return;}
        try{
            ListenableFuture<FocusMeteringResult> result=active.getCameraControl().startFocusAndMetering(action);
            result.addListener(()->{
                if(isDestroyed()||camera!=active||generation!=focusGeneration)return;
                try{boolean success=result.get().isFocusSuccessful();if(manual&&autofocus)focusHint.setText(success?"对焦完成":"请稍微移动手机再试");}
                catch(Exception ignored){/* New taps, lifecycle changes and scan navigation can cancel AF. */}
                if(manual)restoreFocusHint(generation);
            },getMainExecutor());
        }catch(RuntimeException ignored){if(manual)restoreFocusHint(generation);}
    }

    private void restoreFocusHint(int generation) {
        focusHint.postDelayed(() -> {
            if (!isDestroyed() && generation == focusGeneration) {
                focusHint.setText(DEFAULT_FOCUS_HINT);
            }
        }, 1800);
    }
    private void toggleTorch(){
        if(camera==null||!camera.getCameraInfo().hasFlashUnit())return;
        torch=!torch;camera.getCameraControl().enableTorch(torch);torchButton.setText(torch?"关闭灯光":"手电筒");
        torchButton.setBackground(buttonBackground(torch));torchButton.setTextColor(torch?BG:Color.WHITE);
    }

    @androidx.annotation.OptIn(markerClass=androidx.camera.core.ExperimentalGetImage.class)
    private void analyze(ImageProxy proxy){
        if(paused||!foreground||isDestroyed()||!processing.compareAndSet(false,true)){proxy.close();return;}
        if(proxy.getImage()==null){proxy.close();processing.set(false);return;}
        try{scanner.process(InputImage.fromMediaImage(proxy.getImage(),proxy.getImageInfo().getRotationDegrees()))
            .addOnSuccessListener(codes->{if(!paused&&foreground&&!isDestroyed()){String raw=firstCode(codes);if(gate.observe(raw,android.os.SystemClock.elapsedRealtime()))handleCode(raw);}})
            .addOnCompleteListener(task->{proxy.close();processing.set(false);});
        }catch(Exception ex){proxy.close();processing.set(false);}
    }
    private void scanPhoto(InputImage image){
        status.setText("正在识别图片…");
        scanner.process(image).addOnSuccessListener(codes->{if(isDestroyed())return;String raw=firstCode(codes);if(raw==null){paused=false;status.setText("没有识别到二维码，请选择更清晰的照片");}else handleCode(raw);})
            .addOnFailureListener(ex->{if(!isDestroyed()){paused=false;status.setText("图片识别失败，请换一张照片");}});
    }
    private static String firstCode(List<Barcode> codes){for(Barcode code:codes)if(code.getRawValue()!=null)return code.getRawValue();return null;}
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
                status.setText(ex.getMessage());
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
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(20), dp(20), dp(14));
        content.setFocusableInTouchMode(true);
        TextView title = text("选择识别方式", 20, Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        content.addView(title);
        addDialogText(content, briefMessage(raw.replaceAll("\\p{Cf}+", ""), 100), ACCENT);
        addDialogText(content, "微信识别将打开微信扫一扫；支付宝识别将直接交给支付宝打开。", MUTED);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).create();
        otherQrDialog = dialog;

        LinearLayout actions = new LinearLayout(this);
        content.addView(actions);
        Button wechat = button("微信识别", false, 0);
        Button alipay = button("支付宝识别", true, 0);
        addAction(actions, wechat);
        addAction(actions, alipay);
        wechat.setOnClickListener(v -> openOtherQrTarget(dialog,
            () -> DeviceIntents.forWeChatScanner(getPackageManager()),
            "正在打开微信扫一扫…", "未能打开微信，请检查安装状态"));
        alipay.setOnClickListener(v -> openOtherQrTarget(dialog,
            () -> DeviceIntents.forAlipayQrRoute(raw),
            "正在打开支付宝…", "未能打开支付宝，请检查安装状态"));

        LinearLayout cancelRow = new LinearLayout(this);
        content.addView(cancelRow);
        Button cancel = button("取消", false, 0);
        addAction(cancelRow, cancel);
        cancel.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (otherQrDialog != dialog) return;
            otherQrDialog = null;
            if (!returningFromTarget) {
                paused = false;
                status.setText("移开二维码后，可继续扫描");
            }
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) window.setBackgroundDrawable(shape(SURFACE, 22, ACCENT));
        content.requestFocus();
    }

    private void openOtherQrTarget(AlertDialog dialog, Supplier<Intent> target, String opening, String failure) {
        if (otherQrDialog != dialog || returningFromTarget) return;
        returningFromTarget = true;
        status.setText(opening);
        try {
            startActivity(target.get());
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ignored) {
            returningFromTarget = false;
            // Keep the launch error visible when the dialog's dismissal callback runs.
            otherQrDialog = null;
            paused = false;
            status.setText(failure);
        }
        dialog.dismiss();
    }
    private void openDevice(DeviceCode code, String raw){
        recoveryCode=code;recoveryRaw=raw;recovery.setVisibility(View.GONE);paused=true;
        if (code.service == DeviceCode.Service.UJING && ujingAuth.isLoggedIn()) {
            status.setText("正在查询 U净设备…");
            String token = ujingAuth.getToken();
            String deviceId = ujingAuth.getOrCreateDeviceId();
            ujingExecutor.execute(() -> {
                UjingResolveResult result = UjingApi.resolveWasherQr(token, raw, deviceId);
                runOnUiThread(() -> finishUjingLookup(code, result));
            });
            return;
        }
        status.setText(switch(code.service){case PANGGUAI->"正在打开支付宝…";case XIAOLIAN->"正在打开智慧笑联…";case UJING->"正在打开 U净扫一扫…";});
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
            status.setText(brief.isEmpty() ? "该设备暂不可使用" : brief);
            return;
        }
        if (result.outcome() == UjingResolveResult.Outcome.AUTH_EXPIRED) {
            ujingAuth.clearSession();
            updateUjingChip();
        }
        if (!foreground) {
            paused = false;
            status.setText(result.outcome() == UjingResolveResult.Outcome.AUTH_EXPIRED
                ? "U净登录已失效，请重新扫码" : "请重新扫描 U净设备码");
            return;
        }
        String fallbackReason = result.message();
        if (result.outcome() == UjingResolveResult.Outcome.DIRECT_LANDING) {
            status.setText("正在打开 U净设备页…");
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
        status.setText(returnNotice);
        openScannerRoute(code);
    }

    private static String briefMessage(String message, int maxCodePoints) {
        String brief = message == null ? "" : message.replaceAll("[\\p{Cntrl}\\p{Z}]+", " ").trim();
        if (brief.codePointCount(0, brief.length()) > maxCodePoints) {
            return brief.substring(0, brief.offsetByCodePoints(0, maxCodePoints - 1)) + "…";
        }
        return brief;
    }

    private void openScannerRoute(DeviceCode code) {
        returningFromTarget=true;
        try{startActivity(DeviceIntents.forCode(code,getPackageManager()));}
        catch(ActivityNotFoundException|SecurityException ex){returningFromTarget=false;returnNotice=null;paused=false;recovery.setVisibility(View.VISIBLE);status.setText(switch(code.service){case PANGGUAI->"未能打开支付宝，请检查安装状态";case XIAOLIAN->"未能打开智慧笑联，可重试或打开原应用";case UJING->"未能打开 U净，请检查安装状态";});}
    }
    private void openOfficial(DeviceCode code){
        String pkg=switch(code.service){case PANGGUAI->"com.qiekj.user";case XIAOLIAN->"com.xiaolian.prometheus";case UJING->"com.midea.vm.washer";};
        Intent intent=getPackageManager().getLaunchIntentForPackage(pkg);
        if(intent==null){status.setText("没有找到对应应用，请先安装官方应用");return;}
        try{paused=true;returningFromTarget=true;startActivity(intent);}catch(ActivityNotFoundException|SecurityException ex){returningFromTarget=false;paused=false;status.setText("无法打开对应应用，请检查安装状态");}
    }
    @Override public void onResume(){
        super.onResume();foreground=true;
        if (returningFromTarget) {
            returningFromTarget = false;
            paused = false;
            status.setText(returnNotice == null ? "移开二维码后，可继续扫描" : returnNotice);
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
                focusHint.setText(DEFAULT_FOCUS_HINT);
            }
        }
    }
    @Override public void onPause(){
        foreground=false;super.onPause();focusGeneration++;if(finder!=null)finder.setRunning(false);if(focusView!=null)focusView.clear();
        if(camera!=null){camera.getCameraControl().enableTorch(false);camera.getCameraControl().cancelFocusAndMetering();}
        torch=false;if(torchButton!=null){torchButton.setText("手电筒");torchButton.setBackground(buttonBackground(false));torchButton.setTextColor(Color.WHITE);}
    }
    @Override public void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putBoolean("askedCamera",askedPermission);state.putLong("captchaReadyAt",captchaReadyAt);}
    @Override public void onDestroy(){
        if (otherQrDialog != null) otherQrDialog.dismiss();
        if (ujingDialog != null) ujingDialog.dismiss();
        ujingExecutor.shutdownNow();
        if(provider!=null)provider.unbindAll();scanner.close();executor.shutdown();super.onDestroy();
    }
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private TextView text(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setFontFeatureSettings("kern");return t;}
    private GradientDrawable shape(int color,int radius,int stroke){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;}
    private RippleDrawable buttonBackground(boolean primary){return new RippleDrawable(ColorStateList.valueOf(0x4086C8FF),shape(primary?ACCENT:0xFF222B3A,16,primary?0:0xFF344155),shape(Color.WHITE,16,0));}
    private Button button(String title,boolean primary,int icon){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(13);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setTextColor(primary?BG:Color.WHITE);b.setBackground(buttonBackground(primary));b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(12),0,dp(12),0);b.setElevation(0);
        if(icon!=0){var d=getDrawable(icon).mutate();d.setTint(primary?BG:0xFFE3ECFA);d.setBounds(0,0,dp(20),dp(20));b.setCompoundDrawables(d,null,null,null);b.setCompoundDrawablePadding(dp(9));}return b;
    }
    private void addAction(LinearLayout row,Button button){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(54),1);p.setMargins(dp(4),dp(3),dp(4),dp(3));row.addView(button,p);}

    private static final class ChromeView extends View {
        private final Paint paint=new Paint();int top,bottom;
        ChromeView(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas canvas){paint.setColor(0xF5080B12);canvas.drawRect(0,0,getWidth(),top,paint);canvas.drawRect(0,getHeight()-bottom,getWidth(),getHeight(),paint);}
    }

    private final class FinderView extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final RectF box=new RectF();
        private LinearGradient scanGradient;
        private ValueAnimator scan;
        private float fraction=.5f;
        FinderView(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){float side=Math.max(dp(80),Math.min(Math.min(w-dp(64),h-dp(90)),dp(290)));float x=(w-side)/2f,y=(h-side-dp(34))/2f;box.set(x,y,x+side,y+side);scanGradient=new LinearGradient(box.left,0,box.right,0,new int[]{0x0086C8FF,0xC086C8FF,0x0086C8FF},null,Shader.TileMode.CLAMP);}
        void setRunning(boolean running){
            if(running&&scan==null){scan=ValueAnimator.ofFloat(.14f,.86f);scan.setDuration(2300);scan.setRepeatCount(ValueAnimator.INFINITE);scan.setRepeatMode(ValueAnimator.REVERSE);scan.addUpdateListener(a->{fraction=(float)a.getAnimatedValue();invalidate();});scan.start();}
            else if(!running&&scan!=null){scan.cancel();scan=null;invalidate();}
        }
        @Override protected void onDetachedFromWindow(){setRunning(false);super.onDetachedFromWindow();}
        @Override protected void onDraw(Canvas canvas){
            path.reset();path.addRoundRect(box,dp(26),dp(26),Path.Direction.CW);canvas.save();canvas.clipOutPath(path);canvas.drawColor(0xA0080B12);canvas.restore();
            paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(0x387C9ABD);canvas.drawRoundRect(box,dp(26),dp(26),paint);
            paint.setStrokeWidth(dp(3));paint.setStrokeCap(Paint.Cap.ROUND);paint.setColor(0xFFE8F5FF);
            float r=dp(25),k=dp(37),l=box.left,t=box.top,right=box.right,b=box.bottom;
            canvas.drawArc(l,t,l+r*2,t+r*2,180,90,false,paint);canvas.drawLine(l,t+r,l,t+k,paint);canvas.drawLine(l+r,t,l+k,t,paint);
            canvas.drawArc(right-r*2,t,right,t+r*2,270,90,false,paint);canvas.drawLine(right,t+r,right,t+k,paint);canvas.drawLine(right-r,t,right-k,t,paint);
            canvas.drawArc(l,b-r*2,l+r*2,b,90,90,false,paint);canvas.drawLine(l,b-r,l,b-k,paint);canvas.drawLine(l+r,b,l+k,b,paint);
            canvas.drawArc(right-r*2,b-r*2,right,b,0,90,false,paint);canvas.drawLine(right,b-r,right,b-k,paint);canvas.drawLine(right-r,b,right-k,b,paint);
            if(scan!=null){float y=t+box.height()*fraction;paint.setStyle(Paint.Style.FILL);paint.setShader(scanGradient);paint.setShadowLayer(dp(9),0,0,ACCENT);canvas.drawRoundRect(l+dp(15),y,right-dp(15),y+dp(1.5f),dp(1),dp(1),paint);paint.clearShadowLayer();paint.setShader(null);}
        }
    }
    private final class FocusView extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private float x,y;private ValueAnimator animator;private float progress=1;
        FocusView(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void show(float x,float y){clear();this.x=x;this.y=y;animator=ValueAnimator.ofFloat(0,1);animator.setDuration(1100);animator.addUpdateListener(a->{progress=(float)a.getAnimatedValue();invalidate();});animator.start();}
        void clear(){if(animator!=null){animator.cancel();animator=null;}progress=1;invalidate();}
        @Override protected void onDraw(Canvas canvas){if(progress>=1)return;float r=dp(28)*(1.16f-.16f*Math.min(progress*4,1));paint.setColor(ACCENT);paint.setAlpha(Math.round(255*Math.min(1,(1-progress)*3)));paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));canvas.drawRoundRect(x-r,y-r,x+r,y+r,dp(9),dp(9),paint);canvas.drawLine(x-dp(4),y,x+dp(4),y,paint);canvas.drawLine(x,y-dp(4),x,y+dp(4),paint);}
    }
}
