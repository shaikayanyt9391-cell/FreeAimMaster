package com.freeaim.master.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.freeaim.master.R
import com.freeaim.master.geometry.AimConfig
import com.freeaim.master.overlay.CapturePermissionActivity
import com.freeaim.master.overlay.FloatingOverlayService
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MINICLIP_8BP_PACKAGE = "com.miniclip.eightballpool"
    }

    private lateinit var previewView: AimPreviewView
    private lateinit var switchOverlay: SwitchMaterial
    private lateinit var switchAutoExtend: SwitchMaterial
    private lateinit var switchBankKick: SwitchMaterial
    private lateinit var switchThreeLine: SwitchMaterial
    private var pendingLaunch8BallPool = false

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) {
            startOverlayService()
            if (pendingLaunch8BallPool) {
                pendingLaunch8BallPool = false
                launchAutoAnalyzeIntoGame()
            }
        } else {
            pendingLaunch8BallPool = false
            switchOverlay.isChecked = false
            Toast.makeText(this, R.string.overlay_permission_needed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.aimPreviewView)
        switchOverlay = findViewById(R.id.switchFloatingOverlay)
        switchAutoExtend = findViewById(R.id.switchAutoExtend)
        switchBankKick = findViewById(R.id.switchBankKick)
        switchThreeLine = findViewById(R.id.switchThreeLine)
        val btnPlay8BallPool = findViewById<Button>(R.id.btnPlay8BallPool)
        val btnPlayPractice = findViewById<Button>(R.id.btnPlayPractice)

        fun currentConfig(): AimConfig {
            val bounces = if (switchBankKick.isChecked) 3 else 0
            return AimConfig(
                autoExtend = switchAutoExtend.isChecked,
                showThreeLines = switchThreeLine.isChecked,
                maxBounces = bounces
            )
        }

        fun updatePreview() {
            previewView.aimConfig = currentConfig()
        }

        switchAutoExtend.setOnCheckedChangeListener { _, _ -> updatePreview() }
        switchBankKick.setOnCheckedChangeListener { _, _ -> updatePreview() }
        switchThreeLine.setOnCheckedChangeListener { _, _ -> updatePreview() }
        updatePreview()

        btnPlay8BallPool.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                pendingLaunch8BallPool = true
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermissionLauncher.launch(intent)
            } else {
                startOverlayService()
                launchAutoAnalyzeIntoGame()
            }
        }

        btnPlayPractice.setOnClickListener {
            val cfg = currentConfig()
            val intent = Intent(this, PracticeActivity::class.java).apply {
                putExtra("autoExtend", cfg.autoExtend)
                putExtra("threeLines", cfg.showThreeLines)
                putExtra("maxBounces", cfg.maxBounces)
            }
            startActivity(intent)
        }

        attachOverlaySwitchListener()
    }

    override fun onResume() {
        super.onResume()
        switchOverlay.setOnCheckedChangeListener(null)
        switchOverlay.isChecked = FloatingOverlayService.isRunning
        attachOverlaySwitchListener()
    }

    private fun attachOverlaySwitchListener() {
        switchOverlay.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                if (!Settings.canDrawOverlays(this)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    overlayPermissionLauncher.launch(intent)
                } else {
                    startOverlayService()
                }
            } else {
                stopService(Intent(this, FloatingOverlayService::class.java))
            }
        }
    }

    private fun launchAutoAnalyzeIntoGame() {
        val intent = Intent(this, CapturePermissionActivity::class.java).apply {
            putExtra(CapturePermissionActivity.EXTRA_LAUNCH_PACKAGE, MINICLIP_8BP_PACKAGE)
        }
        startActivity(intent)
    }

    private fun startOverlayService() {
        val intent = Intent(this, FloatingOverlayService::class.java).apply {
            putExtra("autoExtend", switchAutoExtend.isChecked)
            putExtra("threeLines", switchThreeLine.isChecked)
            putExtra("maxBounces", if (switchBankKick.isChecked) 3 else 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(this, intent)
        } else {
            startService(intent)
        }
    }
}
