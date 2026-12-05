package cn.edu.csu.loogic.app

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.data.MessagePrivacy
import cn.edu.csu.loogic.app.databinding.ItemMessageBinding
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.data.KnownChatApps

/** 自检页的消息列表。只负责显示，不做任何判断。 */
class MessageAdapter : ListAdapter<RawMessage, MessageAdapter.MessageViewHolder>(DIFF) {

    /** 是否遮挡原文（截图/演示场景）；切换后立即重绘已显示条目。 */
    var hideText: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (itemCount > 0) notifyItemRangeChanged(0, itemCount)
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(getItem(position), hideText)
    }

    class MessageViewHolder(
        private val binding: ItemMessageBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(message: RawMessage, hideText: Boolean) {
            val context = binding.root.context

            binding.textSource.text = KnownChatApps.labelOf(message.sourcePackage)
            binding.textTime.text = MessageTimeFormatter.format(message.receivedAtMillis)
            binding.textConversation.text = MessagePrivacy.conversationTitle(message.conversationTitle, hideText)
            binding.textBody.text = MessagePrivacy.preview(message.text, hideText)

            binding.textSender.text = MessagePrivacy.sender(
                message.sender,
                hideText,
                context.getString(R.string.message_unknown_sender),
            )

            binding.textChannel.text = context.getString(
                R.string.message_confidence,
                message.channel.label,
                (message.confidence * 100).toInt(),
            )

            // 内容被裁剪时给出明确提示，避免演示时误以为"采到了完整内容"。
            binding.textIncomplete.visibility =
                if (message.contentComplete) android.view.View.GONE else android.view.View.VISIBLE
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<RawMessage>() {
            override fun areItemsTheSame(oldItem: RawMessage, newItem: RawMessage): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: RawMessage, newItem: RawMessage): Boolean =
                oldItem == newItem
        }
    }
}
