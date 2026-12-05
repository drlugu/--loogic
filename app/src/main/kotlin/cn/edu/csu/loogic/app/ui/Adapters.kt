package cn.edu.csu.loogic.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.app.databinding.ItemCommitmentBinding
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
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
            binding.textTime.text = TimeFormatter.describe(context, commitment.time)
            binding.textOwner.text = context.getString(
                R.string.confirm_owner,
                commitment.owner.displayName ?: context.getString(R.string.owner_unknown),
            )
            binding.textEvidence.text = context.getString(R.string.confirm_evidence, commitment.evidence.quote)

            val needsAttention = commitment.needsConfirm ||
                commitment.status == CommitmentStatus.PENDING_CONFIRM
            // 截止型/点事件确认后是 CONFIRMED 但不写日历：要让它继续可见并标明状态，
            // 否则用户确认后数据从界面"消失"（T-53 记录的产品缺口）。
            val confirmedOnly = commitment.status == CommitmentStatus.CONFIRMED
            binding.textHint.visibility =
                if (needsAttention || confirmedOnly) android.view.View.VISIBLE else android.view.View.GONE
            when {
                confirmedOnly -> binding.textHint.text = context.getString(R.string.confirm_confirmed_only_hint)
                needsAttention -> binding.textHint.text = context.getString(R.string.confirm_needs_confirm_hint)
            }
            binding.buttonConfirm.isEnabled = commitment.status == CommitmentStatus.PENDING_CONFIRM ||
                commitment.status == CommitmentStatus.CANDIDATE
            // 已确认（不写日历）的条目不允许改时间/忽略（状态机不接受），但可以删除。
            binding.buttonEditTime.isEnabled = !confirmedOnly
            binding.buttonIgnore.isEnabled = !confirmedOnly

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

/** 日历列表：展示已写入日历的事件，可删除（同时清理本地记录、日历事件与提醒）。 */
class CalendarEventAdapter(
    private val onDelete: (CalendarEventSpec) -> Unit = {},
) : ListAdapter<CalendarEventSpec, CalendarEventAdapter.Holder>(EVENT_DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(cn.edu.csu.loogic.app.databinding.ItemCalendarEventBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), onDelete)
    }

    class Holder(private val binding: cn.edu.csu.loogic.app.databinding.ItemCalendarEventBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(spec: CalendarEventSpec, onDelete: (CalendarEventSpec) -> Unit) {
            val zone = java.time.ZoneId.of(spec.timeZone)
            binding.textTitle.text = spec.title
            binding.textRange.text = binding.root.context.getString(
                R.string.calendar_event_range,
                TimeFormatter.format(spec.startMillis, zone),
                TimeFormatter.format(spec.endMillis, zone),
            )
            binding.textZone.text = spec.timeZone
            binding.buttonDeleteEvent.setOnClickListener { onDelete(spec) }
        }
    }

    private companion object {
        val EVENT_DIFF = object : DiffUtil.ItemCallback<CalendarEventSpec>() {
            override fun areItemsTheSame(
                oldItem: CalendarEventSpec,
                newItem: CalendarEventSpec,
            ): Boolean = oldItem.commitmentId == newItem.commitmentId

            override fun areContentsTheSame(
                oldItem: CalendarEventSpec,
                newItem: CalendarEventSpec,
            ): Boolean = oldItem == newItem
        }
    }
}
