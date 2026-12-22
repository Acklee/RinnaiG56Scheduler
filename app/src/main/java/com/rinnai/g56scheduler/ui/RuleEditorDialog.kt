package com.rinnai.g56scheduler.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ToggleButton
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rinnai.g56scheduler.R
import com.rinnai.g56scheduler.data.ScheduleRule
import com.rinnai.g56scheduler.databinding.DialogEditRuleBinding
import com.rinnai.g56scheduler.rinnai.G56LiveStatus
import com.rinnai.g56scheduler.rinnai.G56StateMachine
import com.rinnai.g56scheduler.rinnai.G56TargetMode
import com.rinnai.g56scheduler.rinnai.HeatingTempSpec
import com.rinnai.g56scheduler.rinnai.ProductIds
import com.rinnai.g56scheduler.rinnai.TriStateAction

object RuleEditorDialog {

    fun show(
        context: Context,
        existing: ScheduleRule?,
        liveStatus: G56LiveStatus?,
        onSave: (ScheduleRule) -> Unit
    ) {
        val b = DialogEditRuleBinding.inflate(LayoutInflater.from(context))
        b.timePicker.setIs24HourView(true)

        val initialHour = existing?.hour ?: 8
        val initialMinute = existing?.minute ?: 0
        b.timePicker.hour = initialHour
        b.timePicker.minute = initialMinute

        val selectedDays = (existing?.daysOfWeek ?: listOf(1, 2, 3, 4, 5, 6, 7)).toMutableSet()
        val dayToggles = mutableMapOf<Int, ToggleButton>()
        val dayNames = listOf(1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 7 to "日")

        fun refreshDayButtonColors() {
            for ((day, btn) in dayToggles) {
                val active = day in selectedDays
                btn.isChecked = active
                btn.setBackgroundColor(
                    ContextCompat.getColor(
                        context,
                        if (active) R.color.chip_active else R.color.bg_page
                    )
                )
                btn.setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (active) R.color.brand_primary_dark else R.color.text_secondary
                    )
                )
            }
        }

        for ((day, label) in dayNames) {
            val tb = ToggleButton(context).apply {
                textOn = label
                textOff = label
                text = label
                textSize = 12f
                minHeight = 0
                minimumHeight = 0
                setPadding(0, 14, 0, 14)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = 4
                }
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) selectedDays.add(day) else selectedDays.remove(day)
                    refreshDayButtonColors()
                }
            }
            dayToggles[day] = tb
            b.rowWeekDays.addView(tb)
        }
        refreshDayButtonColors()

        b.btnDaysEveryday.setOnClickListener {
            selectedDays.clear()
            selectedDays.addAll(1..7)
            refreshDayButtonColors()
        }
        b.btnDaysWorkday.setOnClickListener {
            selectedDays.clear()
            selectedDays.addAll(1..5)
            refreshDayButtonColors()
        }
        b.btnDaysOnce.setOnClickListener {
            selectedDays.clear()
            refreshDayButtonColors()
        }

        // Preset spinner for factory reservation
        val presetOptions = listOf("保持当前预约预设") +
            ProductIds.RESERVATION_PRESET_NAMES.map { "预设${it.first}：${it.second}" }
        b.spinnerResPreset.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            presetOptions
        )
        b.spinnerResPreset.setSelection(existing?.reservationPreset ?: 0)

        // Hot water spinner
        val waterTemps = ProductIds.VALID_DHW_TEMPS
        b.spinnerWaterTemp.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            waterTemps.map { "${it}℃" }
        )
        val initialWater = existing?.targetWaterTemp ?: liveStatus?.hotWaterTemp ?: 42
        val initialWaterIdx = waterTemps.indexOf(G56StateMachine.nearestAllowedTemp(initialWater, waterTemps))
        if (initialWaterIdx >= 0) b.spinnerWaterTemp.setSelection(initialWaterIdx)

        var currentHeatTemps: List<Int> = emptyList()
        var currentAutoName = existing?.name ?: ""
        var userEditedName = existing != null

        fun currentSelectedMode(): G56TargetMode {
            return when (b.rgTargetMode.checkedRadioButtonId) {
                R.id.rbEco -> G56TargetMode.ECO_HEATING
                R.id.rbOutdoor -> G56TargetMode.OUTDOOR_MODE
                R.id.rbHotWaterOnly -> G56TargetMode.HOT_WATER_ONLY
                R.id.rbPowerOff -> G56TargetMode.POWER_OFF
                else -> G56TargetMode.NORMAL_HEATING
            }
        }

        val spec: HeatingTempSpec = liveStatus?.currentHeatingTempSpec()
            ?: HeatingTempSpec(40, 60, emptyList(), "heatingTempSettingNM", "heatingTempSettingHES", "地暖出水")

        fun refreshHeatSpinner(mode: G56TargetMode) {
            val isEco = mode == G56TargetMode.ECO_HEATING
            currentHeatTemps = spec.allowedTemps(isEco)
            b.spinnerHeatTemp.adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                currentHeatTemps.map { "${it}℃ (${if (isEco) "节能" else "普通"}${spec.controlLabel})" }
            )
            val fallbackTemp = if (isEco) {
                liveStatus?.heatingTempHes ?: liveStatus?.roomTempHes ?: currentHeatTemps.first()
            } else {
                liveStatus?.heatingTempNm ?: liveStatus?.roomTempNm ?: currentHeatTemps.getOrElse(currentHeatTemps.size / 3) { currentHeatTemps.first() }
            }
            val wanted = existing?.targetHeatingTemp ?: fallbackTemp
            val nearest = G56StateMachine.nearestAllowedTemp(wanted, currentHeatTemps)
            val idx = currentHeatTemps.indexOf(nearest)
            if (idx >= 0) b.spinnerHeatTemp.setSelection(idx)
        }

        fun refreshVisibilityByMode() {
            val mode = currentSelectedMode()
            b.sectionRapid.visibility = if (mode.supportsRapidHeating()) View.VISIBLE else View.GONE
            b.sectionHeatTemp.visibility = if (mode.supportsHeatingTemp()) View.VISIBLE else View.GONE
            b.sectionWaterTemp.visibility = if (mode != G56TargetMode.POWER_OFF) View.VISIBLE else View.GONE
            if (mode.supportsHeatingTemp()) {
                refreshHeatSpinner(mode)
            }
            if (!userEditedName || b.etRuleName.text?.toString()?.trim() == currentAutoName) {
                currentAutoName = "切为${mode.displayName}"
                b.etRuleName.setText(currentAutoName)
            }
        }

        // Apply existing selections
        when (existing?.targetMode() ?: G56TargetMode.NORMAL_HEATING) {
            G56TargetMode.NORMAL_HEATING -> b.rbNormal.isChecked = true
            G56TargetMode.ECO_HEATING -> b.rbEco.isChecked = true
            G56TargetMode.OUTDOOR_MODE -> b.rbOutdoor.isChecked = true
            G56TargetMode.HOT_WATER_ONLY -> b.rbHotWaterOnly.isChecked = true
            G56TargetMode.POWER_OFF -> b.rbPowerOff.isChecked = true
        }
        when (existing?.rapidAction() ?: TriStateAction.KEEP) {
            TriStateAction.KEEP -> b.rbRapidKeep.isChecked = true
            TriStateAction.ENABLE -> b.rbRapidEnable.isChecked = true
            TriStateAction.DISABLE -> b.rbRapidDisable.isChecked = true
        }
        when (existing?.reservationAction() ?: TriStateAction.KEEP) {
            TriStateAction.KEEP -> b.rbResKeep.isChecked = true
            TriStateAction.ENABLE -> b.rbResEnable.isChecked = true
            TriStateAction.DISABLE -> b.rbResDisable.isChecked = true
        }

        b.cbSetHeatTemp.isChecked = existing?.targetHeatingTemp != null
        b.spinnerHeatTemp.visibility = if (b.cbSetHeatTemp.isChecked) View.VISIBLE else View.GONE
        b.cbSetWaterTemp.isChecked = existing?.targetWaterTemp != null
        b.spinnerWaterTemp.visibility = if (b.cbSetWaterTemp.isChecked) View.VISIBLE else View.GONE
        b.spinnerResPreset.visibility = if (b.rbResEnable.isChecked) View.VISIBLE else View.GONE

        if (existing != null) {
            b.etRuleName.setText(existing.name)
        }
        refreshVisibilityByMode()

        b.rgTargetMode.setOnCheckedChangeListener { _, _ ->
            refreshVisibilityByMode()
        }
        b.rgReservation.setOnCheckedChangeListener { _, checkedId ->
            b.spinnerResPreset.visibility = if (checkedId == R.id.rbResEnable) View.VISIBLE else View.GONE
        }
        b.cbSetHeatTemp.setOnCheckedChangeListener { _, isChecked ->
            b.spinnerHeatTemp.visibility = if (isChecked) View.VISIBLE else View.GONE
        }
        b.cbSetWaterTemp.setOnCheckedChangeListener { _, isChecked ->
            b.spinnerWaterTemp.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(if (existing == null) "新增模式定时切换" else "编辑定时规则")
            .setView(b.root)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并启用") { _, _ ->
                val mode = currentSelectedMode()
                val rapidAction = when (b.rgRapid.checkedRadioButtonId) {
                    R.id.rbRapidEnable -> TriStateAction.ENABLE
                    R.id.rbRapidDisable -> TriStateAction.DISABLE
                    else -> TriStateAction.KEEP
                }
                val resAction = when (b.rgReservation.checkedRadioButtonId) {
                    R.id.rbResEnable -> TriStateAction.ENABLE
                    R.id.rbResDisable -> TriStateAction.DISABLE
                    else -> TriStateAction.KEEP
                }
                val resPreset = if (resAction == TriStateAction.ENABLE && b.spinnerResPreset.selectedItemPosition in 1..5) {
                    b.spinnerResPreset.selectedItemPosition
                } else {
                    null
                }
                val heatTemp = if (mode.supportsHeatingTemp() && b.cbSetHeatTemp.isChecked && currentHeatTemps.isNotEmpty()) {
                    currentHeatTemps.getOrNull(b.spinnerHeatTemp.selectedItemPosition)
                } else {
                    null
                }
                val waterTemp = if (mode != G56TargetMode.POWER_OFF && b.cbSetWaterTemp.isChecked) {
                    waterTemps.getOrNull(b.spinnerWaterTemp.selectedItemPosition)
                } else {
                    null
                }

                val nameInput = b.etRuleName.text?.toString()?.trim().orEmpty()
                val finalName = nameInput.ifBlank { "切为${mode.displayName}" }

                val rule = ScheduleRule(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = finalName,
                    enabled = true,
                    hour = b.timePicker.hour,
                    minute = b.timePicker.minute,
                    daysOfWeek = selectedDays.sorted(),
                    targetModeCode = mode.code,
                    rapidHeatingActionCode = if (mode.supportsRapidHeating()) rapidAction.code else TriStateAction.KEEP.code,
                    reservationActionCode = resAction.code,
                    reservationPreset = resPreset,
                    targetHeatingTemp = heatTemp,
                    targetWaterTemp = waterTemp,
                    lastTriggeredAtMillis = existing?.lastTriggeredAtMillis ?: 0L
                )
                onSave(rule)
            }
            .show()
    }
}
