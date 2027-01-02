package com.mychess.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mychess.app.databinding.ActivityMainBinding
import com.mychess.app.engine.RemoteStockfishClient
import com.mychess.app.engine.StockfishEngine
import com.mychess.app.overlay.OverlayService
import com.mychess.app.util.AppPrefs
import com.mychess.app.vision.FenBuilder
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private lateinit var previewEngine: StockfishEngine
    private val remoteClient = RemoteStockfishClient()

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateStatusCards()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updateStatusCards()
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START
                putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OverlayService.EXTRA_PROJECTION_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(
                this,
                "Đã bật Mychess nổi! Mở ứng dụng cờ vua và bấm Phân tích.",
                Toast.LENGTH_LONG
            ).show()
            updateStatusCards()
            moveTaskToBack(true)
        } else {
            Toast.makeText(
                this,
                "Bạn cần cấp quyền chia sẻ màn hình để đọc bàn cờ.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = AppPrefs(this)
        previewEngine = StockfishEngine(this)

        setupListeners()
        loadSettingsIntoUi()
        updateStatusCards()

        binding.etFen.setText(FenBuilder.STARTING_FEN)
        binding.miniBoard.setState(FenBuilder.STARTING_FEN, null, prefs.isFlipped)
    }

    override fun onResume() {
        super.onResume()
        updateStatusCards()
    }

    override fun onDestroy() {
        previewEngine.stop()
        super.onDestroy()
    }

    private fun setupListeners() {
        binding.switchRemoteEngine.setOnCheckedChangeListener { _, checked ->
            prefs.useRemoteEngine = checked
            updateRemoteInputVisibility()
            updateStatusCards()
        }

        binding.btnCheckServer.setOnClickListener {
            val url = binding.etServerUrl.text?.toString()?.trim().orEmpty()
            prefs.serverUrl = url
            checkRemoteStatus()
        }

        binding.btnGrantOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermissionLauncher.launch(intent)
            } else {
                Toast.makeText(this, "Quyền hiển thị nổi đã được cấp.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnStartOverlay.setOnClickListener {
            if (OverlayService.isRunning) {
                stopService(Intent(this, OverlayService::class.java))
                binding.root.postDelayed({ updateStatusCards() }, 250)
                return@setOnClickListener
            }

            if (prefs.useRemoteEngine) {
                val url = binding.etServerUrl.text?.toString()?.trim().orEmpty()
                if (url.isNotBlank()) prefs.serverUrl = url
            }

            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Vui lòng cấp quyền hiển thị trên ứng dụng khác trước.",
                    Toast.LENGTH_SHORT
                ).show()
                binding.btnGrantOverlay.performClick()
                return@setOnClickListener
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }

            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
        }

        binding.sliderDepth.addOnChangeListener { _, value, _ ->
            prefs.depth = value.toInt()
            binding.tvDepthValue.text = "Độ sâu: ${prefs.depth}"
        }

        binding.sliderMoveTime.addOnChangeListener { _, value, _ ->
            prefs.moveTimeMs = value.toInt()
            binding.tvMoveTimeValue.text = String.format("Thời gian: %.1f giây", prefs.moveTimeMs / 1000f)
        }

        binding.sliderMultiPv.addOnChangeListener { _, value, _ ->
            prefs.multiPv = value.toInt()
            binding.tvMultiPvValue.text = "Số mũi tên gợi ý (MultiPV): ${prefs.multiPv}"
        }

        binding.sliderThreads.addOnChangeListener { _, value, _ ->
            prefs.threads = value.toInt()
            binding.tvThreadsValue.text = "Số luồng CPU: ${prefs.threads}"
        }

        binding.switchAutoScan.setOnCheckedChangeListener { _, checked ->
            prefs.autoAnalyze = checked
        }

        binding.switchFlipBoard.setOnCheckedChangeListener { _, checked ->
            prefs.isFlipped = checked
            val fen = binding.etFen.text?.toString()?.trim().orEmpty()
            if (FenBuilder.isValidFen(fen)) {
                binding.miniBoard.setState(fen, null, checked)
            }
        }

        binding.switchWhiteToMove.setOnCheckedChangeListener { _, checked ->
            prefs.whiteToMove = checked
        }

        binding.btnTestFen.setOnClickListener {
            runPreviewAnalysis()
        }
    }

    private fun loadSettingsIntoUi() {
        binding.switchRemoteEngine.isChecked = prefs.useRemoteEngine
        binding.etServerUrl.setText(prefs.serverUrl)
        updateRemoteInputVisibility()

        binding.sliderDepth.value = prefs.depth.toFloat()
        binding.tvDepthValue.text = "Độ sâu: ${prefs.depth}"

        binding.sliderMoveTime.value = prefs.moveTimeMs.toFloat().coerceIn(500f, 5000f)
        binding.tvMoveTimeValue.text = String.format("Thời gian: %.1f giây", prefs.moveTimeMs / 1000f)

        binding.sliderMultiPv.value = prefs.multiPv.toFloat()
        binding.tvMultiPvValue.text = "Số mũi tên gợi ý (MultiPV): ${prefs.multiPv}"

        binding.sliderThreads.value = prefs.threads.toFloat()
        binding.tvThreadsValue.text = "Số luồng CPU: ${prefs.threads}"

        binding.switchAutoScan.isChecked = prefs.autoAnalyze
        binding.switchFlipBoard.isChecked = prefs.isFlipped
        binding.switchWhiteToMove.isChecked = prefs.whiteToMove
    }

    private fun updateRemoteInputVisibility() {
        val visible = if (prefs.useRemoteEngine) android.view.View.VISIBLE else android.view.View.GONE
        binding.layoutServerUrl.visibility = visible
        binding.btnCheckServer.visibility = visible
    }

    private fun checkRemoteStatus() {
        binding.tvEngineStatus.text = "Đang kiểm tra kết nối tới ${prefs.serverUrl}..."
        binding.tvEngineStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        lifecycleScope.launch {
            val health = remoteClient.checkHealth(prefs.serverUrl)
            binding.tvEngineStatus.text = health.message
            binding.tvEngineStatus.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (health.ok) R.color.accent_emerald else R.color.status_warn
                )
            )
        }
    }

    private fun updateStatusCards() {
        if (prefs.useRemoteEngine) {
            binding.tvEngineStatus.text = "Chế độ Web API: ${prefs.serverUrl}"
            binding.tvEngineStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_sky))
        } else {
            val engineAvail = previewEngine.checkAvailability()
            binding.tvEngineStatus.text = engineAvail.message
            binding.tvEngineStatus.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (engineAvail.available) R.color.accent_emerald else R.color.status_warn
                )
            )
        }

        val overlayGranted = Settings.canDrawOverlays(this)
        binding.tvOverlayPermStatus.text =
            if (overlayGranted) "Quyền GUI nổi: Đã cấp" else "Quyền GUI nổi: Chưa cấp"
        binding.btnGrantOverlay.isEnabled = !overlayGranted
        binding.btnGrantOverlay.text = if (overlayGranted) "Đã cấp" else "Cấp quyền"

        if (OverlayService.isRunning) {
            binding.btnStartOverlay.text = "Dừng Mychess Nổi"
            binding.btnStartOverlay.setBackgroundColor(ContextCompat.getColor(this, R.color.status_danger))
        } else {
            binding.btnStartOverlay.text = "Bắt đầu Chia sẻ & Bật GUI Nổi"
            binding.btnStartOverlay.setBackgroundColor(ContextCompat.getColor(this, R.color.accent_emerald))
        }
    }

    private fun runPreviewAnalysis() {
        val fen = binding.etFen.text?.toString()?.trim().orEmpty()
        if (!FenBuilder.isValidFen(fen)) {
            Toast.makeText(this, "FEN không hợp lệ.", Toast.LENGTH_SHORT).show()
            return
        }

        if (prefs.useRemoteEngine) {
            val url = binding.etServerUrl.text?.toString()?.trim().orEmpty()
            if (url.isNotBlank()) prefs.serverUrl = url
        }

        binding.miniBoard.setState(fen, null, prefs.isFlipped)
        binding.tvPreviewResult.text =
            if (prefs.useRemoteEngine) "Đang gửi FEN lên Web Stockfish 19..." else "Đang phân tích bằng Stockfish 19..."

        lifecycleScope.launch {
            val result = if (prefs.useRemoteEngine) {
                remoteClient.analyze(
                    baseUrl = prefs.serverUrl,
                    fen = fen,
                    depth = prefs.depth,
                    moveTimeMs = prefs.moveTimeMs,
                    multiPv = prefs.multiPv
                )
            } else {
                previewEngine.analyze(
                    fen = fen,
                    depth = prefs.depth,
                    moveTimeMs = prefs.moveTimeMs,
                    multiPv = prefs.multiPv,
                    threads = prefs.threads,
                    hashMb = prefs.hashMb,
                    onUpdate = { update ->
                        runOnUiThread {
                            binding.tvPreviewResult.text =
                                "${update.engineName} • ${update.scoreText} • ${update.bestMove?.display ?: "—"} (d${update.depth})"
                            binding.miniBoard.setState(fen, update.bestMove, prefs.isFlipped)
                        }
                    }
                )
            }

            result.onSuccess { res ->
                binding.tvPreviewResult.text = buildString {
                    append("${res.engineName}: ${res.bestMove?.display ?: "—"} (${res.scoreText}) • d${res.depth}")
                    if (res.pvText.isNotBlank()) append("\nPV: ${res.pvText}")
                }
                binding.miniBoard.setState(fen, res.bestMove, prefs.isFlipped)
            }.onFailure { err ->
                binding.tvPreviewResult.text = "Không thể phân tích: ${err.message}"
            }
        }
    }
}
