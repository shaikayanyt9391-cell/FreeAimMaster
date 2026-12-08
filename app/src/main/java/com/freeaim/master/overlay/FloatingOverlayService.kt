package com.freeaim.master.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import com.freeaim.master.R
import com.freeaim.master.geometry.AimConfig
import com.freeaim.master.ui.MainActivity

class FloatingOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "freeaim_overlay_channel"
        const val NOTIFICATION_ID = 1001
        var isRunning = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var aimView: OverlayAimView
    private lateinit var aimParams: WindowManager.LayoutParams
    private lateinit var controlView: View
    private lateinit var controlParams: WindowManager.LayoutParams

    private var threeLines = true
    private var maxBounces = 2
    private var autoExtend = true
    private var isCollapsed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        setupOverlays()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            autoExtend = it.getBooleanExtra("autoExtend", autoExtend)
            threeLines = it.getBooleanExtra("threeLines", threeLines)
            maxBounces = it.getIntExtra("maxBounces", maxBounces)
            if (::aimView.isInitialized) {
                aimView.aimConfig = AimConfig(autoExtend, threeLines, maxBounces)
            }
        }
        return START_STICKY
    }

    private fun setupOverlays() {
        val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        // 1. Fullscreen transparent guideline canvas
        aimView = OverlayAimView(this).apply {
            aimConfig = AimConfig(autoExtend, threeLines, maxBounces)
        }
        aimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(aimView, aimParams)

        // 2. Draggable floating control pill
        controlView = LayoutInflater.from(this).inflate(R.layout.overlay_controls, null)
        controlParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }
        windowManager.addView(controlView, controlParams)

        bindControls()
    }

    private fun bindControls() {
        val dragHandle = controlView.findViewById<Button>(R.id.btnOverlayCollapse)
        val panelBody = controlView.findViewById<LinearLayout>(R.id.overlayPanelBody)
        val btnLock = controlView.findViewById<Button>(R.id.btnOverlayLock)
        val btnCalibrate = controlView.findViewById<Button>(R.id.btnOverlayCalibrate)
        val btn3Line = controlView.findViewById<Button>(R.id.btnOverlay3Line)
        val btnBounce = controlView.findViewById<Button>(R.id.btnOverlayBounce)
        val btnReset = controlView.findViewById<Button>(R.id.btnOverlayReset)
        val btnClose = controlView.findViewById<Button>(R.id.btnOverlayClose)

        fun syncButtons() {
            btnLock.text = if (aimView.isLocked) "Unlock" else "Lock (Pass)"
            btnCalibrate.text = if (aimView.isCalibrating) "Frame: ON" else "Frame: OFF"
            btn3Line.text = if (threeLines) "3-Line: ON" else "3-Line: OFF"
            btnBounce.text = "Bounce: $maxBounces"
        }
        syncButtons()

        // Drag the floating pill by its collapse/title button
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        dragHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = controlParams.x
                    startY = controlParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (dx * dx + dy * dy > 36) moved = true
                    controlParams.x = startX + dx
                    controlParams.y = startY + dy
                    windowManager.updateViewLayout(controlView, controlParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        isCollapsed = !isCollapsed
                        panelBody.visibility = if (isCollapsed) View.GONE else View.VISIBLE
                        dragHandle.text = if (isCollapsed) "Aim +" else "Aim −"
                    }
                    true
                }
                else -> false
            }
        }

        btnLock.setOnClickListener {
            val nextLocked = !aimView.isLocked
            aimView.isLocked = nextLocked
            if (nextLocked) {
                aimParams.flags = aimParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                aimParams.flags = aimParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            windowManager.updateViewLayout(aimView, aimParams)
            syncButtons()
        }

        btnCalibrate.setOnClickListener {
            aimView.isCalibrating = !aimView.isCalibrating
            syncButtons()
        }

        btn3Line.setOnClickListener {
            threeLines = !threeLines
            aimView.aimConfig = AimConfig(autoExtend, threeLines, maxBounces)
            syncButtons()
        }

        btnBounce.setOnClickListener {
            maxBounces = (maxBounces + 1) % 5
            aimView.aimConfig = AimConfig(autoExtend, threeLines, maxBounces)
            syncButtons()
        }

        btnReset.setOnClickListener {
            aimView.resetHandles()
        }

        btnClose.setOnClickListener {
            stopSelf()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FreeAim Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        if (::aimView.isInitialized) windowManager.removeView(aimView)
        if (::controlView.isInitialized) windowManager.removeView(controlView)
        super.onDestroy()
    }
}
