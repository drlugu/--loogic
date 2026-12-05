package cn.edu.csu.loogic.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.databinding.ActivityMainBinding
import cn.edu.csu.loogic.app.reminder.ReminderScheduler
import cn.edu.csu.loogic.app.ui.CalendarFragment
import cn.edu.csu.loogic.app.ui.CaptureFragment
import cn.edu.csu.loogic.app.ui.ConfirmFragment
import cn.edu.csu.loogic.app.ui.PermissionGuidance
import cn.edu.csu.loogic.ingest.IngestRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 主界面：三个页签 —— 采集、待确认、日历。
 *
 * 采集页同时是 M1 的长期自检工具；待确认页是 M2/T3 结果的落地位置；
 * 日历页展示已写入系统日历的承诺。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 拒绝也不阻塞：提醒只是不显示 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ReminderScheduler.ensureChannel(this)
        // force-stop 会清空 AlarmManager 闹钟且不会补发开机广播：进入主界面时按库补恢复一次（进程内只做一次）。
        CommitmentRepository.get(applicationContext).restoreRemindersOnce()
        requestNotificationPermissionIfNeeded()

        binding.bottomNav.setOnItemSelectedListener { item ->
            // 重复点当前页签时不重建 Fragment，避免无谓的数据库刷新与列表滚动位置丢失
            if (binding.bottomNav.selectedItemId == item.itemId &&
                supportFragmentManager.findFragmentById(R.id.navHost) != null
            ) {
                return@setOnItemSelectedListener true
            }
            val fragment: Fragment = when (item.itemId) {
                R.id.nav_confirm -> ConfirmFragment()
                R.id.nav_calendar -> CalendarFragment().withReminderTarget()
                else -> CaptureFragment()
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.navHost, fragment)
                .commit()
            true
        }

        if (savedInstanceState == null) {
            binding.bottomNav.selectedItemId = initialTabId()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // App 已在前台时点提醒通知：切到日历页并定位到对应承诺（提醒只对已写入日历的承诺生效）
        val target = intent.getStringExtra(ReminderScheduler.EXTRA_COMMITMENT_ID) ?: return
        if (binding.bottomNav.selectedItemId == R.id.nav_calendar) {
            (supportFragmentManager.findFragmentById(R.id.navHost) as? CalendarFragment)
                ?.locateCommitment(target)
        } else {
            binding.bottomNav.selectedItemId = R.id.nav_calendar
        }
    }

    override fun onResume() {
        super.onResume()
        // 分享/粘贴/通知落库可能发生在其它页签或 Activity，M2 抽取不能只依赖采集页可见：
        // 每次回到前台把最近原始消息补投一次。仓库内部有串行化 + 内存去重，重复投喂代价很低。
        lifecycleScope.launch(Dispatchers.IO) {
            val recent = IngestRuntime.get(applicationContext).repository.recentBlocking()
            if (recent.isNotEmpty()) {
                CommitmentRepository.get(applicationContext).process(recent)
            }
        }
    }

    /** 点提醒通知冷启动时落到日历页（提醒只对已写入日历的承诺生效），否则默认采集页。 */
    private fun initialTabId(): Int =
        if (reminderTargetId() != null) {
            R.id.nav_calendar
        } else {
            R.id.nav_capture
        }

    /** 当前进入意图里携带的提醒目标承诺 ID。 */
    private fun reminderTargetId(): String? =
        intent?.getStringExtra(ReminderScheduler.EXTRA_COMMITMENT_ID)

    /** 让日历页带上要滚动定位的目标承诺 ID。 */
    private fun CalendarFragment.withReminderTarget(): CalendarFragment = apply {
        val target = reminderTargetId() ?: return@apply
        arguments = android.os.Bundle().apply {
            putString(CalendarFragment.ARG_TARGET_COMMITMENT_ID, target)
        }
    }

    /**
     * Android 13+ 需要显式申请通知权限，否则提醒静默不显示。
     *
     * 首次启动直接请求；之前已请求过时（T-92）：
     * - 系统仍愿意弹说明框 → 再请求一次；
     * - 用户已选过「不再询问」→ 弹说明框引导去系统设置，避免"提醒永远不显示却毫无提示"。
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return

        val preferences = AppPreferences(applicationContext)
        if (!preferences.notificationPermissionRequested()) {
            preferences.markNotificationPermissionRequested()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        val canAskAgain = !PermissionGuidance.shouldOpenSettings(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
        ) { permission -> shouldShowRequestPermissionRationale(permission) }
        if (canAskAgain) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            showNotificationPermissionSettingsDialog()
        }
    }

    /** 通知权限被永久拒绝时的设置引导。 */
    private fun showNotificationPermissionSettingsDialog() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.notification_permission_settings_title)
            .setMessage(R.string.notification_permission_settings_message)
            .setPositiveButton(R.string.confirm_permission_settings_open) { _, _ ->
                if (!PermissionGuidance.openAppSettings(this)) {
                    android.widget.Toast.makeText(
                        this,
                        getString(R.string.toast_no_settings_page),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
