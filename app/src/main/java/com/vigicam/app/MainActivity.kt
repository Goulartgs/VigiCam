package com.vigicam.app

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var etFirebaseUrl: EditText
    private lateinit var etRoomCode: EditText

    companion object {
        const val DEFAULT_FIREBASE_URL = "https://vigicam-e6381-default-rtdb.firebaseio.com"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etFirebaseUrl = findViewById(R.id.etFirebaseUrl)
        etRoomCode = findViewById(R.id.etRoomCode)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        val savedUrl = prefs.getString("firebase_url", "") ?: ""
        etFirebaseUrl.setText(if (savedUrl.isNotBlank()) savedUrl else DEFAULT_FIREBASE_URL)
        etRoomCode.setText(prefs.getString("room_code", "sala01"))

        findViewById<Button>(R.id.btnCameraMode).setOnClickListener {
            savePrefs()
            startActivity(Intent(this, CameraModeActivity::class.java))
        }

        findViewById<Button>(R.id.btnMonitorMode).setOnClickListener {
            val url = etFirebaseUrl.text.toString().trim()
            if (!url.startsWith("http")) {
                Toast.makeText(this, "Cole a URL do Firebase primeiro", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            savePrefs()
            startActivity(Intent(this, MonitorModeActivity::class.java))
        }
    }

    private fun savePrefs() {
        val url = etFirebaseUrl.text.toString().trim().trimEnd('/')
        val room = etRoomCode.text.toString().trim().ifEmpty { "sala01" }
        getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
            .edit()
            .putString("firebase_url", url)
            .putString("room_code", room)
            .apply()
    }
}
