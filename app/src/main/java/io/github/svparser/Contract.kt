package io.github.svparser

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * 数据契约来源：jiuhunwl/short_videos · docs/视频解析统一JSON格式3.0.md
 * 成功 data 为固定 16 字段；未知值必须保留键，用 "" / null / 0 / [] / {} 填充，
 * 只有 url 可空（图集与实况为 null）。size 与 size_label 不可互推。
 */

data class Author(
    val name: String = "",
    val id: String = "",
    val avatar: String = "",
)

data class VideoBackup(
    val label: String = "",
    val quality: String = "",
    val url: String = "",
    val bitRate: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val format: String = "",
    val codec: String = "",
    val qualityType: Int = 0,
    val gearName: String = "",
    val size: Long = 0,
    val sizeLabel: String = "",
)

data class LivePhoto(val image: String = "", val video: String = "")

data class Music(
    val title: String = "",
    val author: String = "",
    val url: String = "",
    val cover: String = "",
)

data class Statistics(
    val playCount: Long = 0,
    val diggCount: Long = 0,
    val commentCount: Long = 0,
    val collectCount: Long = 0,
    val shareCount: Long = 0,
    val interactCount: Long = 0,
    val interactRate: Double? = null,
    val finishRate: Double? = null,
)

data class Extra(
    val awemeId: String = "",
    val createTime: Long = 0,
    val isTop: Int = 0,
    val statistics: Statistics? = null,
)

data class MediaData(
    val type: String = "video",              // video | image | live
    val title: String = "",
    val desc: String = "",
    val author: Author = Author(),
    val cover: String = "",
    val url: String? = null,                 // 唯一可空字段
    val quality: String = "",
    val duration: Double? = null,
    val size: Long = 0,
    val sizeLabel: String = "",
    val createTime: Long = 0,
    val publishTime: String = "",
    val images: List<String> = emptyList(),
    val livePhoto: List<LivePhoto> = emptyList(),
    val music: Music = Music(),
    val extra: Extra = Extra(),
    val videoBackup: List<VideoBackup> = emptyList(),
) {
    /** 主下载项：视频取 url，图集取 images，实况取每组 video */
    fun downloadItems(): List<Pair<String, String>> = when (type) {
        "image" -> images.map { it to "image/jpeg" }
        "live" -> livePhoto.map { it.video to "video/mp4" }.filter { it.first.isNotEmpty() }
        "audio" -> listOfNotNull(url?.let { it to "audio/mpeg" })
        else -> listOfNotNull(url?.let { it to "video/mp4" })
    }
}

data class ResolveResponse(
    val code: Int,
    val msg: String,
    val data: List<MediaData> = emptyList(),
) {
    val ok: Boolean get() = code == 200 && data.isNotEmpty()
    companion object {
        fun ok(items: List<MediaData>) = ResolveResponse(200, "解析成功", items)
        fun ok(item: MediaData) = ok(listOf(item))
        fun err(code: Int, msg: String) = ResolveResponse(code, msg, emptyList())
    }
}

// ---------- org.json 安全读取：严格按 3.0 的空值约定 ----------

fun JSONObject.str(key: String): String =
    if (has(key) && !isNull(key)) optString(key, "") else ""

fun JSONObject.num(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key, Double.NaN).takeIf { !it.isNaN() } else null

fun JSONObject.long(key: String): Long =
    if (has(key) && !isNull(key)) optLong(key, 0L) else 0L

fun JSONObject.int(key: String): Int =
    if (has(key) && !isNull(key)) optInt(key, 0) else 0

fun JSONObject.obj(key: String): JSONObject? = optJSONObject(key)

fun JSONObject.arr(key: String): JSONArray? = optJSONArray(key)

fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { i ->
    optString(i, "").takeIf { it.isNotEmpty() }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { i -> optJSONObject(i) }

fun parseAuthor(o: JSONObject?): Author = Author(
    name = o?.str("name") ?: "",
    id = o?.str("id") ?: "",
    avatar = o?.str("avatar") ?: "",
)

fun parseMusic(o: JSONObject?): Music = Music(
    title = o?.str("title") ?: "",
    author = o?.str("author") ?: "",
    url = o?.str("url") ?: "",
    cover = o?.str("cover") ?: "",
)

fun parseStatistics(o: JSONObject?): Statistics? {
    if (o == null || o.length() == 0) return null
    return Statistics(
        playCount = o.long("play_count"),
        diggCount = o.long("digg_count"),
        commentCount = o.long("comment_count"),
        collectCount = o.long("collect_count"),
        shareCount = o.long("share_count"),
        interactCount = o.long("interact_count"),
        // 按契约：缺失不等于 0，比率不加缩放
        interactRate = o.num("interact_rate"),
        finishRate = o.num("finish_rate"),
    )
}

fun parseExtra(o: JSONObject?): Extra = Extra(
    awemeId = o?.str("aweme_id") ?: "",
    createTime = o?.long("create_time") ?: 0L,
    isTop = o?.int("is_top") ?: 0,
    statistics = parseStatistics(o?.obj("statistics")),
)

/** 从上游标准 3.0 响应解析；未知字段保留空值，不删键 */
fun parseResponse(raw: String): ResolveResponse = try {
    val root = JSONObject(raw)
    val code = root.optInt("code", 500)
    val msg = root.optString("msg", "")
    if (code != 200) return ResolveResponse.err(code, msg)
    val d = root.opt("data")
    val items = when (d) {
        is JSONObject -> listOf(parseMediaData(d))
        is JSONArray -> d.objects().map { parseMediaData(it) }
        else -> emptyList()
    }
    if (items.isEmpty()) ResolveResponse.err(404, "未找到有效内容") else ResolveResponse.ok(items)
} catch (e: Exception) {
    ResolveResponse.err(500, "接口返回格式不正确：${e.message ?: e}")
}

fun parseMediaData(d: JSONObject): MediaData {
    val live = d.arr("live_photo")?.objects().orEmpty().map {
        LivePhoto(it.str("image"), it.str("video"))
    }
    val backups = d.arr("video_backup")?.objects().orEmpty().map {
        VideoBackup(
            label = it.str("label"), quality = it.str("quality"), url = it.str("url"),
            bitRate = it.long("bit_rate"), width = it.int("width"), height = it.int("height"),
            format = it.str("format"), codec = it.str("codec"),
            qualityType = it.int("quality_type"), gearName = it.str("gear_name"),
            size = it.long("size"), sizeLabel = it.str("size_label"),
        )
    }
    return MediaData(
        type = d.str("type").ifEmpty { "video" },
        title = d.str("title"),
        desc = d.str("desc"),
        author = parseAuthor(d.obj("author")),
        cover = d.str("cover"),
        url = if (d.has("url") && !d.isNull("url")) d.str("url") else null,
        quality = d.str("quality"),
        duration = d.num("duration"),
        size = d.long("size"),
        sizeLabel = d.str("size_label"),
        createTime = d.long("create_time"),
        publishTime = d.str("publish_time"),
        images = d.arr("images")?.strings().orEmpty(),
        livePhoto = live,
        music = parseMusic(d.obj("music")),
        extra = parseExtra(d.obj("extra")),
        videoBackup = backups,
    )
}

// ---------- 展示辅助 ----------

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return ""
    val units = arrayOf("B", "KB", "MB", "GB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.ROOT, "%.2f%s", v, units[i])
}

/** 契约：publish_time 为 Asia/Shanghai（UTC+8）的 YYYY-MM-DD HH:mm:ss */
fun formatPublishTime(createTime: Long): String {
    if (createTime <= 0) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("Asia/Shanghai")
    }.format(Date(createTime * 1000))
}

fun qualityTypeLabel(t: Int): String = when (t) {
    1 -> "360p"; 2 -> "480p"; 4 -> "720p"; 8 -> "1080p"
    16 -> "2K"; 32 -> "4K"; 64 -> "原画"; 72 -> "4K+"
    else -> ""
}
