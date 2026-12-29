package com.jobapplier

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.jobapplier.core.data.JsonProfileCodec
import kotlin.math.abs

/**
 * Draggable floating quick-fill overlay ball shown over external browsers when the user taps
 * `Apply Externally` on a job. Uses standard `SYSTEM_ALERT_WINDOW` + explicit tap-to-copy
 * clipboard actions — zero Accessibility hacks, zero auto-injection, zero secret logging.
 */
class FloatingQuickFillService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: FrameLayout? = null
    private var scrimView: View? = null
    private var ballView: View? = null
    private var panelView: View? = null
    private var dismissZoneView: LinearLayout? = null
    private var dismissCircleView: TextView? = null
    private var inDismissZone = false
    private var params: WindowManager.LayoutParams? = null
    private var savedBallX = -1
    private var savedBallY = -1
    private var expanded = false
    private var currentCompany = ""
    private var currentFields: List<Pair<String, String>> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground()

        val profileJson = intent?.getStringExtra(EXTRA_PROFILE_JSON).orEmpty()
        val company = intent?.getStringExtra(EXTRA_COMPANY).orEmpty()
        val pitch = intent?.getStringExtra(EXTRA_PITCH).orEmpty()
        currentCompany = company
        currentFields = buildFieldList(profileJson, pitch)

        if (rootView == null) {
            attachOverlay()
        } else {
            rebuildPanelContent()
            setExpanded(false)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr != null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Quick-Fill Ball",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the floating quick-fill ball active while applying in a browser."
            }
            mgr.createNotificationChannel(ch)
        }
        val stopIntent = Intent(this, FloatingQuickFillService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            3001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            3002,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_fill_notif)
            .setContentTitle("Quick-Fill Ball Active")
            .setContentText(
                if (currentCompany.isNotBlank()) "Tap ball to copy info for $currentCompany"
                else "Tap the floating ball to copy profile fields"
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Close", stopPi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlay() {
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - dp(66)
            y = (dm.heightPixels * 0.38f).toInt()
        }
        params = lp

        val container = FrameLayout(this)

        // Full-screen dim scrim shown only when expanded; tapping outside the panel minimizes back to the ball.
        val scrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#55000000"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener {
                triggerHaptic(it)
                setExpanded(false)
            }
        }
        scrimView = scrim

        // Draggable collapsed ball with proper custom vector icon
        val ball = ImageView(this).apply {
            setImageResource(R.drawable.ic_quick_fill_ball)
            scaleType = ImageView.ScaleType.FIT_CENTER
            elevation = dp(10).toFloat()
            contentDescription = "Quick Fill"
            layoutParams = FrameLayout.LayoutParams(dp(54), dp(54))
        }
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchDownX = 0f
        var touchDownY = 0f
        var dragging = false

        ball.setOnTouchListener { _, event ->
            val currentParams = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = currentParams.x
                    startY = currentParams.y
                    touchDownX = event.rawX
                    touchDownY = event.rawY
                    dragging = false
                    inDismissZone = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchDownX
                    val dy = event.rawY - touchDownY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        setDismissZoneVisible(true)
                    }
                    if (dragging) {
                        val metrics = resources.displayMetrics
                        currentParams.x = (startX + dx.toInt()).coerceIn(0, (metrics.widthPixels - dp(54)).coerceAtLeast(0))
                        currentParams.y = (startY + dy.toInt()).coerceIn(dp(24), (metrics.heightPixels - dp(60)).coerceAtLeast(dp(24)))
                        runCatching { wm.updateViewLayout(container, currentParams) }

                        val nowInZone = event.rawY >= metrics.heightPixels * 0.78f
                        if (nowInZone != inDismissZone) {
                            inDismissZone = nowInZone
                            updateDismissZoneHighlight(inDismissZone)
                            ball.animate().scaleX(if (inDismissZone) 0.85f else 1f)
                                .scaleY(if (inDismissZone) 0.85f else 1f)
                                .setDuration(120).start()
                            triggerHaptic(ball)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    setDismissZoneVisible(false)
                    ball.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (!dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        triggerHaptic(ball)
                        setExpanded(true)
                    } else if (inDismissZone) {
                        inDismissZone = false
                        triggerHaptic(ball, confirm = true)
                        Toast.makeText(applicationContext, "Quick-Fill ball removed", Toast.LENGTH_SHORT).show()
                        stopSelf()
                    } else {
                        // Gently snap to left or right edge
                        val metrics = resources.displayMetrics
                        val mid = metrics.widthPixels / 2
                        currentParams.x = if (currentParams.x + dp(27) < mid) dp(8) else metrics.widthPixels - dp(62)
                        currentParams.y = currentParams.y.coerceIn(dp(28), (metrics.heightPixels - dp(96)).coerceAtLeast(dp(28)))
                        savedBallX = currentParams.x
                        savedBallY = currentParams.y
                        triggerHaptic(ball)
                        runCatching { wm.updateViewLayout(container, currentParams) }
                    }
                    true
                }
                else -> false
            }
        }
        ballView = ball

        val panel = buildPanelView()
        panel.visibility = View.GONE
        panelView = panel

        container.addView(scrim)
        container.addView(ball)
        container.addView(panel)
        rootView = container
        savedBallX = lp.x
        savedBallY = lp.y
        runCatching { wm.addView(container, lp) }

        attachDismissZone()
    }

    private fun attachDismissZone() {
        val wm = windowManager ?: return
        val zoneLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(44)
        }
        val zone = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            alpha = 0f
        }
        zone.addView(TextView(this).apply {
            text = "Drag down to remove"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#B30F172A"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        })
        val circle = TextView(this).apply {
            text = "×"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC0F172A"))
                setStroke(dp(2), Color.parseColor("#E6FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(62), dp(62))
        }
        zone.addView(circle)
        dismissCircleView = circle
        dismissZoneView = zone
        runCatching { wm.addView(zone, zoneLp) }
    }

    private fun setDismissZoneVisible(visible: Boolean) {
        val zone = dismissZoneView ?: return
        if (visible) {
            updateDismissZoneHighlight(false)
            zone.visibility = View.VISIBLE
            zone.animate().alpha(1f).setDuration(150).start()
        } else {
            zone.animate().alpha(0f).setDuration(120).withEndAction {
                zone.visibility = View.GONE
            }.start()
        }
    }

    private fun updateDismissZoneHighlight(active: Boolean) {
        val circle = dismissCircleView ?: return
        val bg = circle.background as? GradientDrawable ?: return
        bg.setColor(Color.parseColor(if (active) "#E6DC2626" else "#CC0F172A"))
        bg.setStroke(dp(2), Color.parseColor(if (active) "#FFFFFFFF" else "#E6FFFFFF"))
        circle.animate()
            .scaleX(if (active) 1.18f else 1f)
            .scaleY(if (active) 1.18f else 1f)
            .setDuration(120)
            .start()
    }

    private fun buildPanelView(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp(12).toFloat()
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F210151E"))
                setStroke(dp(1), Color.parseColor("#FF2B3648"))
            }
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(dp(278), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        }
        populatePanel(card)
        return card
    }

    private fun rebuildPanelContent() {
        val panel = panelView as? LinearLayout ?: return
        panel.removeAllViews()
        populatePanel(panel)
    }

    private fun populatePanel(card: LinearLayout) {
        // Header row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "Quick Fill"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        })
        if (currentCompany.isNotBlank()) {
            titleCol.addView(TextView(this).apply {
                text = currentCompany
                setTextColor(Color.parseColor("#2DD4BF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        header.addView(titleCol)

        val minimizeBtn = makeHeaderButton("−") {
            triggerHaptic(it)
            setExpanded(false)
        }
        val closeBtn = makeHeaderButton("×", Color.parseColor("#F87171")) {
            triggerHaptic(it)
            stopSelf()
        }
        header.addView(minimizeBtn)
        header.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        header.addView(closeBtn)
        card.addView(header)

        if (currentFields.isEmpty()) {
            card.addView(TextView(this).apply {
                text = "No profile fields saved yet.\nFill in Settings → Candidate Profile or import profile.json."
                setTextColor(Color.parseColor("#CBD5E1"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(8), dp(4), dp(8))
            })
            return
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320).coerceAtMost((resources.displayMetrics.heightPixels * 0.45f).toInt())
            )
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        currentFields.forEach { (label, value) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#FF1E2532"))
                    setStroke(dp(1), Color.parseColor("#FF334155"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    triggerHaptic(it, confirm = true)
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(label, value))
                    Toast.makeText(applicationContext, "$label copied — tap field & Paste", Toast.LENGTH_SHORT).show()
                    setExpanded(false)
                }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#2DD4BF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            })
            textCol.addView(TextView(this).apply {
                text = value
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(textCol)
            row.addView(TextView(this).apply {
                text = "Copy"
                setTextColor(Color.parseColor("#042F2E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor("#2DD4BF"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(8) }
            })
            list.addView(row)
        }
        scroll.addView(list)
        card.addView(scroll)
    }

    private fun makeHeaderButton(symbol: String, textColor: Int = Color.parseColor("#F8FAFC"), onClick: (View) -> Unit): TextView =
        TextView(this).apply {
            text = symbol
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF1E2532"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setOnClickListener { onClick(it) }
        }

    private fun triggerHaptic(view: View?, confirm: Boolean = false) {
        val v = view ?: return
        val code = if (confirm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
        runCatching { v.performHapticFeedback(code) }
    }

    private fun setExpanded(showPanel: Boolean) {
        expanded = showPanel
        val wm = windowManager ?: return
        val container = rootView ?: return
        val lp = params ?: return
        val metrics = resources.displayMetrics
        if (showPanel) {
            savedBallX = lp.x
            savedBallY = lp.y
            scrimView?.visibility = View.VISIBLE
            ballView?.visibility = View.GONE
            panelView?.visibility = View.VISIBLE
            lp.width = WindowManager.LayoutParams.MATCH_PARENT
            lp.height = WindowManager.LayoutParams.MATCH_PARENT
            lp.x = 0
            lp.y = 0
        } else {
            scrimView?.visibility = View.GONE
            panelView?.visibility = View.GONE
            ballView?.visibility = View.VISIBLE
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            lp.x = if (savedBallX >= 0) savedBallX else metrics.widthPixels - dp(60)
            lp.y = (if (savedBallY >= 0) savedBallY else (metrics.heightPixels * 0.38f).toInt())
                .coerceIn(dp(28), (metrics.heightPixels - dp(96)).coerceAtLeast(dp(28)))
        }
        runCatching { wm.updateViewLayout(container, lp) }
    }

    private fun removeOverlay() {
        dismissZoneView?.let { runCatching { windowManager?.removeView(it) } }
        dismissZoneView = null
        dismissCircleView = null
        val view = rootView ?: return
        runCatching { windowManager?.removeView(view) }
        rootView = null
        scrimView = null
        ballView = null
        panelView = null
    }

    private fun buildFieldList(profileJson: String, pitch: String): List<Pair<String, String>> {
        val profile = JsonProfileCodec.parseProfile(profileJson)
        val out = mutableListOf<Pair<String, String>>()
        fun add(label: String, value: String) {
            val clean = value.trim()
            if (clean.isNotEmpty()) out.add(label to clean)
        }
        add("Name", profile.fullName)
        add("Email", profile.email)
        add("Phone", profile.phone)
        add("Location / Address", profile.location)
        add("Experience (yrs)", profile.experienceYears)
        add("Current CTC", profile.currentCtc)
        add("Expected CTC", profile.expectedCtc)
        add("Notice Period", profile.noticePeriod)
        add("LinkedIn", profile.linkedinUrl)
        add("GitHub", profile.githubUrl)
        add("Portfolio", profile.portfolioUrl)
        add("Skills", profile.primarySkills.joinToString(", "))
        add("Suggested Pitch", pitch)
        return out
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val CHANNEL_ID = "quick_fill_ball_channel"
        private const val NOTIF_ID = 3000
        const val ACTION_START = "com.jobapplier.action.START_QUICK_FILL"
        const val ACTION_STOP = "com.jobapplier.action.STOP_QUICK_FILL"
        const val EXTRA_PROFILE_JSON = "extra_profile_json"
        const val EXTRA_COMPANY = "extra_company"
        const val EXTRA_PITCH = "extra_pitch"

        fun start(context: Context, profileJson: String, company: String, pitch: String) {
            val intent = Intent(context, FloatingQuickFillService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PROFILE_JSON, profileJson)
                putExtra(EXTRA_COMPANY, company)
                putExtra(EXTRA_PITCH, pitch)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
