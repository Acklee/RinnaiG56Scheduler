package com.rinnai.g56scheduler.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rinnai.g56scheduler.R
import com.rinnai.g56scheduler.data.AppPreferences
import com.rinnai.g56scheduler.data.ExecutionLog
import com.rinnai.g56scheduler.data.ScheduleRule
import com.rinnai.g56scheduler.databinding.ActivityMainBinding
import com.rinnai.g56scheduler.rinnai.DeviceItem
import com.rinnai.g56scheduler.rinnai.G56Executor
import com.rinnai.g56scheduler.rinnai.G56LiveStatus
import com.rinnai.g56scheduler.rinnai.G56TargetMode
import com.rinnai.g56scheduler.rinnai.ProductIds
import com.rinnai.g56scheduler.rinnai.TriStateAction
import com.rinnai.g56scheduler.scheduler.RuleExecutionService
import com.rinnai.g56scheduler.scheduler.SchedulerManager
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPreferences
    private lateinit var scheduler: SchedulerManager
    private lateinit var executor: G56Executor
    private lateinit var ruleAdapter: ScheduleRuleAdapter
    private lateinit var logAdapter: ExecutionLogAdapter

    private val ioWorker = Executors.newCachedThreadPool()
    private var liveStatus: G56LiveStatus? = null

    private val notifyPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshHealthChecklist() }

    private val execFinishedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderCachedData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        prefs = AppPreferences(this)
        scheduler = SchedulerManager(this)
        executor = G56Executor(prefs)

        setupToolbar()
        setupLists()
        setupButtons()

        liveStatus = prefs.getCachedStatus()
        renderCachedData()
        refreshHealthChecklist()

        if (prefs.getSession().hasCredentials() && prefs.getSession().hasSelectedDevice()) {
            refreshLiveStatusAsync(showToastOnError = false)
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(RuleExecutionService.ACTION_EXECUTION_FINISHED)
        ContextCompat.registerReceiver(this, execFinishedReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        renderCachedData()
        refreshHealthChecklist()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(execFinishedReceiver) }
        super.onStop()
    }

    override fun onDestroy() {
        ioWorker.shutdownNow()
        super.onDestroy()
    }

    private fun setupToolbar() {
        b.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menu_account -> {
                    showAccountDialog()
                    true
                }
                R.id.menu_reschedule -> {
                    scheduler.rescheduleAll()
                    renderCachedData()
                    Toast.makeText(this, "已重新注册所有已启用定时的系统闹钟", Toast.LENGTH_SHORT).show()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupLists() {
        ruleAdapter = ScheduleRuleAdapter(
            onToggle = { rule, enabled ->
                val updated = rule.copy(enabled = enabled)
                prefs.upsertRule(updated)
                if (enabled) scheduler.scheduleRule(updated) else scheduler.cancelRule(updated.id)
                renderCachedData()
            },
            onRunNow = { rule ->
                if (!prefs.getSession().hasCredentials() || !prefs.getSession().hasSelectedDevice()) {
                    Toast.makeText(this, "请先登录并选择 G56 设备", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "已提交立即执行：${rule.name}", Toast.LENGTH_SHORT).show()
                    ContextCompat.startForegroundService(
                        this,
                        RuleExecutionService.buildExecuteIntent(this, rule.id, "手动测试")
                    )
                }
            },
            onEdit = { rule ->
                RuleEditorDialog.show(this, rule, liveStatus) { updated ->
                    prefs.upsertRule(updated)
                    scheduler.scheduleRule(updated)
                    renderCachedData()
                }
            },
            onDelete = { rule ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("删除规则")
                    .setMessage("确认删除「${rule.name}」吗？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除") { _, _ ->
                        scheduler.cancelRule(rule.id)
                        prefs.deleteRule(rule.id)
                        renderCachedData()
                    }
                    .show()
            }
        )
        b.rvRules.layoutManager = LinearLayoutManager(this)
        b.rvRules.adapter = ruleAdapter

        logAdapter = ExecutionLogAdapter { log ->
            MaterialAlertDialogBuilder(this)
                .setTitle("[${log.triggerSource}] ${log.ruleName}")
                .setMessage("${log.summary}\n\n${log.detail}")
                .setPositiveButton("关闭", null)
                .show()
        }
        b.rvLogs.layoutManager = LinearLayoutManager(this)
        b.rvLogs.adapter = logAdapter
    }

    private fun setupButtons() {
        b.swipeRefresh.setOnRefreshListener {
            if (prefs.getSession().hasCredentials()) {
                refreshLiveStatusAsync(showToastOnError = true)
            } else {
                b.swipeRefresh.isRefreshing = false
            }
        }

        b.btnLogin.setOnClickListener { performLogin() }
        b.btnRefreshStatus.setOnClickListener { refreshLiveStatusAsync(showToastOnError = true) }
        b.btnSwitchDevice.setOnClickListener { loadAndPickDevice() }

        b.btnPermExactAlarm.setOnClickListener { requestExactAlarmPermission() }
        b.btnPermNotify.setOnClickListener { requestNotificationPermission() }
        b.btnPermBattery.setOnClickListener { requestBatteryOptimizationExemption() }
        b.btnVivoGuide.setOnClickListener { showVivoGuideDialog() }

        b.btnInsertSampleRules.setOnClickListener { confirmInsertSampleRules() }
        b.btnClearLogs.setOnClickListener {
            prefs.clearLogs()
            renderCachedData()
        }

        b.fabAddRule.setOnClickListener {
            RuleEditorDialog.show(this, null, liveStatus) { created ->
                prefs.upsertRule(created)
                scheduler.scheduleRule(created)
                renderCachedData()
            }
        }
    }

    private fun performLogin() {
        val phone = b.etPhone.text?.toString()?.trim().orEmpty()
        val password = b.etPassword.text?.toString().orEmpty()
        if (phone.length < 6 || password.isEmpty()) {
            Toast.makeText(this, "请输入手机号和林内智家密码", Toast.LENGTH_SHORT).show()
            return
        }
        b.btnLogin.isEnabled = false
        b.btnLogin.text = "登录中..."

        ioWorker.execute {
            val result = runCatching { executor.loginAndLoadDevices(phone, password) }
            runOnUiThread {
                b.btnLogin.isEnabled = true
                b.btnLogin.text = "登录并读取 G56 设备"
                result.onSuccess { (session, devices) ->
                    b.etPassword.setText("")
                    if (devices.isEmpty()) {
                        Toast.makeText(this, "登录成功，但账号下未绑定设备", Toast.LENGTH_LONG).show()
                    } else {
                        val g56Count = devices.count { it.isG56Series() }
                        Toast.makeText(
                            this,
                            "登录成功（${devices.size} 台设备，其中 G56 系列 $g56Count 台）",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (session.hasSelectedDevice()) {
                            refreshLiveStatusAsync(showToastOnError = true)
                        } else {
                            showDevicePickerDialog(devices)
                        }
                    }
                    renderCachedData()
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "登录失败", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun refreshLiveStatusAsync(showToastOnError: Boolean) {
        b.btnRefreshStatus.isEnabled = false
        ioWorker.execute {
            val result = runCatching { executor.fetchLiveStatus() }
            runOnUiThread {
                b.swipeRefresh.isRefreshing = false
                b.btnRefreshStatus.isEnabled = true
                result.onSuccess { status ->
                    liveStatus = status
                    renderCachedData()
                }.onFailure { err ->
                    if (showToastOnError) {
                        Toast.makeText(this, err.message ?: "刷新失败", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun loadAndPickDevice() {
        b.btnSwitchDevice.isEnabled = false
        ioWorker.execute {
            val result = runCatching { executor.fetchDevices() }
            runOnUiThread {
                b.btnSwitchDevice.isEnabled = true
                result.onSuccess { (_, devices) ->
                    showDevicePickerDialog(devices)
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "获取设备失败", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showDevicePickerDialog(devices: List<DeviceItem>) {
        if (devices.isEmpty()) {
            Toast.makeText(this, "当前账号没有绑定设备", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = devices.map { d ->
            val tag = if (d.isG56Series()) "[G56] " else "[其他] "
            val state = if (d.isDeviceOnline()) "在线" else "离线"
            "$tag${d.name ?: "未命名"} ($state)\nMAC: ${d.mac.orEmpty()}"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("选择要控制的设备")
            .setItems(labels) { _, which ->
                val chosen = devices[which]
                val current = prefs.getSession()
                prefs.saveSession(
                    current.copy(
                        selectedMac = chosen.mac.orEmpty(),
                        selectedName = chosen.name ?: chosen.mac.orEmpty(),
                        selectedClassId = chosen.classID ?: ProductIds.G56,
                        selectedAuthCode = chosen.authCode.orEmpty()
                    )
                )
                refreshLiveStatusAsync(showToastOnError = true)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun renderCachedData() {
        val session = prefs.getSession()
        val loggedIn = session.hasCredentials()
        b.cardLogin.visibility = if (loggedIn) View.GONE else View.VISIBLE
        b.cardDevice.visibility = if (loggedIn) View.VISIBLE else View.GONE

        if (loggedIn) {
            if (b.etPhone.text.isNullOrBlank()) {
                b.etPhone.setText(session.phone)
            }
            val status = liveStatus ?: prefs.getCachedStatus()
            liveStatus = status

            b.tvDeviceName.text = status?.name ?: session.selectedName.ifBlank { "林内 G56" }
            val classLabel = when (status?.classId ?: session.selectedClassId) {
                ProductIds.G56 -> "G56"
                ProductIds.G56_ZR -> "G56-ZR"
                else -> status?.classId ?: session.selectedClassId
            }
            val syncTime = status?.updatedAtMillis?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(HH_MM_SS)
            } ?: "--:--:--"
            b.tvDeviceMeta.text = "型号: $classLabel · MAC: ${session.selectedMac} · 更新: $syncTime"

            val online = status?.online == true
            b.tvOnlineBadge.text = if (online) "在线" else "离线"
            b.tvOnlineBadge.setTextColor(ContextCompat.getColor(this, if (online) R.color.status_ok else R.color.status_err))
            b.tvOnlineBadge.setBackgroundColor(ContextCompat.getColor(this, if (online) R.color.status_ok_bg else R.color.status_err_bg))

            b.tvModeBanner.text = if (status != null) {
                "当前状态：${status.describeOperationMode()} (op=0x${status.operationModeHex})"
            } else {
                "当前状态：下拉或点击刷新读取实时参数"
            }

            if (status != null) {
                val spec = status.currentHeatingTempSpec()
                val heatSet = status.activeHeatingTargetTemp()?.let { "${it}℃" } ?: "--"
                val heatOut = status.heatingOutletWaterTemp?.let { "${it}℃" } ?: "--"
                val dhwSet = status.hotWaterTemp?.let { "${it}℃" } ?: "--"
                val dhwOut = status.hotWaterOutletWaterTemp?.let { "${it}℃" } ?: "--"
                b.tvTempSummary.text =
                    "采暖(${spec.controlLabel})：设定 $heatSet · 出水 $heatOut\n生活热水：设定 $dhwSet · 出水 $dhwOut"

                val resState = if (status.reservationScheduleEnabled) "开启" else "关闭"
                val presetText = status.reservationPreset?.let { p ->
                    ProductIds.RESERVATION_PRESET_NAMES.firstOrNull { it.first == p }?.second
                }
                b.tvReservationSummary.text =
                    "原厂采暖预约开关：$resState${if (presetText != null) "（预设：$presetText）" else ""}"
            } else {
                b.tvTempSummary.text = "采暖温度：--  |  生活热水：--"
                b.tvReservationSummary.text = "原厂采暖预约开关：--"
            }
        }

        val rules = prefs.getRules()
        b.tvEmptyRules.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        ruleAdapter.submit(rules)

        val logs = prefs.getLogs()
        b.tvEmptyLogs.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
        logAdapter.submit(logs)
    }

    private fun refreshHealthChecklist() {
        val exactOk = scheduler.canScheduleExactAlarms()
        val notifyOk = scheduler.hasNotificationPermission()
        val batteryOk = scheduler.isIgnoringBatteryOptimizations()

        stylePermButton(b.btnPermExactAlarm, "精确闹钟", exactOk)
        stylePermButton(b.btnPermNotify, "通知权限", notifyOk)
        stylePermButton(b.btnPermBattery, "电池优化", batteryOk)
    }

    private fun stylePermButton(btn: com.google.android.material.button.MaterialButton, title: String, ok: Boolean) {
        btn.text = if (ok) "$title ✓" else "$title !"
        val color = ContextCompat.getColor(this, if (ok) R.color.status_ok else R.color.status_warn)
        btn.setTextColor(color)
        btn.setStrokeColorResource(if (ok) R.color.status_ok else R.color.status_warn)
    }

    private fun requestExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (scheduler.canScheduleExactAlarms()) {
                Toast.makeText(this, "精确闹钟权限已开启", Toast.LENGTH_SHORT).show()
                return
            }
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        } else {
            Toast.makeText(this, "当前系统默认支持精确闹钟", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (scheduler.hasNotificationPermission()) {
                Toast.makeText(this, "通知权限已开启", Toast.LENGTH_SHORT).show()
            } else {
                notifyPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            Toast.makeText(this, "通知权限已开启", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        if (scheduler.isIgnoringBatteryOptimizations()) {
            Toast.makeText(this, "已加入电池优化白名单", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun showVivoGuideDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("vivo / OriginOS 定时保活设置建议")
            .setMessage(
                "本 App 使用系统级闹钟（AlarmClock）+ 前台服务直接请求林内云端，不依赖电脑，但 vivo 手机系统会默认清理后台应用，请做一次以下设置：\n\n" +
                    "1. 本页「精确闹钟」「通知权限」「电池优化」尽量全部点成绿色 ✓\n" +
                    "2. 手机「设置 -> 应用 -> 本应用 -> 耗电管理/电池」：设为「允许后台高耗电（无限制）」\n" +
                    "3. 手机「i管家 -> 应用管理 -> 权限管理 -> 自启动」：允许「林内G56定时助手」自启动\n\n" +
                    "设置完成后，哪怕划掉任务栏或手机息屏，到点也会由系统唤醒执行切换并发送结果通知。"
            )
            .setNegativeButton("关闭", null)
            .setPositiveButton("打开应用详情页") { _, _ ->
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            .show()
    }

    private fun showAccountDialog() {
        val s = prefs.getSession()
        val msg = if (s.hasCredentials()) {
            "当前账号：${s.phone}\n当前设备：${s.selectedName} (${s.selectedMac})"
        } else {
            "当前尚未登录账号"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("账号与设备")
            .setMessage(msg)
            .setNegativeButton("关闭", null)
            .apply {
                if (s.hasCredentials()) {
                    setPositiveButton("退出并重登") { _, _ ->
                        prefs.clearSession()
                        liveStatus = null
                        renderCachedData()
                    }
                }
            }
            .show()
    }

    private fun confirmInsertSampleRules() {
        MaterialAlertDialogBuilder(this)
            .setTitle("填入常用示例方案")
            .setMessage("将添加 4 条默认关闭的示例规则（早起普通采暖、白天节能、深夜只留热水、清晨关闭只留热水/按需调整），方便您直接勾选时间后开启，不会影响现有规则。")
            .setNegativeButton("取消", null)
            .setPositiveButton("添加示例") { _, _ ->
                val samples = listOf(
                    ScheduleRule(
                        name = "早上切回普通采暖",
                        enabled = false,
                        hour = 7,
                        minute = 0,
                        daysOfWeek = listOf(1, 2, 3, 4, 5, 6, 7),
                        targetModeCode = G56TargetMode.NORMAL_HEATING.code,
                        rapidHeatingActionCode = TriStateAction.DISABLE.code,
                        reservationActionCode = TriStateAction.KEEP.code,
                        targetHeatingTemp = 48
                    ),
                    ScheduleRule(
                        name = "上班后切为外出模式",
                        enabled = false,
                        hour = 9,
                        minute = 0,
                        daysOfWeek = listOf(1, 2, 3, 4, 5),
                        targetModeCode = G56TargetMode.OUTDOOR_MODE.code,
                        reservationActionCode = TriStateAction.KEEP.code
                    ),
                    ScheduleRule(
                        name = "回家前提前节能预热",
                        enabled = false,
                        hour = 17,
                        minute = 30,
                        daysOfWeek = listOf(1, 2, 3, 4, 5),
                        targetModeCode = G56TargetMode.ECO_HEATING.code,
                        reservationActionCode = TriStateAction.KEEP.code,
                        targetHeatingTemp = 45
                    ),
                    ScheduleRule(
                        name = "夜间关采暖仅留热水",
                        enabled = false,
                        hour = 23,
                        minute = 30,
                        daysOfWeek = listOf(1, 2, 3, 4, 5, 6, 7),
                        targetModeCode = G56TargetMode.HOT_WATER_ONLY.code,
                        reservationActionCode = TriStateAction.DISABLE.code
                    )
                )
                samples.forEach { prefs.upsertRule(it) }
                renderCachedData()
                Toast.makeText(this, "已添加示例规则（默认未启用，编辑确认后打开开关即可生效）", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    companion object {
        private val HH_MM_SS = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
