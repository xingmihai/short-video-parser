#!/usr/bin/env python3
"""
把 Android SDK 里的 API 37 平台整理成 AGP 认得的 platforms/android-37。

触发原因（读源仓库 compose-miuix-ui/miuix @ v0.9.4 得到）：
  - build-plugins/src/main/kotlin/BuildConfig.kt 的 COMPILE_SDK / TARGET_SDK = 37
  - miuix-ui-android:0.9.4 等 AAR 的 metadata 要求依赖方 compileSdk >= 37
CI 实测 sdkmanager 给的包 id 可能是 platforms;android-37.2-beta3 之类的预览名，
目录与 source.properties / package.xml 里的包 id 不一致时 AGP 会跳过该平台。

做法：只保留一个 platforms/android-37，并归一化元数据；装不到时从 Google
仓库 XML 直接取 platform 37 的 zip。
"""
import os
import re
import shutil
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

REPO_XMLS = [
    "https://dl.google.com/android/repository/repository2-1.xml",
    "https://dl.google.com/android/repository/repository2-2.xml",
    "https://dl.google.com/android/repository/repository2-3.xml",
]


def download_platform(platforms: Path) -> None:
    for xml_url in REPO_XMLS:
        try:
            with urllib.request.urlopen(xml_url, timeout=90) as r:
                data = r.read().decode("utf-8", errors="replace")
        except Exception as e:
            print("仓库列表读取失败", xml_url, str(e)[:120])
            continue
        m = re.search(
            r'<remotePackage[^>]*path="platforms;android-37[^"]*"[^>]*>(.*?)</remotePackage>',
            data, re.S,
        )
        if not m:
            continue
        z = re.search(r"<url>([^<]+\.zip)</url>", m.group(1), re.S)
        if not z:
            continue
        zip_url = "https://dl.google.com/android/repository/" + z.group(1).strip()
        print("下载", zip_url)
        with tempfile.TemporaryDirectory() as tmp:
            zp = Path(tmp) / "p.zip"
            with urllib.request.urlopen(zip_url, timeout=180) as r, open(zp, "wb") as f:
                shutil.copyfileobj(r, f)
            with zipfile.ZipFile(zp) as zf:
                zf.extractall(tmp)
            src = next((p.parent for p in Path(tmp).rglob("android.jar")), None)
            if src is None:
                continue
            dst = platforms / "android-37.0"
            if dst.exists():
                shutil.rmtree(dst)
            shutil.copytree(src, dst)
            print("已解压到", dst)
            return
    raise RuntimeError("sdkmanager 与 Google 仓库都拿不到 API 37 平台")


def normalize(target: Path) -> None:
    sp = target / "source.properties"
    if sp.is_file():
        s = sp.read_text(encoding="utf-8", errors="replace")
        s = re.sub(r"(?m)^Pkg\.Path=.*$", "Pkg.Path=platforms;android-37", s)
        s = re.sub(r"(?m)^AndroidVersion\.ApiLevel=.*$", "AndroidVersion.ApiLevel=37", s)
        s = re.sub(r"(?m)^AndroidVersion\.CodeName=.*$", "AndroidVersion.CodeName=REL", s)
        s = re.sub(r"(?m)^AndroidVersion\.ExtensionLevel=.*\n?", "", s)
        s = re.sub(r"(?m)^AndroidVersion\.IsBaseSdk=.*\n?", "", s)
        sp.write_text(s, encoding="utf-8")
        print("source.properties 归一")

    px = target / "package.xml"
    if px.is_file():
        s = px.read_text(encoding="utf-8", errors="replace")
        s = re.sub(r'path="platforms;android-37[^"]*"', 'path="platforms;android-37"', s)
        s = re.sub(r"repository2/0[12456789]", "repository2/03", s)
        s = re.sub(r"repository2/1[0-9]", "repository2/03", s)
        s = re.sub(r"<codename>[^<]*</codename>", "", s)
        s = re.sub(r"<api-level>[^<]*</api-level>", "<api-level>37</api-level>", s)
        px.write_text(s, encoding="utf-8")
        print("package.xml 归一")


def main(sdk_root: str) -> int:
    platforms = Path(sdk_root) / "platforms"
    platforms.mkdir(parents=True, exist_ok=True)
    target = platforms / "android-37"

    cands = sorted(d.name for d in platforms.iterdir()
                   if d.is_dir() and d.name.startswith("android-37") and d.name != "android-37")
    print("其它 37 平台目录:", cands)

    if target.is_dir():
        print("platforms/android-37 已存在")
    elif cands:
        shutil.move(str(platforms / cands[-1]), str(target))
        print("已移动", cands[-1], "-> android-37")
        cands = cands[:-1]
    else:
        download_platform(platforms)
        cands = sorted(d.name for d in platforms.iterdir()
                       if d.is_dir() and d.name.startswith("android-37") and d.name != "android-37")
        shutil.move(str(platforms / cands[-1]), str(target))
        print("已从下载包移动为 android-37")
        cands = cands[:-1]

    for d in cands:
        shutil.rmtree(platforms / d)
        print("移除重复目录", d)

    normalize(target)
    print("平台目录:", sorted(x.name for x in platforms.iterdir() if x.is_dir()))
    jar = target / "android.jar"
    if not jar.is_file():
        print("!! android.jar 缺失:", jar, file=sys.stderr)
        return 1
    print("OK:", jar, jar.stat().st_size, "bytes")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else os.environ.get("ANDROID_HOME", "")))
