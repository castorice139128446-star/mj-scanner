# mj扫码器 1.0.1

以已交付的0.1.1 U净打开版为基础，提供黑白和冰蓝配色的扫码界面。应用名称为“mj扫码器”，图标使用用户提供的原图制作，未重绘人物。

## 使用

打开后对准设备二维码，识别成功直接跳转。已移除粘贴链接，仅保留“相册识别”和“手电筒”。相机未授权、无法识别或目标App未安装时在页面提示。

- 胖乖生活：沿用已验证的支付宝设备入口。
- 智慧笑联：沿用原App的NFC设备入口。
- U净：识别洗衣机或洗鞋机码后，通过 `ujing://index?page=ScanCode` 请求打开原U净App的“扫一扫”。镜头继续对着原码，由U净识别并进入设备页。使用U净现有登录；未登录时U净会先显示自己的登录页。

二维码解析和防重复逻辑沿用0.1.1 U净版，胖乖生活及智慧笑联路由不变。1.0.1仅将U净首页入口改为其扫一扫入口，并更新页面提示。没有新增登录、无障碍、扫码确认弹窗或小程序。

## 相机与对焦

使用 CameraX 调用系统相机能力。自动对焦采用CameraX和设备支持的默认策略，没有定时重新对焦任务，也没有改写硬件AF频率。点击预览画面时通过PreviewView的坐标转换创建AF/AE区域，显示对焦框；3秒后自动解除手动测光/对焦区域，恢复默认自动模式。不支持定点AF的镜头按能力处理，不强制指定不支持的模式。

按用户最终要求，二维码识别保持原来的频率：不加时间间隔，仅保留单任务处理和KEEP_ONLY_LATEST背压。离开前台时停止扫码动作，关闭手电筒，取消手动对焦；返回后由系统恢复取景。

这是在自己的扫码界面中使用系统镜头能力，没有另行打开手机自带相机App。系统原生能力不等于各厂商相机App的全部私有功能。

## 安装与发布构建

`mj-scanner-1.0.1.apk` 为Release构建，android:debuggable=false，版本号1.0.1 / versionCode 7。保留原包名及证书，可直接覆盖1.0.0及预览版。发布签名已单独保存在本机用户目录的 `.android/mj-scanner-release.keystore`，签名配置为 `.android/mj-scanner-signing.properties`，不包含在源码压缩包或APK中。证书沿用原安装身份，新的密钥存储使用独立密码保护。

支持Android12及以上，targetSdk36。权限仍只有相机及库所需的本包签名权限；没有网络、录音、无障碍权限，不保存扫码记录。模型随APK打包，可在本机识别。

## 验证范围

保留9项二维码格式与防重复测试，并对Release构建做lint、签名、非调试标记及16KB对齐检查。1.0.0已在Android16只读模拟器核对界面、相机权限及点击对焦流程。1.0.1核对覆盖安装和两种二维码打开U净；本次模拟器的U净停在首次隐私协议提示，未代用户同意或登录，未验证本次已登录后的最终扫一扫页面。扫一扫入口复用此前保存的原App路由证据。不同U净版本及手机的最终扫一扫页面仍需实测。模拟器不能代替真实镜头对焦及扫码性能测试。

## 构建源码

源码位于MjScanner目录。使用现有AndroidSDK和JDK17+，通过Gradle运行 `:app:assembleRelease :app:testDebugUnitTest :app:lintRelease`。Release签名需要本机上述私有签名文件；Debug构建可用于独立开发测试，但不是交付的Release安装包。

参考：[CameraX对焦和测光](https://developer.android.com/media/camera/camerax/configuration)、[CameraControl API](https://developer.android.com/reference/androidx/camera/core/CameraControl)。
