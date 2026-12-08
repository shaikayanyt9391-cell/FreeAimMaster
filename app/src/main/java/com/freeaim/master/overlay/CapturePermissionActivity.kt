package com.freeaim.master.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Transparent trampoline activity to request Android's MediaProjection screen-capture
 * permission directly from the floating overlay pill or MainActivity, and optionally
 * launch Miniclip 8 Ball Pool right after capture starts.
 */
class CapturePermissionActivity : ComponentActivity() {

    companion object {
        const val EXTRA_LAUNCH_PACKAGE = "launchPackage"
    }

    private var launchPackage: String? = null

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(this, FloatingOverlayService::class.java).apply {
                action = FloatingOverlayService.ACTION_START_CAPTURE
                putExtra(FloatingOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(FloatingOverlayService.EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, serviceIntent)
            } else {
                startService(serviceIntent)
            }

            launchPackage?.let { pkg ->
                val gameIntent = packageManager.getLaunchIntentForPackage(pkg)
                if (gameIntent != null) {
                    gameIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(gameIntent)
                } else {
                    Toast.makeText(
                        this,
                        "8 Ball Pool is not installed — open any pool game manually; Auto-Detect is ready!",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchPackage = intent.getStringExtra(EXTRA_LAUNCH_PACKAGE)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}
