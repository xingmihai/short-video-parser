package io.github.svparser

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/*
 * 网络行为来源：
 * - jiuhunwl/short_videos · api/sv.php（首链接提取、关键词分发表、错误码）
 * - jiuhunwl/short_videos · cf_sv_proxy/worker.js（手动跟 302、每跳重注 Referer/UA、
 *   proxyurl 的 Base64 空格还原、type/mediatype/download 参数）
 * - jiuhunwl/short_videos · api/svproxyurl.php（同源 PHP 代理）
 */

const val UA_MOBILE = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Mobile Safari/537.36"
const val UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"

data class HttpResp(val code: Int, val body: String, val headers: Map<String, String> = emptyMap())

object Net {
    private val pool = ConnectionPool(8, 5, TimeUnit.MINUTES)
    private val dispatcher = Dispatcher().apply { maxRequests = 24; maxRequestsPerHost = 10 }

    private val followClient = OkHttpClient.Builder()
        .connectionPool(pool).dispatcher(dispatcher)
        .retryOnConnectionFailure(true)
        .followRedirects(true).followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val manualClient = OkHttpClient.Builder()
        .connectionPool(pool).dispatcher(dispatcher)
        .retryOnConnectionFailure(true)
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String? = null,
        manual: Boolean = false,
    ): HttpResp {
        val b = Request.Builder().url(url).header("User-Agent", UA_MOBILE)
        headers.forEach { (k, v) -> b.header(k, v) }
        val rb = body?.let { it.toRequestBody(contentType?.toMediaType()) }
        when (method.uppercase()) {
            "POST" -> b.post(rb ?: "".toRequestBody(null))
            "HEAD" -> b.head()
            else -> b.get()
        }
        val client = if (manual) manualClient else followClient
        client.newCall(b.build()).execute().use { r: Response ->
            val hdr = mutableMapOf<String, String>()
            r.headers.forEach { (k, v) -> hdr[k.lowercase()] = v }
            return HttpResp(r.code, r.body?.string().orEmpty(), hdr)
        }
    }

    fun get(url: String, headers: Map<String, String> = emptyMap()) = request(url, "GET", headers)
    fun head(url: String, headers: Map<String, String> = emptyMap()) = request(url, "HEAD", headers)

    /** 原始流式响应，调用方负责 use/close；下载与图片解码不走 request() 的字符串缓冲 */
    fun stream(url: String, headers: Map<String, String> = emptyMap()): Response {
        val b = Request.Builder().url(url).get().header("User-Agent", UA_MOBILE)
        headers.forEach { (k, v) -> b.header(k, v) }
        return followClient.newCall(b.build()).execute()
    }

    fun postForm(url: String, form: Map<String, String>, headers: Map<String, String> = emptyMap()): HttpResp {
        val b = FormBody.Builder()
        form.forEach { (k, v) -> b.add(k, v) }
        val req = Request.Builder().url(url).header("User-Agent", UA_MOBILE).post(b.build())
        headers.forEach { (k, v) -> req.header(k, v) }
        followClient.newCall(req.build()).execute().use { r ->
            val hdr = mutableMapOf<String, String>()
            r.headers.forEach { (k, v) -> hdr[k.lowercase()] = v }
            return HttpResp(r.code, r.body?.string().orEmpty(), hdr)
        }
    }

    fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()) =
        request(url, "POST", headers + mapOf("Content-Type" to "application/json"), json, "application/json")

    /**
     * 手动跟随 302：跨域 follow 会丢 Referer，防盗链场景必须每跳重新注入。
     * 对应 cf_sv_proxy/worker.js 的 MAX_REDIRECTS=10 与「每跳保持 Referer」。
     */
    fun followManual(
        start: String,
        headers: Map<String, String> = emptyMap(),
        maxRedirects: Int = 10,
        stopWhenHost: Set<String> = emptySet(),
    ): String {
        var current = start
        repeat(maxRedirects) {
            val r = request(current, "GET", headers, manual = true)
            val loc = r.headers["location"] ?: return current
            if (r.code !in 300..399 || loc.isEmpty()) return current
            current = java.net.URL(java.net.URL(current), loc).toString()
            try {
                val host = java.net.URL(current).host
                if (stopWhenHost.any { host == it || host.endsWith(".$it") }) return current
            } catch (_: Exception) { }
        }
        return current
    }

    /** sv.php extractShareUrl：从整段分享文案里取首个 http(s) 链接 */
    fun extractFirstUrl(text: String): String? {
        val m = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE).find(text) ?: return null
        return m.value.trimEnd('\'', '"', '，', '。', '；', ',', '.', ';')
    }

    fun base64Url(raw: String): String =
        android.util.Base64.encodeToString(raw.toByteArray(), android.util.Base64.NO_WRAP)
}

/** sv.php $platforms：关键词 → 平台（顺序即优先级） */
object PlatformRegistry {
    data class Entry(val key: String, val label: String, val keywords: List<String>, val needsCookie: Boolean = false)

    val aggregated = listOf(
        Entry("douyin", "抖音", listOf("douyin", "iesdouyin")),
        Entry("kuaishou", "快手", listOf("kuaishou")),
        Entry("xiaohongshu", "小红书", listOf("xhs", "xiaohongshu")),
        Entry("bilibili", "哔哩哔哩", listOf("bilibili", "b23")),
        Entry("weibo", "微博", listOf("weibo")),
        Entry("toutiao", "今日头条", listOf("toutiao")),
        Entry("pipixia", "皮皮虾", listOf("pipix")),
        Entry("pipigx", "皮皮搞笑", listOf("ippzone", "pipigx")),
        Entry("zuiyou", "最右", listOf("izuiyou")),
    )

    /** 源仓库 README 里不经 sv.php 聚合的独立接口 */
    val standalone = listOf(
        Entry("douyin_home", "抖音主页批量", listOf("douyin.com/user"), needsCookie = true),
        Entry("doubao_video", "豆包 AI 视频", listOf("doubao.com/video-sharing")),
        Entry("doubao_chat", "豆包对话图文", listOf("doubao.com/thread")),
        Entry("jimeng", "即梦 AI", listOf("jimeng.jianying.com")),
        Entry("netease", "网易云音乐", listOf("music.163.com", "163cn.tv")),
        Entry("weibo_v", "微博（爬虫版）", listOf("weibo.com/tv/show")),
    )

    val all: List<Entry> get() = aggregated + standalone

    fun match(text: String): Entry? {
        val lower = text.lowercase()
        // 独立入口优先（长关键词），再走 sv.php 分发表
        return standalone.firstOrNull { e -> e.keywords.any { lower.contains(it) } }
            ?: aggregated.firstOrNull { e -> e.keywords.any { lower.contains(it) } }
    }

    fun byKey(key: String): Entry? = all.firstOrNull { it.key == key }
    fun labels(): List<String> = listOf("自动识别") + all.map { it.label }
}

/**
 * 403 防盗链代理：与 cf_sv_proxy/worker.js、api/svproxyurl.php 同协议。
 * 默认留空 = 直连；用户填了部署地址且直连 403 时才拼代理地址。
 */
data class ProxyConfig(
    val base: String = "",
    val enabled: Boolean = false,
) {
    fun mediaUrl(target: String, platform: String, mediaType: String, inline: Boolean = true): String {
        if (!enabled || base.isBlank()) return target
        val type = if (platform == "weibo" || platform == "weibo_v") "weibo" else "douyin"
        val encoded = Net.base64Url(target)
        val sep = if (base.trim().endsWith("?")) "" else if (base.contains("?")) "&" else "?"
        return "${base.trim()}${sep}proxyurl=${URLEncoder.encode(encoded, "UTF-8")}" +
            "&type=$type&mediatype=$mediaType&download=${if (inline) "false" else "true"}"
    }
}
