# Third-party notices

本分支的解析逻辑与 UI 组件信息分别取自下列两个源仓库。以下是**直接读取其 main 分支**后记录的实际许可证状态。

## jiuhunwl/short_videos

- 仓库：https://github.com/jiuhunwl/short_videos
- 许可证：**MIT**（`LICENSE`，GitHub API `license.spdx_id = MIT`）
- `README.md` 附加声明（原文）：

  > 本项目为开源软件，遵循 MIT 许可证。任何个人或组织均可在遵守许可证及当地法律法规的前提下使用、修改和分发本项目源代码。
  >
  > 本项目仅提供技术研究与接口示例，**代码仅用于学习交流与技术测试，不得用于任何非法用途**。
  >
  > 通过本项目解析出的短视频、图集、音乐及相关素材，其著作权、邻接权及其他合法权益均归原平台及作品权利人（包括但不限于作者）所有。使用者应自行确保已获得必要授权，并在合法、合规、合理范围内使用相关内容；由使用本项目产生的任何直接或间接后果，均由使用者自行承担。

- 作者：JH-Ahua。本分支按统一 JSON 3.0 契约与各接口行为用 Kotlin 重写，未复制其 PHP/Python/JS 源码文件。
- 核实：当前 `README.md` 中**不存在**「衍生作品不得用于任何商业或付费项目」类附加限制；如上游后续加入，请同步更新本文件。

MIT License（源仓库 LICENSE）：

```
MIT License

Copyright (c) 2025 JH-Ahua

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## compose-miuix-ui/miuix

- 仓库：https://github.com/compose-miuix-ui/miuix
- 许可证：**Apache License 2.0**（`LICENSE`，GitHub API `license.spdx_id = Apache-2.0`）
- 使用方式：Maven Central AAR 依赖，未复制源码。完整许可证文本见 https://www.apache.org/licenses/LICENSE-2.0
- 仓库自述：「This library is experimental. APIs may change without notice.」——本分支钉死 v0.9.4，升级对照见 `docs/MIUIX_MIGRATION.md`。

## 本分支自身代码

MIT，见 `LICENSE`。解析出的媒体内容版权归各平台及权利人所有，本工具不主张任何权利。
