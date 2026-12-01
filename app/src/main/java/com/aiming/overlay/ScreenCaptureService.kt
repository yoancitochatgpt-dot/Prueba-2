package com.aiming.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar

class ScreenCaptureService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "aiming_overlay_channel"
        private const val NOTIF_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var overlayCanvas: OverlayCanvasView? = null
    private var controlPanel: View? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isCalibrating = false
    private var currentAngle = 0f
    private var lastDetectedCueBall = PointF(500f, 500f)

    private val frameLoop = object : Runnable {
        override fun run() {
            processLatestFrame()
            mainHandler.postDelayed(this, 65L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == Activity.RESULT_OK && resultData != null) {
            setupOverlayViews()
            startProjection(resultCode, resultData)
            mainHandler.removeCallbacks(frameLoop)
            mainHandler.post(frameLoop)
        }

        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun startProjection(resultCode: Int, resultData: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mpm.getMediaProjection(resultCode, resultData)

        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = (metrics.widthPixels / 2).coerceAtLeast(360)
        val height = (metrics.heightPixels / 2).coerceAtLeast(360)
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "AimingCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            mainHandler
        )
    }

    private fun processLatestFrame() {
        val canvasView = overlayCanvas ?: return
        val reader = imageReader ?: return
        val image = reader.acquireLatestImage()

        if (image != null) {
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width

                val rawBitmap = Bitmap.createBitmap(
                    image.width + rowPadding / pixelStride,
                    image.height,
                    Bitmap.Config.ARGB_8888
                )
                rawBitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, image.width, image.height)
                if (cropped != rawBitmap) rawBitmap.recycle()

                val box = canvasView.tableRectNorm
                val detected = TrajectoryEngine.detectCueBall(
                    cropped,
                    box.left,
                    box.top,
                    box.right,
                    box.bottom
                )
                cropped.recycle()

                if (detected != null) {
                    val scaleX = canvasView.width.toFloat() / image.width.toFloat()
                    val scaleY = canvasView.height.toFloat() / image.height.toFloat()
                    lastDetectedCueBall = PointF(detected.x * scaleX, detected.y * scaleY)
                }
            } finally {
                image.close()
            }
        }

        val w = canvasView.width.toFloat()
        val h = canvasView.height.toFloat()
        if (w > 0f && h > 0f) {
            val box = canvasView.tableRectNorm
            val computed = TrajectoryEngine.computeLines(
                cueBall = lastDetectedCueBall,
                angleDeg = currentAngle,
                tableLeft = box.left * w,
                tableTop = box.top * h,
                tableRight = box.right * w,
                tableBottom = box.bottom * h,
                ballRadius = minOf(w, h) * 0.025f
            )
            canvasView.updateLines(computed)
        }
    }

    private fun setupOverlayViews() {
        if (overlayCanvas != null) return

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        val canvasView = OverlayCanvasView(this).apply {
            aimAngleDeg = currentAngle
            onAngleChanged = { newAngle -> currentAngle = newAngle }
        }
        windowManager.addView(canvasView, canvasParams)
        overlayCanvas = canvasView

        val panel = buildControlPanel(canvasParams)
        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 120
        }
        windowManager.addView(panel, panelParams)
        controlPanel = panel
    }

    private fun buildControlPanel(canvasParams: WindowManager.LayoutParams): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC1E1E1E.toInt())
            setPadding(16, 12, 16, 12)
        }

        val btnCalibrate = Button(this).apply {
            text = "Calibrar: OFF"
            textSize = 11f
            setOnClickListener {
                isCalibrating = !isCalibrating
                text = if (isCalibrating) "Calibrar: ON" else "Calibrar: OFF"
                overlayCanvas?.calibrationMode = isCalibrating

                if (isCalibrating) {
                    canvasParams.flags = canvasParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                } else {
                    canvasParams.flags = canvasParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                }
                overlayCanvas?.let { windowManager.updateViewLayout(it, canvasParams) }
            }
        }

        val angleSeek = SeekBar(this).apply {
            max = 360
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    currentAngle = progress.toFloat()
                    overlayCanvas?.aimAngleDeg = currentAngle
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val btnClose = Button(this).apply {
            text = "Cerrar"
            textSize = 11f
            setOnClickListener {
                stopSelf()
            }
        }

        layout.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val params = v.layoutParams as? WindowManager.LayoutParams ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initialX + (event.rawX - initialTouchX).toInt()
                        params.y = initialY + (event.rawY - initialTouchY).toInt()
                        windowManager.updateViewLayout(v, params)
                        return true
                    }
                }
                return false
            }
        })

        layout.addView(btnCalibrate)
        layout.addView(angleSeek)
        layout.addView(btnClose)
        return layout
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Aiming Overlay Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Aiming Overlay activo")
            .setContentText("Analizando trayectoria en pantalla")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(frameLoop)
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        overlayCanvas?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        controlPanel?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        super.onDestroy()
    }
}
