# 视频解析统一 JSON 格式 3.0 · 速查

来源：https://github.com/jiuhunwl/short_videos/blob/main/docs/视频解析统一JSON格式3.0.md
（英文版 `Unified-Video-Parsing-JSON-Format-3.0.md`）。本文件是摘录，不是新规范。

## 外层

| 字段 | 类型 | 说明 |
|---|---|---|
| `code` | integer | 200 表示成功；HTTP 200 也须检查 `code` |
| `msg` | string | 仅展示用，不作固定枚举 |
| `data` | object / array | 成功时为数据对象；失败固定 `[]` |

业务码：200 成功 / 400 参数 / 401 密钥 / 404 无有效内容 / 429 受限 / 500 服务 / 504 超时。
另：`api/sv.php` 匹配不到平台时返回 **201**（「不支持您输入的链接平台」）。

## 媒体 data 固定 16 字段

| 字段 | 类型 | 无数据约定 |
|---|---|---|
| `type` | string | `video` / `image` / `live` |
| `title` | string | `""` |
| `desc` | string | `""` |
| `author` | object | `{name,id,avatar}`，未知字段 `""` |
| `cover` | string | `""` |
| `url` | string / null | 图集、实况为 `null`（**唯一可空**） |
| `quality` | string | `""` |
| `duration` | number / null | 秒，允许小数；未知 `null` |
| `size` | integer | 字节；未知 0 |
| `size_label` | string | `size` 为 0 时 `""` |
| `create_time` | integer | Unix 秒；未知 0 |
| `publish_time` | string | `YYYY-MM-DD HH:mm:ss`，Asia/Shanghai（UTC+8） |
| `images` | array[string] | `[]` |
| `live_photo` | array[object] | 每项 `{image, video}`；`[]` |
| `music` | object | `{}`，或保留空串字段 `{title,author,url,cover}` |
| `extra` | object | `{}`；可含 `aweme_id` / `create_time` / `is_top` / `statistics` |

> 16 个基础字段属于成功媒体对象的固定结构；未知值**保留键**，用表中约定填充，不得删键。
> `size` 与 `size_label` 不可互推；数值运算用 `size`。
> 统计字段按可用性返回，缺失不等于 0；比率已是小数（0.025 = 2.5%），不再缩放。

## 可选字段

- `video_backup[]`：`label` `quality` `url` `bit_rate` `width` `height` `format` `codec` `quality_type` `gear_name` `size` `size_label`；备选大小只对应自身地址。
- `quality_type`：1=360p 2=480p 4=720p 8=1080p 16=2K 32=4K 64=原画 72=4K+。
- `statistics`：`play_count` `digg_count` `comment_count` `collect_count` `share_count` `interact_count` `interact_rate` `finish_rate`。

## 类型分支

- `video`：`url` 为主视频，`images` / `live_photo` 为 `[]`，可带 `video_backup`。
- `image`：`url: null`、`quality: ""`、`duration: null`、`size: 0`、`size_label: ""`，图片在 `images`。
- `live`：主媒体字段同图集，`images` 与 `live_photo` 配对列表同时存在。

## 平台与媒体类型参考（源仓库 §「平台与媒体类型参考」）

抖音 video/image/live（可含 `video_backup`）；小红书 video/image/live；即梦、千问、微博、快手 video/image。
源仓库 `docs` 第 6 节「抖音作品统计接口」为规范预留章节，仓库当前未提供该接口，本分支不实现。

## 接入清单（源仓库原文要点）

1. 检查业务 `code`，不只看 HTTP 状态或 `msg`。
2. 区分媒体解析对象与作品统计对象。
3. 标识按字符串处理；缺失统计字段不自行补 0。
4. 比率按小数转百分比；429 / 500 / 504 有间隔、有限次数重试。
