package cn.edu.csu.loogic.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import cn.edu.csu.loogic.app.databinding.ActivityMainBinding
import cn.edu.csu.loogic.app.reminder.ReminderScheduler
import cn.edu.csu.loogic.app.ui.CalendarFragment
import cn.edu.csu.loogic.app.ui.CaptureFragment
import cn.edu.csu.loogic.app.ui.ConfirmFragment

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
        requestNotificationPermissionIfNeeded()

        binding.bottomNav.setOnItemSelectedListener { item ->
            val fragment: Fragment = when (item.itemId) {
                R.id.nav_confirm -> ConfirmFragment()
                R.id.nav_calendar -> CalendarFragment()
                else -> CaptureFragment()
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.navHost, fragment)
                .commit()
            true
        }

        if (savedInstanceState == null) {
            binding.bottomNav.selectedItemId = R.id.nav_capture
        }
    }

    /** Android 13+ 需要显式申请通知权限，否则提醒静默不显示。 */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
