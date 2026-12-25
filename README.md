<h1>
  <img src="docs/brand.png" height="36" alt="NikonLink" />&nbsp;NikonLink&nbsp;<sub>社区改版</sub>
</h1>

尼康 Z 系列无线图传与遥控（社区改版），基于 [AchooLuv/NikonLink](https://github.com/AchooLuv/NikonLink) 继续维护。

> **自用向的个人 fork**：基于上游旧版代码改出来，主要给作者自己的 Nikon Z6II 用；不是上游的替代品，也没打算做成大而全，改动随缘。同类开源项目还有 [z-sync](https://github.com/freefrank/z-sync)（Android / Z6III，蓝牙功能相近，其蓝牙部分当时标注未实机验证）和 [ZenLink](https://github.com/xxisgoodman/ZenLink)（Z8 / ZR，蓝牙只做 GPS，Wi-Fi 遥控与相册很全），不确定选哪个的话可以先看它们。

**更新源**：App 内的检查更新只读本仓库 [Ahihaya/NikonLink Releases](https://github.com/Ahihaya/NikonLink/releases/latest)，不接原作者发布源。设置 → 关于里保留了 **原作者仓库** 链接（`github.com/AchooLuv/NikonLink`）。

---

## 1. 蓝牙自动收图

<img src="docs/screenshots/connect-bt.jpg" width="300" alt="连接 · 蓝牙待命" />

- 配对后 BLE 低功耗待命：一条 BLE 连接 + 每 2.5 秒轮询，不持唤醒锁；相机断开后按 8/16/24/32 秒退避重连。
- 在相机上 `MENU → 连接至智能设备 → 选择发送（蓝牙）` 标记照片，App 自动经经典蓝牙 SPP 收 2MP JPG，存到 `Pictures/NikonLink`，传完回到待命。
- **最近收到**：缩略图条可横向滑动，点缩略图直接打开本机查看器；「查看全部 ›」进本机相册。
- 实测（Z6II）：2MP 单张约 800–940 KB，8–12 秒；SPP 上限约 80–100 KB/s（相机端限制）。
- 接收尺寸可在 设置 → 传输 选「2MP」（默认）或「VGA 小图」。

## 2. 蓝牙唤醒相机 Wi-Fi 传原图

<img src="docs/screenshots/connect-ap.jpg" width="300" alt="连接 · 热点" />

- 蓝牙待命时点「通过蓝牙开启相机 Wi-Fi 传图」：App 写 `0x2005 = 0x01`，相机起 `<SSID>_SnapBridge` 热点（密码同原热点）。
- App 自动识别热点名并加入，走 PTP/IP 下载原图 / RAW（Z6II 实测约 1.5–2 MiB/s，802.11g 54 Mbps 链路）。
- 断开时写 `0x2005 = 0x80` 关热点，回到蓝牙待命。
- 下载画质可选原图、相机 2MP（`0x9522`）、小图 JPG；分块默认 16 MiB，支持断点续传。

## 3. 遥控拍摄

<img src="docs/screenshots/remote.jpg" width="640" alt="遥控拍摄" />

- 横屏全屏取景，中间画面不被控件遮挡；左侧参数竖栏，右侧延迟拍摄 / 快门 / 工具。
- 参数：挡位、快门、ISO、光圈、曝光补偿、白平衡、对焦模式、对焦区域、人脸检测、驱动模式；点参数弹出横向滚轮，逐格吸附。
- 快门用 SnapBridge 厂商属性 `0xD100`（`(分子 << 16) | 分母`），长按连拍。
- 对焦区域 `0xD05D` 按相机描述符枚举，切换对焦模式后自动刷新；支持时显示人脸检测 `0xD09D`。点取景画面即对焦（角括号对焦框）。
- 工具：网格线、峰值对焦、间隔拍摄、延迟拍摄、画质（实时取景默认高画质）。

## 4. 浏览 · 查看 · 云创

| 浏览（相机卡） | 照片查看器 | 云创 |
|---|---|---|
| <img src="docs/screenshots/browse.jpg" width="240" alt="浏览" /> | <img src="docs/screenshots/viewer.jpg" width="240" alt="查看器" /> | <img src="docs/screenshots/cloud.jpg" width="240" alt="云创" /> |

- **浏览**：`相机卡 │ 本机` 分段；缩略图只保留 `RAW / JPG` 角标，长按多选，可原图 / 2MP / 小图三档下载。
- **查看器**：左右滑动切换、双指缩放、双击放大；底部「旋转 / 云创」。
- **云创**：151 个官方滤镜，实时预览；收藏的滤镜排前面，可搜索。

## 5. 兼容性

- **实机验证**：Nikon Z6II（固件 V1.70）——蓝牙待命、SPP 自动收 2MP、BLE 唤醒相机 Wi-Fi 传 NEF、遥控取景 / 参数 / 快门。
- **Z 三代机（Z6III / Z8 / Z9 / Z5II / Z50II / Zf 等）**：浏览、下载、实时取景与遥控走原项目的 PTP/IP 路径（上游已列支持）；蓝牙新功能用 Nikon SnapBridge 通用指令（BLE `0x2005=0x01/0x80`，SPP `0x9520 / 0x9521 / 0x9522`）。唤醒 Wi-Fi 后接受 `<SSID>_SnapBridge`、`<SSID>` 以及任何以 `<SSID>` 开头的热点名；遥控参数按相机描述符读取，不支持则隐藏或回退。**手头没有三代机，未做真机验证。**
- 其他机型如 Z50II、Zf、Z30 等沿用原项目支持范围。

## 6. 安装与更新

<img src="docs/screenshots/settings.jpg" width="300" alt="设置 · 关于" />

- APK 见 [Releases](https://github.com/Ahihaya/NikonLink/releases/latest)，或本地构建：`gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`。
- 设置 → 关于：项目主页、问题反馈、**原作者仓库**（`github.com/AchooLuv/NikonLink`）。
- 要求 Android 10 (API 29)+，arm64-v8a；无广告、无统计 SDK。
- 首次启动授予附近设备 / 位置、通知权限；允许后台运行、关闭电池优化可提高锁屏接收成功率。

## 7. 文档与致谢

| 文档 | 内容 |
|---|---|
| [使用指南](docs/USAGE.md) | 连接方式、遥控、机型支持、常见问题 |
| [技术实现](docs/PROTOCOL.md) | PTP/IP 细节、已验证的尼康指令表 |

- 上游项目：[AchooLuv/NikonLink](https://github.com/AchooLuv/NikonLink) · 原作者博客 [my.muri.life](https://my.muri.life)
- 蓝牙协议行为参考（未复制代码）：[freefrank/z-sync](https://github.com/freefrank/z-sync)
- 字体：思源黑体（Noto Sans SC，SIL OFL）

**截图说明**：README 里的截图由仓库内 `demo` 模块（`gradlew :demo:assembleDebug`）在真机上截取，不参与正式包；截图中所有照片都是 Lorem Picsum 的示例占位图，不含个人照片。

---

## 关键词

尼康图传 · 尼康无线图传 · 尼康 Z6II 蓝牙传图 · SnapBridge 替代 · 尼康相机无线传照片到手机 · 相机热点直连 · 实时取景 · 点屏对焦 · 遥控快门 · 间隔拍摄 · 峰值对焦 · NEF/RAW 下载 · 断点续传 · 云创滤镜 · BLE · SPP · PTP/IP
