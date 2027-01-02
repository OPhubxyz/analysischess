package com.mychess.app.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.android.material.button.MaterialButton
import com.mychess.app.MainActivity
import com.mychess.app.R
import com.mychess.app.capture.ScreenCaptureManager
import com.mychess.app.engine.RemoteStockfishClient
import com.mychess.app.engine.StockfishEngine
import com.mychess.app.model.AnalysisResult
import com.mychess.app.model.BoardRegion
import com.mychess.app.util.AppPrefs
import com.mychess.app.vision.BoardDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service hosting:
 *  1. Full-screen transparent [ArrowOverlayView] (draws Stockfish 19 best-move arrows)
 *  2. Optional [BoardCalibrationView] (draggable/resizable square frame)
 *  3. Draggable floating control GUI (expandable panel & compact bubble)
 *  4. [ScreenCaptureManager] using MediaProjection to read the chessboard on screen
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: AppPrefs
    private lateinit var captureManager: ScreenCaptureManager
    private lateinit var boardDetector: BoardDetector
    private lateinit var engine: StockfishEngine
    private val remoteClient = RemoteStockfishClient()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var arrowView: ArrowOverlayView? = null
    private var calibrationView: BoardCalibrationView? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var autoScanJob: Job? = null
    private var analyzeJob: Job? = null
    private var lastBoardSignature: Long = 0L

    private var isCollapsed = false
    private var isCalibrating = false
    private var currentRegion: BoardRegion? = null

    // Panel UI references
    private var bubbleContainer: View? = null
    private var expandedContainer: LinearLayout? = null
    private var tvStatus: TextView? = null
    private var tvScore: TextView? = null
    private var tvBestMove: TextView? = null
    private var tvMeta: TextView? = null
    private var tvPv: TextView? = null
    private var btnAnalyze: MaterialButton? = null
    private var btnAuto: MaterialButton? = null
    private var btnFlip: MaterialButton? = null
    private var btnTurn: MaterialButton? = null
    private var btnCalibrate: MaterialButton? = null
    private var btnArrow: MaterialButton? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = AppPrefs(this)
        boardDetector = BoardDetector()
        engine = StockfishEngine(this)
        captureManager = ScreenCaptureManager(this) {
            serviceScope.launch {
                Toast.makeText(
                    this@OverlayService,
                    "Chia sẻ màn hình đã dừng.",
                    Toast.LENGTH_SHORT
                ).show()
                stopSelf()
            }
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                startForegroundWithNotification()

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }

                if (resultCode != Activity.RESULT_OK || projectionData == null) {
                    Toast.makeText(this, "Không nhận được quyền chia sẻ màn hình.", Toast.LENGTH_SHORT).show()
                    stopSelf()
                    return START_NOT_STICKY
                }

                val started = captureManager.start(resultCode, projectionData)
                if (!started) {
                    Toast.makeText(this, "Không thể khởi động chụp màn hình.", Toast.LENGTH_SHORT).show()
                    stopSelf()
                    return START_NOT_STICKY
                }

                currentRegion = prefs.loadBoardRegion() ?: defaultBoardRegion()
                setupOverlayWindows()
                isRunning = true

                // Check Web Engine or warm up local Stockfish 19
                serviceScope.launch {
                    if (prefs.useRemoteEngine) {
                        tvStatus?.text = "Đang kết nối Web SF19..."
                        val health = remoteClient.checkHealth(prefs.serverUrl)
                        tvStatus?.text = if (health.ok) "Web: ${health.engineName}" else "Web chưa sẵn sàng"
                        tvMeta?.text = if (health.ok) "Sẵn sàng phân tích" else "Kiểm tra URL"
                    } else {
                        val avail = engine.checkAvailability()
                        if (!avail.available) {
                            tvStatus?.text = "Chưa có SF19"
                            tvMeta?.text = "Thiếu libstockfish.so"
                        } else {
                            tvStatus?.text = "Đang khởi động SF19..."
                            val res = engine.start(prefs.threads, prefs.hashMb, prefs.multiPv)
                            if (res.isSuccess) {
                                tvStatus?.text = "${res.getOrNull()} sẵn sàng"
                            } else {
                                tvStatus?.text = "Lỗi khởi động engine"
                            }
                        }
                    }
                }

                if (prefs.autoAnalyze) {
                    startAutoScanLoop()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun defaultBoardRegion(): BoardRegion {
        val w = captureManager.screenWidth.toFloat()
        val h = captureManager.screenHeight.toFloat()
        val size = (w * 0.96f).coerceAtMost(h * 0.6f)
        val left = (w - size) / 2f
        val top = (h - size) * 0.42f
        return BoardRegion(left, top, size)
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun setupOverlayWindows() {
        removeOverlayWindows()

        // 1. Full-screen transparent touch-pass-through arrow layer
        val arrowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        val av = ArrowOverlayView(this)
        windowManager.addView(av, arrowParams)
        arrowView = av

        // 2. Floating control GUI (draggable panel + collapsible bubble)
        val inflater = LayoutInflater.from(this)
        val root = inflater.inflate(R.layout.overlay_panel, null)

        val pParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        bindPanelViews(root)
        windowManager.addView(root, pParams)
        panelView = root
        panelParams = pParams
        refreshToggleLabels()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindPanelViews(root: View) {
        bubbleContainer = root.findViewById(R.id.bubbleContainer)
        expandedContainer = root.findViewById(R.id.expandedContainer)
        val headerDrag = root.findViewById<View>(R.id.headerDrag)

        tvStatus = root.findViewById(R.id.tvOverlayStatus)
        tvScore = root.findViewById(R.id.tvOverlayScore)
        tvBestMove = root.findViewById(R.id.tvOverlayBestMove)
        tvMeta = root.findViewById(R.id.tvOverlayMeta)
        tvPv = root.findViewById(R.id.tvOverlayPv)

        btnAnalyze = root.findViewById(R.id.btnOverlayAnalyze)
        btnAuto = root.findViewById(R.id.btnOverlayAuto)
        btnFlip = root.findViewById(R.id.btnOverlayFlip)
        btnTurn = root.findViewById(R.id.btnOverlayTurn)
        btnCalibrate = root.findViewById(R.id.btnOverlayCalibrate)
        btnArrow = root.findViewById(R.id.btnOverlayArrow)

        val btnCollapse = root.findViewById<ImageButton>(R.id.btnOverlayCollapse)
        val btnClose = root.findViewById<ImageButton>(R.id.btnOverlayClose)

        attachDragListener(headerDrag, onTap = null)
        attachDragListener(bubbleContainer!!) {
            setCollapsed(false)
        }

        btnCollapse.setOnClickListener { setCollapsed(true) }
        btnClose.setOnClickListener { stopSelf() }

        btnAnalyze?.setOnClickListener {
            analyzeCurrentScreen(force = true)
        }

        btnAuto?.setOnClickListener {
            prefs.autoAnalyze = !prefs.autoAnalyze
            if (prefs.autoAnalyze) startAutoScanLoop() else stopAutoScanLoop()
            refreshToggleLabels()
        }

        btnFlip?.setOnClickListener {
            prefs.isFlipped = !prefs.isFlipped
            refreshToggleLabels()
            analyzeCurrentScreen(force = true)
        }

        btnTurn?.setOnClickListener {
            prefs.whiteToMove = !prefs.whiteToMove
            refreshToggleLabels()
            analyzeCurrentScreen(force = true)
        }

        btnCalibrate?.setOnClickListener {
            toggleCalibration()
        }

        btnArrow?.setOnClickListener {
            prefs.showArrows = !prefs.showArrows
            refreshToggleLabels()
            if (!prefs.showArrows) {
                arrowView?.updateArrows(currentRegion, null, "", emptyList(), prefs.isFlipped, false)
            } else {
                analyzeCurrentScreen(force = true)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(target: View, onTap: (() -> Unit)?) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            val params = panelParams ?: return@setOnTouchListener false
            val root = panelView ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    try {
                        windowManager.updateViewLayout(root, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    true
                }
                else -> false
            }
        }
    }

    private fun setCollapsed(collapsed: Boolean) {
        isCollapsed = collapsed
        bubbleContainer?.visibility = if (collapsed) View.VISIBLE else View.GONE
        expandedContainer?.visibility = if (collapsed) View.GONE else View.VISIBLE
    }

    private fun toggleCalibration() {
        isCalibrating = !isCalibrating
        if (isCalibrating) {
            val region = currentRegion ?: defaultBoardRegion()
            val calParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            val cv = BoardCalibrationView(this, region) { updated ->
                currentRegion = updated
                prefs.saveBoardRegion(updated)
            }
            windowManager.addView(cv, calParams)
            calibrationView = cv
            // Keep panel on top of calibration frame
            panelView?.let { pv ->
                panelParams?.let { pp ->
                    windowManager.removeView(pv)
                    windowManager.addView(pv, pp)
                }
            }
            tvStatus?.text = "Đang căn chỉnh bàn cờ"
        } else {
            calibrationView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            calibrationView = null
            tvStatus?.text = "Đã lưu khung bàn cờ"
            analyzeCurrentScreen(force = true)
        }
        refreshToggleLabels()
    }

    private fun refreshToggleLabels() {
        btnAuto?.text = if (prefs.autoAnalyze) "Auto: BẬT" else "Auto: TẮT"
        btnFlip?.text = if (prefs.isFlipped) "Góc: Đen" else "Góc: Trắng"
        btnTurn?.text = if (prefs.whiteToMove) "Lượt: Trắng" else "Lượt: Đen"
        btnCalibrate?.text = if (isCalibrating) "Xong khung" else "Căn chỉnh"
        btnArrow?.text = if (prefs.showArrows) "Mũi tên: BẬT" else "Mũi tên: TẮT"
    }

    private fun startAutoScanLoop() {
        stopAutoScanLoop()
        autoScanJob = serviceScope.launch {
            while (isActive) {
                delay(1800L)
                if (!isCalibrating && captureManager.isActive) {
                    analyzeCurrentScreen(force = false)
                }
            }
        }
    }

    private fun stopAutoScanLoop() {
        autoScanJob?.cancel()
        autoScanJob = null
    }

    private fun analyzeCurrentScreen(force: Boolean) {
        if (!captureManager.isActive) {
            tvStatus?.text = "Chưa có chia sẻ màn hình"
            return
        }

        analyzeJob?.cancel()
        analyzeJob = serviceScope.launch {
            if (force) tvStatus?.text = "Đang đọc bàn cờ..."

            val detection = withContext(Dispatchers.Default) {
                val frame = captureManager.captureFrame() ?: return@withContext null
                try {
                    val saved = prefs.loadBoardRegion()
                    val region = if (saved != null && !prefs.useAutoDetect) {
                        saved
                    } else {
                        boardDetector.autoDetectBoardRegion(frame) ?: saved ?: defaultBoardRegion()
                    }
                    val quickSig = boardDetector.computeQuickSignature(frame, region)
                    if (!force && quickSig == lastBoardSignature) {
                        return@withContext null
                    }
                    lastBoardSignature = quickSig
                    boardDetector.readBoard(
                        frame = frame,
                        region = region,
                        isFlipped = prefs.isFlipped,
                        whiteToMove = prefs.whiteToMove,
                        isAutoDetected = saved == null
                    )
                } finally {
                    frame.recycle()
                }
            }

            if (detection == null) {
                if (force) tvStatus?.text = "Không lấy được khung hình"
                return@launch
            }

            currentRegion = detection.region
            arrowView?.setShowGridHint(detection.region, show = false)

            if (!detection.hasValidKings) {
                tvStatus?.text = "Cần căn chỉnh khung bàn cờ"
                tvMeta?.text = "Chưa nhận diện đủ 2 Vua"
                arrowView?.setShowGridHint(detection.region, show = true)
                return@launch
            }

            tvStatus?.text = if (prefs.useRemoteEngine) "Đang gửi lên Web SF19..." else "Stockfish 19 đang tính..."
            val result = if (prefs.useRemoteEngine) {
                remoteClient.analyze(
                    baseUrl = prefs.serverUrl,
                    fen = detection.fen,
                    depth = prefs.depth,
                    moveTimeMs = prefs.moveTimeMs,
                    multiPv = prefs.multiPv
                )
            } else {
                engine.analyze(
                    fen = detection.fen,
                    depth = prefs.depth,
                    moveTimeMs = prefs.moveTimeMs,
                    multiPv = prefs.multiPv,
                    threads = prefs.threads,
                    hashMb = prefs.hashMb,
                    onUpdate = { update ->
                        serviceScope.launch {
                            renderAnalysis(detection.region, update)
                        }
                    }
                )
            }

            result.onSuccess { finalResult ->
                renderAnalysis(detection.region, finalResult)
            }.onFailure { err ->
                Log.e(TAG, "Stockfish analysis failed", err)
                tvStatus?.text = "Lỗi SF19: ${err.message ?: "không rõ"}"
                tvBestMove?.text = "—"
            }
        }
    }

    private fun renderAnalysis(region: BoardRegion, result: AnalysisResult) {
        tvScore?.text = result.scoreText
        tvBestMove?.text = result.bestMove?.display ?: "—"
        tvMeta?.text = "d${result.depth} • ${formatNodes(result.nodes)}"
        tvPv?.text = if (result.pvText.isNotBlank()) "PV: ${result.pvText}" else ""
        tvStatus?.text = if (result.isFinal) "${result.engineName} • Xong" else "${result.engineName} • Đang tính..."

        arrowView?.updateArrows(
            region = region,
            bestMove = result.bestMove,
            scoreText = result.scoreText,
            lines = result.lines,
            flipped = prefs.isFlipped,
            visible = prefs.showArrows
        )
    }

    private fun formatNodes(nodes: Long): String = when {
        nodes >= 1_000_000L -> String.format("%.1fM", nodes / 1_000_000f)
        nodes >= 1_000L -> String.format("%.1fk", nodes / 1_000f)
        else -> "$nodes"
    }

    private fun startForegroundWithNotification() {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = Intent(this, OverlayService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mychess • Stockfish 19")
            .setContentText("Đang chia sẻ màn hình và hiển thị mũi tên phân tích")
            .setSmallIcon(R.drawable.ic_chess_knight)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Dừng", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mychess Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Thông báo dịch vụ phân tích cờ vua nổi Mychess"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun removeOverlayWindows() {
        listOf(calibrationView, panelView, arrowView).forEach { view ->
            if (view != null) {
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
        }
        calibrationView = null
        panelView = null
        arrowView = null
    }

    override fun onDestroy() {
        isRunning = false
        stopAutoScanLoop()
        analyzeJob?.cancel()
        removeOverlayWindows()
        captureManager.stop()
        engine.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OverlayService"
        private const val CHANNEL_ID = "mychess_overlay_channel"
        private const val NOTIFICATION_ID = 1901

        const val ACTION_START = "com.mychess.app.action.START_OVERLAY"
        const val ACTION_STOP = "com.mychess.app.action.STOP_OVERLAY"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
