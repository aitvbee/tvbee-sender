# TVBee 助手 隐私说明

更新日期：2026 年 12 月 15 日

TVBee 助手是一款专为 Android TV 与电视盒子打造的极轻装机与远程推送客户端。本说明介绍客户端会申请哪些权限、联网访问哪些接口，以及统计与诊断数据的处理方式。

## 1. 权限说明

TVBee 助手仅申请应用安装与本地/U 盘 APK 扫描所需的最小权限（详见 [`AndroidManifest.xml`](android/app/src/main/AndroidManifest.xml)）：

- **网络权限**（`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`）：用于口令查询、应用检索、安装包下载、远程推送接收与局域网连接状态检测。
- **应用安装与管理权限**（`REQUEST_INSTALL_PACKAGES`、`REQUEST_DELETE_PACKAGES`、`QUERY_ALL_PACKAGES`）：用于安装用户主动选择的应用、识别已装版本以提供更新提示，以及在「我的应用」中进行卸载或启动。
- **存储访问权限**（`READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`、`MANAGE_EXTERNAL_STORAGE`）：仅用于扫描 U 盘或本地下载目录中的 `.apk` 安装包（用户主动进入本地扫描时使用）。

TVBee 助手**不申请**定位、通讯录、通话记录、相机、麦克风、蓝牙或开机自启权限，且无后台保活服务。

## 2. 联网请求与设备标识

为实现口令解析、合集下载、6 位码远程推送与客户端自更新，客户端会访问 TVBee 官方接口节点（默认 `https://send.tvbee.im`，容灾备选 `https://send-api.tvbee.net`、`https://send.tvbee.net`，支持用户在构建或设置中自行替换）：

- **本地随机设备标识**：客户端首次启动会在本地生成一个 16 位随机字符串（`tvId`）用于建立远程推送通道与匿名装机计数，不关联个人姓名、手机号、账号或硬件序列号（清除应用数据即重置）。
- **下载安全校验**：安装前会对安装包执行 SHA-256 哈希与签名证书校验，安装完成后默认自动删除临时 APK 文件。

## 3. 统计与性能监控（仅官方发布包）

TVBee 官方发布包集成了友盟+ U-App 统计 SDK 与 U-APM 崩溃性能监控 SDK（Android 5.0+），用于了解机型兼容情况与定位崩溃/ANR 问题，不收集个人身份信息。友盟+ 隐私政策参见 <https://www.umeng.com/page/policy>。

> **开源自行编译说明**：本仓库源码中**不包含任何友盟 AppKey**。若未在构建时手动传入 `tvbee.umengKey`（或环境变量 `TVBEE_UMENG_APP_KEY` / 本地 `analytics.properties`），友盟 SDK 不会初始化，也不会产生任何第三方统计上报。
