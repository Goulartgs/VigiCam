package com.vigicam.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MonitorModeActivity : AppCompatActivity() {

    private lateinit var etCameraUrl: EditText
    private lateinit var webViewStream: WebView
    private lateinit var tvMonitorStatus: TextView
    private var baseUrl: String = ""
    private val executor = Executors.newSingleThreadExecutor()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor_mode)

        etCameraUrl = findViewById(R.id.etCameraUrl)
        webViewStream = findViewById(R.id.webViewStream)
        tvMonitorStatus = findViewById(R.id.tvMonitorStatus)

        webViewStream.settings.javaScriptEnabled = true
        webViewStream.settings.loadWithOverviewMode = true
        webViewStream.settings.useWideViewPort = true
        webViewStream.webViewClient = WebViewClient()

        findViewById<Button>(R.id.btnConnect).setOnClickListener {
            var input = etCameraUrl.text.toString().trim()
            if (input.isEmpty()) {
                Toast.makeText(this, "Digite o IP da câmera", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!input.startsWith("http://") && !input.startsWith("https://")) {
                input = "http://$input"
            }
            baseUrl = input.trimEnd('/')
            loadStream()
        }

        findViewById<Button>(R.id.btnRemoteTorch).setOnClickListener {
            sendRemoteCommand("/api/torch")
        }

        findViewById<Button>(R.id.btnRemoteSwitch).setOnClickListener {
            sendRemoteCommand("/api/switch")
        }

        findViewById<Button>(R.id.btnReload).setOnClickListener {
            if (baseUrl.isNotEmpty()) loadStream()
        }
    }

    private fun loadStream() {
        tvMonitorStatus.text = "● AO VIVO"
        val html = """
            <html>
            <body style="margin:0;background:#000;display:flex;align-items:center;justify-content:center;height:100vh;">
                <img src="$baseUrl/stream" style="width:100%;height:auto;max-height:100vh;object-fit:contain;" />
            </body>
            </html>
        """.trimIndent()
        webViewStream.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
    }

    private fun sendRemoteCommand(endpoint: String) {
        if (baseUrl.isEmpty()) {
            Toast.makeText(this, "Conecte-se a uma câmera primeiro", Toast.LENGTH_SHORT).show()
            return
        }
        executor.execute {
            try {
                val conn = URL("$baseUrl$endpoint").openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 3000
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Falha ao enviar comando", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
