package cn.edu.csu.loogic.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.edu.csu.loogic.app.calendar.CalendarPermissions
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.databinding.FragmentCalendarBinding
import kotlinx.coroutines.launch

/** 日历页：展示已写入系统日历的承诺（只读视图，编辑在系统日历里做）。 */
class CalendarFragment : Fragment() {

    private var _binding: FragmentCalendarBinding? = null
    private val binding get() = _binding!!
    private val repository by lazy { CommitmentRepository.get(requireContext().applicationContext) }
    private val adapter = CalendarEventAdapter()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { renderPermissionBanner() }

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        _binding = FragmentCalendarBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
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
                }
            }
        }
        renderPermissionBanner()
        repository.refresh()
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
}
