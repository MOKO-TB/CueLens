# 端侧叙事小模型卡（可选资产模板，不随 APK 分发）

## 模型

| 项 | Qwen2.5-0.5B-Instruct · Q4_K_M | Qwen2.5-1.5B-Instruct · Q4_K_M |
|---|---|---|
| 上游仓库 | `Qwen/Qwen2.5-0.5B-Instruct-GGUF` | `Qwen/Qwen2.5-1.5B-Instruct-GGUF` |
| 参数量 | 0.49B | 1.54B |
| 量化 | GGUF Q4_K_M | GGUF Q4_K_M |
| 文件 | `qwen2.5-0.5b-instruct-q4_k_m.gguf` | `qwen2.5-1.5b-instruct-q4_k_m.gguf` |
| 字节数 | 491,400,032 | 1,117,320,736 |
| SHA-256 | `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db` | `6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e` |
| 许可 | Apache-2.0（协议全文见 `LICENSE_Apache-2.0.txt`，上游仓库 `LICENSE` 同文） | Apache-2.0 |
| 建议可用内存 | ≥ 1.5GB | ≥ 3GB |
| 建议可用存储 | ≥ 562MB | ≥ 1070MB |

## 用途与边界

- 用于**可选的端侧离线叙事规划**：根据素材元数据与真实口述生成「分镜/叙事方案 + 口播要点 + 字幕文案」的严格 JSON（协议 `edge-narrative-v1`）。
- **本 APK 未集成端侧 GGUF 推理运行时**：模型文件不会被加载执行；不下载模型也能正常使用离线规则编排。
- 桌面端（llama.cpp b13526，win-cpu-x64，CPU 4 线程、上下文 2048、最大生成 768 tokens、temperature=0 / top-k=1 / seed=42）实测：
  - Qwen2.5-0.5B：峰值工作集 548–560MiB，3 个样例 9.7–14.0 秒/次（40–54 tok/s）；6 条输出（raw + JSON Schema 约束解码）均未通过严格协议，全部回退规则。
  - Qwen2.5-1.5B：峰值工作集 1740–1760MiB，3 个样例 23.1–32.0 秒/次（16–22 tok/s）；6 条输出（raw 3 + JSON Schema 3）全部通过严格协议。
  - **以上为桌面 x86 CPU 数据，不是手机实测**；手机端耗时与内存尚未测量，不能当作端侧性能承诺。
- 模型为公开第三方开源权重（Qwen 官方，Apache-2.0），非本项目训练；再分发须保留 Apache-2.0 许可与版权声明。

## 评测与证据

- `tools/edge_narrative/artifacts/desktop_eval/summary.md`：逐条时延、内存、协议校验结果。
- `tools/edge_narrative/artifacts/desktop_eval/evaluation_report.json`：机器可读汇总。
- `tools/edge_narrative/artifacts/desktop_eval/raw_outputs.json`：12 条真实原始输出与推理栈参数。
- `tools/edge_narrative/artifacts/probe/environment_probe.json`：网络、许可、Android 工具链与离线缓存探测记录。
