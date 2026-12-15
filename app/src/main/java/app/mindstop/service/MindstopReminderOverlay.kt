package app.mindstop.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Non touchable banner shown from the accessibility service for progressive reminders and
 * immediate exit reward feedback, plus a full-screen lock-screen alarm takeover fallback when
 * HyperOS blocks background Activity starts. Uses TYPE_ACCESSIBILITY_OVERLAY so it works without
 * the draw-over-apps permission. Plain Android views only (no Material components in service context).
 */
class MindstopReminderOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var alarmTakeoverView: View? = null
    private var clockTick: Runnable? = null

    private val dismisser = Runnable { hide() }

    @SuppressLint("InflateParams")
    fun show(text: String, holdMs: Long = HOLD_MS, belowPill: Boolean = false) {
        hide()
        val density = context.resources.displayMetrics.density
        val banner = TextView(context).apply {
            this.text = text
            textSize = 14f
            setPadding((18 * density).toInt(), (11 * density).toInt(), (18 * density).toInt(), (11 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * density
                setColor(0xEB1A3D2E.toInt())
                setStroke((1 * density).toInt(), 0x807CDAA9.toInt())
            }
            setTextColor(0xFFF3FBF6.toInt())
        }
        attach(banner, holdMs, belowPill)
    }

    /** Crisp, warm two-line achievement feedback banner shown immediately on voluntary exit. */
    @SuppressLint("InflateParams")
    fun showReward(title: String, subtitle: String, holdMs: Long = REWARD_HOLD_MS) {
        hide()
        val density = context.resources.displayMetrics.density
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (13 * density).toInt(), (20 * density).toInt(), (13 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(0xF2153A2A.toInt())
                setStroke((1.5f * density).toInt().coerceAtLeast(1), 0xCC6CE0A8.toInt())
            }
            alpha = 0f
        }
        card.addView(TextView(context).apply {
            text = title
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF9AF0C5.toInt())
        })
        if (subtitle.isNotBlank()) {
            card.addView(TextView(context).apply {
                text = subtitle
                textSize = 13f
                setPadding(0, (4 * density).toInt(), 0, 0)
                setTextColor(0xFFEAF7EF.toInt())
            })
        }
        attach(card, holdMs, belowPill = false)
        card.animate().alpha(1f).setDuration(220L).start()
    }

    /** Low-brightness, quiet evening wind-down reminder banner (v0.3 §5–§6). */
    @SuppressLint("InflateParams")
    fun showNightReminder(text: String, holdMs: Long = HOLD_MS, belowPill: Boolean = false) {
        hide()
        val density = context.resources.displayMetrics.density
        val banner = TextView(context).apply {
            this.text = text
            textSize = 13.5f
            setPadding((18 * density).toInt(), (11 * density).toInt(), (18 * density).toInt(), (11 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18 * density
                setColor(0xE0111B16.toInt())
                setStroke((1 * density).toInt(), 0x669DB9A8.toInt())
            }
            setTextColor(0xFFD5E3DA.toInt())
        }
        attach(banner, holdMs, belowPill)
    }

    /** Quiet, brief, low-brightness ginkgo reward card for bedtime wind-down (v0.3 §7). */
    @SuppressLint("InflateParams")
    fun showNightReward(title: String, subtitle: String, holdMs: Long = NIGHT_REWARD_HOLD_MS) {
        hide()
        val density = context.resources.displayMetrics.density
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * density
                setColor(0xE6101B16.toInt())
                setStroke((1 * density).toInt(), 0x77C8B27A.toInt())
            }
            alpha = 0f
        }
        card.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFD8C48E.toInt())
        })
        if (subtitle.isNotBlank()) {
            card.addView(TextView(context).apply {
                text = subtitle
                textSize = 12.5f
                setPadding(0, (3 * density).toInt(), 0, 0)
                setTextColor(0xFFC2D4C8.toInt())
            })
        }
        attach(card, holdMs, belowPill = false)
        card.animate().alpha(0.92f).setDuration(300L).start()
    }

    /**
     * Touchable high-visibility overlay bar rendered inside the AccessibilityService process.
     * Used as a bulletproof fallback when Android 14-16 / HyperOS throttles a background Activity
     * launch (e.g. intention gate right after swiping recents, or a 2nd alarm while unlocked).
     */
    @SuppressLint("InflateParams")
    fun showActionBanner(
        title: String,
        actionText: String,
        onAction: () -> Unit,
        holdMs: Long = ACTION_HOLD_MS
    ) {
        hide()
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((18 * density).toInt(), (12 * density).toInt(), (14 * density).toInt(), (12 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(0xF5153A2A.toInt())
                setStroke((1.5f * density).toInt().coerceAtLeast(1), 0xEE7CE8B2.toInt())
            }
            setOnClickListener {
                hide()
                onAction()
            }
        }
        row.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFF3FBF6.toInt())
            maxWidth = (220 * density).toInt()
        })
        row.addView(TextView(context).apply {
            text = actionText
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF103022.toInt())
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 16 * density
                setColor(0xFF8BE7B9.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (12 * density).toInt()
            }
        })
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (48 * density).toInt()
        }
        try {
            windowManager.addView(row, params)
            view = row
            if (holdMs > 0L) handler.postDelayed(dismisser, holdMs)
        } catch (_: Exception) {
        }
    }

    private fun attach(target: View, holdMs: Long, belowPill: Boolean) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Leaves room for the session pill when it also sits at the top.
            y = if (belowPill) 320 else 120
        }
        try {
            windowManager.addView(target, params)
            view = target
            handler.postDelayed(dismisser, holdMs)
        } catch (_: Exception) {
        }
    }

    /**
     * Full-screen system-wide alarm takeover overlay rendered directly from AccessibilityService.
     * Guarantees the user always sees a crisp, touchable alarm screen over both the lockscreen
     * and any foreground app even when Android 14–16 / HyperOS suppresses background Activity launches.
     */
    @SuppressLint("InflateParams")
    fun showFullScreenAlarmTakeover(
        label: String,
        subtitle: String,
        dismissText: String,
        openFullText: String,
        onDismiss: () -> Unit,
        onOpenFull: () -> Unit
    ) {
        hideAlarmTakeover()
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFF9F4E8.toInt())
            setPadding(dp(28), dp(48), dp(28), dp(48))
            isClickable = true
        }

        val clockView = TextView(context).apply {
            text = timeFmt.format(Date())
            textSize = 68f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF163628.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(clockView)

        root.addView(TextView(context).apply {
            text = label
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF1F4B37.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })

        root.addView(TextView(context).apply {
            text = subtitle
            textSize = 14.5f
            setTextColor(0xFF476859.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(36))
        })

        val primaryBtn = TextView(context).apply {
            text = dismissText
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(24), dp(16))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(0xFF1B6A4A.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                hideAlarmTakeover()
                onDismiss()
            }
        }
        root.addView(primaryBtn)

        val secondaryBtn = TextView(context).apply {
            text = openFullText
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF1B6A4A.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(14), dp(20), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(0x00000000)
                setStroke(dp(1).coerceAtLeast(2), 0xFF1B6A4A.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14)
            }
            setOnClickListener {
                hideAlarmTakeover()
                onOpenFull()
            }
        }
        root.addView(secondaryBtn)

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val tick = object : Runnable {
            override fun run() {
                if (alarmTakeoverView !== root) return
                clockView.text = timeFmt.format(Date())
                handler.postDelayed(this, 1_000L)
            }
        }

        try {
            windowManager.addView(root, params)
            alarmTakeoverView = root
            clockTick = tick
            handler.postDelayed(tick, 1_000L)
        } catch (_: Exception) {
        }
    }

    /** Hides only the full-screen alarm takeover overlay (never touched by normal reminder banners). */
    fun hideAlarmTakeover() {
        clockTick?.let { handler.removeCallbacks(it) }
        clockTick = null
        val current = alarmTakeoverView ?: return
        alarmTakeoverView = null
        try {
            windowManager.removeView(current)
        } catch (_: Exception) {
        }
    }

    /** Hides normal toast/action banners without ever disturbing an active full-screen alarm takeover. */
    fun hide() {
        handler.removeCallbacks(dismisser)
        val current = view ?: return
        view = null
        try {
            windowManager.removeView(current)
        } catch (_: Exception) {
        }
    }

    fun hideAll() {
        hide()
        hideAlarmTakeover()
    }

    companion object {
        const val HOLD_MS = 6_000L
        const val REWARD_HOLD_MS = 4_500L
        const val NIGHT_REWARD_HOLD_MS = 3_800L
        const val ACTION_HOLD_MS = 12_000L
    }
}
