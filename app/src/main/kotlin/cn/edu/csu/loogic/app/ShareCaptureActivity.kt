package cn.edu.csu.loogic.app

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import cn.edu.csu.loogic.app.data.UserInputPolicy
import cn.edu.csu.loogic.app.databinding.ActivityShareCaptureBinding
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.IngestRuntime

/**
 * 系统分享入口：从任意应用「分享 → 应诺」，把一条文本交给我们。
 *
 * 这是零敏感权限的保底通道，也是演示时最不容易翻车的一条路
 * （通知监听可能被 ROM 裁剪，分享入口永远可用）。
 *
 * 必须由用户点「保存」才落库 —— 赛题要求"发送消息、共享个人信息等操作须由用户明确确认"。
 */
class ShareCaptureActivity : AppCompatActivity() {

    private lateinit var binding: ActivityShareCaptureBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityShareCaptureBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.editSharedText.setText(extractSharedText())

        binding.buttonCancel.setOnClickListener { finish() }
        binding.buttonSave.setOnClickListener {
            val text = binding.editSharedText.text?.toString().orEmpty()
            if (text.isBlank()) {
                android.widget.Toast.makeText(this, R.string.toast_nothing_to_save, android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (UserInputPolicy.exceedsLimit(text)) {
                android.widget.Toast.makeText(this, R.string.toast_text_too_long, android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            IngestRuntime.get(applicationContext).repository.ingestUserProvided(
                text = text,
                channel = IngestChannel.SHARE,
                conversationTitle = getString(R.string.share_source_title),
            )
            android.widget.Toast.makeText(this, R.string.toast_saved, android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun extractSharedText(): String {
        val intent = intent ?: return ""
        if (intent.action != Intent.ACTION_SEND) return ""
        // 其他应用可能把 EXTRA_TEXT 放成 CharSequence（SpannedString、HTML 等）而不是 String；
        // getStringExtra 会因类型转换失败返回 null，导致分享页空白、内容静默丢失。
        return intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
    }
}
