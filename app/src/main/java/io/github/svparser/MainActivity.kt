package io.github.svparser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/*
 * UI 全部来自 compose-miuix-ui/miuix（v0.9.4 文档与源码签名）：
 * MiuixTheme + ThemeController、Scaffold（Overlay* 弹层必须被它包裹）、
 * TopAppBar / SmallTitle / Card / TextField / Button / TextButton / Surface /
 * SnackbarHost / CircularProgressIndicator / FloatingActionButton、
 * preference 模块的 SwitchPreference 与 OverlayDropdownPreference。
 * 交互按 jiuhunwl/short_videos 的接口能力重新组织，不沿用旧分支行为。
 */

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AppRoot() }
    }
}

private sealed interface UiState {
    data object Idle : UiState
    data object Loading : UiState
    data class Done(val response: ResolveResponse, val platform: String) : UiState
    data class Fail(val code: Int, val msg: String) : UiState
}

private val neteaseLevels = listOf("standard", "exhigh", "lossless", "hires", "sky", "jyeffect", "jymaster")
private val themeModes = listOf("跟随系统", "浅色", "深色", "Monet 跟随系统")

@Composable
private fun AppRoot() {
    var themeIndex by remember { mutableStateOf(0) }
    val controller = remember(themeIndex) {
        ThemeController(
            when (themeIndex) {
                1 -> ColorSchemeMode.Light
                2 -> ColorSchemeMode.Dark
                3 -> ColorSchemeMode.MonetSystem
                else -> ColorSchemeMode.System
            }
        )
    }
    MiuixTheme(controller = controller) {
        AppScreen(themeIndex = themeIndex, onThemeChange = { themeIndex = it })
    }
}

@Composable
private fun AppScreen(themeIndex: Int, onThemeChange: (Int) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("svparse", Context.MODE_PRIVATE) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var input by remember { mutableStateOf("") }
    var autoDetect by remember { mutableStateOf(true) }
    var platformIndex by remember { mutableStateOf(0) }
    var cookie by remember { mutableStateOf(prefs.getString("cookie", "").orEmpty()) }
    var proxyBase by remember { mutableStateOf(prefs.getString("proxy", "").orEmpty()) }
    var proxyEnabled by remember { mutableStateOf(false) }
    var levelIndex by remember { mutableStateOf(0) }
    var homeCount by remember { mutableStateOf("18") }
    var state by remember { mutableStateOf<UiState>(UiState.Idle) }
    var selected by remember { mutableStateOf(0) }

    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    fun copy(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("svparse", text))
        toast("已复制")
    }

    fun readClipboard(): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
    }

    fun proxy() = ProxyConfig(base = proxyBase, enabled = proxyEnabled)

    fun doParse(text: String) {
        if (text.isBlank()) { toast("请先粘贴分享链接"); return }
        input = text
        prefs.edit().putString("cookie", cookie).putString("proxy", proxyBase).apply()
        val key = if (autoDetect) "auto"
        else PlatformRegistry.all.getOrNull(platformIndex - 1)?.key ?: "auto"
        state = UiState.Loading
        selected = 0
        val opts = ParseOptions(
            platformKey = key,
            cookie = cookie,
            neteaseLevel = neteaseLevels[levelIndex],
            homeCount = homeCount.toIntOrNull()?.coerceIn(1, 50) ?: 18,
            proxy = proxy(),
        )
        scope.launch {
            val response = withContext(Dispatchers.IO) { Parser.parse(text, opts) }
            val detected = PlatformRegistry.match(text)?.key ?: key
            state = if (response.ok) UiState.Done(response, detected) else UiState.Fail(response.code, response.msg)
        }
    }

    fun download(url: String, name: String, mime: String, platform: String) {
        Downloader.download(context, url, name, mime, platform, proxy()) { result ->
            scope.launch {
                result.fold(
                    onSuccess = { saved ->
                        snackbar.showSnackbar("已保存到 Download/${saved.displayName}")
                        runCatching { Downloader.open(context, saved, mime) }
                    },
                    onFailure = { e -> snackbar.showSnackbar("下载失败：${e.message ?: e}") },
                )
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = "短视频解析") },
        snackbarHost = { SnackbarHost(state = snackbar) },
        floatingActionButton = {
            FloatingActionButton(onClick = { doParse(readClipboard()) }) { Text("粘贴") }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SmallTitle(text = "分享链接")
            Card {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    label = "粘贴整段分享文案或直接链接",
                    useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { doParse(input) }) { Text("解析") }
                    TextButton(text = "粘贴并解析", onClick = { doParse(readClipboard()) })
                    TextButton(text = "清空", onClick = { input = ""; state = UiState.Idle })
                }
            }

            SmallTitle(text = "平台识别")
            Card {
                SwitchPreference(
                    checked = autoDetect,
                    onCheckedChange = { autoDetect = it },
                    title = "自动识别平台",
                    summary = "按 api/sv.php 的关键词分发表匹配",
                )
                OverlayDropdownPreference(
                    items = PlatformRegistry.labels(),
                    selectedIndex = platformIndex,
                    title = "手动指定平台",
                    summary = "短链认不出时手动选择",
                    enabled = !autoDetect,
                    onSelectedIndexChange = { platformIndex = it },
                )
            }

            SmallTitle(text = "高级设置")
            Card {
                TextField(
                    value = cookie,
                    onValueChange = { cookie = it },
                    label = "Cookie（抖音主页批量必填）",
                    useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OverlayDropdownPreference(
                    items = listOf("标准", "极高", "无损", "Hires", "沉浸环绕", "高清环绕", "超清母带"),
                    selectedIndex = levelIndex,
                    title = "网易云音质",
                    onSelectedIndexChange = { levelIndex = it },
                )
                TextField(
                    value = homeCount,
                    onValueChange = { homeCount = it },
                    label = "主页批量条数（1-50）",
                    useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = proxyBase,
                    onValueChange = { proxyBase = it },
                    label = "403 代理地址（svproxyurl.php / worker.js）",
                    useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchPreference(
                    checked = proxyEnabled,
                    onCheckedChange = { proxyEnabled = it },
                    title = "直连 403 时走代理",
                    summary = "按 cf_sv_proxy 协议注入平台 Referer",
                )
                OverlayDropdownPreference(
                    items = themeModes,
                    selectedIndex = themeIndex,
                    title = "主题",
                    onSelectedIndexChange = onThemeChange,
                )
            }

            HorizontalDivider()

            when (val s = state) {
                UiState.Idle -> Text(text = "粘贴链接后点「解析」，结果按统一 JSON 3.0 契约展示")
                UiState.Loading -> CircularProgressIndicator()
                is UiState.Fail -> Card { Text(text = "[${s.code}] ${s.msg}") }
                is UiState.Done -> ResultSection(
                    response = s.response,
                    platform = s.platform,
                    selected = selected,
                    onSelect = { selected = it },
                    onCopy = ::copy,
                    onDownload = ::download,
                    proxy = proxy(),
                )
            }
        }
    }
}

@Composable
private fun ResultSection(
    response: ResolveResponse,
    platform: String,
    selected: Int,
    onSelect: (Int) -> Unit,
    onCopy: (String) -> Unit,
    onDownload: (String, String, String, String) -> Unit,
    proxy: ProxyConfig,
) {
    val items = response.data
    val d = items.getOrNull(selected) ?: return

    SmallTitle(text = "解析结果")
    Card {
        Text(text = "平台：${PlatformRegistry.byKey(platform)?.label ?: platform}")
        Text(text = "类型：${d.type} · code=${response.code}")
        if (items.size > 1) {
            Text(text = "共 ${items.size} 条，点序号切换")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items.indices.take(12).forEach { i ->
                    TextButton(text = "${i + 1}", onClick = { onSelect(i) })
                }
            }
        }
        if (d.title.isNotEmpty()) Text(text = d.title)
        if (d.author.name.isNotEmpty()) Text(text = "@${d.author.name}")
        val meta = listOfNotNull(
            d.quality.takeIf(String::isNotEmpty),
            d.duration?.let { "%.1fs".format(it) },
            d.sizeLabel.takeIf(String::isNotEmpty),
            d.publishTime.takeIf(String::isNotEmpty),
        )
        if (meta.isNotEmpty()) Text(text = meta.joinToString(" · "))
        if (d.desc.isNotEmpty()) Text(text = d.desc)

        if (d.cover.isNotEmpty()) UrlImage(url = d.cover, platform = platform, proxy = proxy)
    }

    SmallTitle(text = "直链与下载")
    Card {
        d.url?.takeIf(String::isNotEmpty)?.let { u ->
            Surface(onClick = { onCopy(u) }, modifier = Modifier.fillMaxWidth()) {
                Text(text = "主直链（点击复制）：$u", modifier = Modifier.padding(10.dp))
            }
        }
        Button(onClick = {
            val list = d.downloadItems()
            if (list.isEmpty()) onCopy(d.url.orEmpty())
            else list.forEachIndexed { i, (u, mime) -> onDownload(u, "${d.title}_${i + 1}", mime, platform) }
        }) {
            Text(
                when (d.type) {
                    "live" -> "下载全部动图视频"
                    "image" -> "下载全部图片"
                    "audio" -> "下载音频"
                    else -> "下载"
                }
            )
        }

        if (d.videoBackup.isNotEmpty()) {
            SmallTitle(text = "备选直链（逐条点击复制）")
            d.videoBackup.forEachIndexed { i, b ->
                if (b.url.isEmpty()) return@forEachIndexed
                Surface(onClick = { onCopy(b.url) }, modifier = Modifier.fillMaxWidth()) {
                    Text(text = "${i + 1}. ${b.label.ifEmpty { b.quality }} ${b.url}", modifier = Modifier.padding(10.dp))
                }
            }
        }

        if (d.images.isNotEmpty()) {
            SmallTitle(text = "图集 ${d.images.size} 张")
            d.images.forEachIndexed { i, u ->
                Surface(onClick = { onDownload(u, "${d.title}_img_${i + 1}", "image/jpeg", platform) }, modifier = Modifier.fillMaxWidth()) {
                    Text(text = "图片 ${i + 1}（点击下载）", modifier = Modifier.padding(10.dp))
                }
            }
        }

        if (d.livePhoto.isNotEmpty()) {
            SmallTitle(text = "实况动图 ${d.livePhoto.size} 组")
            d.livePhoto.forEachIndexed { i, lp ->
                if (lp.video.isNotEmpty()) {
                    Surface(onClick = { onDownload(lp.video, "${d.title}_live_${i + 1}", "video/mp4", platform) }, modifier = Modifier.fillMaxWidth()) {
                        Text(text = "动图 ${i + 1} · 下载视频", modifier = Modifier.padding(10.dp))
                    }
                }
            }
        }

        if (d.music.url.isNotEmpty()) {
            Button(onClick = { onDownload(d.music.url, d.music.title.ifEmpty { "bgm" }, "audio/mpeg", platform) }) {
                Text(text = "♪ ${d.music.title.ifEmpty { "背景音乐" }} · 下载")
            }
        }

        d.extra.statistics?.let { st ->
            SmallTitle(text = "互动数据")
            Text(text = "播放 ${st.playCount} · 点赞 ${st.diggCount} · 评论 ${st.commentCount} · 收藏 ${st.collectCount}")
            st.interactRate?.let { Text(text = "互动率 ${"%.2f".format(it * 100)}%") }
        }
    }
}

@Composable
private fun UrlImage(url: String, platform: String, proxy: ProxyConfig) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bmp = withContext(Dispatchers.IO) { Downloader.bitmap(url, platform, proxy, 360, 240) }
    }
    bmp?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = "封面",
            modifier = Modifier.fillMaxWidth().height(200.dp).padding(top = 8.dp),
        )
    }
}
