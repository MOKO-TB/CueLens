# 端侧小模型离线叙事规划 · 桌面端可行性实测汇总

- 协议/提示词版本：`edge-narrative-v1`
- 推理栈：llama.cpp b13526 llama-completion.exe (win-cpu-x64, CPU only, ChatML, -no-cnv, temp=0, top-k=1, seed=42)；线程 4，上下文 2048，最大生成 768 tokens，temperature=0、top-k=1、seed=42
- 硬件：桌面 x86 CPU（AMD Ryzen 9 8945HX，仅用 4 线程；32GB 内存）；**非手机实测**，不能当作端侧耗时/内存承诺

| 模型 | 解码模式 | 有效/总数 | 墙钟时延 中位（最小–最大） | 峰值工作集 中位 | 生成速度 中位 | 未通过原因码 |
|---|---|---|---|---|---|---|
| qwen2.5-0.5b-instruct-q4_k_m | raw | 0/3 | 12776 ms（11164–13992 ms） | 549 MiB | 47.5 tok/s | SUMMARY_INVALID、SUMMARY_INVALID、SHOT_TYPE_INVALID |
| qwen2.5-0.5b-instruct-q4_k_m | json_schema | 0/3 | 11112 ms（9700–12428 ms） | 549 MiB | 51.6 tok/s | SUMMARY_INVALID、VOICEOVER_INVALID、ITEM_INVALID |
| qwen2.5-1.5b-instruct-q4_k_m | raw | 3/3 | 24813 ms（24617–29716 ms） | 1740 MiB | 20.8 tok/s | — |
| qwen2.5-1.5b-instruct-q4_k_m | json_schema | 3/3 | 24312 ms（23140–31968 ms） | 1741 MiB | 21.1 tok/s | — |

## 逐条结果

| 模型 | 样例 | 模式 | 墙钟时延(ms) | 生成 tokens | 峰值工作集(MiB) | 协议校验 | 说明 |
|---|---|---|---|---|---|---|---|
| Qwen2.5-0.5B-Instruct Q4_K_M | demo_cafe_guide | raw | 13992 | 447 | 549 | ❌ SUMMARY_INVALID | summary 长度 105 不在 6–60 范围：街角咖啡探店｜意图：用 5 个镜头记录一次虚构的街角咖啡探店，体验离线编排、事实核对与导出。｜风格：种草攻略（GUIDE：节奏利 |
| Qwen2.5-0.5B-Instruct Q4_K_M | demo_cafe_guide | json_schema | 12428 | 461 | 549 | ❌ SUMMARY_INVALID | summary 长度 105 不在 6–60 范围：街角咖啡探店｜意图：用 5 个镜头记录一次虚构的街角咖啡探店，体验离线编排、事实核对与导出。｜风格：种草攻略（GUIDE：节奏利 |
| Qwen2.5-0.5B-Instruct Q4_K_M | campus_diary | raw | 11164 | 391 | 548 | ❌ SUMMARY_INVALID | summary 长度 68 不在 6–60 范围：社团招新演出的高光时刻：操场边的舞台刚搭好，灯光还没亮。大家在后排调音，鼓手一直试节拍。正式开场那一刻有点紧张，但听到台下合唱就放 |
| Qwen2.5-0.5B-Instruct Q4_K_M | campus_diary | json_schema | 9700 | 345 | 560 | ❌ VOICEOVER_INVALID | voiceoverPoints 存在重复条目 |
| Qwen2.5-0.5B-Instruct Q4_K_M | travel_humor | raw | 12776 | 462 | 549 | ❌ SHOT_TYPE_INVALID | clipId=21 的 shotType 非法：远景/环境（只允许 6 种景别枚举名） |
| Qwen2.5-0.5B-Instruct Q4_K_M | travel_humor | json_schema | 11112 | 420 | 549 | ❌ ITEM_INVALID | clipId=22 的 role 长度 10 不在 1–6 范围：TRANSITION |
| Qwen2.5-1.5B-Instruct Q4_K_M | demo_cafe_guide | raw | 24813 | 391 | 1740 | ✅ 通过 | 街角咖啡探店攻略：体验离线编排与事实核对 |
| Qwen2.5-1.5B-Instruct Q4_K_M | demo_cafe_guide | json_schema | 24312 | 391 | 1741 | ✅ 通过 | 街角咖啡探店攻略：体验离线编排与事实核对 |
| Qwen2.5-1.5B-Instruct Q4_K_M | campus_diary | raw | 24617 | 426 | 1740 | ✅ 通过 | 记录校园音乐社团招新演出的高光与幕后准备，情绪日记风格，舒缓沉浸，优先稳定画面与个人内心感受。 |
| Qwen2.5-1.5B-Instruct Q4_K_M | campus_diary | json_schema | 23140 | 368 | 1760 | ✅ 通过 | 记录校园音乐社团招新演出的高光与幕后准备，情绪日记风格，舒缓沉浸，优先稳定画面与个人内心感受。 |
| Qwen2.5-1.5B-Instruct Q4_K_M | travel_humor | raw | 29716 | 391 | 1741 | ✅ 通过 | 周末古镇暴走，吐槽人多糖水值，下次工作日再来。 |
| Qwen2.5-1.5B-Instruct Q4_K_M | travel_humor | json_schema | 31968 | 390 | 1741 | ✅ 通过 | 周末古镇暴走，吐槽人多糖水值，下次工作日再来。 |
