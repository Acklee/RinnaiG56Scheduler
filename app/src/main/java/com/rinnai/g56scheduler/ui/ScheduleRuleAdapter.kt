package com.rinnai.g56scheduler.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.rinnai.g56scheduler.data.ScheduleRule
import com.rinnai.g56scheduler.databinding.ItemScheduleRuleBinding
import com.rinnai.g56scheduler.rinnai.G56TargetMode
import com.rinnai.g56scheduler.rinnai.ProductIds
import com.rinnai.g56scheduler.rinnai.TriStateAction
import com.rinnai.g56scheduler.scheduler.ScheduleCalculator

class ScheduleRuleAdapter(
    private val onToggle: (ScheduleRule, Boolean) -> Unit,
    private val onRunNow: (ScheduleRule) -> Unit,
    private val onEdit: (ScheduleRule) -> Unit,
    private val onDelete: (ScheduleRule) -> Unit
) : RecyclerView.Adapter<ScheduleRuleAdapter.Holder>() {

    private val items = mutableListOf<ScheduleRule>()

    fun submit(rules: List<ScheduleRule>) {
        items.clear()
        items.addAll(rules)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemScheduleRuleBinding.inflate(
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

    inner class Holder(private val b: ItemScheduleRuleBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(rule: ScheduleRule) {
            b.tvRuleTime.text = ScheduleCalculator.formatTime(rule.hour, rule.minute)
            b.tvRuleName.text = rule.name.ifBlank { rule.targetMode().displayName }

            val repeatText = ScheduleCalculator.formatDays(rule.daysOfWeek)
            val nextText = ScheduleCalculator.formatNextRun(rule)
            b.tvRuleRepeat.text = "$repeatText · $nextText"

            b.tvRuleActionSummary.text = buildActionSummary(rule)

            b.switchEnabled.setOnCheckedChangeListener(null)
            b.switchEnabled.isChecked = rule.enabled
            b.switchEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggle(rule, isChecked)
            }

            b.btnRuleRunNow.setOnClickListener { onRunNow(rule) }
            b.btnRuleEdit.setOnClickListener { onEdit(rule) }
            b.btnRuleDelete.setOnClickListener { onDelete(rule) }
        }

        private fun buildActionSummary(rule: ScheduleRule): String {
            val parts = mutableListOf<String>()
            val mode = rule.targetMode()
            parts += "目标：${mode.displayName}"
            if (mode.supportsRapidHeating()) {
                when (rule.rapidAction()) {
                    TriStateAction.ENABLE -> parts += "快速采暖：开"
                    TriStateAction.DISABLE -> parts += "快速采暖：关"
                    TriStateAction.KEEP -> Unit
                }
            }
            when (rule.reservationAction()) {
                TriStateAction.ENABLE -> {
                    val presetName = rule.reservationPreset?.let { p ->
                        ProductIds.RESERVATION_PRESET_NAMES.firstOrNull { it.first == p }?.second
                    }
                    parts += if (presetName != null) "原厂预约：开($presetName)" else "原厂预约：开"
                }
                TriStateAction.DISABLE -> parts += "原厂预约：关"
                TriStateAction.KEEP -> Unit
            }
            if (rule.targetHeatingTemp != null && mode.supportsHeatingTemp()) {
                parts += "采暖：${rule.targetHeatingTemp}℃"
            }
            if (rule.targetWaterTemp != null && mode != G56TargetMode.POWER_OFF) {
                parts += "热水：${rule.targetWaterTemp}℃"
            }
            return parts.joinToString("  |  ")
        }
    }
}
