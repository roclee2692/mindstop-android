package app.mindstop.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.mindstop.core.MorningAlarm
import app.mindstop.core.MorningState
import app.mindstop.ui.MindstopMorningActivationActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import neth.iecal.curbox.R

/**
 * Broadcast entry point for all Morning Activation V2 alarms, stage transitions, silent wake
 * checks, extended sleep resumption, and reboot recovery.
 *
 * Every stage event validates its monotonic [EXTRA_STAGE_TOKEN] / [EXTRA_WAKE_CHECK_TOKEN]
 * against persisted state so stale or late-delivered OS broadcasts can never ring, roll back,
 * or grant duplicate rewards.
 */
class MindstopAlarmReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "MindstopAlarmReceiver"
        const val ACTION_AFTERNOON_BONUS = "app.mindstop.action.MORNING_AFTERNOON_BONUS"
        const val ACTION_FIRE_ALARM = "app.mindstop.action.FIRE_ALARM"
        const val ACTION_CHECK_5M = "app.mindstop.action.MORNING_CHECK_5M"
        const val ACTION_CHECK_15M = "app.mindstop.action.MORNING_CHECK_15M"
        const val ACTION_BACKUP_REMIND = "app.mindstop.action.MORNING_BACKUP_REMIND"
        const val ACTION_STAGE1_SECOND_RING = "app.mindstop.action.MORNING_STAGE1_SECOND_RING"
        const val ACTION_STAGE1_TIMEOUT_RING = "app.mindstop.action.MORNING_STAGE1_TIMEOUT_RING"
        const val ACTION_EXTENDED_SLEEP_RESUME = "app.mindstop.action.MORNING_EXTENDED_SLEEP_RESUME"
        const val ACTION_WAKE_CHECK_PROMPT = "app.mindstop.action.MORNING_WAKE_CHECK_PROMPT"
        const val ACTION_WAKE_CHECK_CONFIRM = "app.mindstop.action.MORNING_WAKE_CHECK_CONFIRM"
        const val ACTION_WAKE_CHECK_DEADLINE = "app.mindstop.action.MORNING_WAKE_CHECK_DEADLINE"
        const val ACTION_STAGE2_TIMEOUT = "app.mindstop.action.MORNING_STAGE2_TIMEOUT"
        const val ACTION_STAGE3_END = "app.mindstop.action.MORNING_STAGE3_END"

        const val EXTRA_ALARM_ID = "app.mindstop.extra.ALARM_ID"
        const val EXTRA_SESSION_ID = "app.mindstop.extra.MORNING_SESSION_ID"
        const val EXTRA_IS_SNOOZE = "app.mindstop.extra.IS_SNOOZE"
        const val EXTRA_IS_TEST_RING = "app.mindstop.extra.IS_TEST_RING"
        const val EXTRA_SCHEDULED_WALL = "app.mindstop.extra.SCHEDULED_WALL"
        const val EXTRA_STAGE_TOKEN = "app.mindstop.extra.STAGE_TOKEN"
        const val EXTRA_WAKE_CHECK_TOKEN = "app.mindstop.extra.WAKE_CHECK_TOKEN"
        /** Sentinel sessionId for standalone 10s test rings fired while a real session is active. */
        const val STANDALONE_TEST_SESSION_ID = -2L

        private const val CHECKIN_CHANNEL_ID = "mindstop_morning_checkin"
        private const val CHECKIN_NOTIFY_ID = 42_102
        private const val SKIPPED_NOTIFY_ID = 42_103
        const val WAKE_CHECK_NOTIFY_ID = 42_104
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                MindstopAlarmScheduler.rescheduleAllAsync(context, goAsync())
                return
            }
            ACTION_AFTERNOON_BONUS -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val minutes = MorningRepository(context.applicationContext)
                            .deliverDueAfternoonBonusIfReady(System.currentTimeMillis())
                        if (minutes != null) postBonusNotification(context, minutes)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed delivering morning bonus", e)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_FIRE_ALARM -> handleFireAlarm(context, intent)
            ACTION_STAGE1_SECOND_RING -> handleStage1SecondRing(context, intent)
            ACTION_STAGE1_TIMEOUT_RING -> handleStage1TimeoutRing(context, intent)
            ACTION_EXTENDED_SLEEP_RESUME -> handleExtendedSleepResume(context, intent)
            ACTION_WAKE_CHECK_PROMPT -> handleWakeCheckPrompt(context, intent)
            ACTION_WAKE_CHECK_CONFIRM -> handleWakeCheckConfirm(context, intent)
            ACTION_WAKE_CHECK_DEADLINE -> handleWakeCheckDeadline(context, intent)
            ACTION_STAGE2_TIMEOUT -> handleStage2Timeout(context, intent)
            ACTION_STAGE3_END -> handleStage3End(context, intent)
            ACTION_CHECK_5M,
            ACTION_CHECK_15M,
            ACTION_BACKUP_REMIND -> handleLegacyCheckin(context, intent, action)
        }
    }

    private fun handleFireAlarm(context: Context, intent: Intent) {
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        if (alarmId <= 0L) return
        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
        val isTestRing = intent.getBooleanExtra(EXTRA_IS_TEST_RING, false)
        val scheduledWall = intent.getLongExtra(EXTRA_SCHEDULED_WALL, 0L)
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val alarm = repo.getAlarm(alarmId) ?: return@launch
                if (!alarm.enabled && !isSnooze && !isTestRing) return@launch
                val now = System.currentTimeMillis()
                // Reject stale or orphaned broadcasts whose scheduled time no longer matches this alarm!
                if (!isSnooze && !isTestRing &&
                    !app.mindstop.core.MorningAlarmPlanner.matchesScheduledTrigger(alarm, scheduledWall, now)
                ) {
                    repo.logIgnoredStaleAlarm(alarm.id, scheduledWall, alarm.hour, alarm.minute, now)
                    MindstopAlarmScheduler.schedule(appCtx, alarm, now)
                    return@launch
                }
                if (!isSnooze && !isTestRing && alarm.repeatDaysMask != MorningAlarm.ONCE_MASK) {
                    MindstopAlarmScheduler.schedule(appCtx, alarm, now)
                }
                val effectiveScheduled = if (scheduledWall > 0L) scheduledWall else now
                val started = repo.startRinging(alarm, effectiveScheduled, now, isSnooze, isTestRing)
                if (started == null) {
                    repo.logSkippedAlarm(alarm.id, now)
                    postSkippedNotification(appCtx, alarm)
                    return@launch
                }
                if (!started.changed) {
                    if (isTestRing) {
                        // Allow explicit 10s lockscreen test ring even during an active session without
                        // mutating or exposing the real active session's state.
                        launchAlarmService(appCtx, alarm.id, STANDALONE_TEST_SESSION_ID)
                    } else if (started.session.status.isStage1 &&
                        (started.session.alarmId != alarmId || started.session.scheduledWall != effectiveScheduled)
                    ) {
                        launchAlarmService(appCtx, started.session.alarmId, started.session.id)
                    }
                    return@launch
                }
                launchAlarmService(appCtx, alarm.id, started.session.id)
            } catch (e: Exception) {
                Log.e(TAG, "Failed firing morning alarm $alarmId", e)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * After initial lock + reaction window (+10m by default): fires 2nd ring if still unconfirmed,
     * which also unlocks the low-weight "仍需休息一会儿" intentional sleep extension option.
     */
    private fun handleStage1SecondRing(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        val expectedToken = intent.getLongExtra(EXTRA_STAGE_TOKEN, -1L)
        if (sessionId <= 0L || expectedToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val now = System.currentTimeMillis()
                val snap = repo.onStage1RepeatRing(sessionId, expectedToken, now, secondRingOnly = true) ?: return@launch
                if (!snap.changed) return@launch // Stale token or already moved past Stage 1
                val targetAlarmId = if (alarmId > 0L) alarmId else snap.session.alarmId
                val alarm = repo.getAlarm(targetAlarmId)
                postInfoNotification(
                    appCtx,
                    sessionId,
                    appCtx.getString(R.string.mindstop_morning_s1_second_ring_title),
                    appCtx.getString(R.string.mindstop_morning_s1_second_ring_body)
                )
                if (targetAlarmId > 0L && (alarm?.backupReminderEnabled ?: true)) {
                    launchAlarmService(appCtx, targetAlarmId, sessionId)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed handling Stage 1 2nd ring for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    /** At +15m (and subsequent intervals): enters overtime reminder state and re-rings until confirmed. */
    private fun handleStage1TimeoutRing(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        val expectedToken = intent.getLongExtra(EXTRA_STAGE_TOKEN, -1L)
        if (sessionId <= 0L || expectedToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val now = System.currentTimeMillis()
                val snap = repo.onStage1RepeatRing(sessionId, expectedToken, now) ?: return@launch
                if (!snap.changed) return@launch
                val targetAlarmId = if (alarmId > 0L) alarmId else snap.session.alarmId
                if (targetAlarmId > 0L) {
                    launchAlarmService(appCtx, targetAlarmId, sessionId)
                } else {
                    postInfoNotification(
                        appCtx,
                        sessionId,
                        appCtx.getString(R.string.mindstop_morning_backup_title),
                        appCtx.getString(R.string.mindstop_morning_backup_body)
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed handling Stage 1 timeout ring for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleExtendedSleepResume(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        val expectedToken = intent.getLongExtra(EXTRA_STAGE_TOKEN, -1L)
        if (sessionId <= 0L || expectedToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val now = System.currentTimeMillis()
                val snap = repo.resumeFromExtendedSleep(sessionId, expectedToken, now) ?: return@launch
                if (!snap.changed) return@launch
                val targetAlarmId = if (alarmId > 0L) alarmId else snap.session.alarmId
                if (targetAlarmId > 0L) {
                    launchAlarmService(appCtx, targetAlarmId, sessionId)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed resuming extended sleep for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    /** Stage 2 + 5m: opens silent wake-check window (or passes automatically if 30 steps detected). */
    private fun handleWakeCheckPrompt(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val checkToken = intent.getLongExtra(EXTRA_WAKE_CHECK_TOKEN, -1L)
        if (sessionId <= 0L || checkToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val now = System.currentTimeMillis()
                repo.triggerSilentWakeCheckPrompt(sessionId, checkToken, now)
            } catch (e: Exception) {
                Log.e(TAG, "Failed prompting silent wake check for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    /** Direct notification button tap: confirms silent wake check cleanly without opening app. */
    private fun handleWakeCheckConfirm(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val checkToken = intent.getLongExtra(EXTRA_WAKE_CHECK_TOKEN, -1L)
        if (sessionId <= 0L || checkToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                repo.confirmSilentWakeCheck(sessionId, checkToken, System.currentTimeMillis())
            } catch (e: Exception) {
                Log.e(TAG, "Failed confirming silent wake check for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    /** Silent wake-check window timed out unanswered: rolls back Stage 2 -> Stage 1 and rings again. */
    private fun handleWakeCheckDeadline(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        val checkToken = intent.getLongExtra(EXTRA_WAKE_CHECK_TOKEN, -1L)
        if (sessionId <= 0L || checkToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val now = System.currentTimeMillis()
                val snap = repo.onSilentWakeCheckTimeout(sessionId, checkToken, now) ?: return@launch
                if (!snap.changed) return@launch // Already confirmed or exited
                val targetAlarmId = if (alarmId > 0L) alarmId else snap.session.alarmId
                if (targetAlarmId > 0L) {
                    launchAlarmService(appCtx, targetAlarmId, sessionId)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed rolling back wake check deadline for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleStage2Timeout(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val expectedToken = intent.getLongExtra(EXTRA_STAGE_TOKEN, -1L)
        if (sessionId <= 0L || expectedToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val session = repo.getSession(sessionId) ?: return@launch
                val meta = repo.loadRuntimeMeta(sessionId)
                if (session.status != MorningState.STAGE2_PREP || meta.stageToken != expectedToken) return@launch
                postInfoNotification(
                    appCtx,
                    sessionId,
                    appCtx.getString(R.string.mindstop_morning_s2_timeout_title),
                    appCtx.getString(R.string.mindstop_morning_s2_timeout_body)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed handling Stage 2 timeout for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleStage3End(context: Context, intent: Intent) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val expectedToken = intent.getLongExtra(EXTRA_STAGE_TOKEN, -1L)
        if (sessionId <= 0L || expectedToken <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val (completed, _) = repo.completeActivation(sessionId, System.currentTimeMillis(), expectedToken)
                if (completed == null) return@launch
                MindstopAlarmScheduler.cancelAllStageTimers(appCtx, sessionId)
                postInfoNotification(
                    appCtx,
                    sessionId,
                    appCtx.getString(R.string.mindstop_morning_s3_end_title),
                    appCtx.getString(R.string.mindstop_morning_s3_end_body)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed handling Stage 3 instant reward end for session $sessionId", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleLegacyCheckin(context: Context, intent: Intent, action: String) {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        val expectedToken = intent.getLongExtra(EXTRA_STAGE_TOKEN, -1L)
        if (sessionId <= 0L) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MorningRepository(appCtx)
                val session = repo.getSession(sessionId) ?: return@launch
                if (!session.status.isStage1) return@launch
                val meta = repo.loadRuntimeMeta(sessionId)
                if (expectedToken > 0L && meta.stageToken != expectedToken) return@launch
                val settings = repo.loadSettings()
                val (title, body) = when (action) {
                    ACTION_CHECK_5M -> appCtx.getString(R.string.mindstop_morning_s1_unlock_notif_title) to
                        appCtx.getString(R.string.mindstop_morning_s1_unlock_notif_body, settings.stage1ReactionMin)
                    ACTION_BACKUP_REMIND -> appCtx.getString(R.string.mindstop_morning_backup_title) to
                        appCtx.getString(R.string.mindstop_morning_backup_body)
                    else -> appCtx.getString(R.string.mindstop_morning_check15_title) to
                        appCtx.getString(R.string.mindstop_morning_check15_body)
                }
                postInfoNotification(appCtx, sessionId, title, body)
            } catch (e: Exception) {
                Log.e(TAG, "Failed posting legacy checkin $action", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun launchAlarmService(appCtx: Context, alarmId: Long, sessionId: Long) {
        val serviceIntent = Intent(appCtx, MindstopAlarmService::class.java).apply {
            putExtra(EXTRA_ALARM_ID, alarmId)
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        try {
            ContextCompat.startForegroundService(appCtx, serviceIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Foreground alarm service start blocked; posting fallback ring screen", e)
            val ringIntent = Intent(appCtx, app.mindstop.ui.MindstopAlarmRingActivity::class.java).apply {
                putExtra(EXTRA_ALARM_ID, alarmId)
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
            BackgroundActivityLauncher.launch(appCtx, ringIntent, ((alarmId.toInt() and 0x7FFF) + 64_000))
        }
    }

    private fun postBonusNotification(context: Context, minutes: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHECKIN_CHANNEL_ID,
            context.getString(R.string.mindstop_morning_checkin_channel), NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(42_105, NotificationCompat.Builder(context, CHECKIN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mindstop_hourglass)
            .setContentText(context.getString(R.string.mindstop_morning_bonus_afternoon_arrived, minutes))
            .setAutoCancel(true)
            .build())
    }

    private fun postSkippedNotification(context: Context, alarm: MorningAlarm) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHECKIN_CHANNEL_ID,
            context.getString(R.string.mindstop_morning_checkin_channel),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        nm.createNotificationChannel(channel)
        val timeText = "%02d:%02d".format(alarm.hour, alarm.minute)
        val notification = NotificationCompat.Builder(context, CHECKIN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mindstop_hourglass)
            .setContentTitle(context.getString(R.string.mindstop_morning_skipped_title, timeText))
            .setContentText(context.getString(R.string.mindstop_morning_skipped_body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        nm.notify(SKIPPED_NOTIFY_ID, notification)
    }

    private fun postInfoNotification(context: Context, sessionId: Long, title: String, body: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHECKIN_CHANNEL_ID,
            context.getString(R.string.mindstop_morning_checkin_channel),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)

        val openIntent = Intent(context, MindstopMorningActivationActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        val pi = PendingIntent.getActivity(
            context,
            (sessionId.toInt() and 0x3FFF) + 50_000,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHECKIN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mindstop_hourglass)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .build()
        nm.notify(CHECKIN_NOTIFY_ID, notification)
    }
}
