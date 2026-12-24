<h1>
  <img src="docs/brand.png" height="36" alt="NikonLink" />&nbsp;NikonLink&nbsp;<sub>社区改版</sub>
</h1>

**尼康 Z 系列无线图传（社区改版）· Apple 风格界面 · 蓝牙自动收图 · Wi-Fi 遥控拍摄 · 云创滤镜**

> 本项目是 [AchooLuv/NikonLink](https://github.com/AchooLuv/NikonLink) 的社区改版，基于原作者的开源项目继续维护。原项目用于连接尼康相机（PTP/IP、云创滤镜、遥控拍摄等），本 fork 在此基础上重做了界面，并新增 **蓝牙（BLE + 经典蓝牙 SPP）自动接收相机 2MP JPG** 等能力。

---

## 这个版本有什么不同

### Apple / iOS 风格界面
- 深色 iOS 视觉：纯黑背景、圆角分组卡片、半透明胶囊控件、系统字体 + 思源黑体，强调色为系统黄 `#FFD60A`。
- 全局交互动画：页面与分段切换淡入滑动、分段选中胶囊弹簧滑动、按钮按下缩放、状态卡片 `AnimatedContent` 过渡、底部面板弹出、照片查看器跟手滑动。
- 底部导航改为 iOS 标签栏（图标 + 中文标签，选中项轻微弹跳）。
- 移除早期版本的终末地工业风（切角、三色条、Saira 字体）。

### 连接页：一个分段控件管理三种方式
- 顶部大标题 + `蓝牙 │ 热点 │ 同网` 三段控件（居中滑动胶囊），下方统一的状态卡与主按钮。
- **蓝牙**：极简被动接收。配对后自动进入「待命中」，相机推送照片时显示「正在接收」，无需任何手动操作；不再显示操作说明（全部收进「连接方式查看」）。最近收到的照片以缩略图条展示。
- **热点 / 同网**：保留原有 Wi-Fi 连接、取消、手动 SSID / 手动 IP、诊断信息复制、相机信息（型号、固件、电量、镜头、存储卡、分块、断点续传）与「进入遥控拍摄」。

### 连接方式查看（设置 → 连接方式查看）
- 新增「蓝牙」章节：三步开启蓝牙接收、自动接收原理、关机/休眠继续发送（`关机时上传 / Send While Off`）、后台保活、收不到时的排查。
- 热点 / 同网原有指南保留，三段控件可随时切换查看；选择热点/同网时会同步切换实际连接方式。

### 蓝牙自动接收 2MP JPG（BLE + SPP）
- 配对流程按 SnapBridge 顺序：BLE 配对 → 经典蓝牙绑定 → 二次 BLE 认证，自动重写客户端名与时间。
- 常驻蓝牙广播监听：相机上**有待发送的标记照片**时才会触发；App 作为 RFCOMM 服务器接收相机回连，经 SPP LSS 认证后走 PTP over SPP 拉取 2MP JPG（`0x9520 / 0x9521 / 0x9522`），保存到 `Pictures/NikonLink`，传完自动恢复 BLE 待命。
- 前台服务 `BluetoothLinkService` 保持后台接收（通知栏常驻通知），自动接收默认开启。
- 使用前需在相机上标记要发送的照片：`MENU → 连接至智能设备 → 选择发送（蓝牙）→ 自动选择发送（开）/ 手动选择发送`；相机关机/休眠也要继续传请打开「关机时上传 / Send While Off」。
- 实测机型：Nikon Z6II（EXPEED 6），已成功自动接收多张 2MP JPG。

### 浏览页
- 顶部 `相机卡 │ 本机` 分段切换。
- **相机卡**：分类与时间筛选折叠为下拉按钮；`RAW` / `RAW+JPG` 徽标自适应宽度不再截断；点击缩略图在 App 内全屏预览（相机缩略图，支持双指缩放、双击放大、左右滑动切换），长按进入多选（下载原图/压缩 JPG、删除）。
- **本机**：直接在 App 内展示 `Pictures/NikonLink` 里的蓝牙接收与已导入照片；全屏查看器按屏幕分辨率解码原图（不再糊图），支持**左右滑动切换**、双指缩放、双击放大、拖动平移，顶部显示文件名 / 序号 / 大小 / 时间，支持分享、删除，正确避开状态栏与手势条。

### 遥控拍摄（横屏）
- 仅 Wi-Fi 连接时可用，锁定横屏全屏取景，不遮挡画面。
- 顶部不再留大块空白：左上角（出血边/挖孔安全区）为返回按钮，**双击返回**并带震动反馈以防误触；右侧为一排可横滑的参数胶囊（模式、光圈、ISO、快门、曝光补偿、白平衡、驱动、对焦模式）。
- 点击参数后，取景框下方才弹出横向刻度滚轮，拖动松手生效并震动；再点一次或点关闭收起。
- 底部横向控制栏：左侧 AF 与工具（网格线、峰值对焦、间隔拍摄、延迟拍摄、画质等），右侧白色圆形快门（长按连拍）。

### 其他
- 设置、云创、定位、滤镜、试色等页面统一为 Apple 风格。
- 「设置 → 关于」同步更新：标注「社区改版」、本仓库主页、问题反馈与原作者项目链接。
- 「设置 → 蓝牙定位」仍可通过 BLE 给相机写入手机 GPS。

---

## 下载与安装

- 本 fork 的构建产物见本仓库的 [Releases](https://github.com/Ahihaya/NikonLink/releases/latest) 或本地 `app/build/outputs/apk/debug/app-debug.apk`。
- 从原版升级时建议先卸载原版（debug 包名带 `.debug` 后缀，可与原版共存）。
- 首次启动授予**附近的设备**（Android 12+）/ 位置权限（蓝牙扫描与连接指定 Wi-Fi 必需）、通知权限（蓝牙后台接收通知）。
- 相机蓝牙配对后无需保持 App 打开；系统设置里允许 NikonLink 后台运行、关闭电池优化可提高锁屏接收成功率。

**要求**：Android 10 (API 29) 及以上，arm64-v8a。不含任何广告或统计 SDK。

---

## 文档与致谢

| 文档 | 内容 |
|---|---|
| [使用指南](docs/USAGE.md) | 原文使用指南（Wi-Fi 连接、遥控拍摄、机型支持、常见问题） |
| [技术实现](docs/PROTOCOL.md) | PTP/IP 细节、已验证的尼康指令表、构建与协议致谢 |

- 上游项目：[AchooLuv/NikonLink](https://github.com/AchooLuv/NikonLink) · 原作者博客 [my.muri.life](https://my.muri.life)
- 蓝牙协议行为参考（未复制代码）：[freefrank/z-sync](https://github.com/freefrank/z-sync)
- 字体：思源黑体（Noto Sans SC，SIL OFL）
- `docs/screenshots` 中的海报为上游项目旧版界面截图，新版界面请以实际安装为准。

---

## 关键词

尼康图传 · 尼康无线图传 · 尼康 Z6II 蓝牙传图 · SnapBridge 替代 · 尼康相机无线传照片到手机 · 相机热点直连 · 尼康 STA 模式 · 实时取景 · 点屏对焦 · 遥控快门 · 间隔拍摄 · 峰值对焦 · 取景网格 · NEF/RAW 下载 · 断点续传 · 云创滤镜 · 滤镜试色 · JPEG 导出 · Apple 风格 · Kotlin Compose · BLE · SPP · PTP/IP

Nikon wireless tethering · Nikon Z photo transfer · Nikon camera to Android · Bluetooth auto download · remote shutter · intervalometer · live view · focus peaking · Nikon Imaging Cloud recipes · filter preview · PTP/IP

---

## 友情链接

- [LINUX DO](https://linux.do/)
