package com.cuelens.app.cloud

import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType

data class CreativeScriptBeat(
    val orderIndex: Int,
    val title: String,
    val shotType: ShotType,
    val spokenCue: String,
    val cameraDirection: String
)

/**
 * 赛题级创意策划引擎（面向大学生四大高频场景：旅行漫游 / 美食探店 / 校园活动 / 自定义表达）：
 * 在开拍前将用户的模糊想法一键拆解为「5 镜结构化剧本 + 现场提词词条 + 运镜/收音补拍建议」，
 * 并同步写入拍摄槽位与提词器，大幅降低「拍得很多却讲不清故事」的创作门槛。
 */
object CreativeScriptGenerator {

    fun generateScript(
        template: SceneTemplate,
        projectTitle: String,
        userIntent: String
    ): List<CreativeScriptBeat> {
        val cleanIntent = userIntent.trim().ifBlank { template.defaultIntent }
        val topic = projectTitle.trim().ifBlank { template.displayName }

        return when (template) {
            SceneTemplate.CITY_TRAVEL -> listOf(
                CreativeScriptBeat(
                    orderIndex = 0,
                    title = "出发与城市初印象",
                    shotType = ShotType.WIDE,
                    spokenCue = "跟着镜头走进「$topic」，今天用半天感受这里的街巷与光影。",
                    cameraDirection = "广角横移或高举仰拍地标建筑，保留 3~4 秒环境氛围音"
                ),
                CreativeScriptBeat(
                    orderIndex = 1,
                    title = "脚步穿梭无缝转场",
                    shotType = ShotType.TRANSITION,
                    spokenCue = "穿过这条转角，好风景往往藏在不起眼的小路尽头。",
                    cameraDirection = "低角度跟拍脚步或路牌遮挡划过，建议 60fps 拍摄方便后期流畅慢放"
                ),
                CreativeScriptBeat(
                    orderIndex = 2,
                    title = "同行伙伴生动互动",
                    shotType = ShotType.INTERACTION,
                    spokenCue = "和朋友一起看同一场日落，连路边的风都变得有故事感。",
                    cameraDirection = "中景抓拍指路、递饮品或回头微笑瞬间，避免摆拍僵硬"
                ),
                CreativeScriptBeat(
                    orderIndex = 3,
                    title = "风物印记纹理特写",
                    shotType = ShotType.CLOSE_UP,
                    spokenCue = "记住这一帧细节：车票、光斑和老街墙砖的质感。",
                    cameraDirection = "切至 48mm 中焦锁定曝光与焦点，靠近拍摄局部光线变化"
                ),
                CreativeScriptBeat(
                    orderIndex = 4,
                    title = "旅途收尾真实感悟",
                    shotType = ShotType.TALKING,
                    spokenCue = "「$cleanIntent」——每次出发都会留下新的校园回忆。",
                    cameraDirection = "面对镜头自然总结 5 秒真实心情，AI 将自动生成双语字幕与纪念封面"
                )
            )

            SceneTemplate.FOOD_EXPLORE -> listOf(
                CreativeScriptBeat(
                    orderIndex = 0,
                    title = "门头定位与招牌交代",
                    shotType = ShotType.WIDE,
                    spokenCue = "路过无数次的「$topic」，今天替大家实地尝尝值不值得专门来一趟。",
                    cameraDirection = "站定对焦门牌清晰拍摄 3 秒，开启防抖避免晃动"
                ),
                CreativeScriptBeat(
                    orderIndex = 1,
                    title = "推门入座动态转场",
                    shotType = ShotType.TRANSITION,
                    spokenCue = "推门进去的第一感觉：灯光、音乐和烟火气一下子拉满。",
                    cameraDirection = "推门或举杯遮挡移开做镜头衔接，注意色温锁定(约 5600K)"
                ),
                CreativeScriptBeat(
                    orderIndex = 2,
                    title = "桌面全景与环境氛围",
                    shotType = ShotType.MEDIUM,
                    spokenCue = "店内座位宽敞明亮，很适合和同学周末小聚聊天。",
                    cameraDirection = "45 度俯拍桌面布局，若旁有路人可后期开启端侧脱敏保护"
                ),
                CreativeScriptBeat(
                    orderIndex = 3,
                    title = "招牌菜品质感特写",
                    shotType = ShotType.CLOSE_UP,
                    spokenCue = "看这个切面/拉丝和现磨气泡，入口微苦回甘很有层次。",
                    cameraDirection = "开启微距手动对焦或 2x 长焦特写热气与光泽，停顿 3 秒防糊"
                ),
                CreativeScriptBeat(
                    orderIndex = 4,
                    title = "价格与真实推荐理由",
                    shotType = ShotType.TALKING,
                    spokenCue = "这顿人均约 38 元左右，围绕「$cleanIntent」给它一个真实推荐指数。",
                    cameraDirection = "边拍边说准确价格与优缺点，AI 自动抽取到「事实核对卡」防误导"
                )
            )

            SceneTemplate.CAMPUS_EVENT -> listOf(
                CreativeScriptBeat(
                    orderIndex = 0,
                    title = "活动现场全景开幕",
                    shotType = ShotType.WIDE,
                    spokenCue = "欢迎来到今天的「$topic」现场，灯光与观众已经准备就绪！",
                    cameraDirection = "开阔远景交代舞台海报、操场或展馆全貌，保持水平仪居中"
                ),
                CreativeScriptBeat(
                    orderIndex = 1,
                    title = "候场筹备与幕后细节",
                    shotType = ShotType.MEDIUM,
                    spokenCue = "正式开始前，大家都还在抓紧做最后的调试与走位。",
                    cameraDirection = "中景平视记录伙伴试音、贴展板或道具摆放瞬间"
                ),
                CreativeScriptBeat(
                    orderIndex = 2,
                    title = "舞台/赛事高光爆发",
                    shotType = ShotType.CLOSE_UP,
                    spokenCue = "就是这一刻！全神贯注的高光瞬间一定要拍清楚。",
                    cameraDirection = "60fps 高帧率抓拍核心动作并可点击「★标高光」打点锚定"
                ),
                CreativeScriptBeat(
                    orderIndex = 3,
                    title = "掌声互动与欢呼镜头",
                    shotType = ShotType.INTERACTION,
                    spokenCue = "台下朋友的欢呼和击掌，是比拿奖更难忘的大学印记。",
                    cameraDirection = "快速摇镜转向观众笑容或同伴击掌，保留现场真实欢呼声"
                ),
                CreativeScriptBeat(
                    orderIndex = 4,
                    title = "活动结束场记总结",
                    shotType = ShotType.TALKING,
                    spokenCue = "关于「$cleanIntent」，今天最大的收获就是敢于站上舞台并记录下来。",
                    cameraDirection = "收音口述 1 句当日心情，配合「给好友看/公开发布」双版本导出"
                )
            )

            SceneTemplate.CUSTOM -> listOf(
                CreativeScriptBeat(
                    orderIndex = 0,
                    title = "开篇空间与氛围定调",
                    shotType = ShotType.WIDE,
                    spokenCue = "用这支短片记录「$topic」，看看镜头里的光影和声音。",
                    cameraDirection = "稳定广角交代地点、时间光线与主要环境氛围"
                ),
                CreativeScriptBeat(
                    orderIndex = 1,
                    title = "运动位移视觉承接",
                    shotType = ShotType.TRANSITION,
                    spokenCue = "从外景走进主角视角，只需要一个顺滑的遮挡或推镜动作。",
                    cameraDirection = "匀速推近或横向扫过前景物做转场过渡"
                ),
                CreativeScriptBeat(
                    orderIndex = 2,
                    title = "核心事件中景叙事",
                    shotType = ShotType.MEDIUM,
                    spokenCue = "把镜头交给此刻正在发生的故事本身。",
                    cameraDirection = "保持胸部以上或桌面上方三分法构图稳定录制 4~6 秒"
                ),
                CreativeScriptBeat(
                    orderIndex = 3,
                    title = "细节情绪特写定格",
                    shotType = ShotType.CLOSE_UP,
                    spokenCue = "那些微小但闪闪发光的局部特写，让故事更有温度。",
                    cameraDirection = "切换中长焦接近主体细节，确保清晰度 > 75 分"
                ),
                CreativeScriptBeat(
                    orderIndex = 4,
                    title = "个人观点直白收尾",
                    shotType = ShotType.TALKING,
                    spokenCue = "其实「$cleanIntent」，留给未来的自己回头再看。",
                    cameraDirection = "直白口述真实感受，避免千篇一律模板旁白"
                )
            )
        }
    }
}
