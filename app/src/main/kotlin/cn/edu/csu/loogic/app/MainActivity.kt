package cn.edu.csu.loogic.app

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.edu.csu.loogic.app.databinding.ActivityMainBinding
import cn.edu.csu.loogic.app.databinding.DialogInputBinding
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.ingest.IngestRuntime
import cn.edu.csu.loogic.ingest.data.IngestState
import cn.edu.csu.loogic.ingest.data.KnownChatApps
import cn.edu.csu.loogic.ingest.diagnostics.DiagnosticsReport
import cn.edu.csu.loogic.ingest.platform.PermissionState
import kotlinx.coroutines.launch

/**
 * 采集自检页。
 *
 * 它不是为了好看，是为了**在真机上五分钟内回答四个问题**：
 * 授权给了没有？采到什么了？没采到的为什么没采到？现在的数据长什么样？
 *
 * M5 的真实产品界面会替换掉这个页面，M1 阶段保留它作为长期可用的诊断工具。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val container by lazy { IngestRuntime.get(applicationContext) }
    private val adapter = MessageAdapter()

    private var suppressSwitchCallbacks = false
    private var latestState: IngestState = IngestState()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.listMessages.layoutManager = LinearLayoutManager(this)
        binding.listMessages.adapter = adapter

        bindActions()
        observeState()
    }

    override fun onResume() {
        super.onResume()
        syncSwitchesFromSettings()
        renderPermissions()
        renderAllowedApps()
        container.repository.refresh()
    }

    private fun bindActions() {
        binding.switchCapture.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) container.settings.setCaptureEnabled(checked)
        }
        binding.switchA11y.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) container.settings.setAccessibilityChannelEnabled(checked)
        }

        binding.buttonNotificationSettings.setOnClickListener {
            launchSettings(PermissionState.notificationListenerSettings(this))
        }
        binding.buttonA11ySettings.setOnClickListener {
            launchSettings(PermissionState.accessibilitySettings(this))
        }
        binding.buttonAllowedApps.setOnClickListener { showAllowedAppsDialog() }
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
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.repository.state.collect { state ->
                    latestState = state
                    render(state)
                }
            }
        }
    }

    private fun render(state: IngestState) {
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
        val notificationEnabled = PermissionState.isNotificationListenerEnabled(this)
        val accessibilityEnabled = PermissionState.isAccessibilityEnabled(this)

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

    private fun permissionText(granted: Boolean): String = getString(
        if (granted) R.string.permission_granted else R.string.permission_denied,
    )

    private fun permissionColor(granted: Boolean): Int = getColor(
        if (granted) R.color.status_ok else R.color.status_warn,
    )

    private fun showAllowedAppsDialog() {
        val known = KnownChatApps.ALL
        val knownPackages = known.map { it.packageName }.toSet()
        val extraPackages = (container.settings.allowedPackages() - knownPackages).sorted()

        val packages = known.map { it.packageName } + extraPackages
        val labels = known.map { it.label } + extraPackages
        val current = container.settings.allowedPackages()
        val checked = BooleanArray(packages.size) { packages[it] in current }

        AlertDialog.Builder(this)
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

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_paste_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.dialog_save) { _, _ ->
                val text = dialogBinding.inputText.text?.toString().orEmpty()
                when {
                    text.isBlank() -> showMessage(getString(R.string.toast_nothing_to_save))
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
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        clip.getItemAt(0).coerceToText(this)?.toString()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun exportReport() {
        val report = DiagnosticsReport.build(this, latestState, container.settings)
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
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_clear_title)
            .setMessage(R.string.dialog_clear_message)
            .setPositiveButton(R.string.dialog_clear_confirm) { _, _ ->
                container.repository.clearAll()
                showMessage(getString(R.string.toast_cleared))
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showMessage(text: String) {
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()
    }
}
