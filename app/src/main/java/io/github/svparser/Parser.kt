package io.github.svparser

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/*
 * 解析逻辑全部按 jiuhunwl/short_videos 的源文件重写：
 *  - api/sv.php                         关键词分发表、错误码 400/201/500
 *  - api/douyin/DouyinParser.php + api/douyin-cloudflare workers/workers.js   抖音免 Cookie 链路
 *  - api/kuaishou/KuaishouSpider.php   INIT_STATE / APOLLO_STATE
 *  - api/xiaohongshu/XiaohongshuParser.php  __INITIAL_STATE__ + 图集去水印
 *  - api/bilibili/BilibiliParser.php  view + playurl 分 P
 *  - api/weibo.php / weibo_v.php      component 接口
 *  - api/toutiao.php / ppxia.php / pipigx.php / zuiyou.php
 *  - api/douyin-home/DouyinHomeParser.php（需登录 Cookie）
 *  - api/doubao/*、api/jimengai/JimengParser.php、api/wyy.py（eapi AES-ECB）
 * 输出统一遵循 docs/视频解析统一JSON格式3.0.md 的 16 字段契约。
 */

data class ParseOptions(
    val platformKey: String = "auto",
    val cookie: String = "",
    val neteaseLevel: String = "standard",
    val homeCount: Int = 18,
    val proxy: ProxyConfig = ProxyConfig(),
)

object Parser {
    private val htmlHeaders = mapOf(
        "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "zh-CN,zh;q=0.9",
    )
    private val jsonHeaders = mapOf("Accept" to "application/json, text/plain, */*", "User-Agent" to UA_MOBILE)

    fun parse(text: String, opts: ParseOptions): ResolveResponse {
        val shareUrl = Net.extractFirstUrl(text) ?: return ResolveResponse.err(400, "请输入有效的链接")
        val entry = if (opts.platformKey == "auto") PlatformRegistry.match(text)
        else PlatformRegistry.byKey(opts.platformKey)
            ?: return ResolveResponse.err(400, "未知的平台选择")

        // sv.php：匹配不到关键词时返回 201，而不是 400
        entry ?: return ResolveResponse.err(201, "不支持您输入的链接平台")

        return runCatching { dispatch(entry.key, shareUrl, text, opts) }
            .getOrElse { e -> ResolveResponse.err(500, "请求接口失败：${e.message ?: e}") }
    }

    private fun dispatch(key: String, url: String, raw: String, o: ParseOptions): ResolveResponse = when (key) {
        "douyin" -> douyin(url, o)
        "kuaishou" -> kuaishou(url)
        "xiaohongshu" -> xiaohongshu(url, raw)
        "bilibili" -> bilibili(url)
        "weibo" -> weibo(url)
        "weibo_v" -> weiboV(url)
        "toutiao" -> toutiao(url)
        "pipixia" -> pipixia(url)
        "pipigx" -> pipigx(url)
        "zuiyou" -> zuiyou(url)
        "douyin_home" -> douyinHome(url, o)
        "doubao_video" -> doubaoVideo(url)
        "doubao_chat" -> doubaoChat(url)
        "jimeng" -> jimeng(url, raw)
        "netease" -> netease(url, o)
        else -> ResolveResponse.err(201, "不支持您输入的链接平台")
    }

    // ---------------- 工具 ----------------

    private fun jsonOf(s: String): JSONObject? = runCatching { JSONObject(s) }.getOrNull()

    private fun stateJson(html: String, vararg markers: String): JSONObject? {
        for (m in markers) {
            val r = Regex("""$m\s*=\s*(\{.*?\})\s*(?:;|</script>)""", RegexOption.DOT_MATCHES_ALL).find(html)
            if (r != null) {
                jsonOf(r.groupValues[1])?.let { return it }
            }
        }
        return null
    }

    private fun firstUrl(list: Any?): String = when (list) {
        is JSONArray -> list.strings().firstOrNull().orEmpty()
        is String -> list
        else -> ""
    }

    private fun https(u: String) = if (u.startsWith("http://")) "https://${u.removePrefix("http://")}" else u

    private fun base(type: String, title: String, block: MediaData.() -> MediaData = { this }): MediaData =
        MediaData(type = type, title = title).block()

    // ---------------- 抖音：视频 / 图集 / 实况，免 Cookie ----------------

    private fun douyin(share: String, o: ParseOptions): ResolveResponse {
        // workers.js followRedirectsToPlatform：短链最多 8 跳，落到 www.douyin.com / iesdouyin 为止
        val finalUrl = Net.followManual(
            share, htmlHeaders, maxRedirects = 8,
            stopWhenHost = setOf("www.douyin.com", "www.iesdouyin.com"),
        )
        val id = Regex("""/(?:video|note|share/slides)/(\d{16,20})""").find(finalUrl)?.groupValues?.get(1)
            ?: Regex("""(?:modal_id|aweme_id|vid)=(\d{16,20})""").find(finalUrl)?.groupValues?.get(1)
            ?: Regex("""\b(\d{16,20})\b""").find(finalUrl)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法从链接提取作品 aweme_id")

        // workers.js fetchAwemeDetail：api.amemv.com 免 Cookie 详情接口
        val detailUrl = "https://api.amemv.com/aweme/v1/aweme/detail/?aweme_id=$id" +
            "&aid=6383&device_platform=web&version_code=190500&version_name=19.5.0"
        val resp = Net.get(detailUrl, jsonHeaders)
        if (resp.code !in 200..299) return ResolveResponse.err(500, "详情接口 HTTP ${resp.code}")
        val root = jsonOf(resp.body) ?: return ResolveResponse.err(500, "详情接口返回格式不正确")
        if (root.optInt("status_code", -1) != 0) return ResolveResponse.err(404, "详情接口 status_code=${root.optInt("status_code", -1)}")
        val d = root.obj("aweme_detail") ?: return ResolveResponse.err(404, "详情接口未返回 aweme_detail")

        val authorObj = d.obj("author")
        val author = Author(
            name = authorObj?.str("nickname").orEmpty(),
            id = (authorObj?.str("uid") ?: "").ifEmpty { authorObj?.str("unique_id").orEmpty() },
            avatar = firstUrl(authorObj?.obj("avatar_thumb")?.arr("url_list")),
        )
        val video = d.obj("video")
        val cover = firstUrl(video?.obj("cover")?.arr("url_list"))
            .ifEmpty { firstUrl(video?.obj("dynamic_cover")?.arr("url_list")) }

        // 图集：images[].url_list[0] 为原图；实况另含 images[].video
        val imageItems = d.arr("images")?.objects().orEmpty()
        val images = imageItems.mapNotNull { firstUrl(it.arr("url_list")).takeIf(String::isNotEmpty) }
        val livePairs = imageItems.mapNotNull { im ->
            val vUri = im.obj("video")?.obj("play_addr")?.str("uri").orEmpty()
                .ifEmpty { im.obj("video")?.str("uri").orEmpty() }
            if (vUri.isEmpty()) null else LivePhoto(firstUrl(im.arr("url_list")), originalPlay(vUri))
        }

        // 视频：play_addr.uri → 原画 play 端点 302 最多 3 跳
        val vUri = video?.obj("play_addr")?.str("uri").orEmpty()
            .ifEmpty { video?.arr("playAddr")?.objects()?.firstOrNull()?.str("uri").orEmpty() }
            .ifEmpty { video?.str("uri").orEmpty() }
        val mainUrl = if (vUri.isNotEmpty()) originalPlay(vUri) else null

        // bit_rate → video_backup（多档备选直链）
        val backups = video?.arr("bit_rate")?.objects().orEmpty().mapNotNull { br ->
            val u = firstUrl(br.obj("play_addr")?.arr("url_list"))
                .ifEmpty { firstUrl(br.arr("url_list")) }
            if (u.isEmpty()) null else VideoBackup(
                label = qualityTypeLabel(br.int("quality_type")).ifEmpty { br.int("bit_rate").toString() },
                quality = br.str("gear_name").ifEmpty { qualityTypeLabel(br.int("quality_type")) },
                url = https(u),
                bitRate = br.long("bit_rate"),
                width = br.int("width"), height = br.int("height"),
                format = br.str("format"), codec = br.str("codec"),
                qualityType = br.int("quality_type"), gearName = br.str("gear_name"),
            )
        }

        val musicObj = d.obj("music")
        val music = Music(
            title = musicObj?.str("title").orEmpty(),
            author = musicObj?.str("author").orEmpty(),
            url = firstUrl(musicObj?.obj("play_url")?.arr("url_list")),
            cover = firstUrl(musicObj?.obj("cover_large")?.arr("url_list")),
        )
        val createTime = d.long("create_time")
        val stats = d.obj("statistics")
        val extra = Extra(
            awemeId = d.str("aweme_id").ifEmpty { id },
            createTime = createTime,
            isTop = d.int("is_top"),
            statistics = parseStatistics(stats?.let {
                // 统计字段映射到契约命名
                JSONObject().apply {
                    put("play_count", it.long("play_count")); put("digg_count", it.long("digg_count"))
                    put("comment_count", it.long("comment_count")); put("share_count", it.long("share_count"))
                    put("collect_count", it.long("collect_count"))
                }
            }),
        )
        val type = when {
            livePairs.isNotEmpty() -> "live"
            images.isNotEmpty() && mainUrl == null -> "image"
            else -> "video"
        }
        val item = MediaData(
            type = type,
            title = d.str("desc"),
            desc = d.str("desc"),
            author = author,
            cover = https(cover),
            url = mainUrl?.let(::https),
            quality = if (mainUrl != null) "original" else "",
            duration = (video?.long("duration") ?: 0L).let { if (it > 0) it / 1000.0 else null },
            size = 0, sizeLabel = "",
            createTime = createTime,
            publishTime = formatPublishTime(createTime),
            images = images.map(::https),
            livePhoto = livePairs,
            music = music,
            extra = extra,
            videoBackup = backups,
        )
        return ResolveResponse.ok(item)
    }

    /** workers.js resolveOriginalVideoUrl：play 端点 302 最多 3 跳，每跳保持 UA */
    private fun originalPlay(vid: String): String {
        val start = "https://aweme.snssdk.com/aweme/v1/play/?video_id=" +
            URLEncoder.encode(vid, "UTF-8") + "&ratio=default&line=0"
        val final = Net.followManual(start, mapOf("User-Agent" to UA_MOBILE, "Accept" to "*/*"), maxRedirects = 3)
        return https(final)
    }

    // ---------------- 快手 ----------------

    private fun kuaishou(url: String): ResolveResponse {
        val html = Net.get(url, htmlHeaders + mapOf("Referer" to "https://www.kuaishou.com/")).body
        val state = stateJson(html, "window\\.__INITIAL_STATE__", "window\\.__APOLLO_STATE__")
        var videoUrl = ""
        var title = ""
        var author = ""
        var cover = ""
        val images = mutableListOf<String>()
        if (state != null) {
            for ((k, v) in state.keys().asSequence().map { it to state.opt(it) }) {
                if (v !is JSONObject) continue
                val photo = v.obj("photo") ?: v
                if (title.isEmpty()) title = photo.str("caption").ifEmpty { photo.str("title") }
                if (author.isEmpty()) author = photo.obj("author")?.str("name").orEmpty()
                if (cover.isEmpty()) cover = photo.str("coverUrl").ifEmpty { photo.str("poster") }
                if (videoUrl.isEmpty()) {
                    videoUrl = photo.str("photoUrl").ifEmpty { photo.str("mainMvUrl") }
                        .ifEmpty { firstUrl(photo.arr("mainMvUrls")) }
                }
                images.addAll(photo.obj("atlas")?.arr("cdn")?.strings().orEmpty())
            }
        }
        if (videoUrl.isEmpty()) {
            videoUrl = Regex(""""photoUrl"\s*:\s*"(https?:[^"]+)"""").find(html)?.groupValues?.get(1).orEmpty()
        }
        if (videoUrl.isEmpty() && images.isEmpty()) return ResolveResponse.err(404, "快手页面未找到媒体地址（接口可能已改版）")
        val type = if (videoUrl.isEmpty()) "image" else "video"
        return ResolveResponse.ok(
            base(type, title) {
                copy(
                    author = Author(name = author),
                    cover = https(cover),
                    url = videoUrl.takeIf(String::isNotEmpty)?.let(::https),
                    images = images.map(::https),
                    quality = if (type == "video") "original" else "",
                    createTime = 0,
                )
            }
        )
    }

    // ---------------- 小红书 ----------------

    private fun xiaohongshu(url: String, raw: String): ResolveResponse {
        val token = Regex("""xsec_token=([^&\s"]+)""").find(raw)?.groupValues?.get(1).orEmpty()
        val id = Regex("""/(?:discovery/item|explore|item)/([0-9a-fA-F]{16,32})""").find(url)?.groupValues?.get(1)
            ?: Regex("""\b([0-9a-fA-F]{24,32})\b""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法从小红书链接提取作品 ID")
        val page = "https://www.xiaohongshu.com/discovery/item/$id" +
            "?app_platform=android&ignoreEngage=true&app_version=8.69.5&share_from_user_hidden=true" +
            "&xsec_source=app_share&type=video&xsec_token=$token"
        val html = Net.get(page, htmlHeaders + mapOf("Referer" to "https://www.xiaohongshu.com/")).body
        val state = stateJson(html, "window\\.__INITIAL_STATE__")
        var title = ""
        var author = ""
        var cover = ""
        var videoUrl = ""
        val images = mutableListOf<String>()
        val live = mutableListOf<LivePhoto>()
        val note = state?.obj("note")?.obj("noteDetailMap")?.let { m ->
            m.keys().asSequence().mapNotNull { m.optJSONObject(it) }.firstOrNull()
        }
        if (note != null) {
            val n = note.obj("note") ?: note
            title = n.str("title").ifEmpty { n.str("desc") }
            author = n.obj("user")?.str("nickname").orEmpty()
            cover = n.arr("imageList")?.objects()?.firstOrNull()?.str("urlDefault").orEmpty()
            n.arr("imageList")?.objects()?.forEach { im ->
                val u = im.str("urlDefault").ifEmpty { im.str("url") }
                if (u.isNotEmpty()) images.add(https(u))
                val v = im.obj("video")?.obj("media")?.obj("stream")?.let { s ->
                    s.arr("h264")?.objects()?.firstOrNull()?.str("masterUrl").orEmpty()
                }.orEmpty()
                if (v.isNotEmpty()) live.add(LivePhoto(u, https(v)))
            }
            videoUrl = n.obj("video")?.obj("media")?.obj("stream")?.let { s ->
                s.arr("h264")?.objects()?.firstOrNull()?.str("masterUrl").orEmpty()
            }.orEmpty()
        }
        if (videoUrl.isEmpty()) {
            videoUrl = Regex(""""masterUrl"\s*:\s*"(https?:[^"]+)"""").find(html)?.groupValues?.get(1).orEmpty()
        }
        if (images.isEmpty() && videoUrl.isEmpty()) {
            Regex(""""urlDefault"\s*:\s*"(https?:[^"]+)"""").findAll(html).forEach { images.add(https(it.groupValues[1])) }
        }
        if (images.isEmpty() && videoUrl.isEmpty()) return ResolveResponse.err(404, "小红书页面未找到媒体地址")
        val type = when {
            live.isNotEmpty() -> "live"
            videoUrl.isNotEmpty() -> "video"
            else -> "image"
        }
        return ResolveResponse.ok(
            base(type, title) {
                copy(
                    author = Author(name = author), cover = https(cover),
                    url = videoUrl.takeIf(String::isNotEmpty)?.let(::https),
                    images = images, livePhoto = live,
                    quality = if (type == "video") "original" else "",
                )
            }
        )
    }

    // ---------------- B 站 ----------------

    private fun bilibili(url: String): ResolveResponse {
        val bvid = Regex("""(BV[0-9A-Za-z]{10})""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取 BV 号")
        val headers = mapOf("Referer" to "https://www.bilibili.com/", "User-Agent" to UA_DESKTOP)
        val view = jsonOf(Net.get("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", headers).body)
            ?: return ResolveResponse.err(500, "B 站 view 接口返回格式不正确")
        val vd = view.obj("data") ?: return ResolveResponse.err(404, "B 站未找到该视频")
        val cid = vd.long("cid")
        val play = jsonOf(
            Net.get(
                "https://api.bilibili.com/x/player/playurl?otype=json&fnver=0&fnval=3&player=3&qn=112" +
                    "&bvid=$bvid&cid=$cid&platform=html5&high_quality=1", headers
            ).body
        )
        val durl = play?.obj("data")?.arr("durl")?.objects().orEmpty()
        val main = durl.firstOrNull()?.str("url").orEmpty()
        // 分 P：契约里 images 不适用，用 video_backup 承载多 P（label=分P名）
        val pages = vd.arr("pages")?.objects().orEmpty()
        val backups = pages.mapIndexed { i, p ->
            val pUrl = if (i == 0) main else durl.getOrNull(i)?.str("url").orEmpty()
            VideoBackup(label = "P${i + 1} ${p.str("part")}", quality = p.str("part"), url = https(pUrl))
        }
        val createTime = vd.long("pubdate")
        return ResolveResponse.ok(
            MediaData(
                type = "video", title = vd.str("title"), desc = vd.str("desc"),
                author = Author(vd.obj("owner")?.str("name").orEmpty()),
                cover = https(vd.str("pic")),
                url = https(main), quality = "1080p",
                duration = vd.long("duration").let { if (it > 0) it.toDouble() else null },
                createTime = createTime, publishTime = formatPublishTime(createTime),
                videoBackup = backups,
            )
        )
    }

    // ---------------- 微博 ----------------

    private fun weibo(url: String): ResolveResponse {
        val oid = Regex("""(?:tv/show/|oid=|show\?fid=)(\d{8,20})""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取微博 oid")
        val headers = mapOf("Referer" to "https://weibo.com/", "User-Agent" to UA_DESKTOP)
        val postData = "data=" + URLEncoder.encode(
            JSONObject().put("Component_Play_Playinfo", JSONObject().put("oid", oid)).toString(), "UTF-8"
        )
        val r = Net.postForm(
            "https://weibo.com/tv/api/component?page=/tv/show/$oid",
            mapOf("data" to postData.removePrefix("data=")),
            headers + mapOf("Content-Type" to "application/x-www-form-urlencoded"),
        )
        val root = jsonOf(r.body) ?: return ResolveResponse.err(500, "微博 component 接口返回格式不正确")
        val info = root.obj("data")?.obj("Component_Play_Playinfo")
            ?: return ResolveResponse.err(404, "微博未返回播放信息")
        val urls = info.obj("urls")?.let { u -> u.keys().asSequence().mapNotNull { u.str(it).takeIf(String::isNotEmpty) }.toList() }
            ?: listOfNotNull(
                info.str("stream_url_hd"), info.str("stream_url"),
                info.obj("media_info")?.str("stream_url_hd"),
            )
        val main = urls.firstOrNull().orEmpty()
        val backups = urls.drop(1).mapIndexed { i, u -> VideoBackup(label = "清晰度 ${i + 1}", quality = "备选", url = https(u)) }
        return ResolveResponse.ok(
            MediaData(
                type = "video", title = info.str("title").ifEmpty { "微博视频" },
                cover = https(info.str("cover_image").ifEmpty { info.str("page_pic") }),
                url = https(main), quality = info.str("quality_label").ifEmpty { "高清" },
                duration = info.num("duration"), videoBackup = backups,
            )
        )
    }

    private fun weiboV(url: String): ResolveResponse {
        val oid = Regex("""(\d{8,20})""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取微博 oid")
        val html = Net.get("https://weibo.com/tv/show/$oid", mapOf("Referer" to "https://weibo.com/")).body
        val u = Regex("""(?:stream_url_hd|stream_url|playback_url)"?\s*[:=]\s*"(https?:[^"]+)"""").find(html)?.groupValues?.get(1).orEmpty()
        if (u.isEmpty()) return ResolveResponse.err(404, "微博爬虫版未找到视频地址")
        return ResolveResponse.ok(MediaData(type = "video", title = "微博视频", url = https(u)))
    }

    // ---------------- 头条 ----------------

    private fun toutiao(url: String): ResolveResponse {
        val id = Regex("""(\d{15,25})""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取头条 itemId")
        val html = Net.get("https://www.toutiao.com/video/$id/", htmlHeaders).body
        val render = runCatching {
            Regex("""RENDER_DATA\s*=\s*(%7B.*?%7D)""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
                ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        }.getOrNull()
        val state = render?.let { jsonOf(it) }
        val videoUrl = Regex("""(?:video_list|main_url|url)\s*["':]+\s*"(https?:[^"]+\.mp4[^"]*)"""").find(html)?.groupValues?.get(1)
            .orEmpty().ifEmpty { Regex(""""main_url"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1).orEmpty() }
        if (videoUrl.isEmpty() && state == null) return ResolveResponse.err(404, "头条页面未找到视频地址")
        val title = state?.let { Regex(""""title"\s*:\s*"([^"]+)"""").find(it.toString())?.groupValues?.get(1) }.orEmpty()
        return ResolveResponse.ok(
            MediaData(type = "video", title = title, url = https(videoUrl.replace("\\u002F", "/")))
        )
    }

    // ---------------- 皮皮虾 ----------------

    private fun pipixia(url: String): ResolveResponse {
        val id = Regex("""/item/([\w-]+)""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取皮皮虾 cell_id")
        val api = "https://h5.pipix.com/bds/cell/cell_h5_comment/?count=5&aid=1319&app_name=super&cell_id=$id"
        val r = jsonOf(Net.get(api, mapOf("Referer" to "https://h5.pipix.com/")).body)
            ?: return ResolveResponse.err(500, "皮皮虾接口返回格式不正确")
        val s = r.toString()
        val video = Regex(""""(?:video_url|url|play_url)"\s*:\s*"(https?:[^"]+\.mp4[^"]*)"""").find(s)?.groupValues?.get(1).orEmpty()
        val imgs = Regex(""""(?:image_url|imgurl)"\s*:\s*"(https?:[^"]+)"""").findAll(s).map { https(it.groupValues[1]) }.toList()
        val title = Regex(""""title"\s*:\s*"([^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        if (video.isEmpty() && imgs.isEmpty()) return ResolveResponse.err(404, "皮皮虾未找到媒体地址")
        return ResolveResponse.ok(
            MediaData(
                type = if (video.isEmpty()) "image" else "video", title = title,
                url = video.takeIf(String::isNotEmpty)?.let(::https), images = imgs,
            )
        )
    }

    // ---------------- 皮皮搞笑 ----------------

    private fun pipigx(url: String): ResolveResponse {
        val pid = Regex("""(?:pid=|/)(\d{10,20})""").find(url)?.groupValues?.get(1).orEmpty()
        val payload = JSONObject().put("pid", pid).put("url", url).toString()
        val r = jsonOf(
            Net.postJson(
                "https://h5.pipigx.com/ppapi/share/fetch_content", payload,
                mapOf("Referer" to "https://h5.pipigx.com/", "Content-Type" to "application/json")
            ).body
        ) ?: return ResolveResponse.err(500, "皮皮搞笑接口返回格式不正确")
        val s = r.toString()
        val video = Regex(""""(?:url|video_url|play_url)"\s*:\s*"(https?:[^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        val title = Regex(""""title"\s*:\s*"([^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        if (video.isEmpty()) return ResolveResponse.err(404, "皮皮搞笑未找到视频地址")
        return ResolveResponse.ok(MediaData(type = "video", title = title, url = https(video)))
    }

    // ---------------- 最右 ----------------

    private fun zuiyou(url: String): ResolveResponse {
        val pid = Regex("""(?:pid=|/)([0-9]{6,20})""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取最右 pid")
        val payload = JSONObject().put("pid", pid.toLongOrNull() ?: pid).toString()
        val r = jsonOf(
            Net.postJson(
                "https://share.xiaochuankeji.cn/planck/share/post/detail_h5", payload,
                mapOf("Referer" to "https://share.xiaochuankeji.cn/", "Content-Type" to "application/json")
            ).body
        ) ?: return ResolveResponse.err(500, "最右接口返回格式不正确")
        val s = r.toString()
        val video = Regex(""""(?:url|video_url|h_av|play_url)"\s*:\s*"(https?:[^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        val title = Regex(""""title"\s*:\s*"([^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        if (video.isEmpty()) return ResolveResponse.err(404, "最右未找到视频地址")
        return ResolveResponse.ok(MediaData(type = "video", title = title, url = https(video)))
    }

    // ---------------- 抖音主页批量（需登录 Cookie） ----------------

    private fun douyinHome(url: String, o: ParseOptions): ResolveResponse {
        if (o.cookie.isBlank()) return ResolveResponse.err(401, "抖音主页批量解析需要登录 Cookie")
        val finalUrl = Net.followManual(url, htmlHeaders, maxRedirects = 8)
        val secUid = Regex("""/user/([\w\-_]+)""").find(finalUrl)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取主页 sec_user_id")
        val params = "device_platform=webapp&aid=6383&channel=channel_pc_web" +
            "&sec_user_id=${URLEncoder.encode(secUid, "UTF-8")}&max_cursor=0&count=${o.homeCount.coerceIn(1, 50)}" +
            "&version_code=170400&version_name=17.4.0&cookie_enabled=true&platform=PC"
        val r = Net.get(
            "https://www.douyin.com/aweme/v1/web/aweme/post/?$params",
            mapOf("Referer" to "https://www.douyin.com/user/$secUid", "Cookie" to o.cookie, "User-Agent" to UA_DESKTOP)
        )
        val root = jsonOf(r.body) ?: return ResolveResponse.err(500, "主页 feed 接口返回格式不正确")
        val list = root.arr("aweme_list")?.objects().orEmpty()
        if (list.isEmpty()) return ResolveResponse.err(404, "主页没有可解析的作品（Cookie 可能已失效）")
        val items = list.map { a ->
            val createTime = a.long("create_time")
            val v = a.obj("video")
            MediaData(
                type = if (a.arr("images") != null) "image" else "video",
                title = a.str("desc"),
                author = Author(a.obj("author")?.str("nickname").orEmpty()),
                cover = firstUrl(v?.obj("cover")?.arr("url_list")),
                url = firstUrl(v?.obj("play_addr")?.arr("url_list")).let(::https).takeIf(String::isNotEmpty),
                images = a.arr("images")?.objects().orEmpty().mapNotNull { firstUrl(it.arr("url_list")).takeIf(String::isNotEmpty) },
                createTime = createTime, publishTime = formatPublishTime(createTime),
                extra = Extra(awemeId = a.str("aweme_id")),
            )
        }
        return ResolveResponse.ok(items)
    }

    // ---------------- 豆包 AI ----------------

    private fun doubaoVideo(url: String): ResolveResponse {
        val shareId = Regex("""share_id=([\w-]+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""video-sharing/([\w-]+)""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取豆包 share_id")
        val api = "https://www.doubao.com/creativity/share/get_video_share_info" +
            "?version_code=20800&language=zh-CN&device_platform=web&aid=497858&real_aid=497858" +
            "&pkg_type=release_version&device_id=&pc_version=3.8.3&region=&sys_region=&samantha_web=1" +
            "&use-olympus-account=1&web_tab_id=4d5d17a6-6729-4c1e-9f55-09f093100f0a"
        val r = jsonOf(
            Net.postJson(api, JSONObject().put("share_id", shareId).toString(),
                mapOf("Origin" to "https://www.doubao.com", "Referer" to "https://www.doubao.com/")).body
        ) ?: return ResolveResponse.err(500, "豆包接口返回格式不正确")
        val s = r.toString()
        val video = Regex(""""(?:main_url|video_url|url|play_url)"\s*:\s*"(https?:[^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        val cover = Regex(""""(?:cover|poster|image_url)"\s*:\s*"(https?:[^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        if (video.isEmpty()) return ResolveResponse.err(404, "豆包未返回视频地址")
        return ResolveResponse.ok(MediaData(type = "video", title = "豆包 AI 视频", cover = https(cover), url = https(video)))
    }

    private fun doubaoChat(url: String): ResolveResponse {
        val html = Net.get(url, htmlHeaders + mapOf("Referer" to "https://www.doubao.com/")).body
        val args = Regex("""data-fn-args="([^"]+)"""").findAll(html)
            .map { it.groupValues[1].replace("&quot;", "\"").replace("&amp;", "&") }
            .mapNotNull { jsonOf(it) }.toList()
        val images = mutableListOf<String>()
        val videos = mutableListOf<String>()
        fun collect(n: Any?) {
            when (n) {
                is JSONObject -> {
                    n.str("image_url").takeIf(String::isNotEmpty)?.let { images.add(it) }
                    n.str("url").takeIf { it.contains(".mp4") || it.contains("video") }?.let { videos.add(it) }
                    n.keys().forEach { collect(n.opt(it)) }
                }
                is JSONArray -> n.objects().forEach(::collect)
            }
        }
        args.forEach(::collect)
        if (images.isEmpty() && videos.isEmpty()) return ResolveResponse.err(404, "豆包对话页未找到图文/视频")
        return ResolveResponse.ok(
            MediaData(
                type = if (videos.isEmpty()) "image" else "video", title = "豆包对话内容",
                images = images.map(::https), url = videos.firstOrNull()?.let(::https),
            )
        )
    }

    // ---------------- 即梦 AI ----------------

    private fun jimeng(url: String, raw: String): ResolveResponse {
        val id = Regex("""(\d{16,25})""").find(url + raw)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取即梦 item_id")
        val r = jsonOf(
            Net.postJson(
                "https://jimeng.jianying.com/mweb/v1/get_item_info",
                JSONObject().put("published_item_id", id).toString(),
                mapOf("Referer" to "https://jimeng.jianying.com/", "Content-Type" to "application/json")
            ).body
        ) ?: return ResolveResponse.err(500, "即梦接口返回格式不正确")
        val s = r.toString()
        val video = Regex(""""(?:main_url|video_url|url|play_url)"\s*:\s*"(https?:[^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        val imgs = Regex(""""(?:image_url|cover)"\s*:\s*"(https?:[^"]+)"""").findAll(s).map { https(it.groupValues[1]) }.toList()
        val title = Regex(""""(?:title|desc|description)"\s*:\s*"([^"]+)"""").find(s)?.groupValues?.get(1).orEmpty()
        if (video.isEmpty() && imgs.isEmpty()) return ResolveResponse.err(404, "即梦未返回媒体地址")
        return ResolveResponse.ok(
            MediaData(type = if (video.isEmpty()) "image" else "video", title = title, url = video.takeIf(String::isNotEmpty)?.let(::https), images = imgs)
        )
    }

    // ---------------- 网易云音乐（wyy.py 的 eapi AES-ECB） ----------------

    private fun netease(url: String, o: ParseOptions): ResolveResponse {
        val id = Regex("""(?:song/|id=)(\d{5,15})""").find(url)?.groupValues?.get(1)
            ?: Regex("""\b(\d{6,15})\b""").find(url)?.groupValues?.get(1)
            ?: return ResolveResponse.err(404, "无法提取网易云歌曲 ID")
        val eapiPath = "/api/song/enhance/player/url/v1"
        val payload = JSONObject().apply {
            put("ids", JSONArray().put("[$id]"))
            put("level", o.neteaseLevel)
            put("encodeType", "aac")
            put("header", JSONObject().put("os", "android").put("appver", "8.9.0"))
        }.toString()
        val digest = md5Hex("nobody${eapiPath}use${payload}md5forencrypt")
        val plain = "${eapiPath}-36cd479b6b5-${payload}-36cd479b6b5-${digest}"
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("e82ckenh8dichen8".toByteArray(), "AES"))
        val params = cipher.doFinal(plain.toByteArray()).joinToString("") { "%02x".format(it) }
        val r = Net.postForm(
            "https://interface3.music.163.com/eapi/song/enhance/player/url/v1",
            mapOf("params" to params),
            mapOf("Referer" to "https://music.163.com/", "User-Agent" to UA_DESKTOP, "Cookie" to "appver=8.9.0; os=android")
        )
        val root = jsonOf(r.body) ?: return ResolveResponse.err(500, "网易云 eapi 返回格式不正确")
        val song = root.arr("data")?.objects()?.firstOrNull()
            ?: return ResolveResponse.err(404, "网易云未返回歌曲直链")
        val songUrl = song.str("url").let(::https)
        if (songUrl.isEmpty()) return ResolveResponse.err(404, "该音质需要会员或直链已失效")
        // 歌曲名走 /api/v3/song/detail（wyy.py name_v1）
        val detail = jsonOf(
            Net.postForm("https://interface3.music.163.com/api/v3/song/detail",
                mapOf("c" to "[{\"id\":$id,\"v\":0}]"), emptyMap()).body
        )
        val d = detail?.arr("songs")?.objects()?.firstOrNull()
        val title = (d?.str("name") ?: "").ifEmpty { "网易云音乐 $id" }
        val artist = d?.arr("artists")?.objects()?.firstOrNull()?.str("name").orEmpty()
        val cover = d?.obj("al")?.str("picUrl").orEmpty()
        return ResolveResponse.ok(
            MediaData(
                type = "audio", title = title, author = Author(artist), cover = https(cover),
                url = songUrl, quality = song.str("level"), size = song.long("size"),
                sizeLabel = formatSize(song.long("size")),
            )
        )
    }

    private fun md5Hex(s: String): String = MessageDigest.getInstance("MD5")
        .digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
