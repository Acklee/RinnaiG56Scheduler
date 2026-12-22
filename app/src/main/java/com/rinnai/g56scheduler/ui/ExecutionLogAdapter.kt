package com.rinnai.g56scheduler.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.rinnai.g56scheduler.R
import com.rinnai.g56scheduler.data.ExecutionLog
import com.rinnai.g56scheduler.databinding.ItemExecutionLogBinding
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ExecutionLogAdapter(
    private val onClick: (ExecutionLog) -> Unit
) : RecyclerView.Adapter<ExecutionLogAdapter.Holder>() {

    private val items = mutableListOf<ExecutionLog>()

    fun submit(logs: List<ExecutionLog>) {
        items.clear()
        items.addAll(logs)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemExecutionLogBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class Holder(private val b: ItemExecutionLogBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(log: ExecutionLog) {
            val ctx = b.root.context
            if (log.success) {
                b.tvLogBadge.text = "成功"
                b.tvLogBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_ok))
                b.tvLogBadge.setBackgroundColor(ContextCompat.getColor(ctx, R.color.status_ok_bg))
            } else {
                b.tvLogBadge.text = "未完成"
                b.tvLogBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_err))
                b.tvLogBadge.setBackgroundColor(ContextCompat.getColor(ctx, R.color.status_err_bg))
            }
            b.tvLogTitle.text = "[${log.triggerSource}] ${log.ruleName}"
            b.tvLogTime.text = Instant.ofEpochMilli(log.timestampMillis)
                .atZone(ZoneId.systemDefault())
                .format(TIME_FMT)
            b.tvLogSummary.text = log.summary
            b.root.setOnClickListener { onClick(log) }
        }
    }

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    }
}
