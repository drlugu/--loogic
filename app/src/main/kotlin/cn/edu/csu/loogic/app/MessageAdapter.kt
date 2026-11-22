package cn.edu.csu.loogic.app

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.databinding.ItemMessageBinding
import cn.edu.csu.loogic.core.model.RawMessage
import cn.edu.csu.loogic.ingest.data.KnownChatApps
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 自检页的消息列表。只负责显示，不做任何判断。 */
class MessageAdapter : ListAdapter<RawMessage, MessageAdapter.MessageViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class MessageViewHolder(
        private val binding: ItemMessageBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(message: RawMessage) {
            val context = binding.root.context

            binding.textSource.text = KnownChatApps.labelOf(message.sourcePackage)
            binding.textTime.text = TIME_FORMATTER.format(Instant.ofEpochMilli(message.receivedAtMillis))
            binding.textConversation.text = message.conversationTitle
            binding.textBody.text = message.text

            val sender = message.sender ?: context.getString(R.string.message_unknown_sender)
            binding.textSender.text = sender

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
        val TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

        val DIFF = object : DiffUtil.ItemCallback<RawMessage>() {
            override fun areItemsTheSame(oldItem: RawMessage, newItem: RawMessage): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: RawMessage, newItem: RawMessage): Boolean =
                oldItem == newItem
        }
    }
}
