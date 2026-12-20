# -*- coding: utf-8 -*-
"""端侧小模型离线叙事规划 · 提示词与评测样例（桌面评测脚本与 Android 端保持同一协议）。

协议版本：edge-narrative-v1
注意：本文件只用于桌面端可行性实测（llama.cpp + GGUF），Android 端 Kotlin 实现为独立实现，
两者通过 tools/edge_narrative/artifacts/desktop_eval/raw_outputs.json 的真实输出对拍。
"""
from __future__ import annotations

PROMPT_VERSION = "edge-narrative-v1"

SHOT_TYPE_LABELS = {
    "WIDE": "远景/环境",
    "MEDIUM": "中景/主体",
    "CLOSE_UP": "特写/细节",
    "INTERACTION": "人物互动",
    "TRANSITION": "转场镜头",
    "TALKING": "现场口述",
}

STYLE_LABELS = {
    "GUIDE": ("种草攻略", "节奏利落，突出门头、特写与价格/地点真实信息"),
    "DIARY": ("情绪日记", "舒缓沉浸，优先高曝光稳定画面与个人内心感受"),
    "HUMOR": ("搞笑吐槽", "高能开场，优先保留真实吐槽与反转对比镜头"),
}

BGM_LABELS = {
    "NONE": "无配乐",
    "CAFE_LOFI": "探店 Lo-Fi",
    "CITY_CHILL": "城市 Chill",
    "CAMPUS_UPBEAT": "校园 Upbeat",
}

SYSTEM_PROMPT = """你是 CueLens 的端侧短视频叙事规划助手。请根据输入的素材元数据与真实口述场记，为离线剪辑输出叙事方案、分镜、口播要点与字幕文案。
只输出一个严格 JSON 对象：不要 Markdown 代码块、不要注释、不要解释或多余文字。
规则：
1. storyboard 必须按建议的叙事顺序覆盖输入中的每个 clipId 恰好一次；clipId 只能取输入给出的值。
2. 严禁编造输入中未出现的价格、数字、店名、地点或评价；subtitle 与 voiceoverPoints 只能改写素材中的真实口述、字幕草稿与项目意图，信息不足时用不含数字的概括表达。
3. subtitle 是该镜头的字幕文案：有口述的镜头必须基于口述或字幕草稿改写为一句 6-24 个字；无口述镜头可写不虚构事实的画面描述，没有把握时直接写空字符串 ""（不要写「无」「暂无」）；不含换行、引号、话题标签或表情。
4. voiceoverPoints 是 2-5 条口播要点，每条 6-24 个字，用自己的话按叙事顺序概括要讲的内容，不要整句照抄口述原文；不足 2 条时结合项目意图补足，不要重复。
5. role 用 2-4 个字标注该镜头的叙事角色，如：开场、环境、细节、口播、亮点、过渡、收尾；included=false 的镜头 role 写「备用」、purpose 写「本轮不保留」（不要写「无」）。
6. shotType 只能是 WIDE、MEDIUM、CLOSE_UP、INTERACTION、TRANSITION、TALKING 之一；purpose 用 6-24 个字说明该镜头的叙事作用。
7. included 表示是否保留该镜头：默认 true；只有「低质=是且口述=无」的镜头才可设为 false（至多 1 个），其余一律 true，且至少保留 1 个镜头。
8. summary 用 10-40 个字概括整体叙事思路，不要照抄项目信息行。
9. voiceoverPoints 必须放在顶层对象（与 summary、storyboard 同级），不要放进 storyboard 的元素里；每个 storyboard 元素只含 clipId、included、role、shotType、purpose、subtitle 六个字段。"""

JSON_SCHEMA = {
    "type": "object",
    "properties": {
        "summary": {"type": "string"},
        "storyboard": {
            "type": "array",
            "minItems": 1,
            "maxItems": 8,
            "items": {
                "type": "object",
                "properties": {
                    "clipId": {"type": "integer"},
                    "included": {"type": "boolean"},
                    "role": {"type": "string"},
                    "shotType": {"type": "string", "enum": list(SHOT_TYPE_LABELS.keys())},
                    "purpose": {"type": "string"},
                    "subtitle": {"type": "string"},
                },
                "required": ["clipId", "included", "role", "shotType", "purpose", "subtitle"],
                "additionalProperties": False,
            },
        },
        "voiceoverPoints": {
            "type": "array",
            "minItems": 2,
            "maxItems": 5,
            "items": {"type": "string"},
        },
    },
    "required": ["summary", "storyboard", "voiceoverPoints"],
    "additionalProperties": False,
}


def _clean(text: str, limit: int = 80) -> str:
    s = " ".join((text or "").split())
    return s if len(s) <= limit else s[:limit] + "…"


def build_user_prompt(case: dict) -> str:
    """与 Kotlin EdgeNarrativePromptBuilder.buildUserPrompt 保持逐字一致。"""
    style_name, style_desc = STYLE_LABELS[case["style"]]
    target = case.get("targetDurationSec") or 0
    target_label = f"{target}秒" if target > 0 else "自动"
    instruction = _clean(case.get("editInstruction", ""), 60) or "（无，按一键精剪）"
    clips = sorted(case["clips"], key=lambda c: c["order"])
    lines = []
    lines.append(
        f"【项目】标题：{_clean(case['title'], 30)}｜意图：{_clean(case['userIntent'], 80)}｜"
        f"风格：{style_name}（{case['style']}：{style_desc}）｜目标时长：{target_label}｜配乐：{BGM_LABELS[case['bgm']]}"
    )
    lines.append(f"【本轮指令】{instruction}")
    lines.append(f"【素材】（共 {len(clips)} 段，按拍摄顺序；“无”表示未提供）")
    for c in clips:
        shot = c["shotType"]
        shot_label = SHOT_TYPE_LABELS.get(shot, shot)
        low = "是" if c.get("lowQuality") else "否"
        lines.append(
            f"- clipId={c['clipId']}｜序={c['order']}｜景别={shot}（{shot_label}）｜时长={c['durationMs']}ms｜"
            f"画质={c['qualityScore']}｜低质={low}｜地点={_clean(c.get('locationHint', ''), 20) or '无'}｜"
            f"口述={_clean(c.get('voiceNote', ''), 80) or '无'}｜字幕草稿={_clean(c.get('subtitleDraft', ''), 40) or '无'}"
        )
    facts = case.get("facts") or []
    if facts:
        fact_text = "；".join(
            f"{f['categoryLabel']} {f['value']}（clipId={f['clipId']}）" for f in facts
        )
        lines.append(f"【已抽取事实】{fact_text}")
    lines.append(
        '【输出格式】只输出一个 JSON 对象，顶层字段为 summary（10-40 字字符串）、storyboard（数组，每段一个元素，含 clipId 整数、included 布尔（默认 true）、role 2-4 字字符串、shotType 六选一枚举、purpose 6-24 字字符串、subtitle 6-24 字字符串（无口述可留空 ""））、voiceoverPoints（2-5 条 6-24 字字符串的数组）。不要输出 Markdown、解释或占位符。'
    )
    lines.append("请直接输出最终 JSON：")
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# 三个贴近真实使用的评测样例（数据与 DemoProjectFactory / 常见校园、旅行场景一致，均为虚构）
# ---------------------------------------------------------------------------

CASES = [
    {
        "caseId": "demo_cafe_guide",
        "title": "街角咖啡探店",
        "userIntent": "用 5 个镜头记录一次虚构的街角咖啡探店，体验离线编排、事实核对与导出。",
        "style": "GUIDE",
        "bgm": "CAFE_LOFI",
        "targetDurationSec": 20,
        "editInstruction": "全套智能精剪与字幕包装",
        "clips": [
            {"clipId": 1, "order": 1, "shotType": "WIDE", "durationMs": 4000, "qualityScore": 88, "lowQuality": False,
             "voiceNote": "", "subtitleDraft": "", "locationHint": "虚构街角咖啡小店"},
            {"clipId": 2, "order": 2, "shotType": "TRANSITION", "durationMs": 4000, "qualityScore": 84, "lowQuality": False,
             "voiceNote": "", "subtitleDraft": "", "locationHint": ""},
            {"clipId": 3, "order": 3, "shotType": "MEDIUM", "durationMs": 4000, "qualityScore": 84, "lowQuality": False,
             "voiceNote": "桌面是暖色灯光，座位很安静。", "subtitleDraft": "桌面是暖色灯光，座位很安静。", "locationHint": ""},
            {"clipId": 4, "order": 4, "shotType": "CLOSE_UP", "durationMs": 4000, "qualityScore": 81, "lowQuality": False,
             "voiceNote": "咖啡拉花轮廓清楚，杯垫是米白色。", "subtitleDraft": "咖啡拉花轮廓清楚，杯垫是米白色。", "locationHint": ""},
            {"clipId": 5, "order": 5, "shotType": "TALKING", "durationMs": 4000, "qualityScore": 79, "lowQuality": False,
             "voiceNote": "这杯拿铁18元，奶泡比较细，窗边光线很舒服。", "subtitleDraft": "这杯拿铁18元，奶泡比较细，窗边光线很舒服。", "locationHint": ""},
        ],
        "facts": [
            {"categoryLabel": "地点/店名", "value": "虚构街角咖啡小店", "clipId": 1},
            {"categoryLabel": "价格/花费", "value": "18元", "clipId": 5},
        ],
    },
    {
        "caseId": "campus_diary",
        "title": "社团招新演出",
        "userIntent": "记录校园音乐社团招新演出的高光与幕后准备，做成情绪日记。",
        "style": "DIARY",
        "bgm": "CITY_CHILL",
        "targetDurationSec": 0,
        "editInstruction": "全套智能精剪与字幕包装",
        "clips": [
            {"clipId": 11, "order": 1, "shotType": "WIDE", "durationMs": 5200, "qualityScore": 90, "lowQuality": False,
             "voiceNote": "操场边的舞台刚搭好，灯光还没亮。", "subtitleDraft": "操场边的舞台刚搭好，灯光还没亮。", "locationHint": "学校操场"},
            {"clipId": 12, "order": 2, "shotType": "MEDIUM", "durationMs": 4800, "qualityScore": 83, "lowQuality": False,
             "voiceNote": "大家在后排调音，鼓手一直试节拍。", "subtitleDraft": "大家在后排调音，鼓手一直试节拍。", "locationHint": ""},
            {"clipId": 13, "order": 3, "shotType": "CLOSE_UP", "durationMs": 3600, "qualityScore": 35, "lowQuality": True,
             "voiceNote": "", "subtitleDraft": "", "locationHint": ""},
            {"clipId": 14, "order": 4, "shotType": "TALKING", "durationMs": 5600, "qualityScore": 82, "lowQuality": False,
             "voiceNote": "正式开场那一刻有点紧张，但听到台下合唱就放松了。", "subtitleDraft": "正式开场那一刻有点紧张，但听到台下合唱就放松了。", "locationHint": ""},
        ],
        "facts": [
            {"categoryLabel": "地点/店名", "value": "学校操场", "clipId": 11},
        ],
    },
    {
        "caseId": "travel_humor",
        "title": "周末古镇暴走",
        "userIntent": "用吐槽口吻记录周末古镇一日游，突出人多和意外惊喜。",
        "style": "HUMOR",
        "bgm": "CAMPUS_UPBEAT",
        "targetDurationSec": 15,
        "editInstruction": "压到15秒，保留口播吐槽，去掉第2段",
        "clips": [
            {"clipId": 21, "order": 1, "shotType": "WIDE", "durationMs": 4200, "qualityScore": 86, "lowQuality": False,
             "voiceNote": "周末的古镇人山人海，刚进门就被挤着往前走。", "subtitleDraft": "周末的古镇人山人海，刚进门就被挤着往前走。", "locationHint": "青石古镇"},
            {"clipId": 22, "order": 2, "shotType": "TRANSITION", "durationMs": 3000, "qualityScore": 82, "lowQuality": False,
             "voiceNote": "", "subtitleDraft": "", "locationHint": ""},
            {"clipId": 23, "order": 3, "shotType": "CLOSE_UP", "durationMs": 3600, "qualityScore": 80, "lowQuality": False,
             "voiceNote": "这碗糖水12元，料给得很足，甜度刚刚好。", "subtitleDraft": "这碗糖水12元，料给得很足，甜度刚刚好。", "locationHint": ""},
            {"clipId": 24, "order": 4, "shotType": "INTERACTION", "durationMs": 4000, "qualityScore": 78, "lowQuality": False,
             "voiceNote": "朋友非要和门口的石狮子合影，结果排队排了十分钟。", "subtitleDraft": "朋友非要和门口的石狮子合影，结果排队排了十分钟。", "locationHint": ""},
            {"clipId": 25, "order": 5, "shotType": "TALKING", "durationMs": 5000, "qualityScore": 78, "lowQuality": False,
             "voiceNote": "总结一下：人多但糖水12元很值，下次工作日再来。", "subtitleDraft": "总结一下：人多但糖水12元很值，下次工作日再来。", "locationHint": ""},
        ],
        "facts": [
            {"categoryLabel": "地点/店名", "value": "青石古镇", "clipId": 21},
            {"categoryLabel": "价格/花费", "value": "12元", "clipId": 23},
        ],
    },
]
