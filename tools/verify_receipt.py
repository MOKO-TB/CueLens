#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
CueLens 创作回执桌面离线验签脚本（脱离应用校验，不联网、不上传任何内容）。

用法：
    python tools/verify_receipt.py <回执.json> [--hash-only]

校验三层：
  1. 内容哈希：content 对象按键名 UTF-16 码元升序、无多余空白序列化为规范 JSON（UTF-8），
     SHA-256 应等于外层 contentHash；外层 receiptNo / generatedAt 应与 content 内一致；
  2. 数字签名（schemaVersion 2 且 signature.signed=true）：按
     "cuelens.receipt.sig.v1\\n<receiptNo>\\n<contentHash>" 构造 UTF-8 签名原文，
     用 signature.publicKeySpki（X.509 SubjectPublicKeyInfo，Base64）还原 EC P-256 公钥，
     以 SHA256withECDSA 验证 signature.signature（ASN.1 DER，Base64）；
  3. 公钥指纹：SHA-256(公钥 SPKI DER) 应等于 signature.publicKeyFingerprint。

兼容：schemaVersion 1 的旧版回执无签名字段，仅校验内容哈希；signed=false 的回执
如实展示未签名原因，同样只校验内容哈希。

依赖：
  - 内容哈希校验仅需 Python 3.8+ 标准库；
  - 签名 / 指纹校验需要可选的 `cryptography` 包（pip install cryptography）。
    未安装时自动降级为「仅内容哈希」模式并明确提示（退出码 2）；--hash-only 强制该模式。

退出码：0 = 全部适用校验通过；1 = 任一校验失败；2 = 内容哈希通过但签名校验被跳过。
"""

import argparse
import base64
import hashlib
import json
import sys

SCHEMA = "cuelens.creation-receipt"
SUPPORTED_VERSIONS = (1, 2)
PAYLOAD_SPEC_VERSION = "cuelens.receipt.sig.v1"
ALGORITHM = "SHA256withECDSA"
CURVE_NAME = "secp256r1"


def canonical_json(value):
    """与 App 内 CreationReceiptCanonicalJson.canonical 同口径：
    键名按 UTF-16 码元升序、无多余空白、非 ASCII 原样输出（UTF-8）。"""
    if isinstance(value, dict):
        items = sorted(value.items(), key=lambda kv: kv[0].encode("utf-16-be"))
        return "{" + ",".join(
            json.dumps(k, ensure_ascii=False) + ":" + canonical_json(v) for k, v in items
        ) + "}"
    if isinstance(value, list):
        return "[" + ",".join(canonical_json(v) for v in value) + "]"
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description="CueLens 创作回执离线验签（内容哈希 + 数字签名 + 公钥指纹）")
    parser.add_argument("receipt", help="回执 JSON 文件路径")
    parser.add_argument("--hash-only", action="store_true", help="仅校验内容哈希，跳过签名 / 指纹")
    args = parser.parse_args()

    try:
        with open(args.receipt, "r", encoding="utf-8") as f:
            root = json.load(f)
    except (OSError, json.JSONDecodeError) as e:
        print(f"[失败] 无法读取 / 解析回执 JSON：{e}")
        return 1
    if not isinstance(root, dict):
        print("[失败] 回执不是 JSON 对象")
        return 1

    errors = []
    notes = []

    def check(ok, label, detail=""):
        mark = "通过" if ok else "失败"
        print(f"[{mark}] {label}" + (f"：{detail}" if detail else ""))
        if not ok:
            errors.append(label)

    check(root.get("schema") == SCHEMA, "schema", str(root.get("schema")))
    version = root.get("schemaVersion")
    check(version in SUPPORTED_VERSIONS, "schemaVersion 受支持", str(version))
    check(root.get("hashAlgorithm") == "SHA-256", "hashAlgorithm", str(root.get("hashAlgorithm")))

    content = root.get("content")
    if not isinstance(content, dict):
        print("[失败] 缺少 content 对象")
        return 1

    declared_hash = str(root.get("contentHash", ""))
    computed_hash = sha256_hex(canonical_json(content).encode("utf-8"))
    check(declared_hash == computed_hash, "内容哈希（content 规范 JSON 的 SHA-256）",
          f"声明 {declared_hash or '（空）'} / 重算 {computed_hash}")
    check(str(root.get("receiptNo", "")) == str(content.get("receiptNo", "")) and root.get("receiptNo"),
          "外层 receiptNo 与 content.receiptNo 一致", str(root.get("receiptNo", "")))
    check(str(root.get("generatedAt", "")) == str(content.get("generatedAt", "")) and root.get("generatedAt"),
          "外层 generatedAt 与 content.generatedAt 一致", str(root.get("generatedAt", "")))

    signature = root.get("signature")
    if not isinstance(signature, dict):
        if version == 1:
            notes.append("旧版回执（schemaVersion 1）：无数字签名字段，仅校验内容哈希。")
        else:
            notes.append("回执缺少 signature 字段：按未签名处理，仅校验内容哈希。")
        return finish(errors, notes)

    if not signature.get("signed", False):
        reason = signature.get("unsignedReason") or "回执未提供未签名原因"
        notes.append(f"回执明确标注未签名：{reason}（仅校验内容哈希）。")
        print(f"[说明] 未签名：{reason}")
        return finish(errors, notes)

    if args.hash_only:
        notes.append("--hash-only：已跳过签名 / 指纹校验。")
        print("[跳过] 签名 / 指纹校验（--hash-only）")
        return finish(errors, notes, skipped=True)

    try:
        from cryptography.exceptions import InvalidSignature
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec
    except ImportError:
        notes.append("未安装 cryptography 包：签名 / 指纹校验被跳过（pip install cryptography 后重试）。")
        print("[跳过] 签名 / 指纹校验：缺少可选依赖 cryptography（pip install cryptography）")
        return finish(errors, notes, skipped=True)

    check(signature.get("algorithm") == ALGORITHM, "签名算法", str(signature.get("algorithm")))
    check(signature.get("curve") == CURVE_NAME, "签名曲线", str(signature.get("curve")))

    spki_b64 = str(signature.get("publicKeySpki", ""))
    sig_b64 = str(signature.get("signature", ""))
    declared_fp = str(signature.get("publicKeyFingerprint", "")).lower()
    if not spki_b64 or not sig_b64:
        print("[失败] 签名字段不完整：缺少签名值或公钥")
        errors.append("签名字段不完整")
        return finish(errors, notes)

    try:
        spki_der = base64.b64decode(spki_b64, validate=True)
    except Exception:
        print("[失败] 公钥不是合法的 Base64（X.509 SubjectPublicKeyInfo）")
        errors.append("公钥 Base64 非法")
        return finish(errors, notes)

    computed_fp = sha256_hex(spki_der)
    check(computed_fp == declared_fp, "公钥指纹（SHA-256(SPKI DER)）",
          f"声明 {declared_fp or '（空）'} / 重算 {computed_fp}")

    payload = f"{PAYLOAD_SPEC_VERSION}\n{root.get('receiptNo', '')}\n{declared_hash}".encode("utf-8")
    try:
        public_key = serialization.load_der_public_key(spki_der)
        if not isinstance(public_key, ec.EllipticCurvePublicKey) or public_key.curve.name != CURVE_NAME:
            raise ValueError("公钥不是 EC P-256（secp256r1）")
        public_key.verify(base64.b64decode(sig_b64, validate=True), payload, ec.ECDSA(hashes.SHA256()))
        check(True, "数字签名（SHA256withECDSA / DER）", "签名与「回执编号 + contentHash」原文匹配")
    except InvalidSignature:
        check(False, "数字签名（SHA256withECDSA / DER）", "签名值与签名原文不匹配（内容或签名可能被篡改）")
    except Exception as e:
        check(False, "数字签名（SHA256withECDSA / DER）", f"无法验证：{e}")

    if errors and declared_hash != computed_hash:
        notes.append("内容哈希未通过：即使签名对声明的 contentHash 有效，也不能证明当前 content 未被篡改。")
    notes.append("签名证明持有该本机密钥者认可此内容摘要；公钥为本机自签（无第三方 CA 背书），签名时间非可信时间戳。")
    return finish(errors, notes)


def finish(errors, notes, skipped=False) -> int:
    for note in notes:
        print(f"[说明] {note}")
    if errors:
        print(f"\n结论：校验失败（{len(errors)} 项未通过）。")
        return 1
    if skipped:
        print("\n结论：内容哈希通过；签名 / 指纹校验被跳过。")
        return 2
    print("\n结论：全部适用校验通过。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
