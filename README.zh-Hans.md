<div align="center">

<picture>
  <source media="(prefers-color-scheme: light)" srcset="assets/brand/logo-full-light.svg">
  <img src="assets/brand/logo-full.svg" alt="Moekoma" width="320">
</picture>

### 一款安静的 Android 漫画与轻小说阅读器

_你的文件与社区来源，汇于一款温暖的应用，适用于手机、平板与 E-ink 阅读器_

<p align="center">
  <a href="https://github.com/Stiven-Gjekaj/Moekoma/releases"><img src="https://img.shields.io/github/downloads/Stiven-Gjekaj/Moekoma/total?style=for-the-badge&label=downloads&labelColor=17130F&color=3DD68C&logo=github&logoColor=white" alt="Downloads"/></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-17130F?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0 或更新版本"/>
  <img src="https://img.shields.io/badge/Kotlin-Compose-17130F?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin 与 Jetpack Compose"/>
</p>

<p align="center">
  <a href="https://github.com/Stiven-Gjekaj/Moekoma/releases/latest"><img src="https://img.shields.io/github/v/release/Stiven-Gjekaj/Moekoma?style=for-the-badge&color=3DD68C&labelColor=17130F&label=Download" alt="下载最新版"/></a>
  <a href="https://ko-fi.com/stivengjekaj"><img src="https://img.shields.io/badge/Ko--fi-Support_this_project-17130F?style=for-the-badge&logo=ko-fi&logoColor=white" alt="在 Ko-fi 上支持本项目"/></a>
</p>

<p align="center">
  <a href="https://github.com/Stiven-Gjekaj/Moekoma/actions/workflows/ci.yml"><img src="https://github.com/Stiven-Gjekaj/Moekoma/actions/workflows/ci.yml/badge.svg" alt="CI"/></a>
  <img src="https://img.shields.io/badge/license-GPL--3.0-17130F?style=flat-square" alt="GPL 3.0 许可证"/>
</p>

[English](README.md) · 简体中文

</div>

---

## 概览

**Moekoma** 是 [Asabunko](https://github.com/Stiven-Gjekaj/Asabunko) 的 Android 版本，
可阅读漫画、轻小说与网络小说。应用有温暖的深色外观、纸张外观，以及适用于
Onyx Boox 等阅读器的 E-ink 外观。

Moekoma 本身不内置任何来源。你的书籍只留在你的设备上。

## 功能

- 漫画：CBZ、CBR、CB7、CBT 文件，ZIP、RAR、RAR5、7z、TAR 压缩包，以及图片文件夹。
  标题、作者与翻页方向来自 ComicInfo.xml
- 小说：EPUB、TXT、FB2、HTML、MOBI、AZW 与 AZW3 文件。章节及其标题来自书籍本身，
  或 TXT 文件的标题行
- 小说阅读器支持自定义字体、字号、行距与边距，并带章节列表
- PDF，可逐页阅读或单栏滚动
- 分页阅读器支持从右到左、从左到右或单栏纵向滚动，带缩放、宽屏双页、
  页面适配、边框裁切与边缘点按
- 小说朗读、书内文字搜索，以及书签与高亮
- 继续阅读：你正在读的书，显示页码与进度
- 阅读列表，可按添加日期、最近阅读、标题或未读优先排序
- 无法加载的书库文件会安全保留，Moekoma 不会覆盖它
- 温暖深色、纸张、E-ink 或跟随设备的外观
- E-ink 外观：白底黑字，没有动画，页面翻动而不滚动，并以一帧黑屏清除残影
- 音量键与 E-ink 阅读器的翻页键可以翻页
- 打开书籍时屏幕保持常亮
- 从其他应用“打开方式”或“分享”即可导入文件
- 监视文件夹：其中的每本新书都会加入书库，应用关闭时也会
- 在设备上运行 Mihon 扩展：粘贴一个仓库，如 Keiyoushi，Moekoma 会安装其中的英语来源。
  “搜索”会同时查询全部来源，“发现”显示它们的热门与最新作品
- 以插件形式使用 Kotatsu 解析器：粘贴一个解析器仓库，如 Gekkoushi，
  Moekoma 会添加其中的英语来源
- 用于小说的 LNReader 插件，带筛选与设置
- Suwayomi 服务器的来源，带筛选与设置
- Aidoku 来源，带筛选、设置表单与登录
- Paperback 0.9 扩展，带筛选、设置表单、OAuth，以及它们在网页视图中运行的页面
- 作品页会比较各来源并选择章节最多的来源，章节按卷分组，或每 50 章一组
- Cloudflare 的浏览器验证：Moekoma 无需打开窗口即可通过大多数验证。需要你操作的验证
  会显示横幅，你只需在网页视图中通过一次
- OPDS 目录，如 Komga、Kavita 与 Calibre-web：浏览、搜索、直接阅读漫画，或下载书籍。
  密码在设备上加密保存
- 在后台下载章节，没有网络时也能打开
- AniList 与 MyAnimeList 追踪服务，以及 Komga 与 Kavita 的阅读进度
- 可由 Asabunko 恢复的备份，也可恢复 Asabunko 的备份，并可导入 Mihon 备份
- 检查全部在线书籍的新章节，并可将书籍移动到其他来源
- 后台检查新章节：每本书一条通知、更新列表，以及自动下载新章节，可设为仅使用 Wi-Fi
- 阅读列表的分类、书库的搜索与筛选、历史记录、私密阅读、存储空间页面，以及批量移动书籍
- 共享书籍文件、显示“继续阅读”的主屏幕小组件，以及读到章节末尾时的轻微振动
- 界面语言：英语、日语与简体中文
- 适合手机的布局，以及平板上的侧边栏
- 应用可自行下载并安装更新

后续功能见 [TODO.md](TODO.md)。

## 安装

从[最新发行版](https://github.com/Stiven-Gjekaj/Moekoma/releases/latest)下载
`Moekoma.apk` 并打开它。Android 会询问一次是否允许你的浏览器或文件管理器安装应用。

最新 APK 始终可从以下地址获取：

```
https://github.com/Stiven-Gjekaj/Moekoma/releases/latest/download/Moekoma.apk
```

之后，“设置”会显示每个新版本。点按它，应用就会下载并安装更新。

## 项目结构

```
app/src/main/kotlin/io/github/stivengjekaj/moekoma/
  data/      书库、导入、libarchive 与偏好设置
  ui/        书库、阅读器、设置与主题
  update/    应用内更新
core/        不依赖界面的部分及其测试
assets/brand/   图标、横幅，以及用 Asabunko 标志生成它们的脚本
docs/        每项选择背后的理由
scripts/     用于来源的测试服务器
mihon/       Mihon 的来源 API，用于运行 Mihon 扩展
tsuki/       Tsuki，Kotatsu 解析器的 API
js/          来源的 JavaScript 库，由 scripts/build-js.sh 打包
```

## 构建

需要 JDK 21 与 Android SDK。

```
git clone https://github.com/Stiven-Gjekaj/Moekoma
cd Moekoma
./gradlew :app:assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/`。推送如 `v0.1.0` 的标签会触发工作流构建
已签名的 APK，并将其附加到发行版。

## 测试

```
./gradlew :core:test
./gradlew :app:connectedDebugAndroidTest
```

核心测试在 JVM 上运行。设备测试需要模拟器或设备。它们用 libarchive 制作并读取 ZIP、7z
与 TAR 压缩包，将漫画导入空书库，从右到左阅读，并切换外观。

发行之前，请在发行提交上运行完整的设备测试套件：

```
sh scripts/device-suite.sh
```

该脚本会启动测试服务器，运行包含在线来源的设备测试，并输出通过与失败的测试数量。

## 文档

- [docs/decisions.md](docs/decisions.md)：每项选择及其理由
- [CHANGELOG.md](CHANGELOG.md)：变更内容与时间
- [TODO.md](TODO.md)：后续发行计划
- [AGENTS.md](AGENTS.md)：在此工作的智能体需遵循的规则

## 许可证

GPL 3.0。见 [LICENSE](LICENSE)。Karla 采用 SIL 开源字体许可证，见
[licenses/](licenses/Karla-OFL.txt)。压缩包由 libarchive 打开，采用 BSD 许可证，
并通过 Hai Zhang 的 Android 库调用，该库采用 Apache License 2.0。Aidoku 来源运行于
Chicory，采用 Apache License 2.0。JavaScript 来源通过 quickjs-kt 运行于 QuickJS，
采用 Apache License 2.0。
