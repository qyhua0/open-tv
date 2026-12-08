# OpenTV

一个**自用 / 开源**的 Android TV 直播播放器：应用**不内置任何频道源**，完全由用户自己导入播放列表。给家人朋友装在电视盒子上用。

## 功能

- **源导入**：网络订阅（`http(s)://...m3u|txt`，可随时刷新）+ 本地文件导入（SAF 文件选择器）
- **格式支持**：m3u / m3u8 扩展格式（`tvg-name` / `tvg-logo` / `group-title` / `tvg-chno` / `#EXTVLCOPT` 的 UA、Referer），txt 格式（`组名,#genre#` 分组、`名称,地址#备用地址` 多地址），UTF-8 / GBK 自动识别
- **多源容灾**：同名频道多地址时播放失败自动切备用地址，仍失败自动跳下一个频道
- **遥控器全操作**：上下键切台、数字键直接输入频道号、菜单键/确认键开合频道面板、分组 + 收藏、频道号直选
- **多订阅管理**：添加 / 切换 / 逐个刷新 / 删除，本地缓存频道列表，断网可看
- 低配兼容：minSdk 21（Android 5），无 leanback 依赖也能装普通手机/老盒子

## 下载

最新版本 APK（debug 签名，自用安装即可）：

- GitHub Release：<https://github.com/qyhua0/open-tv/releases>
- 国内加速镜像：`https://get.modelx.top/opentv-v0.1.0.apk`

电视/盒子安装：U 盘拷 APK 直接安装，或 `adb install opentv-v0.1.0.apk`。

## 构建

```bash
# 需要 JDK 17 + Android SDK 34
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle assembleDebug   # 输出 app/build/outputs/apk/debug/app-debug.apk
```

## 使用

1. 首次启动进入「播放源管理」，粘贴一个 m3u/txt 订阅地址，或用「从本地文件导入」选择 U 盘/下载目录里的播放列表
2. 返回播放即可看台；按**菜单键**（或确认键）打开频道面板换分组/收藏，遥控器**数字键**直接输频道号

## 设计取舍（已知）

- **HTTPS 证书放宽校验**：第三方直播源 TLS 普遍不规范（自签/域名不符），本应用对播放与订阅请求接受任意证书。这是自用工具的权衡，请勿用于传输敏感数据。
- 不做 EPG / 回看 / 录制（需要服务端能力，超出自用范围，见 Roadmap）。
- 收藏以 `分组|频道名` 为键，源列表大改后可能需要重新收藏。

## Roadmap

- EPG 节目单（XMLTV）
- 源自动测速排序 / 定时后台刷新
- 父子分区（配合家长控制锁）
- 台标加载与缓存

## 声明

本项目仅为个人学习与非商业自用工具，**不包含也不分发任何频道内容或播放列表**。请仅将应用与你合法获得的源配合使用；如源内容涉及侵权，请删除对应源。使用者因分发源或商用产生的任何责任与本项目无关。

## License

MIT
