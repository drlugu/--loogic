package cn.edu.csu.loogic.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.databinding.ItemCommitmentBinding
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Owner

/** 待确认列表：只展示需要用户处理或已确认但未写日历的承诺。 */
class CommitmentAdapter(
    private val onConfirm: (Commitment) -> Unit,
    private val onIgnore: (Commitment) -> Unit,
    private val onDelete: (Commitment) -> Unit,
    private val onEditTime: (Commitment) -> Unit,
) : ListAdapter<Commitment, CommitmentAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemCommitmentBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemCommitmentBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(commitment: Commitment) {
            val context = binding.root.context
            binding.textWhat.text = commitment.what
            binding.textTime.text = TimeFormatter.describe(commitment.time)
            binding.textOwner.text = context.getString(
                R.string.confirm_owner,
                commitment.owner.displayName ?: "未识别",
            )
            binding.textEvidence.text = context.getString(R.string.confirm_evidence, commitment.evidence.quote)

            val needsAttention = commitment.needsConfirm ||
                commitment.status == CommitmentStatus.PENDING_CONFIRM
            binding.textHint.visibility = if (needsAttention) android.view.View.VISIBLE else android.view.View.GONE
            binding.buttonConfirm.isEnabled = commitment.status != CommitmentStatus.SCHEDULED

            binding.buttonConfirm.setOnClickListener { onConfirm(commitment) }
            binding.buttonEditTime.setOnClickListener { onEditTime(commitment) }
            binding.buttonIgnore.setOnClickListener { onIgnore(commitment) }
            binding.buttonDelete.setOnClickListener { onDelete(commitment) }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<Commitment>() {
            override fun areItemsTheSame(oldItem: Commitment, newItem: Commitment): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Commitment, newItem: Commitment): Boolean =
                oldItem == newItem
        }
    }
}

/** 日历列表：展示已写入日历的事件。 */
class CalendarEventAdapter : ListAdapter<cn.edu.csu.loogic.core.calendar.CalendarEventSpec, CalendarEventAdapter.Holder>(EVENT_DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(cn.edu.csu.loogic.app.databinding.ItemCalendarEventBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    class Holder(private val binding: cn.edu.csu.loogic.app.databinding.ItemCalendarEventBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(spec: cn.edu.csu.loogic.core.calendar.CalendarEventSpec) {
            val zone = java.time.ZoneId.of(spec.timeZone)
            binding.textTitle.text = spec.title
            binding.textRange.text = binding.root.context.getString(
                R.string.calendar_event_range,
                TimeFormatter.format(spec.startMillis, zone),
                TimeFormatter.format(spec.endMillis, zone),
            )
            binding.textZone.text = spec.timeZone
        }
    }

    private companion object {
        val EVENT_DIFF = object : DiffUtil.ItemCallback<cn.edu.csu.loogic.core.calendar.CalendarEventSpec>() {
            override fun areItemsTheSame(
                oldItem: cn.edu.csu.loogic.core.calendar.CalendarEventSpec,
                newItem: cn.edu.csu.loogic.core.calendar.CalendarEventSpec,
            ): Boolean = oldItem.commitmentId == newItem.commitmentId

            override fun areContentsTheSame(
                oldItem: cn.edu.csu.loogic.core.calendar.CalendarEventSpec,
                newItem: cn.edu.csu.loogic.core.calendar.CalendarEventSpec,
            ): Boolean = oldItem == newItem
        }
    }
}
