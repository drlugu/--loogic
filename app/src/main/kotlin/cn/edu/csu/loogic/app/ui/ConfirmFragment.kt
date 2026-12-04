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
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.data.ConfirmOutcome
import cn.edu.csu.loogic.app.databinding.FragmentConfirmBinding
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import kotlinx.coroutines.launch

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
        onDelete = { repository.delete(it.id) },
        onEditTime = { editTime(it) },
    )

    private var pendingConfirmId: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val id = pendingConfirmId
        pendingConfirmId = null
        if (id == null) return@registerForActivityResult
        if (granted.values.all { it }) {
            commitById(id)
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
                    val pending = all.filter {
                        it.status == CommitmentStatus.PENDING_CONFIRM || it.status == CommitmentStatus.CANDIDATE
                    }
                    adapter.submitList(pending)
                    binding.textEmpty.visibility = if (pending.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
        repository.refresh()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun editTime(commitment: Commitment) {
        val cal = java.util.Calendar.getInstance()
        commitment.time?.startMillis?.let { cal.timeInMillis = it }

        android.app.DatePickerDialog(
            requireContext(),
            { _, year, month, day ->
                android.app.TimePickerDialog(
                    requireContext(),
                    { _, hour, minute ->
                        val start = java.util.Calendar.getInstance().apply {
                            set(year, month, day, hour, minute, 0)
                            set(java.util.Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        askDuration(commitment, start)
                    },
                    cal.get(java.util.Calendar.HOUR_OF_DAY),
                    cal.get(java.util.Calendar.MINUTE),
                    true,
                ).show()
            },
            cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH),
            cal.get(java.util.Calendar.DAY_OF_MONTH),
        ).show()
    }

    private fun askDuration(commitment: Commitment, startMillis: Long) {
        val durations = listOf(30, 60, 120, 180, 24 * 60)
        val labels = arrayOf("30 分钟", "1 小时", "2 小时", "3 小时", "全天")

        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_duration_title)
            .setItems(labels) { _, which ->
                val end = startMillis + durations[which] * 60_000L
                if (repository.updateTime(commitment.id, startMillis, end)) {
                    toast(getString(R.string.toast_time_updated))
                } else {
                    toast(getString(R.string.toast_time_invalid))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun commit(commitment: Commitment) {
        if (!CalendarPermissions.granted(requireContext()) && needsCalendar(commitment)) {
            pendingConfirmId = commitment.id
            permissionLauncher.launch(CalendarPermissions.REQUIRED)
            return
        }
        commitById(commitment.id)
    }

    private fun needsCalendar(commitment: Commitment): Boolean =
        commitment.time?.isDeadline != true && commitment.time?.isPoint != true

    private fun commitById(id: String) {
        when (val outcome = repository.confirm(id)) {
            ConfirmOutcome.Scheduled -> toast(getString(R.string.confirm_written))
            ConfirmOutcome.ConfirmedOnly -> toast("已确认（截止任务不写入日历）")
            ConfirmOutcome.NeedsTime -> toast("这条的时间还没确定，请先补充时间")
            ConfirmOutcome.NeedsCalendarPermission -> toast(getString(R.string.confirm_write_failed))
            is ConfirmOutcome.HasConflicts -> showConflictDialog(id, outcome)
            is ConfirmOutcome.Failed -> toast(outcome.message)
        }
    }

    private fun showConflictDialog(id: String, outcome: ConfirmOutcome.HasConflicts) {
        val names = outcome.conflicts.flatMap { listOf(it.first.title, it.second.title) }
            .distinct()
            .joinToString("、")
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle("时间冲突")
            .setMessage("与「$names」的时间重叠。仍然写入日历吗？")
            .setPositiveButton("仍然写入") { _, _ ->
                when (repository.confirm(id, force = true)) {
                    ConfirmOutcome.Scheduled -> toast(getString(R.string.confirm_written))
                    else -> toast(getString(R.string.confirm_write_failed))
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun ignore(commitment: Commitment) {
        repository.ignore(commitment.id)
        toast(getString(R.string.confirm_ignore_done))
    }

    private fun toast(text: String) {
        Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()
    }
}
