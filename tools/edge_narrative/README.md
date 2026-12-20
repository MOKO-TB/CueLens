# 端侧小模型离线叙事规划 · 可行性实测与复现工具

本目录只服务于「端侧小模型离线叙事规划（可插拔提供器 + 回退）」任务的环境探测、模型下载校验、桌面端可行性实测与 Android 单测黄金资源导出，**不属于 APK 构建输入**。

## 1. 结论速览

| 项 | 结果 |
|---|---|
| 网络 | `huggingface.co` 直连超时；`hf-mirror.com`、`modelscope.cn`、`github.com`、`pypi.org`、`repo1.maven.org` 可达 |
| 候选模型与许可 | Qwen2.5-0.5B/1.5B-Instruct 官方 GGUF：**Apache-2.0**（纳入预设）；Qwen3-0.6B（Apache-2.0，官方仅 Q8_0 + 思考模式 → 备选未纳入）；SmolLM2-360M/1.7B（Apache-2.0，参数量不在 0.5B–1.5B → 不纳入）；Llama-3.2-1B（Llama 3.2 Community License → 不纳入默认） |
| 下载与校验 | ModelScope 官方仓库实测约 6–10MB/s；两份 Q4_K_M 已下载并本地计算 SHA-256（0.5B 与 hf-mirror ETag 一致）：0.5B `491,400,032 B / 74a4da8c…a9db`，1.5B `1,117,320,736 B / 6a1a2eb6…407e` |
| 桌面推理 | llama.cpp **b13526** 官方 win-cpu-x64 预编译包（`llama-completion.exe -no-cnv`，手动 ChatML，CPU 4 线程，上下文 2048，最大 768 tokens，temperature=0 / top-k=1 / seed=42）跑通 |
| 桌面实测（3 个样例 × 2 种解码模式） | **1.5B：6/6 通过严格协议**；峰值工作集 1740–1760MiB；23.1–32.0 秒/次（16–22 tok/s）。**0.5B：0/6 通过**（摘要照抄项目信息行、口播点重复、景别写中文标签、role 写英文枚举），全部回退规则；峰值工作集 548–560MiB；9.7–14.0 秒/次（41–54 tok/s） |
| 手机 / 模拟器执行模型 | ❌ **未跑通**：Gradle 离线缓存无文本生成运行时（无 onnxruntime-android / llama.cpp AAR / MediaPipe LLM Inference），`app/libs` 仅有 sherpa-onnx 语音 AAR，SDK 无 NDK/CMake；GitHub 仅有 android-arm64 CLI 预编译包，x86_64 模拟器无法执行 → **APK 未集成推理运行时，不宣称端侧推理** |
| Android 端已实测（模拟器 API 35 x86_64） | 设置页模型管理：一键下载 0.5B（ModelScope）→ 大小与 SHA-256 校验 → `manifest.json` → 再次「校验」→「删除」；离线编排回退现有端侧规则，界面如实标注「端侧规则（离线）· 未使用端侧模型」与 `RUNTIME_UNAVAILABLE` 原因 |

> 桌面数据仅为可行性实测，**不是手机实测**，不能当作端侧耗时/内存承诺。

## 2. 目录内容

| 文件 | 作用 |
|---|---|
| `prompt_spec.py` | 提示词协议 `edge-narrative-v1`：系统提示词、用户提示词模板、JSON Schema、3 个评测样例（与 Kotlin `EdgeNarrativePromptBuilder` 逐字一致） |
| `protocol_check.py` | 协议校验的 Python 镜像（与 Kotlin `EdgeNarrativeProtocol` 同规则、同范围、同错误码），仅用于桌面评测统计 |
| `download_models.py` | 下载两款 GGUF 与上游 LICENSE（ModelScope 优先，回退 hf-mirror / huggingface），校验字节数与 SHA-256 |
| `run_desktop_eval.py` | 用 llama.cpp 跑 3 样例 × 2 模型 × {raw, json_schema}，记录原始输出、墙钟时延、加载/提示词/生成耗时、生成速度与峰值工作集（psutil 50ms 轮询） |
| `analyze_eval.py` | 用协议镜像校验每条真实输出，生成 `artifacts/desktop_eval/{evaluation_report.json,summary.md}` |
| `export_android_golden.py` | 导出 Android JVM 单测黄金资源 `prompts.json`（提示词逐字对拍）与 `real_runs.json`（12 条真实输出 + 期望判定） |
| `probe_environment.py` | 环境与许可探测，写入 `artifacts/probe/environment_probe.json` |
| `artifacts/desktop_eval/` | 真实输出、逐条与汇总评测结果、提示词与 schema 文本 |
| `artifacts/probe/` | 网络可达性、许可探测、Android 工具链与 Gradle 离线缓存探测记录 |
| `android_assets/` | 可选模型元数据模板、Apache-2.0 协议全文、模型卡；**不进入 APK** |

## 3. 提示词协议 `edge-narrative-v1`

- 输入（≤ 8 段素材）：项目标题/意图/风格/目标时长/配乐/本轮指令、每段 `clipId`（整数 ID，不用 1..N 序号）、景别枚举、时长、画质分、低质标记、地点、口述场记、字幕草稿、已抽取事实。
- 输出（严格 JSON）：`summary`、`storyboard[{clipId, included, role, shotType, purpose, subtitle}]`、`voiceoverPoints[]`。
- 校验要点（任何一项失败 → 整体拒绝 → 回退现有端侧规则）：单个 JSON 对象（可带代码围栏）且 ≤ 4096 字符；字段类型严格；覆盖全部 `clipId` 恰好一次；`subtitle` 4–32 字、`purpose` 4–32 字、`role` 1–6 字、`voiceoverPoints` 2–5 条且不重复；至少保留 1 段；只能排除无口述且低质镜头或本轮指令要求去掉的镜头；**反编造**——生成的摘要/作用/字幕/口播要点中的每个阿拉伯数字都必须出现在输入语料中；拒绝「无/…/一句话叙事思路」等占位文本。
- 为不逼迫小模型对无口述镜头编字幕，协议在**无口述且无字幕草稿的镜头（或被排除镜头）**上允许 `subtitle` 留空或写占位符并归一化为空串（不生成字幕文案）；被排除镜头的 `role`/`purpose`/`shotType` 若为占位符则归一化为「备用 / 本轮不保留 / 素材原景别」；有口述的保留镜头仍严格要求字幕 4–32 字且不得出现语料外数字。
- 小模型只决定**叙事顺序、角色、取舍与文案**；入出点毫秒窗口沿用现有离线规则底稿，规则底稿判定剔除的低质镜头合并后仍保持剔除；若合并后无任何保留镜头则回退规则。

## 4. 复现命令

```powershell
# 1) 环境与许可探测
python tools/edge_narrative/probe_environment.py

# 2) 下载并校验模型（约 1.6GB；建议放到临时目录）
python tools/edge_narrative/download_models.py --out-dir <临时目录>\probe\models

# 3) 准备 llama.cpp 官方 win-cpu-x64 预编译包（b13526，27,726,376 B，
#    SHA-256 143ba3c139075cff930f65b2a8a042e4fdfbb1494df7d594e785d2d8a5477be2），解压到 <临时目录>\probe\bin\llama

# 4) 桌面实测（3 样例 × 2 模型 × raw/json_schema）
python tools/edge_narrative/run_desktop_eval.py --probe-root <临时目录>\probe --out-dir tools/edge_narrative/artifacts/desktop_eval --max-tokens 768
python tools/edge_narrative/analyze_eval.py

# 5) 导出 Android 单测黄金资源
python tools/edge_narrative/export_android_golden.py
```

## 5. 实测要点（来自 `artifacts/desktop_eval/evaluation_report.json`）

| 模型 | 解码模式 | 通过/总数 | 墙钟时延 中位（最小–最大） | 峰值工作集 中位 | 生成速度 中位 | 未通过原因码 |
|---|---|---|---|---|---|---|
| Qwen2.5-0.5B Q4_K_M | raw | 0/3 | 12,776 ms（11,164–13,992） | 549 MiB | 47.5 tok/s | SUMMARY_INVALID ×2、SHOT_TYPE_INVALID |
| Qwen2.5-0.5B Q4_K_M | json_schema | 0/3 | 11,112 ms（9,700–12,428） | 549 MiB | 51.6 tok/s | SUMMARY_INVALID、VOICEOVER_INVALID、ITEM_INVALID |
| Qwen2.5-1.5B Q4_K_M | raw | 3/3 | 24,813 ms（24,617–29,716） | 1,740 MiB | 20.8 tok/s | — |
| Qwen2.5-1.5B Q4_K_M | json_schema | 3/3 | 24,312 ms（23,140–31,968） | 1,741 MiB | 21.1 tok/s | — |

- 提示词在定稿前根据首轮试跑迭代过一次：首轮 1.5B 在 `demo_cafe_guide` 上全部漏写顶层 `voiceoverPoints`（塞进 storyboard 元素里），travel 样例被排除镜头写 `role="无"`、`shotType="无"` 而失败；据此增加了「voiceoverPoints 必须在顶层 / 被排除镜头写备用 / 无口述可留空字幕」的明确规则，并在校验器中对被排除镜头的占位字段做归一化。最终版实测结果即上表。
- 1.5B 输出样例（`travel_humor`，json_schema 约束解码，墙钟 31,968 ms）：摘要「周末古镇暴走，吐槽人多糖水值，下次工作日再来。」；分镜按 21→22(排除)→23→24→25 覆盖 5 段，正确执行指令「去掉第2段」，口播要点 2 条（「人多但糖水12元很值」「下次工作日再来」），字幕保留真实口述中的「12元」。
- 0.5B 输出样例（`demo_cafe_guide`，raw）：摘要直接照抄项目信息行（105 字，超 60 字上限）被拒；`travel_humor` raw 把景别写成中文标签「远景/环境」被拒；json_schema 在 `campus_diary` 给出重复口播要点被拒。
- 两种解码模式的对比：1.5B 在两种模式下均能通过；0.5B 即使有 JSON Schema 约束仍会产出语义/枚举/重复类错误，**不建议在手机上优先使用 0.5B**。

## 6. 后续接入（当前未做）

见 `android_assets/README.md`：实现 `EdgeNarrativeModelRunner` 并注入 `EdgeNarrativeAndroid.runtimeRunner()` 即可启用；模型管理、提示词（含 JSON Schema）、协议校验、回退、编辑工作台应用、界面与透明度标注均为现成链路。
