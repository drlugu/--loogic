package cn.edu.csu.loogic.app.ui

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.edu.csu.loogic.app.MessageAdapter
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.data.UserInputPolicy
import cn.edu.csu.loogic.app.databinding.DialogInputBinding
import cn.edu.csu.loogic.app.databinding.FragmentCaptureBinding
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.ingest.IngestRuntime
import cn.edu.csu.loogic.ingest.data.IngestState
import cn.edu.csu.loogic.ingest.data.KnownChatApps
import cn.edu.csu.loogic.ingest.diagnostics.DiagnosticsReport
import cn.edu.csu.loogic.ingest.platform.PermissionState
import java.util.TimeZone
import kotlinx.coroutines.launch

/**
 * 采集自检页：授权状态、采集开关、最近消息、丢弃原因。
 *
 * 它回答四个问题：授权给了没有？采到什么了？没采到的为什么？现在数据长什么样？
 */
class CaptureFragment : Fragment() {

    private var _binding: FragmentCaptureBinding? = null
    private val binding get() = _binding!!
    private val adapter = MessageAdapter()
    private val container by lazy { IngestRuntime.get(requireContext().applicationContext) }
    private val commitments by lazy { CommitmentRepository.get(requireContext().applicationContext) }
    private val preferences by lazy { AppPreferences(requireContext().applicationContext) }

    private var suppressSwitchCallbacks = false
    private var latestState: IngestState = IngestState()

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        _binding = FragmentCaptureBinding.inflate(inflater, parent, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.listMessages.layoutManager = LinearLayoutManager(requireContext())
        binding.listMessages.adapter = adapter

        bindActions()
        observeState()
    }

    override fun onResume() {
        super.onResume()
        syncSwitchesFromSettings()
        renderPermissions()
        renderAllowedApps()
        renderTimeZone()
        renderReminder()
        renderPrivacy()
        container.repository.refresh()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun bindActions() {
        binding.switchCapture.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) container.settings.setCaptureEnabled(checked)
        }
        binding.switchA11y.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) container.settings.setAccessibilityChannelEnabled(checked)
        }

        binding.buttonNotificationSettings.setOnClickListener {
            launchSettings(PermissionState.notificationListenerSettings(requireContext()))
        }
        binding.buttonA11ySettings.setOnClickListener {
            launchSettings(PermissionState.accessibilitySettings(requireContext()))
        }
        binding.buttonAllowedApps.setOnClickListener { showAllowedAppsDialog() }
        binding.buttonTimeZone.setOnClickListener { showTimeZoneDialog() }
        binding.buttonReminder.setOnClickListener { showReminderDialog() }
        binding.buttonPrivacy.setOnClickListener { togglePrivacy() }
        binding.buttonDemo.setOnClickListener { loadDemo() }
        binding.buttonRefresh.setOnClickListener { container.repository.refresh() }
        binding.buttonPaste.setOnClickListener { showPasteDialog() }
        binding.buttonExport.setOnClickListener { exportReport() }
        binding.buttonClear.setOnClickListener { confirmClear() }
    }

    private fun launchSettings(intent: Intent) {
        runCatching { startActivity(intent) }
            .onFailure { showMessage(getString(R.string.toast_no_settings_page)) }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.repository.state.collect { state ->
                    latestState = state
                    render(state)
                    // 新消息进入待确认；仓库内部有串行化 + 内存去重，重复投喂同一批消息不会重复跑管线
                    if (state.recent.isNotEmpty()) commitments.process(state.recent)
                }
            }
        }
    }

    private fun render(state: IngestState) {
        adapter.hideText = preferences.hideMessageText()
        adapter.submitList(state.recent)

        binding.textEmpty.visibility = if (state.recent.isEmpty()) View.VISIBLE else View.GONE
        binding.textStats.text = getString(
            R.string.stats_summary,
            state.todayCount,
            state.totalCount,
            state.rejectedTotal,
        )

        val lastRejection = state.lastRejection
        val error = state.lastError
        when {
            error != null -> {
                binding.textLastRejection.visibility = View.VISIBLE
                binding.textLastRejection.text = getString(R.string.label_error, error)
            }
            lastRejection != null -> {
                binding.textLastRejection.visibility = View.VISIBLE
                val hint = if (lastRejection.reason == RejectReason.PLACEHOLDER) {
                    getString(R.string.hint_placeholder_rejection)
                } else {
                    lastRejection.reason.label
                }
                binding.textLastRejection.text = getString(R.string.label_last_rejection, hint)
            }
            else -> binding.textLastRejection.visibility = View.GONE
        }
    }

    private fun syncSwitchesFromSettings() {
        suppressSwitchCallbacks = true
        binding.switchCapture.isChecked = container.settings.isCaptureEnabled()
        binding.switchA11y.isChecked = container.settings.isAccessibilityChannelEnabled()
        suppressSwitchCallbacks = false
    }

    private fun renderPermissions() {
        val context = requireContext()
        val notificationEnabled = PermissionState.isNotificationListenerEnabled(context)
        val accessibilityEnabled = PermissionState.isAccessibilityEnabled(context)

        binding.textNotificationState.text = permissionText(notificationEnabled)
        binding.textNotificationState.setTextColor(permissionColor(notificationEnabled))

        binding.textA11yState.text = permissionText(accessibilityEnabled)
        binding.textA11yState.setTextColor(permissionColor(accessibilityEnabled))
    }

    private fun renderAllowedApps() {
        val allowed = container.settings.allowedPackages()
        binding.textAllowedApps.text = if (allowed.isEmpty()) {
            getString(R.string.allowed_apps_none)
        } else {
            allowed.sorted().joinToString("、") { KnownChatApps.labelOf(it) }
        }
    }

    private fun permissionText(granted: Boolean): String =
        getString(if (granted) R.string.permission_granted else R.string.permission_denied)

    private fun permissionColor(granted: Boolean): Int =
        requireContext().getColor(if (granted) R.color.status_ok else R.color.status_warn)

    private fun loadDemo() {
        DEMO_MESSAGES.forEach { container.repository.ingestUserProvided(it) }
        showMessage(getString(R.string.toast_demo_loaded))
    }

    private fun renderReminder() {
        binding.textReminder.text = getString(
            R.string.label_with_value,
            getString(R.string.label_reminder),
            getString(R.string.reminder_value, preferences.reminderMinutes()),
        )
    }

    private fun renderPrivacy() {
        val hidden = preferences.hideMessageText()
        binding.buttonPrivacy.text = getString(
            if (hidden) R.string.action_privacy_on else R.string.action_privacy_off,
        )
        adapter.hideText = hidden
    }

    private fun togglePrivacy() {
        val next = !preferences.hideMessageText()
        preferences.setHideMessageText(next)
        renderPrivacy()
        showMessage(getString(if (next) R.string.toast_privacy_on else R.string.toast_privacy_off))
    }

    private fun showReminderDialog() {
        val options = listOf(5, 10, 15, 30, 60)
        val current = preferences.reminderMinutes()
        val checked = options.indexOf(current).coerceAtLeast(1)
        val labels = options.map { getString(R.string.reminder_value, it) }.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_reminder_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                preferences.setReminderMinutes(options[which])
                // 已排期的闹钟仍按旧提前量，重排一次保持一致
                commitments.rescheduleReminders()
                renderReminder()
                showMessage(getString(R.string.reminder_updated))
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderTimeZone() {
        val override = preferences.userTimeZone()
        val device = TimeZone.getDefault().id
        val value = if (override == null) {
            getString(R.string.timezone_follow_system, device)
        } else {
            getString(R.string.timezone_override, override)
        }
        binding.textTimeZone.text = getString(
            R.string.label_with_value,
            getString(R.string.label_time_zone),
            value,
        )
    }

    private fun showTimeZoneDialog() {
        val system = getString(R.string.timezone_follow_system, TimeZone.getDefault().id)
        val zones = listOf(
            system,
            "Asia/Shanghai",
            "Asia/Tokyo",
            "UTC",
            "America/New_York",
            "Europe/London",
        )
        val current = preferences.userTimeZone()
        val checked = zones.indexOf(current ?: system).coerceAtLeast(0)

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_timezone_title)
            .setSingleChoiceItems(zones.toTypedArray(), checked) { dialog, which ->
                val picked = zones[which]
                preferences.setUserTimeZone(if (picked == system) null else picked)
                renderTimeZone()
                showMessage(getString(R.string.timezone_updated))
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAllowedAppsDialog() {        val known = KnownChatApps.ALL
        val knownPackages = known.map { it.packageName }.toSet()
        val extraPackages = (container.settings.allowedPackages() - knownPackages).sorted()

        val packages = known.map { it.packageName } + extraPackages
        val labels = known.map { it.label } + extraPackages
        val current = container.settings.allowedPackages()
        val checked = BooleanArray(packages.size) { packages[it] in current }

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_allowed_apps_title)
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val selected = packages.filterIndexed { index, _ -> checked[index] }.toSet()
                container.settings.setAllowedPackages(selected)
                renderAllowedApps()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPasteDialog() {
        val dialogBinding = DialogInputBinding.inflate(layoutInflater)
        dialogBinding.inputText.setText(readClipboardText().orEmpty())

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_paste_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.dialog_save) { _, _ ->
                val text = dialogBinding.inputText.text?.toString().orEmpty()
                when {
                    text.isBlank() -> showMessage(getString(R.string.toast_nothing_to_save))
                    UserInputPolicy.exceedsLimit(text) ->
                        showMessage(getString(R.string.toast_text_too_long))
                    else -> {
                        container.repository.ingestUserProvided(text)
                        showMessage(getString(R.string.toast_saved))
                    }
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun readClipboardText(): String? = runCatching {
        val clipboard = requireContext().getSystemService(ClipboardManager::class.java) ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        clip.getItemAt(0).coerceToText(requireContext())?.toString()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun exportReport() {
        // 报告会经系统分享交给其他应用：先明确告知内容范围，由用户确认后再分享
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_export_title)
            .setMessage(R.string.dialog_export_message)
            .setPositiveButton(R.string.dialog_export_confirm) { _, _ -> shareReport() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun shareReport() {
        val context = requireContext()
        val report = DiagnosticsReport.build(context, latestState, container.settings)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.export_subject))
            putExtra(Intent.EXTRA_TEXT, report)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, getString(R.string.export_chooser_title)))
        }.onFailure {
            showMessage(getString(R.string.toast_export_failed))
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_clear_title)
            .setMessage(R.string.dialog_clear_message)
            .setPositiveButton(R.string.dialog_clear_confirm) { _, _ ->
                // 清空是异步任务：等真正完成再提示，失败时不能先显示「已清空」（T-89）
                val hostView = view
                container.repository.clearAll { success ->
                    hostView?.post {
                        if (isAdded) {
                            showMessage(
                                getString(if (success) R.string.toast_cleared else R.string.toast_clear_failed),
                            )
                        }
                    }
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showMessage(text: String) {
        android.widget.Toast.makeText(requireContext(), text, android.widget.Toast.LENGTH_SHORT).show()
    }

    private companion object {
        /** 演示用样例：覆盖"带时间的安排""截止任务""无时间的提醒"。 */
        val DEMO_MESSAGES = listOf(
            "明天下午三点开会，记得带材料",
            "周五前把报告发我",
            "后天上午十点交实验报告",
        )
    }
}
