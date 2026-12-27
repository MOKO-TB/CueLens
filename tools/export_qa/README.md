# CueLens export_qa · 成片音画验收工具（S02）

离线、可重复的成片检查工具：对候选 APK 导出的 MP4 或历史样本，逐帧读取真实 PTS / 时长 / 帧数，
检查画面事件时间窗、可变帧率与帧缺口、截断与音视频尾长差、原声连续性、提示音偏移、补充片特征音泄漏、
合成遮罩存在性与补充片源起点（0.5 s / 动态时间码），并输出 CSV、Markdown、JSON 与异常边界帧索引。

> 边界：纯色/单频测试音自动判定只允许用于 `content_kind: "synthetic_marked"` 且显式声明自动核验的
> **明确标记合成样本**。普通实拍或未标记片（`unmarked_footage` / `real_footage`）的画面含义、边界与遮罩
> 一律标记 `MANUAL_REQUIRED`（退出码 2），**不得**用纯色判定对其宣称通过。

## 1. 依赖与环境

- Python 3.10+（本机 `D:\Python312\python.exe`，3.12.10）。核心只用标准库；`numpy` 可选（本机 2.5.3），
  仅用于加速原声互相关，缺失时自动退回纯 Python 粗到细搜索（较慢但结果一致）。
- `ffmpeg` / `ffprobe` 在 PATH 中（本机 ffmpeg 9.0.2-full_build；用 `--ffmpeg/--ffprobe` 或环境变量
  `FFMPEG/FFPROBE` 可覆盖）。缺失时工具不会崩溃：所有 case 标 `SKIP(FFMPEG_MISSING)`，退出码 3。
- 不依赖 Android 构建、不联网、不修改输入媒体（只读）。

## 2. 目录

```
tools/export_qa/
├─ export_qa.py          # 主程序：单案 / 批量 / CSV / Markdown / JSON / 异常边界帧索引
├─ qa_core.py            # 核心：ffprobe 逐帧、16 kHz 音频分析、128x72 逐帧分类、遮罩/时间码、判定逻辑
├─ make_fixtures.py      # 生成脱敏合成样例（纯色 + 单频测试音 + 棋盘格遮罩 + 扫掠条时间码）
├─ selftest.py           # 自测：逐案核对期望判定/失败码 + 守卫测试 + 批量输出交付物
├─ cases/                # *.case.json（历史校准 7 例 + 合成正/负例 16 例，共 23 例）
├─ fixtures/             # make_fixtures.py 生成的合成样例 + manifest.json（SHA-256/命令）
└─ README.md             # 本文件
```

## 3. 快速开始

在仓库根目录（`D:\bisai\.worktrees\cuelens-s02`）执行：

```powershell
# 单案（标准输出 Markdown；退出码表达判定）
python tools/export_qa/export_qa.py --case tools/export_qa/cases/syn_normal.case.json

# 单案并写文件
python tools/export_qa/export_qa.py --case tools/export_qa/cases/syn_vshift.case.json --out-dir deliverables/S02/results/single_vshift

# 批量（全部 23 例；匿名化路径；负例存在故批量退出码=1）
python tools/export_qa/export_qa.py --batch tools/export_qa/cases --out-dir deliverables/S02/results --anonymize

# 自测（逐案核对期望判定/失败码 + 守卫测试；全部匹配时退出码 0）
python tools/export_qa/selftest.py --out-dir deliverables/S02/results

# 重新生成合成样例（确定性；输出 20 个文件 + manifest.json）
python tools/export_qa/make_fixtures.py
```

常用参数：`--case`（可重复/可为目录）、`--batch`（目录或列表 JSON）、`--out-dir`、`--anonymize`、
`--root`（相对路径解析基准，默认本文件上两级仓库根）、`--ffmpeg`、`--ffprobe`、`--json`、`--quiet`。

### 退出码

| 退出码 | 含义 |
| ---: | :--- |
| 0 | PASS：所有自动检查通过（允许已声明的 `NOTE`，如 `vfr_allowed`、`designed_tail_audio`） |
| 1 | FAIL：至少一项硬失败（不同步、泄漏、截断、尾差异常、VFR/帧缺口、无音轨等） |
| 2 | MANUAL_REQUIRED：无硬失败，但存在需人工检查项（未标记/实拍片、人工遮罩、帧数不一致等） |
| 3 | SKIP：缺 ffmpeg/ffprobe、输入缺失、解码失败、缺参考基线等，不能判通过 |
| 4 | ERROR：case.json 非法/自相矛盾、JSON 解析失败、工具内部异常 |

批量模式优先级：FAIL(1) > ERROR(4) > MANUAL_REQUIRED(2) > SKIP(3) > PASS(0)。
`selftest.py` 的退出码 0 表示“工具判定与 case.json 期望一致、负例全部被抓到”，不代表所有样例 PASS。

## 4. case.json 字段

完整样例见 `cases/*.case.json`。字段：

| 字段 | 必填 | 说明 |
| :--- | :---: | :--- |
| `schema_version` | 否 | 目前为 1 |
| `case_id` | 是 | 唯一标识，输出文件名/匿名化名使用 |
| `title` | 否 | 人读标题 |
| `input_id` | 否 | 输入标识（素材/工程/导出批次标识，不含个人路径） |
| `media` | 是 | 成片路径；相对路径按 `--root`（仓库根）解析，也可是绝对路径 |
| `build` | 建议 | `version`、`commit`（完整 Git SHA）、`apk_sha256`、`media_origin`、`note`；区分历史媒体/合成样例/新 APK 生成媒体 |
| `constructed` | 建议 | 是否构造样本（布尔） |
| `content_kind` | 是 | `synthetic_marked`（纯色+测试音+明确标记，可自动判定）/ `unmarked_footage`（未标记片，转人工）/ `real_footage`（实拍，转人工） |
| `privacy` | 否 | `display_path`（匿名化输出名）；`anonymize: true` 等价于对该案匿名化 |
| `expected.duration_s` | 建议 | 期望时间线时长（秒）；用于截断/超长判定；`null` 则跳过 |
| `expected.width/height/aspect` | 建议 | 画幅；编码尺寸与显示尺寸（考虑旋转）都会记录 |
| `expected.audio_required` | 否 | 默认 `true`；为 `true` 且无音轨 → `FAIL(NO_AUDIO_STREAM)` |
| `expected.video_required` | 否 | 默认 `true` |
| `expected.frame_timing` | 否 | `cfr_required`（默认；检出 VFR → FAIL）或 `vfr_allowed`（记录 `VFR_ALLOWED`，不判失败） |
| `expected.allow_frame_gaps` | 否 | 默认 `false`；为 `true` 时 CFR 下的长/短帧间隔只记 `FRAME_GAP_ALLOWED` |
| `expected.main_color` | 否 | 主片纯色参考 RGB（仅合成样本；默认 `[22,48,110]`，即历史主片深蓝底 `0x16306e`） |
| `speed` | 否 | 主片速度（默认 1.0）；1.5 表示源时间 ÷ 1.5 映射到输出时间 |
| `trim.source_start_s / source_end_s` | 否 | 主片裁剪（源时间，秒）；事件/提示音/参考窗口映射均使用 `trim.source_start_s` |
| `test_tone.beep_hz` | 否 | 合成主片每整点提示音频率（如 2000） |
| `test_tone.beep_source_times_s` | 否 | 提示音所在**源**时间（如 `[1..9]`；建议避开 t=0 边缘效应） |
| `test_tone.expected_audio_offset_ms` | 否 | 已知编码/封装固定延迟基线（历史样本 46.5 ms；合成样例 0.0） |
| `test_tone.audio_offset_reference_threshold_ms` | 否 | 音频绝对偏移参考阈值，默认 80.0 ms |
| `test_tone.supplement_tones[]` | 否 | 补充片特征音：`event_id`/`clip`、`freq_hz`、`source_amp`；检查输出窗内是否泄漏 |
| `events[]` | 否 | 画面事件（换画面/补充片窗口）：`id`、`clip`、`fit`（FIT/CROP）、`source_window_s`（源时间）、`speed`、`expected_output_window_s`（可选，须与源窗推导一致）、`supplement_source_start_s`（补充片源起点，如 0.5）、`color`（合成标记 RGB）、`verification`（`manual` 表示人工核验）、`forbidden_colors[]`（前后标记色，出现即 `START_MARKER_VIOLATION`）、`timecode`（扫掠条时间码，防重复加/忽略起点） |
| `mask_regions[]` | 否 | 遮罩：`id`、`clip`（`main` 或事件 clip）、`l/t/r/b`（输出归一化坐标）、`mode`、`check`（`presence_synthetic` 或 `manual`）、`absence_check`（非所属片段帧上是否检查遮罩不应出现） |
| `reference.audio_path` | 否 | 主片原声参考（WAV 或视频）；用于互相关对齐、RMS 连续性、特征音参考幅度 |
| `reference.correlation_windows_output_s` | 否 | 互相关对齐窗口（**输出**时间，秒）；仅 speed=1.0 时执行 |
| `reference.continuity_windows_output_s` | 否 | 原声连续性窗口（输出时间，秒）；对应参考源窗 = `trim + 输出时间 × speed` |
| `reference.min_correlation` | 否 | 最小相关系数，默认 0.5 |
| `tolerances` | 否 | 覆盖默认容差（见下节）；每个 case 显式写出便于复核 |
| `expected_verdict` / `expected_codes` | 仅 selftest | 自测期望判定与失败/人工/跳过码；主工具不据此判定（无此字段也能运行） |
| `notes` | 否 | 人读备注（历史文本差异、样本来源、限制） |

## 5. 判定口径与容差依据

1. **逐帧 PTS**：`ffprobe -select_streams v:0 -show_entries frame=pts_time,pkt_duration_time` 读取每帧 PTS；
   画面解码用 `ffmpeg -fps_mode passthrough`（**禁止**默认 CFR 补帧/丢帧），并核对解码帧数 == ffprobe 帧数。
   任何时间/变速位置都由 PTS 与 `source_time ÷ speed` 计算，**禁止用帧序号 ÷ 固定 30 推断**。
2. **事件边界时间**：起点 = 首帧标记色帧的 PTS；终点 = 末帧标记色帧的下一帧 PTS（末帧无下一帧时用末帧 PTS + 显示时长）。
   与期望输出窗 `[e0, e1]` 比较得 `delta_ms` 与 `delta_frames`。
3. **视频边界容差**：`video_boundary_frames × 边界帧显示时长`，默认 1.0 帧；边界帧显示时长取 `min(边界帧实际显示时长, 1.5 × 帧间隔中位数)`
   以避免长缺口帧放大容差。30 fps 约 33.3 ms，45 fps 约 22.2 ms。这是“边界附近一个显示帧间隔”的工程目标。
4. **音频偏移**：对每个声明的提示音，在 `期望输出时间 = (源时间 − trim)/speed` 附近 ±0.15/+0.25 s 内，以 20 ms 窗、2 ms 步进、
   峰值 45% 为阈值取 2 kHz 幅度首次过阈的窗中心为起点；`offset = 实测起点 − 期望输出时间`（正值=音频晚于画面时间线）。
   - 绝对参考阈值：`max |offset| ≤ 80 ms`（沿用任务卡 07 既有核对口径“预测目标 ≤ 80 ms”）。
   - 相对基线漂移：`max |offset − expected_audio_offset_ms| ≤ 1 个显示帧间隔`（默认 `audio_offset_drift_frames=1.0 × 帧间隔中位数`）。
   历史 1.0× 样本实测 46.0–48.0 ms（基线 46.5 ms）；1.5× 样本实测 46.0–62.0 ms（第 8 源秒蜂鸣在 atempo 后起点偏晚 +15.5 ms，
   仍 ≤ 1 帧 22.2 ms 与 80 ms）。合成样例实测 0–2 ms。
5. **原声互相关**：16 kHz 单声道左声道，±250 ms 搜索，先 0.25 ms 粗搜再逐采样点细搜；要求 `corr ≥ 0.5` 且
   `|lag − expected_audio_offset_ms| ≤ 1 个显示帧间隔`。历史主样本实测 `corr=0.99859`、`lag=46.44 ms`（旧脚本 0.25 ms 步进漏峰得 0.85631，见 S02 报告）。
   `speed ≠ 1.0` 时 atempo 改变波形，互相关不适用，记 `CORR_SPEED_NOT_1`（不影响判定，改用提示音偏移）。
6. **原声连续性/电平**：每个连续性窗口比较导出窗 RMS 与参考源窗 RMS，`|增益| ≤ 3.0 dB`；并以 50 ms 包络统计静音窗
   （RMS < 1e-4）：参考无静音窗而导出出现静音窗，或参考 RMS > 1e-3 而导出 < 1e-3 → `AUDIO_DROPOUT`。
7. **补充片特征音泄漏**：在事件输出窗内缩 50 ms 测量补充片特征音单频幅度，阈值
   `max(补充片原音 × 10%, 参考同窗同频 × 2.0, 0.002)`；超过即 `SUPPLEMENT_AUDIO_LEAK`。10% 即 −20 dB 抑制，为工程阈值，可在 `tolerances` 调整。
8. **可变帧率 / 帧缺口**：逐帧间隔与中位数比较，偏差 > `max(15%, 2 ms)` 记为不规则。`不规则占比 ≥ 5%` → VFR；
   CFR 要求下 `FAIL(VFR)`，`vfr_allowed` 下记 `VFR_ALLOWED`。非 VFR 时出现长/短间隔 → `FRAME_GAP`（记录帧索引、PTS、间隔 ms、估计缺帧数）。
   例：v0.19/v0.20 双换画面样本 7.400 s 处 1 个 0.1 s 长帧（298 帧、估计缺 2 帧）→ `FRAME_GAP`。
9. **截断/时长**：期望时长对比画面显示结束、音频解码结束与容器时长，容差 `max(80 ms, 2 帧)`；短 → `TRUNCATED`，长 → `DURATION_MISMATCH`。
10. **音视频流尾长差**：`tail_diff = 音频解码结束 − 画面显示结束`，容差 80 ms。音频更长时先看 case 是否声明
    `tolerances.designed_tail_audio=true`（设计尾音 → `TAIL_DESIGNED` 备注，仍记录数值并要求人工确认尾音内容）；未声明 → `TAIL_MISMATCH`。
    历史失败残片 v0.19：画面 8.633 s、音频 9.102 s，尾差 +468.9 ms，未声明设计尾音 → 失败。
11. **遮罩区域（仅合成标记样本）**：在 128×72 缩略帧的归一化区域内统计：灰/低饱和像素占比 `gray_frac`（饱和度 < 0.20 且 max>40）与边缘能量 `edge`
    （水平+垂直亮度差均值）。棋盘格遮罩实测 `gray_frac≈0.62–0.85、edge≈53–58`；未遮罩纯色区 `gray_frac≈0–0.14、edge≈0–13`。
    存在性阈值 `gray_frac ≥ 0.45 且 edge ≥ 25`；`absence_check` 阈值 `gray_frac ≤ 0.25 且 edge ≤ 20`。普通实拍/未标记片一律 `MANUAL`。
12. **补充片源起点 0.5 s / 时间码**：合成补充片 `supp_tc` 的白色竖条按源时间线性扫过 x=0..616（3 s），源 0–0.5 s 为灰色前标记、2.5–3.0 s 为蓝色后标记。
    输出窗内逐帧由白条质心反推源时间，与 `expected_source_start_s + (t_out − e0) × speed` 比较：
    `mean_abs_residual ≤ max_abs_residual_ms(50 ms)` 且 `max_abs ≤ 3×` 通过；期望窗内出现前/后标记色即 `START_MARKER_VIOLATION`。
    重复加起点（显示源 1.0–3.0 s）残差约 +495 ms 且尾部露蓝；忽略起点（显示源 0.0–2.0 s）残差约 −504 ms 且头部露灰。
13. **判定汇总**：任一 FAIL → FAIL；否则任一 MANUAL → MANUAL_REQUIRED；否则存在影响判定的 SKIP → SKIP；否则 PASS。
    `SKIP` 检查分两类：缺基线/不适用且影响判定（如无参考、无测试音）→ 降级为 SKIP；明确不适用（如 `speed≠1` 的互相关）→ 仅记录，不影响判定。

## 6. 输出

`--out-dir` 下生成：

- `results.csv`：每案一行，含构建哈希、来源、判定、退出码、失败/人工/跳过/备注码、逐帧 PTS 统计、音频统计、边界/提示音/相关/泄漏/时间码/遮罩摘要、`anomaly_boundary_frame_indices`（异常边界帧索引）、`boundary_frame_indices_all`、`checks_text`。
- `boundary_frames.csv`：每个事件起止边界的前一帧/边界帧/后一帧索引、PTS、偏差、容差、状态。
- `irregular_frames.csv`：每个不规则帧间隔的帧索引、PTS、间隔 ms、中位间隔、类型、估计缺帧数、是否 VFR。
- `results.json`：完整逐检查项明细（含每次提示音、每个相关窗、每个遮罩采样指标、时间码残差、检查文字）。
- `report.md`：汇总表 + 逐案明细（可直接贴报告）。
- 标准输出：未指定 `--out-dir` 时只打印 Markdown；`--json` 打印 JSON；`--quiet` 静默。

**匿名化**：`--anonymize` 时媒体路径写为 `privacy.display_path` 或 `media/<case_id>.<ext>`，参考音频写为 `reference/<case_id>_ref.<ext>`，
生成命令中的绝对路径替换为 `<path>/<basename>`（仓库内路径记为相对路径），工具路径记为 `ffmpeg (PATH)`；文件 SHA-256 仍保留用于溯源。

## 7. 样例清单（23 例）

见 `cases/README.md`。历史校准 7 例只读引用 `deliverables/CueLens_v0.19.0`、`CueLens_v0.20.0` 与 `CueLens_v0.17.1_任务卡07` 的既有样本/证据；
合成 16 例位于 `fixtures/`，由 `make_fixtures.py` 生成（全部程序生成、脱敏）。

## 8. 限制与人工边界

- **纯色/测试音只对明确标记的合成样本有效**；普通实拍、未标记片、真实 UI 录屏不得用本工具的画面纯色/遮罩自动项宣称通过。
- 遮罩自动项只验证“合成棋盘格在声明区域出现/未串到其他片段”，**不验证**遮罩是否真正遮住敏感内容、是否漏盖、MOSAIC 强度是否足够；实拍遮罩必须人工核验。
- 音频偏移以固定延迟基线（历史 46.5 ms）为前提；新 APK 若修复/改变 AAC 封装延迟，需在 case 中更新 `expected_audio_offset_ms` 或按实测重新确定基线。
- 提示音/特征音/参考 WAV 需在 case 中声明；缺基线时工具标 `SKIP`，不会用“无异常”代替“未测量”。
- 工具离线检查成片文件，不模拟播放器/相册/分享链路，也不检查播放器预览中的音画同步；导出后仍建议人工回放关键转折。
- VFR 阈值（不规则占比 ≥5%）与帧间隔偏差（>max(15%,2 ms)）是工程阈值；极端内容（如静止画面被编码器合并帧）可能触发人工复核。
- 1.5× 历史样本的 2 kHz 提示音在源第 8 秒处因 atempo 重叠出现 +62 ms 起点（漂移 +15.5 ms），当前 1 帧漂移容差（22.2 ms）下通过；若后续收紧容差需先复核该现象。

## 9. 给 S01 / S06 的接入方法

1. 新 APK 每导出一条成片，复制 `cases/syn_normal.case.json`（或历史校准 case）为 `<批次>_<样本>.case.json`：
   - `media` 指向新成片；`build.version/commit/apk_sha256` 填**新 APK** 的完整 SHA 与包哈希；`build.media_origin` 填 `new_apk_<日期>`，与 `historical_v0.19.0/v0.20.0`、`synthetic_fixture_ffmpeg` 分开统计。
   - `constructed` 按实际填；若成片是纯色/测试音合成样本 → `content_kind: "synthetic_marked"`；若是真实素材/演示片 → `unmarked_footage` 或 `real_footage`，事件写 `verification: "manual"`、遮罩写 `check: "manual"`。
   - `expected.duration_s` 填时间线时长；`speed`、`trim`、事件 `source_window_s` 按工程实际填写（不要用帧序号估算）；`test_tone`/`reference` 仅在样本含 2 kHz 提示音/特征音/参考原声时填写。
2. 运行：`python tools/export_qa/export_qa.py --batch <cases目录> --out-dir deliverables/S06/export_qa_<构建标识> --anonymize`，把 `results.csv`、`report.md`、`results.json` 与异常边界帧索引并入冻结记录；批量退出码 1 表示存在 FAIL，需逐条处理或写明限制，0 才表示全部通过。
3. S01 修复混合分辨率导出后，优先用 `hist_v019_partial_259f` / `hist_v020_partial_256f` 的同样条件重新导出并新增 case（不要覆盖历史证据），对比 `TRUNCATED` / `TAIL_MISMATCH` / `FRAME_GAP` 是否消失；新成片若仍有 7.400 s 长帧或尾部截断，工具会直接标出。
4. 任何 `MANUAL_REQUIRED` 项（实拍含义/遮罩/未标记片）不能由本工具代签，需人工回放并在冻结记录写明核验人/时间/结论。

## 10. P01 修订（2026-12-27）：末帧显示时长读取（duration_time）

- **问题**：`extract_frame_pts()` 原只请求 ffprobe 帧字段 `pkt_duration_time`，而 ffprobe 9 返回的字段名是 `duration_time`；取不到值时末帧显示间隔退回中位数（33.33 ms）。当末帧真实显示时长长于中位数（VFR/低帧率尾帧）时，画面显示结束时间会被算短，漏报超长/尾差。
- **修订**：`probe_video_frames()` 同时请求 `duration_time,pkt_duration_time`；`extract_frame_pts()` 优先取 `duration_time`（>0），旧字段作兼容回退，都缺失才退回中位数。`analyze_frame_timing()` 与 `results` 的 `video` 新增 `last_frame_duration_ms`、`last_frame_duration_source`，并保留旧口径对照字段 `video_end_median_heuristic_s`、`video_end_heuristic_diff_ms`。**所有判定阈值与失败码均未放宽或改动。**
- **独立用例**：`cases/reg_vfr_long_last_frame.case.json` + `fixtures/vfr_long_last_frame.mp4`（由 `make_last_frame_fixture.py` 在 `vfr.mp4` 基底上做字节级 stts 修改：末帧 33.3 ms → 200 ms，同步 mdhd/tkhd/elst/mvhd/stco）。旧版把画面结束误算成 10.0 s，仅报 `VFR`；修订后报 `VFR + DURATION_MISMATCH + TAIL_MISMATCH`，`selftest.py` 24/24 案 + 3/3 守卫通过。
- **边界**：若 MP4 最后一帧 stts 时长本身写成 0（旧 Media3 InAppMuxer 默认 `INSERT_SHORT_FRAME`），ffprobe 会退回 `1/r_frame_rate`；工具无法从文件恢复真实末帧时长。P01 已在导出侧改为 `DUPLICATE_PREV_DURATION`，新成片 `stts` 末帧时长与前景间隔一致。
