package com.vigicam.app

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MonitorModeActivity : AppCompatActivity() {

    private lateinit var ivStream: ImageView
    private lateinit var tvMonitorStatus: TextView
    private lateinit var tvRemoteBattery: TextView
    private lateinit var tvMonitorSubtitle: TextView

    private val isActive = AtomicBoolean(true)
    private val executor = Executors.newFixedThreadPool(2)
    private var firebaseUrl: String = ""
    private var roomCode: String = "sala01"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor_mode)

        ivStream = findViewById(R.id.ivStream)
        tvMonitorStatus = findViewById(R.id.tvMonitorStatus)
        tvRemoteBattery = findViewById(R.id.tvRemoteBattery)
        tvMonitorSubtitle = findViewById(R.id.tvMonitorSubtitle)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        firebaseUrl = prefs.getString("firebase_url", MainActivity.DEFAULT_FIREBASE_URL) ?: MainActivity.DEFAULT_FIREBASE_URL
        roomCode = prefs.getString("room_code", "sala01") ?: "sala01"

        tvMonitorSubtitle.text = "MODO MONITOR | Código: $roomCode"

        findViewById<Button>(R.id.btnRemoteTorch).setOnClickListener {
            sendRemoteCommand("torch")
        }

        findViewById<Button>(R.id.btnRemoteSwitch).setOnClickListener {
            sendRemoteCommand("switch")
        }

        startPolling()
    }

    private fun startPolling() {
        executor.execute {
            while (isActive.get()) {
                val data = CloudSync.fetchFrame(firebaseUrl, roomCode)
                if (data != null) {
                    val b64 = data.optString("img", "")
                    val battery = data.optInt("battery", 0)
                    val charging = data.optBoolean("charging", false)
                    if (b64.isNotEmpty()) {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                runOnUiThread {
                                    ivStream.setImageBitmap(bmp)
                                    tvMonitorStatus.text = "● AO VIVO"
                                    val st = if (charging) "Carregando" else "Na bateria"
                                    tvRemoteBattery.text = "Bateria da câmera: $battery% ($st)"
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
                Thread.sleep(500)
            }
        }
    }

    private fun sendRemoteCommand(action: String) {
        executor.execute {
            val ok = CloudSync.sendCommand(firebaseUrl, roomCode, action)
            if (!ok) {
                runOnUiThread {
                    Toast.makeText(this, "Falha ao enviar comando", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isActive.set(false)
        executor.shutdownNow()
    }
}
