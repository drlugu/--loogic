package cn.edu.csu.loogic.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.calendar.CalendarPermissions
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.data.ConfirmOutcome
import cn.edu.csu.loogic.app.databinding.FragmentConfirmBinding
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.TimePrecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 待确认页：抽取结果在这里与用户见面。
 *
 * 设计原则：**确认才写日历**。时间不确定的不给"确认"按钮，先让用户去补；
 * 写日历失败明确提示，不静默吞掉。
 */
class ConfirmFragment : Fragment() {

    private var _binding: FragmentConfirmBinding? = null
    private val binding get() = _binding!!
    private val repository by lazy { CommitmentRepository.get(requireContext().applicationContext) }

    private val adapter = CommitmentAdapter(
        onConfirm = { commit(it) },
        onIgnore = { ignore(it) },
        onDelete = { deleteCommitment(it) },
        onEditTime = { editTime(it) },
    )

    private var pendingConfirmId: String? = null

    /** 当前所有待处理候选（含低置信）。 */
    private var pendingAll: List<Commitment> = emptyList()

    /** 已确认但不写日历的承诺（截止型/点事件），要保证用户仍能看到并删除。 */
    private var confirmedOnlyAll: List<Commitment> = emptyList()

    /** 是否展开低置信候选（默认折叠，降低候选生成带来的噪音）。 */
    private var showLowConfidence: Boolean = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val id = pendingConfirmId
        pendingConfirmId = null
        if (id == null) return@registerForActivityResult
        if (granted.values.all { it }) {
            commitById(id)
            return@registerForActivityResult
        }
        onCalendarPermissionDenied()
    }

    /**
     * 日历权限被拒绝后的处理（T-91）。
     *
     * 系统不再弹授权框（用户选过"不再询问"）时只 toast「需要权限」会让用户无路可走：
     * 引导到应用设置页手动开启；仍可弹说明框时保持原来的 toast 提示。
     */
    @androidx.annotation.VisibleForTesting
    internal fun onCalendarPermissionDenied() {
        if (PermissionGuidance.shouldOpenSettings(CalendarPermissions.REQUIRED) { permission ->
                shouldShowRequestPermissionRationale(permission)
            }
        ) {
            showCalendarPermissionSettingsDialog()
        } else {
            toast(getString(R.string.confirm_need_calendar_permission))
        }
    }

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        _binding = FragmentConfirmBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.listCommitments.layoutManager = LinearLayoutManager(requireContext())
        binding.listCommitments.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.commitments.collect { all ->
                    pendingAll = all.filter {
                        it.status == CommitmentStatus.PENDING_CONFIRM || it.status == CommitmentStatus.CANDIDATE
                    }
                    confirmedOnlyAll = all.filter { it.status == CommitmentStatus.CONFIRMED }
                    renderPending()
                }
            }
        }
        binding.buttonToggleLowConfidence.setOnClickListener {
            showLowConfidence = !showLowConfidence
            renderPending()
        }
        repository.refresh()
    }

    /**
     * 按置信度折叠候选：默认只展示「建议项」，低置信候选点按钮展开。
     *
     * 这是**展示策略**，不改变抽取语义（见 docs/标注与评测.md 6.4 的决策）。
     */
    private fun renderPending() {
        // 低置信且仍需要确认的才折叠；用户手动改过时间的（needsConfirm=false）必须保持可见，
        // 否则"刚编辑完又消失"，会让用户以为没保存。
        val high = pendingAll.filter { it.confidence >= LOW_CONFIDENCE_THRESHOLD || !it.needsConfirm }
        val low = pendingAll.filterNot { it in high }
        val visiblePending = if (showLowConfidence) pendingAll else high
        val visible = visiblePending + confirmedOnlyAll

        adapter.submitList(visible)
        binding.buttonToggleLowConfidence.visibility = if (low.isEmpty()) View.GONE else View.VISIBLE
        binding.buttonToggleLowConfidence.text = getString(
            if (showLowConfidence) {
                R.string.confirm_hide_low_confidence
            } else {
                R.string.confirm_show_low_confidence
            },
            low.size,
        )
        binding.textEmpty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        binding.textEmpty.text = if (visible.isEmpty() && low.isNotEmpty() && !showLowConfidence) {
            getString(R.string.confirm_empty_hidden_low, low.size)
        } else {
            getString(R.string.confirm_empty)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun editTime(commitment: Commitment) {
        // 改时间对话框按「解析时区」解释墙钟时间（采集页可覆盖），与卡片展示保持一致（T-84）
        val zoneId = parseZoneId()
        val anchor = commitment.time?.startMillis ?: System.currentTimeMillis()
        val wallClock = ManualTimePicker.wallClock(zoneId, anchor)

        android.app.DatePickerDialog(
            requireContext(),
            { _, year, month, day ->
                android.app.TimePickerDialog(
                    requireContext(),
                    { _, hour, minute ->
                        val start = ManualTimePicker.pickedMillis(zoneId, year, month, day, hour, minute)
                        askDuration(commitment, start)
                    },
                    wallClock.hour,
                    wallClock.minute,
                    true,
                ).show()
            },
            wallClock.year,
            wallClock.monthValue - 1,
            wallClock.dayOfMonth,
        ).show()
    }

    private fun askDuration(commitment: Commitment, startMillis: Long) {
        val durations = listOf(30, 60, 120, 180, ALL_DAY_MINUTES)
        val labels = resources.getStringArray(R.array.confirm_duration_options)

        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_duration_title)
            .setItems(labels) { _, which ->
                // 「全天」吸附到解析时区的当地自然日（00:00 → 次日 00:00），而不是"选中时刻 + 24h"；
                // 这样 15:00 选全天也会得到真正的全天区间，且夏令时切换日按当地日历处理（T-84）。
                val (start, end) = if (durations[which] == ALL_DAY_MINUTES) {
                    val window = ManualTimePicker.dayWindow(parseZoneId(), startMillis)
                    window.startMillis to window.endMillis
                } else {
                    startMillis to startMillis + durations[which] * 60_000L
                }
                runRepository({ repository.updateTime(commitment.id, start, end) }) { updated ->
                    if (updated) {
                        toast(getString(R.string.toast_time_updated))
                    } else {
                        toast(getString(R.string.toast_time_invalid))
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 当前解析时区：用户在采集页可覆盖，默认跟随设备；手动改时间与展示使用同一时区。 */
    private fun parseZoneId(): String =
        AppPreferences(requireContext().applicationContext).userTimeZone()
            ?: java.util.TimeZone.getDefault().id

    private fun commit(commitment: Commitment) {
        if (needsCalendarPermission(commitment)) {
            pendingConfirmId = commitment.id
            permissionLauncher.launch(CalendarPermissions.REQUIRED)
            return
        }
        commitById(commitment.id)
    }

    /**
     * 只有「时间已确定且会写入日历」的承诺才需要先申请日历权限。
     *
     * 时间缺失/模糊/截止任务/点事件的确认结果分别是 NeedsTime / ConfirmedOnly，
     * 不需要日历权限——此前对这些条目也先弹权限框，用户授权后才看到「需要补充时间」，
     * 属于误导（T-80 修复）。
     */
    private fun needsCalendarPermission(commitment: Commitment): Boolean {        val time = commitment.time ?: return false
        if (time.precision == TimePrecision.VAGUE || !time.hasResolvedWindow) return false
        if (time.isDeadline || time.isPoint) return false
        return !CalendarPermissions.granted(requireContext())
    }

    private fun commitById(id: String) {
        runRepository({ repository.confirm(id) }) { outcome -> handleOutcome(id, outcome) }
    }

    private fun handleOutcome(id: String, outcome: ConfirmOutcome) {
        when (outcome) {
            ConfirmOutcome.Scheduled -> toast(getString(R.string.confirm_written))
            ConfirmOutcome.ConfirmedOnly -> toast(getString(R.string.confirm_confirmed_only))
            ConfirmOutcome.NeedsTime -> toast(getString(R.string.confirm_needs_time))
            ConfirmOutcome.NeedsCalendarPermission -> toast(getString(R.string.confirm_need_calendar_permission))
            is ConfirmOutcome.HasConflicts -> showConflictDialog(id, outcome)
            is ConfirmOutcome.Failed -> toast(outcome.message)
        }
    }

    private fun showConflictDialog(id: String, outcome: ConfirmOutcome.HasConflicts) {
        val names = outcome.conflicts.flatMap { listOf(it.first.title, it.second.title) }
            .distinct()
            .joinToString("、")
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_conflict_title)
            .setMessage(getString(R.string.dialog_conflict_message, names))
            .setPositiveButton(R.string.dialog_conflict_force) { _, _ ->
                runRepository({ repository.confirm(id, force = true) }) { retry ->
                    when (retry) {
                        ConfirmOutcome.Scheduled -> toast(getString(R.string.confirm_written))
                        ConfirmOutcome.NeedsCalendarPermission ->
                            toast(getString(R.string.confirm_need_calendar_permission))
                        is ConfirmOutcome.Failed -> toast(retry.message)
                        else -> toast(getString(R.string.confirm_write_failed))
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 系统不再弹授权框时的设置引导（日历权限被永久拒绝，T-91）。 */
    private fun showCalendarPermissionSettingsDialog() {
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.confirm_permission_settings_title)
            .setMessage(R.string.confirm_permission_settings_message)
            .setPositiveButton(R.string.confirm_permission_settings_open) { _, _ -> openAppSettings() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openAppSettings() {
        if (!PermissionGuidance.openAppSettings(requireContext())) {
            toast(getString(R.string.toast_no_settings_page))
        }
    }

    private fun ignore(commitment: Commitment) {
        runRepository({
            repository.ignore(commitment.id)
            true
        }) {
            toast(getString(R.string.confirm_ignore_done))
        }
    }

    private fun deleteCommitment(commitment: Commitment) {
        runRepository({
            repository.delete(commitment.id)
            true
        }) { /* 列表通过 StateFlow 自动刷新，不需要额外提示 */ }
    }

    /**
     * 仓储层会做数据库/系统日历操作，统一切到 IO 线程，避免主线程卡顿。
     * 回调前检查视图是否还在，防止页面已销毁时弹窗崩溃。
     */
    private fun <T> runRepository(block: () -> T, onResult: (T) -> Unit) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { block() }
            if (view == null || !isAdded) return@launch
            onResult(result)
        }
    }

    private fun toast(text: String) {
        Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        /**
         * 低置信阈值：低于它默认折叠。取值参考规则抽取器：强线索约 0.85、弱线索约 0.70，
         * 阈值只影响展示分组，不影响是否进入待确认列表。
         */
        const val LOW_CONFIDENCE_THRESHOLD = 0.75f

        /** 时长选项最后一项「全天」；选中后吸附到当地自然日（T-84）。 */
        const val ALL_DAY_MINUTES = 24 * 60
    }
}
