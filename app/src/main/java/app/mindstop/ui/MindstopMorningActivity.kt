package app.mindstop.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.text.InputType
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mindstop.core.MorningAlarm
import app.mindstop.core.MorningJoyPreset
import app.mindstop.core.MorningState
import app.mindstop.core.MorningStatsSummary
import app.mindstop.core.MorningV2Settings
import app.mindstop.core.WakeupConfirmMethod
import app.mindstop.service.MindstopAlarmReceiver
import app.mindstop.service.MindstopAlarmScheduler
import app.mindstop.service.MindstopAlarmService
import app.mindstop.service.MorningRepository
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.ActivityMindstopMorningBinding
import java.util.Date

/**
 * Morning Activation & Alarm Manager hub (Morning Activation V2).
 * Includes permission diagnostics, configurable V2 stage/wake-check/reward parameters,
 * local 7/14/30-day behavioral trend stats, alarm scheduling, and bedtime-morning records.
 */
class MindstopMorningActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMindstopMorningBinding
    private lateinit var repo: MorningRepository
    private var activeSessionId: Long? = null
    private var activeSessionState: MorningState? = null
    private var todayCompletedWall: Long? = null
    private var statsDaysWindow = 7
    private var currentV2Settings: MorningV2Settings = MorningV2Settings()
    private var lastAlarms: List<MorningAlarm> = emptyList()

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            OemPermissionRouter.openNotifications(this)
        } else {
            updatePermissionHealthBanner()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMindstopMorningBinding.inflate(layoutInflater)
        setContentView(binding.root)
        MindstopUi.applySystemBarInsets(this, binding.morningRoot)
        MindstopUi.setupToolbar(this, binding.morningToolbar, R.string.mindstop_morning_title)

        repo = MorningRepository(this)

        binding.morningExactFixBtn.setOnClickListener {
            val pm = getSystemService(PowerManager::class.java)
            when {
                !OemPermissionRouter.areNotificationsAllowed(this) -> {
                    val runtimeDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    if (runtimeDenied) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        OemPermissionRouter.openNotifications(this)
                    }
                }
                MindstopUi.isMiuiShowWhenLockedAllowed(this) == false -> OemPermissionRouter.openLockscreenDisplay(this)
                !OemPermissionRouter.canUseFullScreenIntent(this) -> OemPermissionRouter.openFullScreenIntent(this)
                !MindstopAlarmScheduler.canScheduleExact(this) -> OemPermissionRouter.openExactAlarm(this)
                pm != null && !pm.isIgnoringBatteryOptimizations(packageName) -> OemPermissionRouter.openBatteryOptimization(this)
                else -> startActivity(Intent(this, MindstopDiagnosticsActivity::class.java))
            }
        }
        binding.morningActiveCard.setOnClickListener {
            val sid = activeSessionId ?: return@setOnClickListener
            startActivity(
                Intent(this, MindstopMorningActivationActivity::class.java)
                    .putExtra(MindstopAlarmReceiver.EXTRA_SESSION_ID, sid)
            )
        }
        binding.morningAddAlarm.setOnClickListener { openAlarmEditor(null) }
        binding.morningSyncSleepPlan.setOnClickListener { syncFromSleepPlan() }
        binding.morningV2SettingsBtn.setOnClickListener { openV2SettingsDialog() }

        binding.morningStats7d.setOnClickListener { selectStatsWindow(7) }
        binding.morningStats14d.setOnClickListener { selectStatsWindow(14) }
        binding.morningStats30d.setOnClickListener { selectStatsWindow(30) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repo.observeAlarms().collectLatest { alarms ->
                    renderAlarms(alarms)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (MindstopAlarmService.isRinging()) {
            startActivity(
                Intent(this, MindstopAlarmRingActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MindstopAlarmReceiver.EXTRA_ALARM_ID, MindstopAlarmService.activeAlarmId)
                    .putExtra(MindstopAlarmReceiver.EXTRA_SESSION_ID, MindstopAlarmService.activeSessionId)
            )
            return
        }
        updatePermissionHealthBanner()
        refreshActiveStatsAndLinks()
    }

    private fun updatePermissionHealthBanner() {
        val issues = ArrayList<String>(3)
        if (!MindstopAlarmScheduler.canScheduleExact(this)) {
            issues.add(getString(R.string.mindstop_morning_health_exact))
        }
        if (!OemPermissionRouter.areNotificationsAllowed(this)) {
            issues.add(getString(R.string.mindstop_morning_health_notif))
        }
        if (MindstopUi.isMiuiShowWhenLockedAllowed(this) == false) {
            issues.add(getString(R.string.mindstop_morning_health_lockscreen))
        }
        if (!OemPermissionRouter.canUseFullScreenIntent(this)) {
            issues.add(getString(R.string.mindstop_morning_health_fullscreen))
        }
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            issues.add(getString(R.string.mindstop_morning_health_battery))
        }
        if (issues.isEmpty()) {
            binding.morningExactWarnCard.visibility = View.GONE
        } else {
            binding.morningExactWarnCard.visibility = View.VISIBLE
            binding.morningHealthWarnText.text = getString(
                R.string.mindstop_morning_health_summary,
                issues.joinToString(" · ")
            )
        }
    }

    private fun selectStatsWindow(days: Int) {
        statsDaysWindow = days
        refreshStatsOnly()
    }

    private fun styleStatsWindowTabs() {
        val primary = MaterialColors.getColor(binding.morningStats7d, com.google.android.material.R.attr.colorPrimary)
        val onPrimary = MaterialColors.getColor(binding.morningStats7d, com.google.android.material.R.attr.colorOnPrimary)
        val onSurface = MaterialColors.getColor(binding.morningStats7d, com.google.android.material.R.attr.colorOnSurface)
        val outline = MaterialColors.getColor(binding.morningStats7d, com.google.android.material.R.attr.colorOutline)
        val dp1 = dp(1).coerceAtLeast(1)

        fun applyTab(btn: MaterialButton, selected: Boolean) {
            btn.alpha = 1f
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(primary)
                btn.setTextColor(onPrimary)
                btn.strokeWidth = 0
                btn.setTypeface(null, Typeface.BOLD)
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                btn.setTextColor(onSurface)
                btn.strokeColor = ColorStateList.valueOf(outline)
                btn.strokeWidth = dp1
                btn.setTypeface(null, Typeface.NORMAL)
            }
        }
        applyTab(binding.morningStats7d, statsDaysWindow == 7)
        applyTab(binding.morningStats14d, statsDaysWindow == 14)
        applyTab(binding.morningStats30d, statsDaysWindow == 30)
    }

    private fun refreshStatsOnly() {
        styleStatsWindowTabs()
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                repo.loadStatsSummary(statsDaysWindow, System.currentTimeMillis())
            }
            renderStats(summary)
        }
    }

    private fun refreshActiveStatsAndLinks() {
        styleStatsWindowTabs()
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val cfg = withContext(Dispatchers.IO) { repo.loadSettings() }
            currentV2Settings = cfg
            val active = withContext(Dispatchers.IO) { repo.activeSession(now) }
            activeSessionId = active?.id
            activeSessionState = active?.status
            todayCompletedWall = withContext(Dispatchers.IO) { repo.latestCompletedToday(now) }
            if (lastAlarms.isNotEmpty()) renderAlarms(lastAlarms)
            val showResume = active != null && active.status.isInActivation
            binding.morningActiveCard.visibility = if (showResume) View.VISIBLE else View.GONE
            if (showResume && active != null) {
                binding.morningActiveBannerText.text = getString(
                    R.string.mindstop_morning_resume_stage,
                    stateLabel(active.status)
                )
            }
            val summary = withContext(Dispatchers.IO) { repo.loadStatsSummary(statsDaysWindow, now) }
            renderStats(summary)
            val links = withContext(Dispatchers.IO) { repo.loadRecentLinks(7) }
            renderLinks(links)
        }
    }

    private fun renderStats(s: MorningStatsSummary) {
        if (s.totalSessions == 0) {
            binding.morningStatsBody.setText(R.string.mindstop_morning_stats_empty)
            return
        }
        val ratingStr = if (s.avgWakefulnessRating > 0f) "%.1f / 5".format(s.avgWakefulnessRating) else getString(R.string.mindstop_morning_stats_unrated)
        binding.morningStatsBody.text = getString(
            R.string.mindstop_morning_stats_detail,
            s.daysWindow,
            s.totalSessions,
            s.completionRatePercent,
            s.avgWakeConfirmMin,
            s.totalExtendedCount,
            s.totalExtendedMinutes,
            s.totalWakeCheckTimeouts,
            s.avgPrepMin,
            s.avgPostWakeDistractionMin,
            ratingStr
        )
    }

    private fun openV2SettingsDialog() {
        lifecycleScope.launch {
            val current = withContext(Dispatchers.IO) { repo.loadSettings() }
            val scroll = ScrollView(this@MindstopMorningActivity)
            val form = LinearLayout(this@MindstopMorningActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(8))
            }

            fun numField(hintRes: Int, value: Int): EditText = EditText(this@MindstopMorningActivity).apply {
                setHint(hintRes)
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
            }

            val s1Window = numField(R.string.mindstop_morning_cfg_s1_window, current.stage1WindowMin)
            val s1Unlock = numField(R.string.mindstop_morning_cfg_s1_unlock, current.stage1UnlockMin)
            val s1Reaction = numField(R.string.mindstop_morning_cfg_s1_reaction, current.stage1ReactionMin)
            val s1Repeat = numField(R.string.mindstop_morning_cfg_s1_repeat, current.stage1RepeatIntervalMin)
            val latestWake = EditText(this@MindstopMorningActivity).apply {
                setHint(R.string.mindstop_morning_cfg_latest_wake)
                setText(
                    if (current.latestWakeMinuteOfDay in 0..1439) {
                        "%02d:%02d".format(current.latestWakeMinuteOfDay / 60, current.latestWakeMinuteOfDay % 60)
                    } else ""
                )
            }
            val s2Duration = numField(R.string.mindstop_morning_cfg_s2_duration, current.stage2DurationMin)
            val s2MinPrep = numField(R.string.mindstop_morning_cfg_s2_min, current.stage2MinPrepMin)
            val wcDelay = numField(R.string.mindstop_morning_cfg_wc_delay, current.wakeCheckDelayMin)
            val wcWindow = numField(R.string.mindstop_morning_cfg_wc_window, current.wakeCheckWindowMin)
            val stepSwitch = MaterialSwitch(this@MindstopMorningActivity).apply {
                setText(R.string.mindstop_morning_cfg_step_switch)
                isChecked = current.stepProofEnabled
            }
            val stepThreshold = numField(R.string.mindstop_morning_cfg_step_count, current.stepProofThreshold)
            val s3Switch = MaterialSwitch(this@MindstopMorningActivity).apply {
                setText(R.string.mindstop_morning_cfg_s3_switch)
                isChecked = current.stage3Enabled
            }
            val s3Instant = numField(R.string.mindstop_morning_cfg_s3_instant, current.stage3InstantMin)
            val delayedUnlock = EditText(this@MindstopMorningActivity).apply {
                setHint(R.string.mindstop_morning_cfg_delayed_unlock)
                setText("%02d:%02d".format(current.morningRestrictEndMinute / 60, current.morningRestrictEndMinute % 60))
            }
            val customPrep = EditText(this@MindstopMorningActivity).apply {
                setHint(R.string.mindstop_morning_cfg_custom_prep)
                setText(current.customPrepItems)
            }

            listOf(
                s1Window, s1Unlock, s1Reaction, s1Repeat, latestWake,
                s2Duration, s2MinPrep, wcDelay, wcWindow,
                stepSwitch, stepThreshold, s3Switch, s3Instant,
                delayedUnlock, customPrep
            ).forEach { form.addView(it) }
            scroll.addView(form)

            MaterialAlertDialogBuilder(this@MindstopMorningActivity)
                .setTitle(R.string.mindstop_morning_v2_settings_btn)
                .setView(scroll)
                .setPositiveButton(R.string.mindstop_rule_save) { _, _ ->
                    val latestMin = parseHhMm(latestWake.text?.toString()) ?: -1
                    val unlockMin = parseHhMm(delayedUnlock.text?.toString()) ?: current.morningRestrictEndMinute
                    val updated = MorningV2Settings(
                        stage1WindowMin = s1Window.text?.toString()?.toIntOrNull()?.coerceIn(5, 60) ?: current.stage1WindowMin,
                        stage1UnlockMin = s1Unlock.text?.toString()?.toIntOrNull()?.coerceIn(1, 30) ?: current.stage1UnlockMin,
                        stage1ReactionMin = s1Reaction.text?.toString()?.toIntOrNull()?.coerceIn(1, 30) ?: current.stage1ReactionMin,
                        stage1RepeatIntervalMin = s1Repeat.text?.toString()?.toIntOrNull()?.coerceIn(2, 30) ?: current.stage1RepeatIntervalMin,
                        stage2DurationMin = s2Duration.text?.toString()?.toIntOrNull()?.coerceIn(5, 90) ?: current.stage2DurationMin,
                        stage2MinPrepMin = s2MinPrep.text?.toString()?.toIntOrNull()?.coerceIn(0, 60) ?: current.stage2MinPrepMin,
                        wakeCheckDelayMin = wcDelay.text?.toString()?.toIntOrNull()?.coerceIn(1, 30) ?: current.wakeCheckDelayMin,
                        wakeCheckWindowMin = wcWindow.text?.toString()?.toIntOrNull()?.coerceIn(1, 20) ?: current.wakeCheckWindowMin,
                        stepProofEnabled = stepSwitch.isChecked,
                        stepProofThreshold = stepThreshold.text?.toString()?.toIntOrNull()?.coerceIn(10, 200) ?: current.stepProofThreshold,
                        stage3Enabled = s3Switch.isChecked,
                        stage3InstantMin = s3Instant.text?.toString()?.toIntOrNull()?.coerceIn(1, 30) ?: current.stage3InstantMin,
                        delayedBonusMinutes = current.delayedBonusMinutes,
                        morningRestrictEndMinute = unlockMin,
                        latestWakeMinuteOfDay = latestMin,
                        customPrepItems = customPrep.text?.toString()?.trim().orEmpty()
                    )
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { repo.saveSettings(updated, System.currentTimeMillis()) }
                        currentV2Settings = updated
                        if (lastAlarms.isNotEmpty()) renderAlarms(lastAlarms)
                        Toast.makeText(this@MindstopMorningActivity, R.string.mindstop_cs_saved, Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun parseHhMm(raw: String?): Int? {
        val cleaned = raw?.trim().orEmpty().replace('：', ':')
        if (cleaned.isBlank()) return null
        val parts = cleaned.split(':')
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        if (parts.size != 2 || h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    private fun syncFromSleepPlan() {
        lifecycleScope.launch {
            val synced = withContext(Dispatchers.IO) {
                val list = repo.syncAlarmsFromSleepPlan(
                    workdayLabel = getString(R.string.mindstop_morning_workday_label),
                    weekendLabel = getString(R.string.mindstop_morning_weekend_label),
                    nowWall = System.currentTimeMillis()
                )
                for (a in list) MindstopAlarmScheduler.schedule(this@MindstopMorningActivity, a)
                list
            }
            Toast.makeText(
                this@MindstopMorningActivity,
                getString(R.string.mindstop_morning_synced_toast, synced.size),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun renderAlarms(alarms: List<MorningAlarm>) {
        lastAlarms = alarms
        val container = binding.morningAlarmsContainer
        container.removeAllViews()
        val onSurface = MaterialColors.getColor(container, com.google.android.material.R.attr.colorOnSurface)
        val onVariant = MaterialColors.getColor(container, com.google.android.material.R.attr.colorOnSurfaceVariant)
        if (alarms.isEmpty()) {
            container.addView(TextView(this).apply {
                setText(R.string.mindstop_morning_alarms_empty)
                setTextColor(onVariant)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            })
            return
        }
        for (alarm in alarms) {
            val card = buildCard()
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(12))
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val timeView = TextView(this).apply {
                text = "%02d:%02d".format(alarm.hour, alarm.minute)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val toggle = MaterialSwitch(this).apply {
                isChecked = alarm.enabled
                setOnCheckedChangeListener { _, checked ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        val updated = repo.saveAlarm(alarm.copy(enabled = checked), System.currentTimeMillis())
                        MindstopAlarmScheduler.schedule(this@MindstopMorningActivity, updated)
                    }
                }
            }
            top.addView(timeView)
            top.addView(toggle)
            col.addView(top)

            val meta = TextView(this).apply {
                val labelPart = alarm.label.ifBlank { getString(R.string.mindstop_morning_ring_default_label) }
                val stageSummary = if (currentV2Settings.stage3Enabled) {
                    getString(
                        R.string.mindstop_morning_alarm_stages_3,
                        currentV2Settings.stage1WindowMin,
                        currentV2Settings.stage2DurationMin,
                        currentV2Settings.stage3InstantMin
                    )
                } else {
                    getString(
                        R.string.mindstop_morning_alarm_stages_2,
                        currentV2Settings.stage1WindowMin,
                        currentV2Settings.stage2DurationMin
                    )
                }
                text = getString(
                    R.string.mindstop_morning_alarm_meta_v2,
                    labelPart,
                    repeatLabel(alarm.repeatDaysMask),
                    methodLabel(alarm.dismissMethod),
                    stageSummary
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(onVariant)
                setPadding(0, dp(4), 0, dp(8))
            }
            col.addView(meta)

            val statusView = TextView(this).apply {
                text = alarmStatusText(alarm)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(
                    if (alarm.enabled) MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary)
                    else onVariant
                )
                setPadding(0, 0, 0, dp(8))
            }
            col.addView(statusView)

            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val editBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.mindstop_morning_edit_btn)
                setOnClickListener { openAlarmEditor(alarm) }
            }
            val testBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.mindstop_morning_test_10s_btn)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.marginStart = dp(8)
                layoutParams = lp
                setOnClickListener {
                    MindstopAlarmScheduler.scheduleTestRingInSeconds(this@MindstopMorningActivity, alarm.id, 10)
                    Toast.makeText(this@MindstopMorningActivity, R.string.mindstop_morning_test_10s_toast, Toast.LENGTH_LONG).show()
                }
            }
            actions.addView(editBtn)
            actions.addView(testBtn)
            col.addView(actions)
            card.addView(col)
            container.addView(card)
        }
    }

    private fun openAlarmEditor(existing: MorningAlarm?) {
        val base = existing ?: MorningAlarm()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val timeInput = EditText(this).apply {
            hint = getString(R.string.mindstop_morning_editor_time_hint)
            setText("%02d:%02d".format(base.hour, base.minute))
        }
        val labelInput = EditText(this).apply {
            hint = getString(R.string.mindstop_morning_editor_label_hint)
            setText(base.label)
        }
        val repeatOptions = listOf(
            MorningAlarm.WORKDAYS_MASK to getString(R.string.mindstop_morning_repeat_workdays),
            MorningAlarm.WEEKEND_MASK to getString(R.string.mindstop_morning_repeat_weekend),
            MorningAlarm.EVERYDAY_MASK to getString(R.string.mindstop_morning_repeat_daily),
            MorningAlarm.ONCE_MASK to getString(R.string.mindstop_morning_repeat_once)
        )
        val repeatSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MindstopMorningActivity, android.R.layout.simple_spinner_dropdown_item, repeatOptions.map { it.second })
            setSelection(repeatOptions.indexOfFirst { it.first == base.repeatDaysMask }.coerceAtLeast(0))
        }
        val methodOptions = listOf(
            WakeupConfirmMethod.MANUAL to methodLabel(WakeupConfirmMethod.MANUAL),
            WakeupConfirmMethod.MATH to methodLabel(WakeupConfirmMethod.MATH),
            WakeupConfirmMethod.STEPS to methodLabel(WakeupConfirmMethod.STEPS),
            WakeupConfirmMethod.QR to methodLabel(WakeupConfirmMethod.QR),
            WakeupConfirmMethod.NFC to methodLabel(WakeupConfirmMethod.NFC)
        )
        val methodSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MindstopMorningActivity, android.R.layout.simple_spinner_dropdown_item, methodOptions.map { it.second })
            setSelection(methodOptions.indexOfFirst { it.first == base.dismissMethod }.coerceAtLeast(0))
        }
        val joyOptions = listOf(
            MorningJoyPreset.MUSIC.code to getString(R.string.mindstop_morning_joy_music),
            MorningJoyPreset.AUDIOBOOK.code to getString(R.string.mindstop_morning_joy_audiobook),
            MorningJoyPreset.BREAKFAST.code to getString(R.string.mindstop_morning_joy_breakfast),
            MorningJoyPreset.SHORT_GAME.code to getString(R.string.mindstop_morning_joy_game),
            MorningJoyPreset.MARKET.code to getString(R.string.mindstop_morning_joy_market),
            MorningJoyPreset.GROWTH_GARDEN.code to getString(R.string.mindstop_morning_joy_garden)
        )
        val joySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MindstopMorningActivity, android.R.layout.simple_spinner_dropdown_item, joyOptions.map { it.second })
            setSelection(joyOptions.indexOfFirst { it.first == base.joyActivity }.coerceAtLeast(0))
        }
        val gradualInput = EditText(this).apply {
            hint = getString(R.string.mindstop_morning_editor_gradual_hint)
            setText(base.gradualVolumeSeconds.toString())
        }
        val backupSwitch = MaterialSwitch(this).apply {
            setText(R.string.mindstop_morning_editor_backup_switch)
            isChecked = base.backupReminderEnabled
        }

        form.addView(timeInput)
        form.addView(labelInput)
        form.addView(repeatSpinner)
        form.addView(methodSpinner)
        form.addView(joySpinner)
        form.addView(gradualInput)
        form.addView(backupSwitch)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) R.string.mindstop_morning_add_alarm else R.string.mindstop_morning_edit_btn)
            .setView(form)
            .setPositiveButton(R.string.mindstop_rule_save) { _, _ ->
                val parts = timeInput.text?.toString()?.trim().orEmpty().replace('：', ':').split(':')
                val h = parts.getOrNull(0)?.toIntOrNull()
                val m = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size != 2 || h == null || m == null || h !in 0..23 || m !in 0..59) {
                    Toast.makeText(this, R.string.mindstop_bedtime_invalid, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val gradual = gradualInput.text?.toString()?.trim()?.toIntOrNull()?.coerceIn(0, 120) ?: 30
                val updated = base.copy(
                    hour = h,
                    minute = m,
                    label = labelInput.text?.toString()?.trim().orEmpty(),
                    repeatDaysMask = repeatOptions[repeatSpinner.selectedItemPosition].first,
                    dismissMethod = methodOptions[methodSpinner.selectedItemPosition].first,
                    joyActivity = joyOptions[joySpinner.selectedItemPosition].first,
                    gradualVolumeSeconds = gradual,
                    backupReminderEnabled = backupSwitch.isChecked,
                    enabled = true
                )
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        val saved = repo.saveAlarm(updated, System.currentTimeMillis())
                        MindstopAlarmScheduler.schedule(this@MindstopMorningActivity, saved)
                    }
                    Toast.makeText(this@MindstopMorningActivity, R.string.mindstop_morning_alarm_saved, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)

        if (existing != null) {
            builder.setNeutralButton(R.string.mindstop_rule_delete) { _, _ ->
                if (MindstopAlarmService.activeAlarmId == existing.id) {
                    MindstopAlarmService.stop(this@MindstopMorningActivity)
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    MindstopAlarmScheduler.cancel(this@MindstopMorningActivity, existing.id)
                    repo.deleteAlarm(existing.id, System.currentTimeMillis())
                }
            }
        }
        builder.show()
    }

    private fun renderLinks(links: List<MorningRepository.NightMorningLink>) {
        val container = binding.morningLinksContainer
        container.removeAllViews()
        val onSurface = MaterialColors.getColor(container, com.google.android.material.R.attr.colorOnSurface)
        val onVariant = MaterialColors.getColor(container, com.google.android.material.R.attr.colorOnSurfaceVariant)
        if (links.isEmpty()) {
            container.addView(TextView(this).apply {
                setText(R.string.mindstop_morning_links_empty)
                setTextColor(onVariant)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            })
            return
        }
        val timeFmt = DateFormat.getTimeFormat(this)
        for (item in links) {
            val s = item.session
            val card = buildCard()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val wakeTime = s.completedWall?.let { timeFmt.format(Date(it)) } ?: timeFmt.format(Date(s.ringStartedWall))
            box.addView(TextView(this).apply {
                text = getString(R.string.mindstop_morning_link_header, s.dayKey, stateLabel(s.status), wakeTime)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(onSurface)
            })
            val nightOver = item.previousNight?.overtimeMinutes ?: 0
            box.addView(TextView(this).apply {
                text = getString(R.string.mindstop_morning_link_detail, nightOver, s.responseDelaySec)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onVariant)
                setPadding(0, dp(4), 0, 0)
            })
            card.addView(box)
            container.addView(card)
        }
    }

    private fun buildCard(): MaterialCardView = MaterialCardView(this).apply {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10)
        layoutParams = lp
        radius = dp(16).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        strokeColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
        setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow))
    }

    private fun alarmStatusText(alarm: MorningAlarm): String {
        if (!alarm.enabled) return getString(R.string.mindstop_morning_alarm_status_off)
        val now = System.currentTimeMillis()
        val nextWall = app.mindstop.core.MorningAlarmPlanner.nextTriggerWall(alarm, now)
        if (app.mindstop.core.MorningActivationEngine.shouldSkipSubsequentAlarm(todayCompletedWall, activeSessionState, nextWall)) {
            return getString(R.string.mindstop_morning_alarm_status_skipped_today)
        }
        val diffMin = ((nextWall - now).coerceAtLeast(0L) + 59_999L) / 60_000L
        val days = diffMin / (24 * 60)
        val hours = (diffMin % (24 * 60)) / 60
        val mins = diffMin % 60
        return when {
            diffMin <= 1L -> getString(R.string.mindstop_morning_alarm_next_soon)
            days > 0L -> getString(R.string.mindstop_morning_alarm_next_days, days.toInt(), hours.toInt())
            hours > 0L -> getString(R.string.mindstop_morning_alarm_next_hours, hours.toInt(), mins.toInt())
            else -> getString(R.string.mindstop_morning_alarm_next_mins, mins.toInt())
        }
    }

    private fun repeatLabel(mask: Int): String = when (mask) {
        MorningAlarm.ONCE_MASK -> getString(R.string.mindstop_morning_repeat_once)
        MorningAlarm.WORKDAYS_MASK -> getString(R.string.mindstop_morning_repeat_workdays)
        MorningAlarm.WEEKEND_MASK -> getString(R.string.mindstop_morning_repeat_weekend)
        MorningAlarm.EVERYDAY_MASK -> getString(R.string.mindstop_morning_repeat_daily)
        else -> getString(R.string.mindstop_morning_repeat_custom)
    }

    private fun methodLabel(method: WakeupConfirmMethod): String = when (method) {
        WakeupConfirmMethod.MANUAL -> getString(R.string.mindstop_morning_method_manual)
        WakeupConfirmMethod.MATH -> getString(R.string.mindstop_morning_method_math)
        WakeupConfirmMethod.STEPS -> getString(R.string.mindstop_morning_method_steps)
        WakeupConfirmMethod.QR -> getString(R.string.mindstop_morning_method_qr)
        WakeupConfirmMethod.NFC -> getString(R.string.mindstop_morning_method_nfc)
    }

    private fun stateLabel(state: MorningState): String = when (state) {
        MorningState.COMPLETED -> getString(R.string.mindstop_morning_state_completed)
        MorningState.RETURNED_TO_BED -> getString(R.string.mindstop_morning_state_returned)
        MorningState.STAGE1_WAKE -> getString(R.string.mindstop_morning_state_stage1)
        MorningState.EXTENDED_SLEEP -> getString(R.string.mindstop_morning_state_extended)
        MorningState.STAGE2_PREP -> getString(R.string.mindstop_morning_state_stage2)
        MorningState.STAGE3_REWARD -> getString(R.string.mindstop_morning_state_stage3)
        MorningState.ACTIVATION -> getString(R.string.mindstop_morning_state_activation)
        MorningState.UNVERIFIED -> getString(R.string.mindstop_morning_state_unverified)
        else -> getString(R.string.mindstop_morning_state_ringing)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
