package com.vigicam.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class CameraModeActivity : AppCompatActivity() {

    private lateinit var previewContainer: FrameLayout
    private lateinit var screenOffOverlay: FrameLayout
    private lateinit var tvCameraTitle: TextView
    private var requestedStartMode: String = "online"

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera_mode)

        requestedStartMode = intent.getStringExtra("start_mode") ?: "online"

        previewContainer = findViewById(R.id.previewContainer)
        screenOffOverlay = findViewById(R.id.screenOffOverlay)
        tvCameraTitle = findViewById(R.id.tvCameraTitle)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        val camName = prefs.getString("camera_name", "Sala") ?: "Sala"
        tvCameraTitle.text = "Câmera: $camName"

        findViewById<TextView>(R.id.btnSwitchCamera).setOnClickListener {
            CameraBackgroundService.sharedWebView?.evaluateJavascript(
                "window.switchCamera && window.switchCamera();", null
            )
        }

        findViewById<TextView>(R.id.btnScreenOff).setOnClickListener {
            screenOffOverlay.visibility = View.VISIBLE
            setScreenBrightness(0.01f)
        }

        screenOffOverlay.setOnClickListener {
            screenOffOverlay.visibility = View.GONE
            setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }

        findViewById<TextView>(R.id.btnStopCamera).setOnClickListener {
            val stopIntent = Intent(this, CameraBackgroundService::class.java).apply {
                action = CameraBackgroundService.ACTION_STOP
            }
            startService(stopIntent)
            finish()
        }

        val filter = IntentFilter(CameraBackgroundService.BROADCAST_STOPPED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stopReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(stopReceiver, filter)
        }

        requestNeededPermissions()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (needed.isEmpty()) {
            startAndAttachService()
        } else {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 202)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startAndAttachService()
        } else {
            Toast.makeText(this, "Permissão de câmera necessária", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun startAndAttachService() {
        val intent = Intent(this, CameraBackgroundService::class.java).apply {
            action = CameraBackgroundService.ACTION_START
            putExtra("start_mode", requestedStartMode)
        }
        ContextCompat.startForegroundService(this, intent)
        previewContainer.postDelayed({ attachWebView() }, 250)
    }

    private fun attachWebView() {
        val wv = CameraBackgroundService.sharedWebView ?: return
        (wv.parent as? ViewGroup)?.removeView(wv)
        previewContainer.removeAllViews()
        previewContainer.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        wv.onResume()
        wv.resumeTimers()
    }

    private fun detachWebViewKeepingAlive() {
        val wv = CameraBackgroundService.sharedWebView ?: return
        if (wv.parent === previewContainer) {
            previewContainer.removeView(wv)
            wv.onResume()
            wv.resumeTimers()
        }
    }

    private fun setScreenBrightness(level: Float) {
        val params = window.attributes
        params.screenBrightness = level
        window.attributes = params
    }

    override fun onResume() {
        super.onResume()
        if (CameraBackgroundService.isRunning) {
            attachWebView()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(stopReceiver)
        } catch (_: Exception) {}
        detachWebViewKeepingAlive()
    }
}
