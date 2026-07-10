package com.instai4.screenshare

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var ipText: TextView
    private lateinit var startShareButton: Button
    private lateinit var accessibilityHint: TextView

    // Handles the result of the "Start recording or casting?" system permission dialog
    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            // Permission granted — pass the result to the service so it can create MediaProjection
            val serviceIntent = Intent(this, ScreenShareService::class.java).apply {
                action = ScreenShareService.ACTION_START_PROJECTION
                putExtra(ScreenShareService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenShareService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            Toast.makeText(this, "Screen sharing started", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Screen share permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        ipText = findViewById(R.id.ipText)
        startShareButton = findViewById(R.id.startShareButton)
        accessibilityHint = findViewById(R.id.accessibilityHint)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(
                android.Manifest.permission.POST_NOTIFICATIONS
            )
        }

        // Start the base foreground service that opens the socket server
        val serviceIntent = Intent(this, ScreenShareService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        ipText.text = "Phone IP: ${getLocalIpAddress()}\nControl:${ScreenShareService.CONTROL_PORT}  Video:${ScreenShareService.VIDEO_PORT}"

        startShareButton.setOnClickListener {
            requestScreenCapturePermission()
        }

        accessibilityHint.setOnClickListener {
            val intent = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
        }

        pollConnectionStatus()
    }

    private fun requestScreenCapturePermission() {
        val projectionManager =
            getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = projectionManager.createScreenCaptureIntent()
        screenCaptureLauncher.launch(captureIntent)
    }

    private fun getLocalIpAddress(): String {
        val wifiManager = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val ipInt = wifiManager.connectionInfo.ipAddress
        return String.format(
            Locale.US, "%d.%d.%d.%d",
            ipInt and 0xff, ipInt shr 8 and 0xff, ipInt shr 16 and 0xff, ipInt shr 24 and 0xff
        )
    }

    private fun pollConnectionStatus() {
        Thread {
            while (true) {
                runOnUiThread {
                    val isConnected = ScreenShareService.isClientConnected
                    val hasPermission = ScreenShareService.mediaProjection != null
                    val isAccessibilityEnabled = RemoteControlService.instance != null
                    
                    statusText.text = when {
                        isConnected -> "✅ Laptop connected & Streaming"
                        hasPermission -> "Ready! Connect laptop to port ${ScreenShareService.VIDEO_PORT}"
                        else -> "⏳ Waiting for Start Screen Share..."
                    }
                    
                    if (hasPermission) {
                        startShareButton.text = "Permission Active"
                        startShareButton.isEnabled = false
                    }

                    if (isAccessibilityEnabled) {
                        accessibilityHint.text = "✅ Remote Control Active"
                        accessibilityHint.setTextColor(android.graphics.Color.parseColor("#48BB78"))
                    } else {
                        accessibilityHint.text = "⚠️ Enable Accessibility for Remote Control"
                        accessibilityHint.setTextColor(android.graphics.Color.parseColor("#E53E3E"))
                    }
                }
                Thread.sleep(1000)
            }
        }.apply { isDaemon = true }.start()
    }
}
