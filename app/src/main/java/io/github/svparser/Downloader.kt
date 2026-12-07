package io.github.svparser

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/*
 * 下载行为按源仓库重定：
 * - 直链 403 时走 api/svproxyurl.php / cf_sv_proxy/worker.js 同协议代理
 * - proxyurl 支持 Base64（空格还原 +）或明文，见 cf_sv_proxy/README.md
 * 文件写入 /storage/emulated/0/Download/（Android 10+ MediaStore.Downloads）。
 */

data class Saved(val uri: Uri, val displayName: String)

object Downloader {
    private val io = Executors.newFixedThreadPool(6) { r -> Thread(r, "sv-dl").apply { isDaemon = true } }

    fun refererFor(platform: String): String = when (platform) {
        "douyin", "douyin_home", "doubao_video" -> "https://www.douyin.com/"
        "weibo", "weibo_v" -> "https://weibo.com/"
        "bilibili" -> "https://www.bilibili.com/"
        "xiaohongshu" -> "https://www.xiaohongshu.com/"
        "kuaishou" -> "https://www.kuaishou.com/"
        "toutiao" -> "https://www.toutiao.com/"
        "pipixia" -> "https://h5.pipix.com/"
        "pipigx" -> "https://h5.pipigx.com/"
        "zuiyou" -> "https://share.xiaochuankeji.cn/"
        "jimeng" -> "https://jimeng.jianying.com/"
        "netease" -> "https://music.163.com/"
        else -> ""
    }

    private fun safeName(n: String) = n
        .replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
        .take(70)
        .ifBlank { "sv-${System.currentTimeMillis()}" }

    private fun mediaTypeOf(mime: String) = if (mime.startsWith("image")) "image" else "video"

    fun download(
        context: Context,
        url: String,
        fileName: String,
        mime: String,
        platform: String,
        proxy: ProxyConfig,
        onDone: (Result<Saved>) -> Unit,
    ) {
        io.submit {
            val result = runCatching {
                val ext = when {
                    mime.startsWith("image") -> ".jpg"
                    mime.startsWith("audio") -> ".mp3"
                    else -> ".mp4"
                }
                var name = safeName(fileName)
                if (!name.contains('.')) name += ext
                val ref = refererFor(platform)
                val headers = if (ref.isEmpty()) emptyMap() else mapOf("Referer" to ref)

                // 直连优先；403 且配置了代理时按源仓库协议重试一次
                var resp = Net.stream(url, headers)
                if (resp.code == 403 && proxy.enabled && proxy.base.isNotBlank()) {
                    resp.close()
                    val proxied = proxy.mediaUrl(url, platform, mediaTypeOf(mime), inline = false)
                    resp = Net.stream(proxied, emptyMap())
                }
                resp.use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    val body = r.body ?: error("空响应体")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, name)
                            put(MediaStore.Downloads.MIME_TYPE, mime)
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: error("无法在 Download/ 创建文件")
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            body.byteStream().use { input -> input.copyTo(out, 64 * 1024) }
                        } ?: error("无法写入 Download/")
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        context.contentResolver.update(uri, values, null, null)
                        Saved(uri, name)
                    } else {
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        dir.mkdirs()
                        val target = File(dir, name)
                        body.byteStream().use { input -> FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) } }
                        Saved(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target), name)
                    }
                }
            }
            onDone(result)
        }
    }

    fun open(context: Context, saved: Saved, mime: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(saved.uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    /** 按目标尺寸采样解码，供 Compose 的 Image 使用；失败返回 null */
    fun bitmap(url: String, platform: String, proxy: ProxyConfig, maxW: Int, maxH: Int): Bitmap? {
        if (url.isBlank()) return null
        val ref = refererFor(platform)
        val headers = if (ref.isEmpty()) emptyMap() else mapOf("Referer" to ref)
        return runCatching {
            var resp = Net.stream(url, headers)
            if (resp.code == 403 && proxy.enabled && proxy.base.isNotBlank()) {
                resp.close()
                resp = Net.stream(proxy.mediaUrl(url, platform, "image", inline = true), emptyMap())
            }
            resp.use { r ->
                if (!r.isSuccessful) return@use null
                val bytes = r.body?.bytes() ?: return@use null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                if (bounds.outWidth > 0 && bounds.outHeight > 0 && maxW > 0 && maxH > 0) {
                    val limit = minOf(bounds.outWidth / maxW, bounds.outHeight / maxH)
                    while (sample * 2 <= limit) sample *= 2
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                })
            }
        }.getOrNull()
    }
}
