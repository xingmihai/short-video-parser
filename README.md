# short-video-parser · miuix 分支

从零重建的 Android 单平台分支：**Jetpack Compose + [miuix](https://github.com/compose-miuix-ui/miuix) UI**、解析逻辑按 [jiuhunwl/short_videos](https://github.com/jiuhunwl/short_videos) 的接口重写。

本分支是**无父提交的独立分支**，不继承仓库里任何文件：Gradle、CI、签名、版本策略、UI、解析层全部新建。业务信息来源只有上面两个源仓库。

## 口径

| 项 | 取值 |
|---|---|
| 平台 | Android 单平台（标准 `com.android.application`，无 KMP 插件 / `commonMain`） |
| 解析范围 | 全平台聚合：`api/sv.php` 的 9 个分发平台 + README 列出的 6 个独立接口 |
| 交互 | 按源仓库统一 JSON 格式 3.0 契约与接口能力重新设计 |
| 基建 | 全部重建（本分支独立历史） |

## 版本基线

钉死 [miuix v0.9.4](https://github.com/compose-miuix-ui/miuix/tree/v0.9.4)，其官方 `gradle/libs.versions.toml` 给出：AGP 9.4.1 / Kotlin 2.4.20 / CMP 1.12.0 / Gradle 9.7.1。

- 依赖只用 `-android` 后缀 AAR 坐标，不引 `miuix-blur`（需 minSdk 33）
- `minSdk = 24`、`compileSdk = targetSdk = 37`（**硬要求**：miuix 0.9.4 的 AAR metadata 要求依赖方 compileSdk ≥ 37，源仓库 `build-plugins/src/main/kotlin/BuildConfig.kt` 同样是 37；CI 用 `scripts/prepare-sdk37.py` 把预览平台包归一成 `platforms/android-37`）
- **不使用 compose-bom**：BOM 的 `platform(...)` 会把 Compose UI 静默降到 1.9.x，与 miuix 0.9.4 依赖的 CMP 1.12.0 冲突
- 版本号由 `APP_VERSION_CODE` / `APP_VERSION_NAME` 注入，源码不硬编码

组件全部走 miuix：`MiuixTheme` + `ThemeController`、`Scaffold`（`Overlay*` 弹层必须被它包裹）、`TopAppBar`、`SmallTitle`、`Card`、`TextField`、`Button` / `TextButton`、`Surface`、`SnackbarHost`、`CircularProgressIndicator`、`FloatingActionButton`，以及 preference 模块的 `SwitchPreference`、`OverlayDropdownPreference`。

## 解析契约

统一契约见 `docs/CONTRACT.md`（译自源仓库 `docs/视频解析统一JSON格式3.0.md`）：成功 `data` 固定 16 字段，未知值保留键并填 `"" / null / 0 / [] / {}`，只有 `url` 可空；`size` 与 `size_label` 不可互推；错误响应固定 `{"code":...,"msg":...,"data":[]}`。

源仓库 `api/sv.php` 关键词分发表（顺序即优先级）：

| 平台 | 关键词 | 源接口 |
|---|---|---|
| 抖音 | `douyin` `iesdouyin` | `api/douyin/douyin.php`、Workers 版 |
| 快手 | `kuaishou` | `api/kuaishou/ksjx.php` |
| 小红书 | `xhs` `xiaohongshu` | `api/xiaohongshu/xhsjx.php` |
| 哔哩哔哩 | `bilibili` `b23` | `api/bilibili/bilibili.php` |
| 微博 | `weibo` | `api/weibo.php`（另有 `weibo_v.php` 爬虫版） |
| 今日头条 | `toutiao` | `api/toutiao.php` |
| 皮皮虾 | `pipix` | `api/ppxia.php` |
| 皮皮搞笑 | `ippzone` `pipigx` | `api/pipigx.php` |
| 最右 | `izuiyou` | `api/zuiyou.php` |

不经聚合的独立接口：抖音主页批量（**需登录 Cookie**）、豆包 AI 视频 / 对话图文、即梦 AI、网易云音乐（`api/wyy.py` 的 eapi AES-ECB）。

**403 防盗链**：直连优先，返回 403 且填了代理地址时，按 `cf_sv_proxy/worker.js` / `api/svproxyurl.php` 协议拼 `proxyurl`（Base64，兼容空格还原 `+`）+ `type` + `mediatype` + `download` 重试一次。代理不内置部署地址，由使用者填写。

## 直接读源仓库后的两处核实

1. 当前 `main` 的 `api/` 目录**没有** `qsmusic.php`（汽水音乐），平台表里也已移除；旧文档 / fork 里才有，本分支不实现。
2. 源仓库 `README.md` 只有 MIT + 「代码仅用于学习交流与技术测试，**不得用于任何非法用途**」的免责声明，**没有**「衍生作品不得用于商业或付费项目」的附加限制。第三方声明按实际内容写在 `THIRD_PARTY_NOTICES.md`。

## 构建

```bash
# 需要 JDK 21、Android SDK Platform 36、Gradle 9.7.1
export APP_VERSION_CODE=1
export APP_VERSION_NAME=local
gradle :app:assembleRelease
```

CI：`.github/workflows/build.yml` 只监听 `pull_request` 与 `workflow_dispatch`，**不监听 push**——新建 / 推送分支不会触发构建，也不会与旧分支工作流重复构建。PR 只构建；手动 `Run workflow` 构建并发布正式发行版。签名从仓库级 Actions Secrets 注入：`SIGNING_KEYSTORE_BASE64` / `SIGNING_STORE_PASSWORD` / `SIGNING_KEY_ALIAS` / `SIGNING_KEY_PASSWORD`。

## 说明

解析依赖各平台未公开的网页 / 接口结构，平台改版或加签名时会直接显示错误码，不会白屏。需要 Cookie 的功能由使用者自行填写，App 不内置、不上传任何账号信息。

本项目仅供学习研究，请勿用于侵犯版权或违反平台条款的用途。
