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

    /** 从提醒通知进入时要滚动到的承诺 ID；null 表示普通进入。 */
    private var targetCommitmentId: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { renderPermissionBanner() }

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        _binding = FragmentCalendarBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        targetCommitmentId = arguments?.getString(ARG_TARGET_COMMITMENT_ID)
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
        targetCommitmentId = commitmentId
        scrollToTarget(adapter.currentList)
    }

    private fun scrollToTarget(events: List<CalendarEventSpec>) {
        val index = CalendarLocator.indexOf(events, targetCommitmentId)
        if (index < 0) return
        binding.listEvents.scrollToPosition(index)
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
            val removed = withContext(Dispatchers.IO) { repository.delete(spec.commitmentId) }
            if (view == null || !isAdded) return@launch
            Toast.makeText(
                requireContext(),
                getString(if (removed) R.string.toast_event_deleted else R.string.toast_event_delete_missing),
                Toast.LENGTH_SHORT,
            ).show()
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
