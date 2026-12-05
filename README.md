# mj扫码器 1.0.7

以已交付的0.1.1 U净打开版为基础，提供黑白和冰蓝配色的扫码界面。应用名称为“mj扫码器”，图标使用用户提供的原图制作，未重绘人物。

## 使用

打开后对准设备二维码，识别成功直接跳转。已移除粘贴链接，仅保留“相册识别”和“手电筒”。相机未授权、无法识别或目标App未安装时在页面提示。

- 胖乖生活：沿用已验证的支付宝设备入口。
- 智慧笑联：沿用原App的NFC设备入口。
- U净：默认识别后直接打开原 App 的“扫一扫”。也可以点击首页「U净 · 未登录」，用手机号和短信验证码登录。登录后扫码会尝试查询设备，通过官方 `ujing://index?page=washer/...` 入口打开原 App 的程序页或进行中的订单详情。

查询 U净设备时，若 U净明确返回设备不可下单，且当前用户没有可打开的订单，扫码页会直接显示原因（如「此设备正在运行中，请使用其他设备」），可直接对准下一台设备继续扫码。未提供原因时显示「该设备暂不可使用」。

主接口返回 HTTP 404 会自动尝试一次 Weex 接口。遇到登录失效、设备需要蓝牙同步、查询失败或直达入口不可用时，应用会打开 U净原 App 的“扫一扫”，并显示可用的回退原因。U净凭据保存在本机。点击「U净 · 已登录」可退出本机登录，原 App 的会话由其自行管理。

## 相机与对焦

使用 CameraX 调用系统相机能力。自动对焦采用CameraX和设备支持的默认策略，没有定时重新对焦任务，也没有改写硬件AF频率。点击预览画面时通过PreviewView的坐标转换创建AF/AE区域，显示对焦框；3秒后自动解除手动测光/对焦区域，恢复默认自动模式。不支持定点AF的镜头按能力处理，不强制指定不支持的模式。

按用户最终要求，二维码识别保持原来的频率：不加时间间隔，仅保留单任务处理和KEEP_ONLY_LATEST背压。离开前台时停止扫码动作，关闭手电筒，取消手动对焦；返回后由系统恢复取景。

这是在自己的扫码界面中使用系统镜头能力，没有另行打开手机自带相机App。系统原生能力不等于各厂商相机App的全部私有功能。

## 安装与发布构建

两个 APK 均为不可调试的 Release 构建，版本号 1.0.7，versionCode 13，沿用原包名和发布签名，可覆盖旧版。签名配置保存在本机用户目录的 `.android/mj-scanner-signing.properties`。

| 安装包 | 适用架构 | 大小 | 较 1.0.6 变化 |
| --- | --- | ---: | ---: |
| `mj-scanner-1.0.7-arm64-v8a.apk` | arm64-v8a | 8,530,381 字节（8.53 MB） | −4 字节 |
| `mj-scanner-1.0.7-universal.apk` | arm64-v8a、armeabi-v7a、x86、x86_64 | 24,030,393 字节（24.03 MB） | −4 字节 |

支持 Android 12 及以上，targetSdk 36。Release 使用 R8 压缩代码和资源，语言资源限定为中文和英文，ML Kit 模型随包提供，可离线识别二维码。

应用请求相机、`INTERNET` 及本包动态接收器所需的签名权限。联网代码仅通过 HTTPS 连接 `phoenix.ujing.online`，用于短信验证码、登录以及登录后查询扫到的 U净设备码。应用不保存扫码记录。

## 验证范围

离线测试覆盖 U净请求构造、HTTP 404 回退、响应字段解析、设备不可用提示和直达路由。真短信登录及已登录后的设备页跳转需要在真实账号环境验证。发布包静态检查结果见同批交付的 `mj-scanner-1.0.7-checks.json`。

## 构建源码

使用 Android SDK 和 JDK 17+，运行 `.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease`。构建结束后运行 `.\gradlew.bat --stop`。Release 签名需要本机的签名配置文件。

参考：[CameraX对焦和测光](https://developer.android.com/media/camera/camerax/configuration)、[CameraControl API](https://developer.android.com/reference/androidx/camera/core/CameraControl)。
