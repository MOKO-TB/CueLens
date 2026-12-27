# CueLens 创作回执桌面离线验签说明

`tools/verify_receipt.py` 用于**脱离 CueLens 应用**校验「可验证创作回执 / 成片数据护照」JSON，全程离线、不上传任何内容。

## 用法

```bash
# 完整校验（内容哈希 + 数字签名 + 公钥指纹）
python tools/verify_receipt.py cuelens_receipt_CLR-XXXXXXXX-XXXXXXXXXXXX_XXXXXXXX_XXXXXX.json

# 仅校验内容哈希（无需任何第三方包）
python tools/verify_receipt.py 回执.json --hash-only
```

- 内容哈希校验仅需 **Python 3.8+ 标准库**；
- 签名 / 指纹校验需要可选的 [`cryptography`](https://pypi.org/project/cryptography/) 包：`pip install cryptography`。
  未安装时脚本自动降级为「仅内容哈希」模式并明确提示（退出码 2），不会误报「验签通过」。
- 退出码：`0` = 全部适用校验通过；`1` = 任一校验失败；`2` = 内容哈希通过但签名校验被跳过。

## 校验规则（与应用内 `ReceiptSignatureVerifier` 同口径）

1. **内容哈希**：取 `content` 对象，按键名 **UTF-16 码元升序**、无多余空白序列化为规范 JSON（UTF-8，非 ASCII 原样输出），计算 SHA-256，应等于外层 `contentHash`；外层 `receiptNo` / `generatedAt` 必须与 `content` 内同名字段一致。
2. **数字签名**（`signature.signed=true`）：签名原文为
   `cuelens.receipt.sig.v1\n<receiptNo>\n<contentHash>`（UTF-8 字节，`\n` 为换行符）；
   用 `signature.publicKeySpki`（X.509 SubjectPublicKeyInfo，Base64 解码）还原 EC P-256（secp256r1）公钥，以 `SHA256withECDSA` 验证 `signature.signature`（ASN.1 DER，Base64）。
3. **公钥指纹**：`SHA-256(公钥 SPKI DER)` 的 64 位小写十六进制应等于 `signature.publicKeyFingerprint`。

## 兼容与边界

- **旧版回执**（schemaVersion 1，无 `signature` 字段）：仅校验内容哈希，脚本如实标注「旧版回执」。
- **未签名回执**（`signed=false`，如设备 Keystore 不可用时的安全降级）：仅校验内容哈希，并展示 `unsignedReason`。
- 签名密钥由设备 **Android Keystore** 生成管理（ECDSA P-256，硬件支持时优先 StrongBox/TEE），私钥永不出 Keystore；回执只含公钥与指纹，不含私钥、本机路径、账号或设备标识。
- 公钥为**本机自签**（无第三方 CA 背书）：验签通过证明「持有该本机密钥者认可此内容摘要」，不证明现实身份；签名时间取自本机时钟，**非可信时间戳**。
- 同一设备重装应用 / 清除 Keystore 后密钥会更换（公钥指纹变化）；旧回执仍可用其自带公钥离线验签。

## 与应用内验签的关系

应用内「可验证创作回执」弹窗的**「验签」页签**提供同样的三层校验（粘贴 JSON 即可，兼容旧版）；本脚本适合在桌面归档、第三方存证或纠纷核验场景使用。两者共享同一规范序列化与签名原文定义，结论一致。
