# miuix 升级对照

来源：compose-miuix-ui/miuix 的 Releases 与 `docs/zh_CN/guide/getting-started.md`（v0.9.4 / main）。
本分支钉死 **v0.9.4**；仓库自述「experimental，APIs may change without notice」，升级前必读此表。

## 已确认的破坏性变更

| 版本 | 变更 | 对本分支的影响 |
|---|---|---|
| 0.9.0 | 单 `miuix` 拆成 `miuix-ui` + `miuix-preference`；全部 `Super*` 改名 | 网上旧教程照抄即编译失败 |
| 0.9.4 | 删除 `miuix-navigation3-ui`，改为 `miuix-nav`；minSdk 23→24；`RadioButtonPreference` 颜色参数收敛进 colors 类 | 本分支不用 miuix 导航；minSdk 定 24 |
| 0.9.5-rc | 移除 `miuix-shader` 并入 `miuix-material`；非 Android/JVM 产物改 `.kar.xz`；`MiuixIcons.Symbol` 部分属性改名 | 仍是 rc，不进主干 |

### 0.9.0 组件改名对照（官方迁移文档）

| 旧 | 新 |
|---|---|
| `SuperSwitch` | `SwitchPreference` |
| `SuperCheckbox` | `CheckboxPreference` |
| `SuperDialog` | `OverlayDialog` |
| `SuperBottomSheet` | `OverlayBottomSheet` |
| `SuperListPopup` | `OverlayListPopup` |
| `SuperArrow` | `ArrowPreference` |
| `SuperDropdown` | `OverlayDropdownPreference` |
| `SuperSpinner` | `OverlaySpinnerPreference` |

`TopAppBar` 参数改名并内置图标槽 padding；`MaterialTheme.*` → `MiuixTheme.*`（`colorScheme` / `textStyles`，如 `titleLarge → title1`、`bodyLarge → body1`）。

## 依赖约束

- 纯 Android 用 `-android` 后缀坐标；不带后缀的坐标是 KMP `commonMain` 用的。
- **不要用 `compose-bom`**：BOM 通过 `platform(...)` 把 Compose UI 钉到低版本（如 1.9.3），会静默降级 miuix 0.9.4 依赖的 CMP 1.12.0，表现为主题错乱或 NoSuchMethod。
- 两个不存在的坐标：`org.jetbrains.compose.material:material-icons-extended`（最高 1.7.3）、`org.jetbrains.compose.ui:ui-test-manifest`（404）。
- `miuix-blur` 的 Android 端要 minSdk 33，本分支不引入。
- `miuix-*-android:0.9.4` 的 AAR metadata 强制 `compileSdk ≥ 37`（`checkReleaseAarMetadata` 会直接失败），与官方 `BuildConfig.COMPILE_SDK = 37` 一致；`targetSdk` 可独立设置，本分支同样取 37。CI 用 `scripts/prepare-sdk37.py` 归一预览版平台目录。

## 本分支的收敛措施

所有 miuix 组件只在 `MainActivity.kt` 一个文件里调用；主题与颜色走 `MiuixTheme` + `ThemeController(ColorSchemeMode.*)`；所有 `Overlay*` 组件都放在 `Scaffold` 内（官方明确要求）。

## 升级检查清单

1. 读目标版本 release notes 与 `gradle/libs.versions.toml`，同步 AGP / Kotlin / CMP / Gradle。
2. 对照上表检查 `Super*` 残留与 `TopAppBar` 参数。
3. `./gradlew :app:compileDebugKotlin --warning-mode all`，把 `@Deprecated` 当期清掉。
4. 确认新版本 minSdk 与 `miuix-blur` 依赖后再决定是否调 `minSdk`。
5. 更新 `gradle/libs.versions.toml` 的单点版本号与 `THIRD_PARTY_NOTICES.md` 的基线记录。
