package cn.edu.csu.loogic.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.calendar.CalendarPermissions
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.data.DeleteOutcome
import cn.edu.csu.loogic.app.databinding.FragmentCalendarBinding
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 日历页：展示已写入系统日历的承诺；可删除（同时清理本地记录、日历事件与提醒）。 */
class CalendarFragment : Fragment() {

    private var _binding: FragmentCalendarBinding? = null
    private val binding get() = _binding!!
    private val repository by lazy { CommitmentRepository.get(requireContext().applicationContext) }
    private val adapter = CalendarEventAdapter(onDelete = { spec -> confirmDelete(spec) })

    /** 从提醒通知进入时的一次性滚动目标；定位成功后清空，避免后续刷新把用户拉回目标条目（T-83）。 */
    private var pendingScrollTarget: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { renderPermissionBanner() }

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        _binding = FragmentCalendarBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pendingScrollTarget = arguments?.getString(ARG_TARGET_COMMITMENT_ID)
        binding.listEvents.layoutManager = LinearLayoutManager(requireContext())
        binding.listEvents.adapter = adapter

        binding.buttonGrantCalendar.setOnClickListener {
            permissionLauncher.launch(CalendarPermissions.REQUIRED)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.calendarEvents.collect { events ->
                    adapter.submitList(events)
                    binding.textEmpty.visibility = if (events.isEmpty()) View.VISIBLE else View.GONE
                    scrollToTarget(events)
                }
            }
        }
        renderPermissionBanner()
        repository.refresh()
    }

    /** App 已在前台时从提醒通知进来：记录目标并立即尝试定位。 */
    fun locateCommitment(commitmentId: String) {
        pendingScrollTarget = commitmentId
        scrollToTarget(adapter.currentList)
    }

    /**
     * 定位到提醒对应的条目：只滚一次。
     *
     * 此前每次 `calendarEvents` 刷新都会重新滚动目标条目——用户看完提醒后自己滑走，
     * 只要后台状态刷新（如清理/重排）就会把列表拽回目标位置，很打断浏览。
     * 现在定位成功即清空目标；尚未加载到数据时保留目标，等下一次列表到达再定位。
     */
    private fun scrollToTarget(events: List<CalendarEventSpec>) {
        val target = pendingScrollTarget ?: return
        val index = CalendarLocator.indexOf(events, target)
        if (index < 0) return
        binding.listEvents.scrollToPosition(index)
        pendingScrollTarget = null
    }

    private fun confirmDelete(spec: CalendarEventSpec) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_delete_event_title)
            .setMessage(R.string.dialog_delete_event_message)
            .setPositiveButton(R.string.dialog_delete_event_confirm) { _, _ -> deleteEvent(spec) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteEvent(spec: CalendarEventSpec) {
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { repository.delete(spec.commitmentId) }
            if (view == null || !isAdded) return@launch
            // 权限被撤销时系统日历事件删不掉：本地记录仍删除，但必须如实告知用户去手动清理，
            // 不能统一提示「已删除」造成系统日历里残留孤儿事件（T-81）。
            val textRes = when (outcome) {
                DeleteOutcome.Deleted -> R.string.toast_event_deleted
                DeleteOutcome.NotFound -> R.string.toast_event_delete_missing
                DeleteOutcome.CalendarEventNotRemoved -> R.string.toast_event_deleted_with_orphan
            }
            Toast.makeText(requireContext(), getString(textRes), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        renderPermissionBanner()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun renderPermissionBanner() {
        binding.permissionBanner.visibility =
            if (CalendarPermissions.granted(requireContext())) View.GONE else View.VISIBLE
    }

    companion object {
        /** 提醒通知进入日历页时传的承诺 ID（用于滚动定位到该条安排）。 */
        const val ARG_TARGET_COMMITMENT_ID = "arg_target_commitment_id"
    }
}
