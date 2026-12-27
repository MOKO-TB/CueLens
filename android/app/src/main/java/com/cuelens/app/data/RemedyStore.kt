package com.cuelens.app.data

import com.cuelens.app.remedy.LeaveRemedyCodec
import com.cuelens.app.remedy.LeaveRemedyState

/**
 * 任务卡 06 · 收工补救方案持久化（按项目隔离）。
 *
 * 沿用任务卡 01 的 [KeyValueStore]（生产为既有 `cuelens_settings` 同步 `commit()`），
 * 键 `shot_remedy_project_<projectId>_v1`，不新增 Room 表 / 列，不改 Room 版本，也不写入任何媒体文件。
 * 保存内容：是否已离开现场、每个槽位的四选一处置、口述说明、删掉的断言、待确认补拍任务标识与候选片段、
 * 以及上次已提示的实质性缺口指纹（同项目同指纹不反复弹窗）。
 */
internal class RemedyStore(
    private val kv: KeyValueStore
) {
    fun get(projectId: Long): LeaveRemedyState =
        LeaveRemedyCodec.decode(projectId, kv.getString(key(projectId)))

    fun save(projectId: Long, state: LeaveRemedyState) {
        if (state.isEmpty()) kv.remove(key(projectId)) else kv.putString(key(projectId), LeaveRemedyCodec.encode(state))
    }

    fun clearProject(projectId: Long) {
        kv.remove(key(projectId))
    }

    fun key(projectId: Long): String = "shot_remedy_project_${projectId}_v1"
}
