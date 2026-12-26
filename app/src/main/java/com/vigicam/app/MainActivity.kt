package com.vigicam.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var etFirebaseUrl: EditText
    private lateinit var etCameraName: EditText
    private lateinit var tvActiveBanner: TextView
    private lateinit var tvCameraBtnTitle: TextView

    companion object {
        const val DEFAULT_FIREBASE_URL = "https://vigicam-e6381-default-rtdb.firebaseio.com"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etFirebaseUrl = findViewById(R.id.etFirebaseUrl)
        etCameraName = findViewById(R.id.etCameraName)
        tvActiveBanner = findViewById(R.id.tvActiveBanner)
        tvCameraBtnTitle = findViewById(R.id.tvCameraBtnTitle)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        val savedUrl = prefs.getString("firebase_url", "") ?: ""
        etFirebaseUrl.setText(if (savedUrl.isNotBlank()) savedUrl else DEFAULT_FIREBASE_URL)
        etCameraName.setText(prefs.getString("camera_name", "Sala"))

        findViewById<LinearLayout>(R.id.btnStandbyMode).setOnClickListener {
            if (!validateAndSave()) return@setOnClickListener
            val i = Intent(this, CameraModeActivity::class.java).apply {
                putExtra("start_mode", "standby")
            }
            startActivity(i)
        }

        findViewById<LinearLayout>(R.id.btnCameraMode).setOnClickListener {
            if (!validateAndSave()) return@setOnClickListener
            val i = Intent(this, CameraModeActivity::class.java).apply {
                putExtra("start_mode", "online")
            }
            startActivity(i)
        }

        findViewById<LinearLayout>(R.id.btnMonitorMode).setOnClickListener {
            if (!validateAndSave()) return@setOnClickListener
            startActivity(Intent(this, MonitorModeActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (CameraBackgroundService.isRunning) {
            tvActiveBanner.visibility = View.VISIBLE
            tvCameraBtnTitle.text = "ABRIR CÂMERA ATIVA (${CameraBackgroundService.activeCameraName})"
        } else {
            tvActiveBanner.visibility = View.GONE
            tvCameraBtnTitle.text = "ATIVAR CÂMERA AGORA (AO VIVO)"
        }
    }

    private fun validateAndSave(): Boolean {
        val url = etFirebaseUrl.text.toString().trim().trimEnd('/')
        if (!url.startsWith("http")) {
            Toast.makeText(this, "Informe a URL do Firebase", Toast.LENGTH_SHORT).show()
            return false
        }
        val name = etCameraName.text.toString().trim().ifEmpty { "Camera" }
        getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
            .edit()
            .putString("firebase_url", url)
            .putString("camera_name", name)
            .apply()
        return true
    }
}
