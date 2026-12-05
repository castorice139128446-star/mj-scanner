# mj扫码器 1.0.2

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

两个 APK 均为不可调试的 Release 构建，版本号 1.0.2，versionCode 8，沿用原包名和发布签名，可覆盖 1.0.0 和 1.0.1。签名配置保存在本机用户目录的 `.android/mj-scanner-signing.properties`。

| 安装包 | 适用架构 | 大小 | 较 1.0.1 减少 |
| --- | --- | ---: | ---: |
| `mj-scanner-1.0.2-arm64-v8a.apk` | arm64-v8a | 8,513,677 字节（8.51 MB） | 77.75% |
| `mj-scanner-1.0.2-universal.apk` | arm64-v8a、armeabi-v7a、x86、x86_64 | 24,013,689 字节（24.01 MB） | 37.25% |

1.0.1 安装包为 38,267,919 字节（38.27 MB）。1.0.2 启用 R8 代码和资源压缩，将语言资源限定为中文和英文，并随包提供 ML Kit 离线模型。

支持Android12及以上，targetSdk36。权限仍只有相机及库所需的本包签名权限；没有网络、录音、无障碍权限，不保存扫码记录。模型随APK打包，可在本机识别。

## 验证范围

9 项单元测试通过，Release lint 有 0 个错误和 22 个警告。两个 APK 均通过发布签名、权限、非调试标记及 16 KB 对齐检查。

在 Android 16 x86_64 只读模拟器中，通用包覆盖 1.0.1 成功，CameraX 预览进入取景状态，点按后显示“对焦完成”。飞行模式下关闭 Wi‑Fi、停用 Google Play 服务后，使用“相册识别”读取测试二维码，成功启动 U净 App。模拟器验证覆盖到 U净启动页。ARM64 包的运行和真机相机表现仍需实测。

同一会话中，相机预览保持前台，启动 12 秒后每隔约 2 秒采样一次。三次 `dumpsys meminfo` 的 `TOTAL PSS` 中位数为 1.0.1 的 62,374 KiB（60.9 MiB）和 1.0.2 通用包的 60,526 KiB（59.1 MiB）。通用包内存样本的 Native Heap PSS 为 20,740 KiB，Dalvik Heap PSS 为 7,934 KiB，`App Summary` 中的 Code 和 Graphics 分别为 12,040 KiB 和 0 KiB。

## 构建源码

使用 Android SDK 和 JDK 17+，运行 `.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease`。构建结束后运行 `.\gradlew.bat --stop`。Release 签名需要本机的签名配置文件。

参考：[CameraX对焦和测光](https://developer.android.com/media/camera/camerax/configuration)、[CameraControl API](https://developer.android.com/reference/androidx/camera/core/CameraControl)。
