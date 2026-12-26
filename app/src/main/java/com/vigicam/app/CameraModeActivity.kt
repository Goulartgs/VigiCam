package com.vigicam.app

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.BatteryManager
import android.os.Bundle
import android.util.Size
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class CameraModeActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var tvIpAddress: TextView
    private lateinit var tvCloudInfo: TextView
    private lateinit var tvBatteryInfo: TextView
    private lateinit var tvLiveBadge: TextView
    private lateinit var btnToggleStream: Button
    private lateinit var screenOffOverlay: FrameLayout

    private lateinit var cameraExecutor: ExecutorService
    private val cloudExecutor = Executors.newFixedThreadPool(2)
    private var camera: Camera? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var isTorchOn = false
    private val isStreaming = AtomicBoolean(true)
    private val isActive = AtomicBoolean(true)
    private val latestCloudJpeg = AtomicReference<ByteArray?>(null)

    private var mjpegServer: MjpegServer? = null
    private var firebaseUrl: String = ""
    private var roomCode: String = "sala01"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_camera_mode)

        previewView = findViewById(R.id.previewView)
        tvIpAddress = findViewById(R.id.tvIpAddress)
        tvCloudInfo = findViewById(R.id.tvCloudInfo)
        tvBatteryInfo = findViewById(R.id.tvBatteryInfo)
        tvLiveBadge = findViewById(R.id.tvLiveBadge)
        btnToggleStream = findViewById(R.id.btnToggleStream)
        screenOffOverlay = findViewById(R.id.screenOffOverlay)

        cameraExecutor = Executors.newSingleThreadExecutor()

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        firebaseUrl = prefs.getString("firebase_url", MainActivity.DEFAULT_FIREBASE_URL) ?: MainActivity.DEFAULT_FIREBASE_URL
        roomCode = prefs.getString("room_code", "sala01") ?: "sala01"

        val ip = getLocalIpAddress()
        tvIpAddress.text = "Wi-Fi Local: http://$ip:8080"
        updateBatteryText()

        if (firebaseUrl.startsWith("http")) {
            tvCloudInfo.text = "● Nuvem ativa | Código: $roomCode"
            startCloudLoops()
        } else {
            tvCloudInfo.text = "Nuvem desativada (apenas Wi-Fi local)"
        }

        mjpegServer = MjpegServer(
            port = 8080,
            onToggleTorch = { runOnUiThread { toggleTorch() } },
            onSwitchCamera = { runOnUiThread { switchCamera() } },
            getStatusJson = {
                val (pct, charging) = getBatteryStatus()
                """{"battery":$pct,"charging":$charging}"""
            }
        )
        mjpegServer?.start()

        btnToggleStream.setOnClickListener {
            val next = !isStreaming.get()
            isStreaming.set(next)
            if (next) {
                mjpegServer?.start()
                btnToggleStream.text = "■ PARAR TRANSMISSÃO"
                tvLiveBadge.text = "● TRANSMITINDO"
            } else {
                mjpegServer?.stop()
                btnToggleStream.text = "▶ INICIAR TRANSMISSÃO"
                tvLiveBadge.text = "● PAUSADO"
            }
        }

        findViewById<Button>(R.id.btnTorch).setOnClickListener { toggleTorch() }
        findViewById<Button>(R.id.btnSwitchCamera).setOnClickListener { switchCamera() }

        findViewById<Button>(R.id.btnScreenOff).setOnClickListener {
            screenOffOverlay.visibility = View.VISIBLE
            setScreenBrightness(0.01f)
        }

        screenOffOverlay.setOnClickListener {
            screenOffOverlay.visibility = View.GONE
            setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 101)
        }
    }

    private fun startCloudLoops() {
        cloudExecutor.execute {
            while (isActive.get()) {
                if (isStreaming.get()) {
                    val frame = latestCloudJpeg.get()
                    if (frame != null) {
                        val (pct, charging) = getBatteryStatus()
                        CloudSync.uploadFrame(firebaseUrl, roomCode, frame, pct, charging)
                    }
                }
                Thread.sleep(500)
            }
        }

        cloudExecutor.execute {
            while (isActive.get()) {
                val cmd = CloudSync.pollCommand(firebaseUrl, roomCode)
                if (cmd == "torch") {
                    runOnUiThread { toggleTorch() }
                } else if (cmd == "switch") {
                    runOnUiThread { switchCamera() }
                }
                Thread.sleep(1500)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            Toast.makeText(this, "Permissão de câmera necessária", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val imageAnalysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            imageAnalysis.setAnalyzer(cameraExecutor) { image ->
                if (isStreaming.get()) {
                    val jpeg = imageProxyToRotatedJpeg(image)
                    if (jpeg != null) {
                        mjpegServer?.updateFrame(jpeg)
                        latestCloudJpeg.set(jpeg)
                    }
                }
                image.close()
            }

            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(this, selector, preview, imageAnalysis)
                isTorchOn = false
            } catch (e: Exception) {
                Toast.makeText(this, "Erro ao abrir câmera: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleTorch() {
        isTorchOn = !isTorchOn
        camera?.cameraControl?.enableTorch(isTorchOn)
    }

    private fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        startCamera()
    }

    private fun setScreenBrightness(level: Float) {
        val params = window.attributes
        params.screenBrightness = level
        window.attributes = params
    }

    private fun imageProxyToRotatedJpeg(image: ImageProxy): ByteArray? {
        return try {
            val yBuffer = image.planes[0].buffer
            val uBuffer = image.planes[1].buffer
            val vBuffer = image.planes[2].buffer

            val ySize = yBuffer.remaining()
            val uSize = uBuffer.remaining()
            val vSize = vBuffer.remaining()

            val nv21 = ByteArray(ySize + uSize + vSize)
            yBuffer.get(nv21, 0, ySize)
            vBuffer.get(nv21, ySize, vSize)
            uBuffer.get(nv21, ySize + vSize, uSize)

            val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
            val rawOut = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 65, rawOut)
            val rawBytes = rawOut.toByteArray()

            val rotation = image.imageInfo.rotationDegrees
            if (rotation == 0) return rawBytes

            val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            bitmap.recycle()

            val out = ByteArrayOutputStream()
            rotated.compress(Bitmap.CompressFormat.JPEG, 55, out)
            rotated.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun getBatteryStatus(): Pair<Int, Boolean> {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return Pair(pct, charging)
    }

    private fun updateBatteryText() {
        val (pct, charging) = getBatteryStatus()
        val state = if (charging) "Carregando" else "Na bateria"
        tvBatteryInfo.text = "Bateria: $pct% ($state)"
    }

    private fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        return addr.hostAddress ?: "0.0.0.0"
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "0.0.0.0"
    }

    override fun onDestroy() {
        super.onDestroy()
        isActive.set(false)
        mjpegServer?.stop()
        cameraExecutor.shutdown()
        cloudExecutor.shutdownNow()
    }
}
