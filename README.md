# mj扫码器

mj扫码器是一款**适用于昌吉学院校园日常设备二维码**的轻量级安卓离线扫码与直达工具，覆盖胖乖生活、智慧笑联和 U净洗衣设备。扫描校内外其他二维码时，例如自动贩卖机码、收款码和普通链接，可一键选择交给微信或支付宝识别。

[官网下载](https://laodakebiao.top/apps/mj-scanner/) · [GitHub Releases](https://github.com/castorice139128446-star/mj-scanner/releases/latest)

## v1.1.1（versionCode 17）

- **扫码界面**使用覆盖系统栏的全屏午夜靛蓝渐变遮罩，改善亮背景下的文字可读性。取景框采用带暗色描边的冰白到天蓝色角标，保留钴蓝扫描光束及拖尾。「开启相机」「相册识别」和「手电筒」的图标与文字整体居中。
- **校园设备直达**
  - **胖乖生活**打开支付宝设备入口。
  - **智慧笑联**打开 NFC 设备入口。
  - **U净洗衣**默认打开原 App 的「扫一扫」。可选择在本机用手机号和短信验证码登录。登录后扫码会自动查询设备状态，并按查询结果打开原 App 的程序页或订单详情。设备忙碌或不可下单，且没有可打开的订单时，扫码页会直接提示原因，可继续扫描其他设备。
- **其他二维码分流**会弹出「选择识别方式」并预览内容。「支付宝识别」将已识别内容直接交给支付宝打开。「微信识别」跳转到微信扫一扫，可重新对准二维码。
- **相机与交互**支持 CameraX 连续自动对焦、轻点定点对焦（3 秒后恢复自动对焦）、双指捏合缩放（最高 8×，取决于设备，从目标应用返回后复位）、相册识图和手电筒（开启时高亮）。内置 ML Kit 模型，无网络或 Google 移动服务（GMS）也能识别二维码。
- **应用内更新**在启动时后台静默检查[官网更新清单](https://laodakebiao.top/apps/mj-scanner/latest.json)，必要时切换到[备用源](https://laoda-schedule-ykflsl06.edgeone.dev/apps/mj-scanner/latest.json)。也可点击右上角的版本号胶囊手动检查。发现新版本时，应用会按设备 ABI 自动匹配 `arm64-v8a` 或 `universal` 安装包。

## Release 安装包

当前版本为 **v1.1.1（versionCode 17）**，支持 Android 12 及以上。

| 安装包 | 适用架构 | 大小 |
| --- | --- | ---: |
| `mj-scanner-1.1.1-arm64-v8a.apk` | `arm64-v8a`（推荐） | 8,547,033 字节（8.15 MiB） |
| `mj-scanner-1.1.1-universal.apk` | `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` | 24,047,045 字节（22.93 MiB） |

## 权限与网络

主清单仅声明 `CAMERA` 和 `INTERNET` 两项使用权限。二维码解码完全在本机离线完成，应用不会保存或上传扫码历史。

应用内的 HTTPS 请求仅用于以下功能。

- 可选的 U净短信登录和设备查询访问 `phoenix.ujing.online`。登录后扫描 U净设备码时，应用会向该服务提交查询所需的设备信息。
- 检查更新清单访问 `laodakebiao.top` 或备用域名 `laoda-schedule-ykflsl06.edgeone.dev`。

## 构建源码

使用 Android SDK 和 JDK 17 或更高版本。Release 签名需要本机签名配置。构建完成后可停止 Gradle 守护进程。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
.\gradlew.bat --stop
```
