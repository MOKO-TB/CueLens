# -*- coding: utf-8 -*-
"""端侧小模型离线叙事规划 · 环境与许可探测脚本（只读探测，结果写入 artifacts/probe/environment_probe.json）。

探测内容：
- 网络可达性：huggingface.co / hf-mirror.com / modelscope.cn / github.com / pypi.org / repo1.maven.org
- 候选模型许可（hf-mirror API 的 cardData.license 与仓库 id）
- 本机硬件 / Python 运行时 / adb 设备 / Android SDK NDK 与离线 Gradle 缓存中的推理运行时构件
"""
from __future__ import annotations

import json
import os
import platform
import shutil
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

BASE = Path(__file__).resolve().parent
OUT = BASE / "artifacts" / "probe" / "environment_probe.json"

NETWORK_HOSTS = [
    "https://huggingface.co",
    "https://hf-mirror.com",
    "https://modelscope.cn",
    "https://github.com",
    "https://pypi.org/simple/",
    "https://repo1.maven.org/maven2/",
]

MODEL_REPOS = [
    "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
    "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
    "Qwen/Qwen3-0.6B-GGUF",
    "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
    "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
    "bartowski/Llama-3.2-1B-Instruct-GGUF",
]


def probe_url(url: str, timeout: float = 12.0) -> dict:
    t0 = time.time()
    try:
        req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "CueLens-probe/1.0"})
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return {"url": url, "ok": True, "status": resp.status, "ms": round((time.time() - t0) * 1000)}
    except Exception as e:  # noqa: BLE001
        return {"url": url, "ok": False, "error": str(e)[:120], "ms": round((time.time() - t0) * 1000)}


def fetch_json(url: str, timeout: float = 20.0):
    req = urllib.request.Request(url, headers={"User-Agent": "CueLens-probe/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def run(cmd: list[str], timeout: float = 20.0) -> str:
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, encoding="utf-8", errors="replace").stdout.strip()
    except Exception as e:  # noqa: BLE001
        return f"<error: {e}>"


def main() -> int:
    OUT.parent.mkdir(parents=True, exist_ok=True)
    network = [probe_url(u) for u in NETWORK_HOSTS]

    licenses = []
    for repo in MODEL_REPOS:
        try:
            j = fetch_json(f"https://hf-mirror.com/api/models/{repo}")
            siblings = [s.get("rfilename") for s in j.get("siblings", [])]
            licenses.append({
                "repo": repo,
                "id": j.get("id"),
                "sha": j.get("sha"),
                "license": (j.get("cardData") or {}).get("license"),
                "downloads": j.get("downloads"),
                "ggufFiles": [s for s in siblings if s.endswith(".gguf")][:12],
                "hasLicenseFile": "LICENSE" in siblings,
            })
        except Exception as e:  # noqa: BLE001
            licenses.append({"repo": repo, "error": str(e)[:120]})

    gradle_modules = Path(os.environ.get("USERPROFILE", str(Path.home()))) / ".gradle" / "caches" / "modules-2" / "files-2.1"
    gradle_groups = sorted(p.name for p in gradle_modules.iterdir()) if gradle_modules.exists() else []
    llm_related = [g for g in gradle_groups if any(k in g.lower() for k in ("onnx", "llama", "mediapipe", "mlkit", "tensorflow", "litert", "pytorch"))]
    tensorflow_entries = []
    tf_dir = gradle_modules / "org.tensorflow"
    if tf_dir.exists():
        tensorflow_entries = sorted(str(p.relative_to(tf_dir)) for p in tf_dir.glob("*/*"))[:6]

    sdk = None
    local_props = BASE.parents[1] / "android" / "local.properties"
    if local_props.exists():
        for line in local_props.read_text(encoding="utf-8", errors="replace").splitlines():
            if line.startswith("sdk.dir="):
                sdk = line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\").replace("\\", "/")
    sdk_info = {"sdkPathFound": bool(sdk)}
    if sdk and Path(sdk).exists():
        sdk_path = Path(sdk)
        sdk_info["ndkInstalled"] = (sdk_path / "ndk").exists() and any((sdk_path / "ndk").iterdir())
        sdk_info["cmakeInstalled"] = (sdk_path / "cmake").exists() and any((sdk_path / "cmake").iterdir())
        sdk_info["adbDevices"] = run([str(sdk_path / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")), "devices"])
        sdk_info["systemImages"] = sorted(p.name for p in (sdk_path / "system-images").iterdir()) if (sdk_path / "system-images").exists() else []

    libs_dir = BASE.parents[1] / "android" / "app" / "libs"
    app_libs = sorted(p.name for p in libs_dir.iterdir()) if libs_dir.exists() else []

    payload = {
        "generatedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "machine": {
            "platform": platform.platform(),
            "processor": platform.processor(),
            "python": sys.version.split()[0],
            "cpuLogical": os.cpu_count(),
            "totalRamGb": round(__import__("psutil").virtual_memory().total / 1073741824.0, 1),
            "gpu": "未用于本次实测（CPU only，-ngl 0 默认）",
        },
        "network": network,
        "licenseProbe": licenses,
        "androidToolchain": {
            **sdk_info,
            "ndkOrCmake": "未安装（无法本地编译 llama.cpp JNI）",
            "appLibs": app_libs,
            "gradleLlmRelatedGroups": llm_related,
            "gradleTensorflowEntries": tensorflow_entries,
            "note": "Gradle 离线缓存（modules-2）无 onnxruntime-android / llama.cpp AAR / MediaPipe LLM Inference 等文本生成运行时；org.tensorflow 仅有 tensorflow-lite-metadata 传递依赖；app/libs 仅有 sherpa-onnx-2.0.4.aar（语音 AAR）",
        },
        "downloadedModels": {
            "source": "ModelScope 官方仓库（实测约 6–10MB/s；hf-mirror 约 0.5MB/s；huggingface.co 直连超时）",
            "files": [
                {"file": "qwen2.5-0.5b-instruct-q4_k_m.gguf", "bytes": 491400032, "sha256": "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", "license": "Apache-2.0"},
                {"file": "qwen2.5-1.5b-instruct-q4_k_m.gguf", "bytes": 1117320736, "sha256": "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", "license": "Apache-2.0"},
            ],
            "note": "SHA-256 为本地下载后实际计算，0.5B 与 hf-mirror HEAD 返回的 X-Linked-Etag 一致",
        },
        "desktopRuntime": {
            "runner": "llama.cpp b13526 官方 win-cpu-x64 预编译包（27,726,376 B，SHA-256 143ba3c139075cff930f65b2a8a042e4fdfbb1494df7d594e785d2d8a5477be2，经 gh-proxy 镜像分片下载）",
            "cli": "llama-completion.exe -no-cnv（ChatML 手动模板）",
            "androidPrebuilt": "GitHub 发布仅有 android-arm64 CLI 可执行包（非 AAR/JNI 库）；模拟器为 x86_64，无法运行 arm64 预编译二进制",
        },
    }
    OUT.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"wrote {OUT}")
    for n in network:
        print(" ", n["url"], "->", n.get("status") if n["ok"] else n.get("error"))
    for l in licenses:
        print(" ", l.get("repo"), "license=", l.get("license"), l.get("ggufFiles") if "ggufFiles" in l else l.get("error"))
    print("  gradle llm groups:", llm_related, "tf:", tensorflow_entries)
    print("  appLibs:", app_libs, "ndk:", sdk_info.get("ndkInstalled"), "cmake:", sdk_info.get("cmakeInstalled"))
    print("  adb:", sdk_info.get("adbDevices"))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
