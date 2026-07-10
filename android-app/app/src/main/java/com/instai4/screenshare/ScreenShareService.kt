package com.instai4.screenshare

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.OutputStream
import java.io.PrintWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.*

/**
 * Foreground service that:
 *  - Runs a CONTROL socket (port 8080) for text handshake / future input commands
 *  - Runs a VIDEO socket (port 8081) that streams raw H.264 encoded screen frames
 *  - (Task 6) Creates MediaProjection from the permission result
 *  - (Task 7) Uses MediaProjection + VirtualDisplay + MediaCodec to capture & encode the screen,
 *    then streams the encoded bytes to whatever laptop client connects on the video port
 */
class ScreenShareService : Service() {

    companion object {
        const val CHANNEL_ID = "screen_share_channel"
        const val NOTIFICATION_ID = 1
        const val CONTROL_PORT = 8080
        const val VIDEO_PORT = 8081
        const val PORT = CONTROL_PORT // kept for compatibility with earlier phase 1 code

        const val ACTION_START_PROJECTION = "com.instai4.screenshare.START_PROJECTION"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile var isClientConnected = false
        @Volatile var connectedClientSocket: Socket? = null

        @Volatile var mediaProjection: MediaProjection? = null
        @Volatile var isCapturing = false
    }

    private var controlServerSocket: ServerSocket? = null
    private var controlServerThread: Thread? = null

    private var videoServerSocket: ServerSocket? = null
    private var videoServerThread: Thread? = null

    private var mediaCodec: MediaCodec? = null
    private var virtualDisplay: VirtualDisplay? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification("Waiting for laptop to connect...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (controlServerSocket == null) startControlServer()
        if (videoServerSocket == null) startVideoServer()

        if (intent?.action == ACTION_START_PROJECTION) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }

            Log.d("ScreenShare", "Received ACTION_START_PROJECTION: resultCode=$resultCode, hasData=${resultData != null}")

            if (resultCode == Activity.RESULT_OK && resultData != null) {
                try {
                    val projectionManager =
                        getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)
                    
                    if (mediaProjection != null) {
                        Log.d("ScreenShare", "MediaProjection created successfully")
                        // Android 14+ requirement: register a callback
                        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                            override fun onStop() {
                                Log.d("ScreenShare", "MediaProjection stopped by system")
                                stopScreenCapture()
                                mediaProjection = null
                            }
                        }, null)
                        updateNotification("Permission granted ✅ — connect video client on port $VIDEO_PORT")
                    } else {
                        Log.e("ScreenShare", "Failed to create MediaProjection: getMediaProjection returned null")
                        updateNotification("ERROR: Could not create projection")
                    }
                } catch (e: Exception) {
                    Log.e("ScreenShare", "Error creating MediaProjection", e)
                    updateNotification("ERROR: ${e.message}")
                }
            } else {
                Log.e("ScreenShare", "Invalid projection result: code=$resultCode")
            }
        }

        return START_STICKY
    }

    // ---------- Control channel (unchanged text protocol from Phase 1) ----------

    private fun startControlServer() {
        controlServerThread = Thread {
            try {
                // Force close old socket if it exists
                controlServerSocket?.close()
                controlServerSocket = ServerSocket(CONTROL_PORT)
                Log.d("ScreenShare", "Control Server started on port $CONTROL_PORT")
                
                while (!Thread.currentThread().isInterrupted) {
                    val client = controlServerSocket!!.accept()
                    client.tcpNoDelay = true // Reduce lag
                    connectedClientSocket = client
                    isClientConnected = true
                    updateNotification("Control client connected: ${client.inetAddress.hostAddress}")

                    handleControlClient(client)

                    isClientConnected = false
                    connectedClientSocket = null
                    updateNotification("Control client disconnected")
                }
            } catch (e: Exception) {
                Log.e("ScreenShare", "Control Server Error: ${e.message}")
            }
        }
        controlServerThread?.isDaemon = true
        controlServerThread?.start()
    }

    private fun handleControlClient(client: Socket) {
        try {
            val writer = PrintWriter(client.getOutputStream(), true)
            val reader = client.getInputStream().bufferedReader()
            writer.println("HELLO_FROM_PHONE")

            var line: String?
            while (true) {
                line = reader.readLine() ?: break
                Log.d("ScreenShare", "Control: $line")
                
                if (line == "PING") {
                    writer.println("PONG")
                } else if (line.startsWith("TAP")) {
                    // Command format: "TAP x y"
                    val parts = line.split(" ")
                    if (parts.size == 3) {
                        val x = parts[1].toFloatOrNull()
                        val y = parts[2].toFloatOrNull()
                        if (x != null && y != null) {
                            RemoteControlService.instance?.tap(x, y)
                        }
                    }
                } else if (line.startsWith("SWIPE")) {
                    // Command format: "SWIPE x1 y1 x2 y2 duration"
                    val parts = line.split(" ")
                    if (parts.size == 6) {
                        val x1 = parts[1].toFloatOrNull()
                        val y1 = parts[2].toFloatOrNull()
                        val x2 = parts[3].toFloatOrNull()
                        val y2 = parts[4].toFloatOrNull()
                        val dur = parts[5].toLongOrNull()
                        if (x1 != null && y1 != null && x2 != null && y2 != null && dur != null) {
                            RemoteControlService.instance?.swipe(x1, y1, x2, y2, dur)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            client.close()
        }
    }

    // ---------- Video channel (Task 7/8: capture, encode, stream raw H.264) ----------

    private fun startVideoServer() {
        videoServerThread = Thread {
            try {
                videoServerSocket = ServerSocket(VIDEO_PORT)
                while (!Thread.currentThread().isInterrupted) {
                    val client = videoServerSocket!!.accept()
                    updateNotification("Video client connected — capturing screen")
                    startScreenCapture(client) // blocks here until client disconnects
                    updateNotification("Video client disconnected")
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        videoServerThread?.isDaemon = true
        videoServerThread?.start()
    }

    private fun startScreenCapture(client: Socket) {
        val projection = mediaProjection
        if (projection == null) {
            println("No MediaProjection yet — tap 'Start Screen Share' on the phone first")
            client.close()
            return
        }

        val metrics = DisplayMetrics()
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        // Scale down resolution if it's too high (many encoders fail above 1920 or with odd aspect ratios)
        var width = metrics.widthPixels
        var height = metrics.heightPixels
        val maxDimension = 1280 // Capping to 720p-ish height/width for compatibility
        if (width > maxDimension || height > maxDimension) {
            val scale = maxDimension.toFloat() / Math.max(width, height)
            width = (width * scale).toInt()
            height = (height * scale).toInt()
        }
        
        // Ensure width/height are even (required by most encoders)
        width -= (width % 2)
        height -= (height % 2)
        
        val density = metrics.densityDpi

        Log.d("ScreenShare", "Configuring encoder for ${width}x${height} (original: ${metrics.widthPixels}x${metrics.heightPixels})")

        val format = MediaFormat.createVideoFormat("video/avc", width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000) // 2Mbps is perfect for 576p and very stable
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
            }
        }

        try {
            mediaCodec = MediaCodec.createEncoderByType("video/avc").apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val inputSurface = mediaCodec!!.createInputSurface()
            mediaCodec!!.start()

            virtualDisplay = projection.createVirtualDisplay(
                "ScreenShareCapture",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface, null, null
            )

            isCapturing = true
            pumpEncodedFramesToSocket(client)
        } catch (e: Exception) {
            Log.e("ScreenShare", "startScreenCapture failed: ${e.javaClass.simpleName}: ${e.message}", e)
            updateNotification("ERROR: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            stopScreenCapture()
            client.close()
        }
    }

    private fun pumpEncodedFramesToSocket(client: Socket) {
        val outputStream: OutputStream = client.getOutputStream()
        val bufferInfo = MediaCodec.BufferInfo()
        val codec = mediaCodec ?: return

        while (isCapturing) {
            val outIndex = try {
                codec.dequeueOutputBuffer(bufferInfo, 10_000)
            } catch (e: Exception) {
                break // codec was released (client disconnected / capture stopped)
            }

            if (outIndex >= 0) {
                val encodedData = codec.getOutputBuffer(outIndex)
                if (encodedData != null && bufferInfo.size > 0) {
                    encodedData.position(bufferInfo.offset)
                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                    val chunk = ByteArray(bufferInfo.size)
                    encodedData.get(chunk)
                    try {
                        outputStream.write(chunk)
                        outputStream.flush()
                    } catch (e: Exception) {
                        isCapturing = false // laptop disconnected
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
            }
            // else: MediaCodec.INFO_TRY_AGAIN_LATER or format-changed events — safe to ignore here
        }
    }

    private fun stopScreenCapture() {
        isCapturing = false
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { mediaCodec?.stop() } catch (_: Exception) {}
        try { mediaCodec?.release() } catch (_: Exception) {}
        virtualDisplay = null
        mediaCodec = null
    }

    fun getLocalIpAddress(): String {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val ipInt = wifiManager.connectionInfo.ipAddress
        return String.format(
            Locale.US, "%d.%d.%d.%d",
            ipInt and 0xff, ipInt shr 8 and 0xff, ipInt shr 16 and 0xff, ipInt shr 24 and 0xff
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Screen Share", NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen Share Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    override fun onDestroy() {
        super.onDestroy()
        controlServerThread?.interrupt()
        controlServerSocket?.close()
        videoServerThread?.interrupt()
        videoServerSocket?.close()
        stopScreenCapture()
        mediaProjection?.stop()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
