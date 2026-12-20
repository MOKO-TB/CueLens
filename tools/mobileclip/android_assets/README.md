# 可选端侧资产包（默认不随 APK 分发）

本目录给出「如果要把 MobileCLIP-S0 真正放到 Android 设备上运行」时 `app/src/main/assets/edge_mobileclip/` 应包含的文件与装配方式。
当前仓库**未**把这些文件放进 APK，也**未**集成端侧 ONNX Runtime 推理（原因与证据见 `tools/mobileclip/README.md` 与交付说明）。

## 资产文件（放入 `app/src/main/assets/edge_mobileclip/`）
| 文件 | 来源 | 字节数 | SHA-256 |
|---|---|---|---|
| `manifest.json` | 本目录 | — | 见文件 |
| `vision_fp32.onnx` | `export_onnx.py`（官方 `mobileclip_s0.pt` 导出） | 45,559,645 | `833f13c0…b022` |
| `text_int8.onnx` | `quantize_onnx.py --mode dynamic --op-types MatMul Conv Gather` | 42,870,947 | `b311898b…1659e` |
| `tokenizer.json` | `Xenova/mobileclip_s0` | 2,224,081 | `72ed5c96…2b85` |
| `MODEL_CARD.md`、`LICENSE`（AMLR 原文） | `artifacts/model_cards/`、下载目录 | — | — |

## 还需要的一步：注入推理运行时
当前 `MobileClipAndroidLoader` 注入的是 `UnavailableMobileClipRunner`（如实标注未启用）。要让其生效，需要提供一个
`MobileClipModelRunner` 实现（在 Android 上加载两个 ONNX 并执行：

- `runVision(chw: FloatArray)`：输入 `pixel_values [1,3,256,256]` float32（NCHW，/255）→ 返回 `image_embeds [1,512]`；
- `runText(inputIds: IntArray)`：输入 `input_ids [1,77]` int64（BOS…EOS + pad 0）→ 返回 `text_embeds [1,512]`）。

可行路线（均需先解决离线构建 / 原生库冲突）：
1. 引入 `com.microsoft.onnxruntime:onnxruntime-android` 并处理与 `app/libs/sherpa-onnx-2.0.4.aar` 内 `libonnxruntime.so` 同名的冲突；
2. 或扩展纯 Kotlin `OnnxMiniRuntime` 覆盖 MobileCLIP 的 Transformer / 动态量化算子（工作量与性能风险较大）。

注入示例（伪代码）：
```kotlin
val runner = MyOnnxRunner(visionBytes = ..., textBytes = ...)
val backend = MobileClipAndroidLoader.load(context.assets, runner)
```
`indexClipIfActive` 会在后台为视频抽 3 个关键帧 → 预处理 → 视觉编码 → 归一化均值池化 → 写入
`filesDir/edge_semantic/semantic_embeddings.tsv`；相册页随后自动以 512 维向量「以文搜画 / 找相似画面」。
