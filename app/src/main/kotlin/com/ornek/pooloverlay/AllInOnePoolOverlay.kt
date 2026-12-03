package com.ornek.pooloverlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class MainActivity : Activity() {

    private val requestOverlayCode = 1001
    private val requestProjectionCode = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Pool Overlay Pro"
            textSize = 22f
            setPadding(0, 0, 0, 24)
        }

        val info = TextView(this).apply {
            text = "1. Ekran üzerinde görünme izni verin\n2. Ekran yakalama izniyle çizim servisini başlatın"
            textSize = 15f
            setPadding(0, 0, 0, 32)
        }

        val btnStart = Button(this).apply {
            text = "Overlay Servisini Başlat"
            setOnClickListener { checkOverlayAndStart() }
        }

        val btnStop = Button(this).apply {
            text = "Servisi Durdur"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                Toast.makeText(this@MainActivity, "Servis durduruldu", Toast.LENGTH_SHORT).show()
            }
        }

        root.addView(title)
        root.addView(info)
        root.addView(btnStart)
        root.addView(btnStop)
        setContentView(root)
    }

    private fun checkOverlayAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, requestOverlayCode)
        } else {
            requestScreenProjection()
        }
    }

    private fun requestScreenProjection() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestProjectionCode)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestOverlayCode) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                requestScreenProjection()
            } else {
                Toast.makeText(this, "Ekran çizim izni gerekli", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == requestProjectionCode && resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, OverlayService::class.java).apply {
                putExtra("resultCode", resultCode)
                putExtra("data", data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            finish()
        }
    }
}

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: AimOverlayView? = null
    private var controlPanel: View? = null
    private var mediaProjection: MediaProjection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("data", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("data")
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = manager.getMediaProjection(resultCode, data)
        }

        if (overlayView == null) {
            setupOverlayViews()
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "pool_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Pool Overlay Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }

        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("Pool Overlay Aktif")
                .setContentText("Hizalama katmanı çalışıyor")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Pool Overlay Aktif")
                .setContentText("Hizalama katmanı çalışıyor")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                1,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1, notification)
        }
    }

    private fun setupOverlayViews() {
        val typeFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val aimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        val view = AimOverlayView(this)
        overlayView = view
        windowManager.addView(view, aimParams)

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 120
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#CC18181B"))
            setPadding(24, 20, 24, 20)
        }

        val angleLabel = TextView(this).apply {
            text = "Açı: 0°"
            setTextColor(Color.WHITE)
        }

        val angleSeek = SeekBar(this).apply {
            max = 360
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    angleLabel.text = "Açı: $progress°"
                    view.setAngleDeg(progress.toFloat())
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val btnToggleTouch = Button(this).apply {
            text = "Hedef Taşı: Kapalı"
            setOnClickListener {
                val movable = !view.isTargetMovable
                view.isTargetMovable = movable
                text = if (movable) "Hedef Taşı: Açık" else "Hedef Taşı: Kapalı"
                aimParams.flags = if (movable) {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                } else {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                }
                windowManager.updateViewLayout(view, aimParams)
            }
        }

        val btnClose = Button(this).apply {
            text = "Kapat"
            setOnClickListener { stopSelf() }
        }

        panel.addView(angleLabel)
        panel.addView(angleSeek)
        panel.addView(btnToggleTouch)
        panel.addView(btnClose)

        var lastX = 0f
        var lastY = 0f
        panel.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x += (event.rawX - lastX).toInt()
                    panelParams.y += (event.rawY - lastY).toInt()
                    lastX = event.rawX
                    lastY = event.rawY
                    windowManager.updateViewLayout(panel, panelParams)
                    true
                }
                else -> false
            }
        }

        controlPanel = panel
        windowManager.addView(panel, panelParams)
    }

    override fun onDestroy() {
        super.onDestroy()
        overlayView?.let {
            windowManager.removeView(it)
            overlayView = null
        }
        controlPanel?.let {
            windowManager.removeView(it)
            controlPanel = null
        }
        mediaProjection?.stop()
        mediaProjection = null
    }
}

class AimOverlayView(context: Context) : View(context) {

    private var cueBall = PointF(500f, 500f)
    private var angleDeg = 0f
    var isTargetMovable = false

    private val cuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    private val aimLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN
        strokeWidth = 4f
    }

    private val bounceLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW
        strokeWidth = 4f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            cueBall.set(w * 0.35f, h * 0.5f)
        }
    }

    fun setAngleDeg(deg: Float) {
        angleDeg = deg
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isTargetMovable) return false
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            cueBall.set(event.x, event.y)
            invalidate()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = 40f

        canvas.drawRect(margin, margin, w - margin, h - margin, borderPaint)

        val rad = Math.toRadians(angleDeg.toDouble())
        var dx = cos(rad).toFloat()
        var dy = sin(rad).toFloat()
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.0001f)
        dx /= len
        dy /= len

        val hitPoint = findWallHit(cueBall, dx, dy, margin, w - margin, margin, h - margin)

        canvas.drawCircle(cueBall.x, cueBall.y, 24f, cuePaint)
        canvas.drawLine(cueBall.x, cueBall.y, hitPoint.x, hitPoint.y, aimLinePaint)
        canvas.drawCircle(hitPoint.x, hitPoint.y, 12f, aimLinePaint)

        var rdx = dx
        var rdy = dy
        if (hitPoint.x <= margin + 1f || hitPoint.x >= w - margin - 1f) {
            rdx = -rdx
        }
        if (hitPoint.y <= margin + 1f || hitPoint.y >= h - margin - 1f) {
            rdy = -rdy
        }

        val bounceEnd = PointF(hitPoint.x + rdx * 320f, hitPoint.y + rdy * 320f)
        canvas.drawLine(hitPoint.x, hitPoint.y, bounceEnd.x, bounceEnd.y, bounceLinePaint)
    }

    private fun findWallHit(
        start: PointF,
        dx: Float,
        dy: Float,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float
    ): PointF {
        var bestT = Float.POSITIVE_INFINITY

        if (dx > 0.0001f) {
            val t = (right - start.x) / dx
            if (t > 0f && t < bestT) bestT = t
        } else if (dx < -0.0001f) {
            val t = (left - start.x) / dx
            if (t > 0f && t < bestT) bestT = t
        }

        if (dy > 0.0001f) {
            val t = (bottom - start.y) / dy
            if (t > 0f && t < bestT) bestT = t
        } else if (dy < -0.0001f) {
            val t = (top - start.y) / dy
            if (t > 0f && t < bestT) bestT = t
        }

        if (!bestT.isFinite()) return PointF(start.x, start.y)
        return PointF(start.x + dx * bestT, start.y + dy * bestT)
    }
}
