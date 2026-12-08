package com.freeaim.master.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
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
import com.freeaim.master.geometry.TableBounds
import com.freeaim.master.geometry.Vec2
import com.freeaim.master.ui.MainActivity
import com.freeaim.master.vision.ScreenAnalyzer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

class FloatingOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "freeaim_overlay_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START_CAPTURE = "com.freeaim.master.ACTION_START_CAPTURE"
        const val ACTION_STOP_CAPTURE = "com.freeaim.master.ACTION_STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        var isRunning = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var aimView: OverlayAimView
    private lateinit var aimParams: WindowManager.LayoutParams
    private lateinit var controlView: View
    private lateinit var controlParams: WindowManager.LayoutParams

    private var threeLines = true
    private var maxBounces = 3
    private var autoExtend = true
    private var isCollapsed = false

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isProcessingFrame = AtomicBoolean(false)
    private var lastAnalyzedMs = 0L

    private var capW = 640
    private var capH = 288
    private var pixelBuffer = IntArray(640 * 360)
    private var rowBytes = ByteArray(640 * 4 * 2)
    private var syncControlsCallback: (() -> Unit)? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post { stopAutoCapture() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForegroundCompat(useMediaProjection = false)
        setupOverlays()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            if (it.hasExtra("autoExtend")) autoExtend = it.getBooleanExtra("autoExtend", autoExtend)
            if (it.hasExtra("threeLines")) threeLines = it.getBooleanExtra("threeLines", threeLines)
            if (it.hasExtra("maxBounces")) maxBounces = it.getIntExtra("maxBounces", maxBounces)
            if (::aimView.isInitialized) {
                aimView.aimConfig = AimConfig(autoExtend, threeLines, maxBounces)
            }

            when (it.action) {
                ACTION_START_CAPTURE -> {
                    val code = it.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                    @Suppress("DEPRECATION")
                    val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        it.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                    } else {
                        it.getParcelableExtra(EXTRA_RESULT_DATA)
                    }
                    if (code == Activity.RESULT_OK && data != null) {
                        startAutoCapture(code, data)
                    }
                }
                ACTION_STOP_CAPTURE -> stopAutoCapture()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(useMediaProjection: Boolean) {
        val notification = buildNotification(useMediaProjection)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (useMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && useMediaProjection) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startAutoCapture(resultCode: Int, data: Intent) {
        stopAutoCapture()
        startForegroundCompat(useMediaProjection = true)

        val thread = HandlerThread("FreeAimVision").apply { start() }
        bgThread = thread
        val handler = Handler(thread.looper)
        bgHandler = handler

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection
        projection.registerCallback(projectionCallback, handler)

        createOrResizeVirtualDisplay()

        aimView.isAutoDetecting = true
        aimView.isCalibrating = false
        setOverlayLocked(true)
        syncControlsCallback?.invoke()
    }

    private fun createOrResizeVirtualDisplay() {
        val projection = mediaProjection ?: return
        val handler = bgHandler ?: return

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val screenW = metrics.widthPixels.coerceAtLeast(320)
        val screenH = metrics.heightPixels.coerceAtLeast(320)
        val maxDim = 640f
        val scale = maxDim / max(screenW, screenH)
        capW = (screenW * scale).roundToInt().coerceAtLeast(240)
        capH = (screenH * scale).roundToInt().coerceAtLeast(180)
        pixelBuffer = IntArray(capW * capH)

        virtualDisplay?.release()
        imageReader?.close()

        val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ rdr ->
            val now = System.currentTimeMillis()
            if (now - lastAnalyzedMs < 135L || !isProcessingFrame.compareAndSet(false, true)) {
                rdr.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            lastAnalyzedMs = now
            val image = rdr.acquireLatestImage()
            if (image == null) {
                isProcessingFrame.set(false)
                return@setOnImageAvailableListener
            }
            try {
                val viewW = aimView.width.coerceAtLeast(1)
                val viewH = aimView.height.coerceAtLeast(1)
                val imgW = image.width
                val imgH = image.height
                // Auto-recover if screen rotated without firing Service.onConfigurationChanged
                if ((viewW > viewH) != (imgW > imgH)) {
                    mainHandler.post { createOrResizeVirtualDisplay() }
                    return@setOnImageAvailableListener
                }

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                if (pixelBuffer.size < imgW * imgH) {
                    pixelBuffer = IntArray(imgW * imgH)
                }
                if (rowBytes.size < rowStride) {
                    rowBytes = ByteArray(rowStride)
                }

                val rowWidthBytes = imgW * pixelStride
                for (y in 0 until imgH) {
                    buffer.position(y * rowStride)
                    val toRead = minOf(rowStride, buffer.remaining())
                    if (toRead < rowWidthBytes) break
                    buffer.get(rowBytes, 0, toRead)
                    val dstOffset = y * imgW
                    var srcIdx = 0
                    for (x in 0 until imgW) {
                        val r = rowBytes[srcIdx].toInt() and 0xFF
                        val g = rowBytes[srcIdx + 1].toInt() and 0xFF
                        val b = rowBytes[srcIdx + 2].toInt() and 0xFF
                        val a = rowBytes[srcIdx + 3].toInt() and 0xFF
                        pixelBuffer[dstOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        srcIdx += pixelStride
                    }
                }

                val sx = viewW.toFloat() / imgW
                val sy = viewH.toFloat() / imgH
                val scaleAvg = (sx + sy) * 0.5f

                val manualHint = if (aimView.hasSavedOrManualBounds()) {
                    val b = aimView.getCurrentBounds()
                    TableBounds(b.left / sx, b.top / sy, b.right / sx, b.bottom / sy, b.ballRadius / scaleAvg)
                } else null

                val detection = ScreenAnalyzer.analyzeFrame(pixelBuffer, imgW, imgH, manualHint)
                if (detection != null) {
                    val scaledBounds = TableBounds(
                        left = detection.bounds.left * sx,
                        top = detection.bounds.top * sy,
                        right = detection.bounds.right * sx,
                        bottom = detection.bounds.bottom * sy,
                        ballRadius = detection.bounds.ballRadius * scaleAvg
                    )
                    val scaledCue = detection.cueBall?.let { Vec2(it.x * sx, it.y * sy) }
                    val scaledObjects = detection.objectBalls.map { Vec2(it.x * sx, it.y * sy) }
                    val scaledDir = detection.aimDir

                    mainHandler.post {
                        if (::aimView.isInitialized && aimView.isAutoDetecting) {
                            aimView.updateFromScreenDetection(
                                bounds = scaledBounds,
                                cue = scaledCue,
                                objects = scaledObjects,
                                dir = scaledDir,
                                confidence = detection.confidence
                            )
                        }
                    }
                }
            } finally {
                image.close()
                isProcessingFrame.set(false)
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "FreeAimCapture",
            capW,
            capH,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun stopAutoCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null

        if (::aimView.isInitialized) {
            aimView.isAutoDetecting = false
            if (!aimView.isCalibrating) {
                setOverlayLocked(true)
            }
        }
        syncControlsCallback?.invoke()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (mediaProjection != null) {
            mainHandler.postDelayed({ createOrResizeVirtualDisplay() }, 250L)
        }
    }

    private fun setOverlayLocked(locked: Boolean) {
        aimView.isLocked = locked
        if (locked) {
            aimParams.flags = aimParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            aimParams.flags = aimParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        windowManager.updateViewLayout(aimView, aimParams)
    }

    private fun setupOverlays() {
        val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        aimView = OverlayAimView(this).apply {
            aimConfig = AimConfig(autoExtend, threeLines, maxBounces)
            isLocked = true // Touch pass-through ON by default so game touches always work
        }
        aimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Must stay <= 0.80f on Android 12+ so touches pass cleanly to apps underneath
            alpha = 0.75f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        windowManager.addView(aimView, aimParams)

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
        val btnAuto = controlView.findViewById<Button>(R.id.btnOverlayAuto)
        val btnLock = controlView.findViewById<Button>(R.id.btnOverlayLock)
        val btnCalibrate = controlView.findViewById<Button>(R.id.btnOverlayCalibrate)
        val btn3Line = controlView.findViewById<Button>(R.id.btnOverlay3Line)
        val btnBounce = controlView.findViewById<Button>(R.id.btnOverlayBounce)
        val btnReset = controlView.findViewById<Button>(R.id.btnOverlayReset)
        val btnClose = controlView.findViewById<Button>(R.id.btnOverlayClose)

        fun syncButtons() {
            btnAuto.text = if (aimView.isAutoDetecting) "Auto: ON" else "Auto: OFF"
            btnLock.text = if (aimView.isLocked) "Edit: OFF" else "Edit: ON"
            btnCalibrate.text = if (aimView.isCalibrating) "Frame: ON" else "Frame: OFF"
            btn3Line.text = if (threeLines) "3-Line: ON" else "3-Line: OFF"
            btnBounce.text = "Bounce: $maxBounces"
        }
        syncControlsCallback = ::syncButtons
        syncButtons()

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

        btnAuto.setOnClickListener {
            if (aimView.isAutoDetecting) {
                stopAutoCapture()
            } else {
                val permIntent = Intent(this, CapturePermissionActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(permIntent)
            }
        }

        btnLock.setOnClickListener {
            val nextLocked = !aimView.isLocked
            if (nextLocked) {
                aimView.isCalibrating = false
            }
            setOverlayLocked(nextLocked)
            syncButtons()
        }

        btnCalibrate.setOnClickListener {
            val next = !aimView.isCalibrating
            aimView.isCalibrating = next
            aimView.useManualBoundsInAuto = next || aimView.hasSavedOrManualBounds()
            // Unlock touch ONLY while calibrating corners, re-lock immediately when done
            setOverlayLocked(!next)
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
            aimView.clearSavedBoundsAndReset()
            syncButtons()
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

    private fun buildNotification(autoDetect: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (autoDetect) {
            "Auto-Detect active: tracking cue ball & stick."
        } else {
            getString(R.string.overlay_notification_text)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        stopAutoCapture()
        if (::aimView.isInitialized) windowManager.removeView(aimView)
        if (::controlView.isInitialized) windowManager.removeView(controlView)
        super.onDestroy()
    }
}
