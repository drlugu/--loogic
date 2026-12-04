package cn.edu.csu.loogic.core.calendar

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentScheduleMapper
import cn.edu.csu.loogic.core.schedule.Conflict
import cn.edu.csu.loogic.core.schedule.ConflictDetector

/**
 * 写日历前的冲突检查（M3 规则在 M4 流程里的唯一入口）。
 *
 * 规则：
 * - 只比较**占用型**承诺（截止任务没有占用块，不构成冲突）；
 * - 点事件（零时长）不参与冲突检测——它不占用时间；
 * - 冲突判定交给 [ConflictDetector]，本类不复制任何边界规则。
 *
 * 已知限制：只比较**本 App 已写入日历的承诺**，不读取系统日历里的其他事件（需要真机与权限，
 * 后续接入时替换数据源即可，判定规则不变）。
 */
object CommitmentConflictChecker {

    fun conflicts(candidate: Commitment, existing: List<Commitment>): List<Conflict> {
        val candidateBlock = CommitmentScheduleMapper.toOccupancyBlock(candidate) ?: return emptyList()
        if (candidateBlock.isInstant) return emptyList()

        val blocks = existing
            .asSequence()
            .filter { it.id != candidate.id }
            .mapNotNull { CommitmentScheduleMapper.toOccupancyBlock(it) }
            .toList()

        if (blocks.isEmpty()) return emptyList()

        return ConflictDetector().detect(blocks + candidateBlock)
            .filter { it.first.id == candidate.id || it.second.id == candidate.id }
    }
}
