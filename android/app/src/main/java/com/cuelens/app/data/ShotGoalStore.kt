package com.cuelens.app.data

import com.cuelens.app.model.ShotGoalCodec
import com.cuelens.app.model.ShotGoalProjectState

/**
 * 任务卡 02 · 分镜目标状态持久化（用户确认的目标关联 / 用途确认 / 已移除候选）。
 *
 * 沿用任务卡 01 的 [KeyValueStore]（生产为既有 `cuelens_settings` SharedPreferences 同步 `commit()`），
 * 键前缀 `shot_goal_`，不新增 Room 表 / 列，不改 Room 版本。
 * 关联按「来源文件 + 有效时间段」保存，不绑定到片段行 id，因此复制 / 分割 / 撤销后仍能按当前片段重算。
 */
internal class ShotGoalStore(
    private val kv: KeyValueStore
) {
    fun get(projectId: Long): ShotGoalProjectState =
        ShotGoalCodec.decode(kv.getString(key(projectId)))

    fun save(projectId: Long, state: ShotGoalProjectState) {
        if (state.targets.isEmpty() && state.purposes.isEmpty() && state.dismissed.isEmpty()) {
            kv.remove(key(projectId))
        } else {
            kv.putString(key(projectId), ShotGoalCodec.encode(state))
        }
    }

    fun clearProject(projectId: Long) {
        kv.remove(key(projectId))
    }

    fun key(projectId: Long): String = "shot_goal_project_${projectId}_v1"
}
