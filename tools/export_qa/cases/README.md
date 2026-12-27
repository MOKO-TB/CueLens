# S02 export_qa 样例 case 清单

共 23 例：历史校准 7 例（只读引用仓库既有 v0.19.0 / v0.20.0 / v0.17.1 任务卡 07 样本与证据）+ 合成样例 16 例（`tools/export_qa/fixtures/`，由 `make_fixtures.py` 程序生成）。

> 历史媒体与新 APK 媒体分开统计：历史样本 `build.media_origin` 为 `historical_v0.19.0` / `historical_v0.20.0`；合成样例为 `synthetic_fixture_ffmpeg`；新 APK 生成媒体请用 `new_apk_<日期>` 并填新 APK 完整 SHA 与哈希，不要复用本清单的期望值。

| case_id | 类型 | 媒体（仓库相对路径） | 期望判定 | 期望失败/人工/跳过码 | 说明 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `hist_v019_main_10s` | 历史校准 | `deliverables/CueLens_v0.19.0/samples/v0.19.0_07_原声换画面_10s主样本.mp4` | PASS | - | 原时间窗 3–5 s；v0.17.1 任务卡 07 的 10 s 主片与参考 WAV 仅作只读参考，不覆盖。 |
| `hist_v019_double_1x` | 历史校准 | `deliverables/CueLens_v0.19.0/samples/v0.19.0_07_原声换画面_10s_横版FIT加竖版CROP.mp4` | FAIL | FRAME_GAP | 既有核对文本写“视频帧数=300、橙色末=224（7.467s）共 105 帧、终点偏差 75 帧”；实测 298 帧/包，7.400 s 处 1 个 0.1 s 长帧（2 帧合并/缺失），画面与音频边界本身正确。 |
| `hist_v019_speed15` | 历史校准 | `deliverables/CueLens_v0.19.0/samples/v0.19.0_07_主片变速1.5x_双换画面.mp4` | PASS | - | 实际为 45/30 fps 混合的 VFR（264 帧，中位帧间隔 22.22 ms）；README 写“300 帧 @45 fps”、既有核对文本写“frames 300 / expected 60-99 (40 帧) / 120-149 (30 帧)”均与媒体不符。变速位置按逐帧 PTS 与源时间 ÷ 1.5 校验：2.000–3.333 s 与 4.000–5.000 s。 |
| `hist_v020_double_1x` | 历史校准 | `deliverables/CueLens_v0.20.0/samples/v0.20.0_07_原声换画面_10s_横版FIT加竖版CROP.mp4` | FAIL | FRAME_GAP | 与 v0.19.0 双换画面样本流结构一致（298 帧，7.400 s 处 0.1 s 长帧）但文件 SHA-256 不同；v0.20.0 既有核对文本同样写“视频帧数=300 / 洋红 180–224（45 帧）”。 |
| `hist_v019_partial_259f` | 历史校准 | `deliverables/CueLens_v0.19.0/evidence/07首次导出失败_部分文件_259帧.mp4` | FAIL | TRUNCATED, TAIL_MISMATCH | 历史证据只读引用。logcat 摘录写“1,380,391 B / 259 帧 / 9.079 s”；9.079 s 是容器/音频时长（音频流 9.079 s），画面实际 259 帧 × 1/30 = 8.633 s，音频比画面长 0.469 s，且项目 3 时间线为 18.0 s，未见设计尾音声明。 |
| `hist_v020_partial_256f` | 历史校准 | `deliverables/CueLens_v0.20.0/evidence/07混合分辨率3段导出失败_部分文件_v0.20.0.mp4` | FAIL | TRUNCATED, TAIL_MISMATCH, FRAME_GAP | 历史证据只读引用。README 写 1,422,930 B / 9.055771 s；画面实际 8.600 s（256 帧，7.400 s 处另有 0.1 s 长帧），音频 9.056 s，尾差约 0.456 s，未见设计尾音声明。 |
| `hist_v019_core_vfr` | 历史校准 | `deliverables/CueLens_v0.19.0/samples/v0.19.0_核心回归_项目2五镜导出.mp4` | FAIL | VFR, TAIL_MISMATCH | 屏幕录制/未标记媒体，不做纯色画面边界与遮罩自动判定；仅做流结构、逐帧 PTS、VFR 与尾长差检查。README 称其与项目 2 的 6.7 s 时间线对应，实测画面流 5.773 s（138 帧，r_frame_rate=120/1，平均约 24 fps，3.0 s 后帧间隔 57–75 ms），音频 6.63 s。 |
| `syn_normal` | 合成样例 | `tools/export_qa/fixtures/normal.mp4` | PASS | - | 合成正常正例：期望窗 3.000–5.000 s；2 kHz 提示音偏移 0–2 ms；1000 Hz 泄漏 0；棋盘格遮罩存在。 |
| `syn_double_1x` | 合成样例 | `tools/export_qa/fixtures/double_1x.mp4` | PASS | - | 合成双换画面正例：两个期望窗均 0 帧偏差；1000/1500 Hz 特征音均未泄漏；三处遮罩存在。 |
| `syn_vshift` | 合成样例 | `tools/export_qa/fixtures/vshift.mp4` | FAIL | VIDEO_BOUNDARY | 画面整体后移 0.5 s（15 帧），音频未动；应报 VIDEO_BOUNDARY，起点 +500 ms、终点 +500 ms。 |
| `syn_audio_shift` | 合成样例 | `tools/export_qa/fixtures/audio_shift.mp4` | FAIL | AUDIO_BEEP_OFFSET, AUDIO_BEEP_DRIFT, AUDIO_CORR_DRIFT | 音频延迟 150 ms：2 kHz 提示音偏移 +150 ms 超过 80 ms 参考阈值与 33.3 ms 漂移容差；互相关延迟 150 ms 漂移超限；画面边界不变。 |
| `syn_supp_mixed` | 合成样例 | `tools/export_qa/fixtures/supp_mixed.mp4` | FAIL | SUPPLEMENT_AUDIO_LEAK | 3–5 s 混入补充片 1000 Hz 特征音（幅度 0.04375）；输出窗实测约 0.031，远高于阈值 0.004375；画面与提示音偏移正常。 |
| `syn_truncated` | 合成样例 | `tools/export_qa/fixtures/truncated.mp4` | FAIL | TRUNCATED | 音视频同时截断到 7.0 s；3–5 s 补充窗仍正确，音频提示音 1–6 可测、7–9 超出媒体范围；应报 TRUNCATED。 |
| `syn_tail_mismatch` | 合成样例 | `tools/export_qa/fixtures/tail_mismatch.mp4` | FAIL | TRUNCATED, TAIL_MISMATCH | 画面 7.0 s、音频 10.0 s：音频比画面长 3.0 s，case 未声明 designed_tail_audio；应同时报 TRUNCATED 与 TAIL_MISMATCH。 |
| `syn_vfr` | 合成样例 | `tools/export_qa/fixtures/vfr.mp4` | FAIL | VFR | select 丢帧 + -fps_mode vfr：267 帧，33/266 个间隔异常（12.4%），中位 33.33 ms；边界仍按 PTS 校验通过（3.0/5.0 s），应报 VFR。 |
| `syn_no_audio` | 合成样例 | `tools/export_qa/fixtures/no_audio.mp4` | FAIL | NO_AUDIO_STREAM | 仅移除音轨，画面与遮罩不变；应报 NO_AUDIO_STREAM，不得因画面正常而通过。 |
| `syn_start_ok` | 合成样例 | `tools/export_qa/fixtures/start_ok.mp4` | PASS | - | 扫掠条反推源时间应接近 0.5 s 起点（平均绝对残差 < 50 ms）；期望窗内不得出现灰色前标记或蓝色后标记；1200 Hz 特征音不得泄漏。 |
| `syn_start_double` | 合成样例 | `tools/export_qa/fixtures/start_double.mp4` | FAIL | VIDEO_BOUNDARY, TIMECODE_MISMATCH, START_MARKER_VIOLATION | 补充片源偏移 +0.5 s：3.0–4.5 s 为 teal、4.5–5.0 s 为 post_marker；应报边界终点 -500 ms、时间码残差约 +500 ms、期望窗内出现后标记。 |
| `syn_start_ignored` | 合成样例 | `tools/export_qa/fixtures/start_ignored.mp4` | FAIL | VIDEO_BOUNDARY, TIMECODE_MISMATCH, START_MARKER_VIOLATION | 补充片源偏移 -0.5 s：3.0–3.5 s 为 pre_marker、3.5–5.0 s 为 teal；应报边界起点 +500 ms、时间码残差约 -500 ms、期望窗内出现前标记。 |
| `syn_trim_1s` | 合成样例 | `tools/export_qa/fixtures/trim_1s.mp4` | PASS | - | 验证 trim.source_start_s=1.0 的映射：事件源窗 4.0–6.0 s → 输出 3.0–5.0 s；2 kHz 源提示音 2–8 s → 输出 1–7 s；参考窗按源 1.5–3.3 / 4.05–5.95 / 6.5–8.5 s 对齐。 |
| `syn_manual_unmarked` | 合成样例 | `tools/export_qa/fixtures/manual_unmarked.mp4` | MANUAL_REQUIRED | EVENT_MANUAL, MASK_MANUAL | content_kind=unmarked_footage：即使 2 kHz 提示音、时长、VFR 等结构/音频项通过，画面事件与遮罩仍必须人工核验，整体判 MANUAL_REQUIRED（退出码 2），不得宣称 PASS。 |
| `syn_missing_media` | 合成样例 | `tools/export_qa/fixtures/does_not_exist.mp4` | SKIP | INPUT_MISSING | 媒体文件不存在，工具应在预检阶段标记 SKIP（退出码 3）。 |
| `syn_corrupt` | 合成样例 | `tools/export_qa/fixtures/corrupt_not_a_video.mp4` | SKIP | PROBE_FAILED | 损坏文件（非视频字节），ffprobe 失败后标记 SKIP（退出码 3）。 |

## 期望与判定说明

- `hist_v019_main_10s`：10 s 主样本，3–5 s 横版 FIT；300 帧 CFR；边界 0 帧偏差；2 kHz 提示音 46–48 ms；互相关 0.99859 / 46.44 ms；1000 Hz 未泄漏；三处（mainmask、suppmask）遮罩存在且不串片段 → PASS。
- `hist_v019_double_1x`、`hist_v020_double_1x`：双换画面边界与音频均正确，但实测 298 帧、7.400 s 处 1 个 0.1 s 长帧（估计缺 2 帧）→ 仅 `FRAME_GAP` 失败；旧文本“300 帧 / 洋红 180–224（45 帧）”来自默认 CFR 补帧解码。
- `hist_v019_speed15`：45/30 fps 混合 VFR（264 帧，中位 22.22 ms），case 声明 `vfr_allowed`；源 3–5 s → 输出 2.000–3.333 s（-0.33 ms），源 6–7.5 s → 输出 3.9997–4.9997 s（-0.33 ms）；提示音 46.0–62.0 ms（最大漂移 +15.5 ms ≤ 22.2 ms）；互相关因 speed≠1 记 `CORR_SPEED_NOT_1` → PASS（含备注 `VFR_ALLOWED`）。
- `hist_v019_partial_259f`：画面 259 帧 / 8.633 s、音频 9.102 s、期望 18.0 s → `TRUNCATED` + `TAIL_MISMATCH`。
- `hist_v020_partial_256f`：画面 256 帧 / 8.600 s（7.400 s 处 0.1 s 长帧）、音频 9.079 s、期望 18.0 s → `TRUNCATED` + `TAIL_MISMATCH` + `FRAME_GAP`。
- `hist_v019_core_vfr`：未标记屏幕录制型媒体（138 帧，r=120/1，平均 23.7 fps，画面 5.807 s / 音频 6.656 s）→ `VFR` + `TAIL_MISMATCH`；不做纯色边界/遮罩判定。
- 合成正例：`syn_normal`、`syn_double_1x`、`syn_start_ok`、`syn_trim_1s` → PASS。
- 合成负例：`syn_vshift`（画面后移 0.5 s → `VIDEO_BOUNDARY`）、`syn_audio_shift`（音频 +150 ms → `AUDIO_BEEP_OFFSET` + `AUDIO_BEEP_DRIFT` + `AUDIO_CORR_DRIFT`）、`syn_supp_mixed`（1000 Hz 泄漏 → `SUPPLEMENT_AUDIO_LEAK`）、`syn_truncated`（`TRUNCATED`）、`syn_tail_mismatch`（`TRUNCATED` + `TAIL_MISMATCH`）、`syn_vfr`（每 9 帧丢 1 帧 → `VFR`）、`syn_no_audio`（`NO_AUDIO_STREAM`）、`syn_start_double` / `syn_start_ignored`（`VIDEO_BOUNDARY` + `TIMECODE_MISMATCH` + `START_MARKER_VIOLATION`）。
- 守卫：`syn_manual_unmarked` → `MANUAL_REQUIRED`（`EVENT_MANUAL` + `MASK_MANUAL`）；`syn_missing_media` → `SKIP(INPUT_MISSING)`；`syn_corrupt` → `SKIP(PROBE_FAILED)`。

生成/更新：`python tools/export_qa/make_fixtures.py`（重新生成 fixtures 后请同步核对 SHA-256；本清单由 `cases/*.case.json` 汇总）。
