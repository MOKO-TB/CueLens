package com.cuelens.app.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * 面向 OpenAI Function Calling 的 16 个确定性视频剪辑工具 Schema 目录
 * （覆盖口播删词/逐句时间轴双语字幕/动效/音效/调色/变速/转场/画幅适配）。
 */
object EditToolCatalog {

    fun buildOpenAiToolsJson(): JSONArray {
        val arr = JSONArray()
        arr.put(
            tool(
                name = "timeline_get",
                description = "获取当前项目所有片段的 id、顺序、时长、裁剪区间、端侧评分、口述原文与双语字幕状态。",
                properties = JSONObject(),
                required = emptyList()
            )
        )
        arr.put(
            tool(
                name = "audio_analyze_speech",
                description = "分析指定片段音频能量曲线，返回有效说话起止毫秒与 >=400ms 的静音停顿区间 pauseGroups。",
                properties = JSONObject().put(
                    "clipId",
                    JSONObject().put("type", "integer").put("description", "目标片段 ID")
                ),
                required = listOf("clipId")
            )
        )
        arr.put(
            tool(
                name = "timeline_cut",
                description = "对指定片段做精确到毫秒的入出点裁剪（trimStartMs..trimEndMs），去除开头结尾废帧或无声停顿。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("trimStartMs", JSONObject().put("type", "integer"))
                    .put("trimEndMs", JSONObject().put("type", "integer"))
                    .put("reason", JSONObject().put("type", "string").put("description", "简短裁剪理由")),
                required = listOf("clipId", "trimStartMs", "trimEndMs", "reason")
            )
        )
        arr.put(
            tool(
                name = "timeline_remove",
                description = "将指定片段从成片时间线中剔除（保留原片在库中，可随时撤销）。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("reason", JSONObject().put("type", "string")),
                required = listOf("clipId", "reason")
            )
        )
        arr.put(
            tool(
                name = "timeline_reorder",
                description = "按 clipIds 数组重新排列时间线片段顺序。",
                properties = JSONObject()
                    .put("clipIds", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer"))),
                required = listOf("clipIds")
            )
        )
        arr.put(
            tool(
                name = "subtitles_set_bilingual",
                description = "为指定片段设置单句中英双语字幕（仅当片段较短无需分段时使用；多句对话优先用 subtitles_set_timed_cues）。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("zh", JSONObject().put("type", "string"))
                    .put("en", JSONObject().put("type", "string")),
                required = listOf("clipId", "zh", "en")
            )
        )
        arr.put(
            tool(
                name = "subtitles_set_timed_cues",
                description = "为指定片段写入按时间轴分段的多句中英双语字幕列表（startMs..endMs 为片段内毫秒区间）。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put(
                        "cues",
                        JSONObject().put("type", "array").put(
                            "items",
                            JSONObject().put("type", "object").put(
                                "properties",
                                JSONObject()
                                    .put("startMs", JSONObject().put("type", "integer"))
                                    .put("endMs", JSONObject().put("type", "integer"))
                                    .put("zh", JSONObject().put("type", "string"))
                                    .put("en", JSONObject().put("type", "string"))
                            )
                        )
                    ),
                required = listOf("clipId", "cues")
            )
        )
        arr.put(
            tool(
                name = "motion_add",
                description = "在指定片段中上方安全区添加原创参数化矢量动效卡片，避开底部双语字幕。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put(
                        "motionType",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("TITLE_POP", "PRICE_BADGE", "QUOTE_CARD", "CHAPTER_BAR")))
                    )
                    .put("title", JSONObject().put("type", "string").put("description", "主标题，不超过12字"))
                    .put("subtitle", JSONObject().put("type", "string").put("description", "副标题或英文标签"))
                    .put("accentHex", JSONObject().put("type", "string").put("description", "十六进制强调色如 #2563EB 或 #FF3B30"))
                    .put("startOffsetMs", JSONObject().put("type", "integer"))
                    .put("durationMs", JSONObject().put("type", "integer")),
                required = listOf("clipId", "motionType", "title")
            )
        )
        arr.put(
            tool(
                name = "sfx_add",
                description = "在指定片段偏移毫秒处添加端侧合成的无版权短音效，常与动效或转场配合。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put(
                        "sfxType",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("WHOOSH", "POP", "DING", "HIT", "SHIMMER", "CLICK")))
                    )
                    .put("atOffsetMs", JSONObject().put("type", "integer")),
                required = listOf("clipId", "sfxType", "atOffsetMs")
            )
        )
        arr.put(
            tool(
                name = "voiceover_add",
                description = "为指定片段生成 AI 旁白配音（优先用户配置的云端 TTS，无 Key 自动降级手机离线 TTS）。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("text", JSONObject().put("type", "string").put("description", "自然精炼的中文口播配音文案")),
                required = listOf("clipId", "text")
            )
        )
        arr.put(
            tool(
                name = "bgm_set",
                description = "设置成片原创无版权精确节拍背景音乐。",
                properties = JSONObject()
                    .put(
                        "bgmTrack",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("NONE", "CAFE_LOFI", "CITY_CHILL", "CAMPUS_UPBEAT")))
                    ),
                required = listOf("bgmTrack")
            )
        )
        arr.put(
            tool(
                name = "video_apply_lut",
                description = "为当前项目应用 Media3 GPU 3D Color LUT 电影感调色预设。",
                properties = JSONObject()
                    .put(
                        "preset",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("ORIGINAL", "FILM_DAILY", "CLEAN_PORTRAIT", "CYBER_NIGHT", "CAFE_WARM")))
                    ),
                required = listOf("preset")
            )
        )
        arr.put(
            tool(
                name = "speech_trim_fillers",
                description = "对口播片段运行词级口癖/重复词清理，自动删除「呃、那个、就是」等水词并收紧区间。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer")),
                required = listOf("clipId")
            )
        )
        arr.put(
            tool(
                name = "timeline_set_speed",
                description = "设置指定片段的播放变速倍率（0.5x 慢放特写 ~ 2.0x 走步转场加速）。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("speed", JSONObject().put("type", "number").put("description", "倍率 0.5 到 2.0，1.0 为原速"))
                    .put("reason", JSONObject().put("type", "string")),
                required = listOf("clipId", "speed")
            )
        )
        arr.put(
            tool(
                name = "timeline_set_transition",
                description = "为指定片段设置入场/衔接转场效果。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put(
                        "transitionType",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("NONE", "FADE_BLACK", "FLASH_WHITE", "CROSS_DISSOLVE")))
                    ),
                required = listOf("clipId", "transitionType")
            )
        )
        arr.put(
            tool(
                name = "export_set_aspect_ratio",
                description = "统一设置成片预览与导出的平台画幅比例（竖屏 9:16、横屏 16:9、社交 3:4 或原画幅）。",
                properties = JSONObject()
                    .put(
                        "aspectRatio",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("ORIGINAL", "PORTRAIT_9_16", "LANDSCAPE_16_9", "SOCIAL_3_4")))
                    ),
                required = listOf("aspectRatio")
            )
        )
        arr.put(
            tool(
                name = "timeline_split",
                description = "在指定片段源时间戳处一分为二，便于在切点后插入转场、局部变速或动效。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("splitAtSourceMs", JSONObject().put("type", "integer").put("description", "片段内部源时间毫秒数")),
                required = listOf("clipId", "splitAtSourceMs")
            )
        )
        arr.put(
            tool(
                name = "timeline_set_volume",
                description = "调节指定片段原声音量增益（0.0 静音到 1.5 放大，配音时可降至 0.3）。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("volumeGain", JSONObject().put("type", "number").put("description", "0.0 ~ 1.5")),
                required = listOf("clipId", "volumeGain")
            )
        )
        arr.put(
            tool(
                name = "motion_clear_for_clip",
                description = "清除指定片段上的多余花字/标题动效卡，常用于 Point-and-Ask 定点清理或降噪。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer")),
                required = listOf("clipId")
            )
        )
        arr.put(
            tool(
                name = "timeline_mark_stylized_beat",
                description = "为指定片段标记 AI 创意节拍说明或风格化高光理由。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("beatLabel", JSONObject().put("type", "string").put("description", "节拍标签，如 高光定格 / 氛围空镜 / 情绪转折")),
                required = listOf("clipId", "beatLabel")
            )
        )
        arr.put(
            tool(
                name = "timeline_duplicate",
                description = "在指定片段后面复制克隆一个相同素材副本，便于分别截取前后半段做跳剪或复读鬼畜。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer")),
                required = listOf("clipId")
            )
        )
        arr.put(
            tool(
                name = "timeline_adjust_color",
                description = "微调指定片段的亮度(-0.35~0.35)、对比度(0.6~1.5)、饱和度(0.0~1.6)与暗角(0.0~0.6)。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("brightness", JSONObject().put("type", "number"))
                    .put("contrast", JSONObject().put("type", "number"))
                    .put("saturation", JSONObject().put("type", "number"))
                    .put("vignette", JSONObject().put("type", "number")),
                required = listOf("clipId")
            )
        )
        arr.put(
            tool(
                name = "timeline_set_transform",
                description = "设置指定片段的画面旋转角度(0/90/180/270)、水平镜像翻转及缩放比例(1.0~2.0)。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put("rotationDeg", JSONObject().put("type", "integer"))
                    .put("mirrorHorizontal", JSONObject().put("type", "boolean"))
                    .put("scaleZoom", JSONObject().put("type", "number")),
                required = listOf("clipId")
            )
        )
        arr.put(
            tool(
                name = "timeline_set_ken_burns",
                description = "为静态照片或固定空镜配置动态缓慢推拉移运镜(ZOOM_IN/ZOOM_OUT/PAN_LEFT/PAN_RIGHT/NONE)。",
                properties = JSONObject()
                    .put("clipId", JSONObject().put("type", "integer"))
                    .put(
                        "mode",
                        JSONObject().put("type", "string")
                            .put("enum", JSONArray(listOf("NONE", "ZOOM_IN", "ZOOM_OUT", "PAN_LEFT", "PAN_RIGHT")))
                    ),
                required = listOf("clipId", "mode")
            )
        )
        arr.put(
            tool(
                name = "timeline_focus_contributor",
                description = "按同行成员标签（如主机位 / 同行伙伴）重新聚焦时间线视角，优先保留该成员画面并可选穿插伙伴补位 B-Roll（保护用户锁定片段）。",
                properties = JSONObject()
                    .put("contributorTag", JSONObject().put("type", "string").put("description", "目标成员或机位标签"))
                    .put("includeCompanionBroll", JSONObject().put("type", "boolean").put("description", "是否穿插其他成员高画质空镜/反应补位"))
                    .put("reason", JSONObject().put("type", "string").put("description", "简短调整说明")),
                required = listOf("contributorTag", "reason")
            )
        )
        return arr
    }

    private fun tool(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>
    ): JSONObject {
        val params = JSONObject()
            .put("type", "object")
            .put("properties", properties)
        if (required.isNotEmpty()) {
            params.put("required", JSONArray(required))
        }
        return JSONObject()
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", name)
                    .put("description", description)
                    .put("parameters", params)
            )
    }
}
