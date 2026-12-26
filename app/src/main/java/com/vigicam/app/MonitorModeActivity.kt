package com.vigicam.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MonitorModeActivity : AppCompatActivity() {

    private lateinit var webViewMonitor: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor_mode)

        webViewMonitor = findViewById(R.id.webViewMonitor)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        val firebaseUrl = prefs.getString("firebase_url", MainActivity.DEFAULT_FIREBASE_URL) ?: MainActivity.DEFAULT_FIREBASE_URL
        val roomCode = prefs.getString("room_code", "sala01") ?: "sala01"

        findViewById<TextView>(R.id.tvMonitorSubtitle).text = "MODO MONITOR | Código: $roomCode"

        webViewMonitor.settings.javaScriptEnabled = true
        webViewMonitor.settings.domStorageEnabled = true
        webViewMonitor.settings.mediaPlaybackRequiresUserGesture = false
        webViewMonitor.webViewClient = WebViewClient()

        val html = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <style>
            body { margin: 0; background: #0f172a; color: #fff; font-family: Arial, sans-serif; display: flex; flex-direction: column; height: 100vh; }
            video { width: 100%; flex: 1; background: #000; object-fit: contain; }
            #status { padding: 10px; font-size: 13px; text-align: center; color: #94a3b8; }
            .bar { display: flex; gap: 8px; padding: 10px; background: #1e293b; }
            button { flex: 1; padding: 12px; border: none; border-radius: 8px; background: #225368; color: #fff; font-weight: bold; font-size: 14px; }
          </style>
        </head>
        <body>
          <video id="remoteVideo" autoplay playsinline muted></video>
          <div id="status">Conectando à câmera...</div>
          <div class="bar">
            <button onclick="sendCmd('switch')">Alternar Câmera</button>
            <button onclick="connect()">Reconectar</button>
          </div>
          <script>
            const DB_URL = "${firebaseUrl.trimEnd('/')}";
            const ROOM = "${roomCode}";
            const ICE_SERVERS = {
              iceServers: [
                { urls: "stun:stun.l.google.com:19302" },
                { urls: "stun:stun1.l.google.com:19302" },
                { urls: "stun:stun2.l.google.com:19302" }
              ]
            };

            let pc = null;
            let pollTimer = null;

            function setStatus(m) { document.getElementById("status").innerText = m; }

            function waitIceGathering(peer, timeoutMs = 2000) {
              return new Promise((resolve) => {
                if (peer.iceGatheringState === "complete") return resolve();
                const timer = setTimeout(resolve, timeoutMs);
                peer.onicegatheringstatechange = () => {
                  if (peer.iceGatheringState === "complete") { clearTimeout(timer); resolve(); }
                };
              });
            }

            async function connect() {
              if (pollTimer) clearInterval(pollTimer);
              if (pc) { pc.close(); pc = null; }
              setStatus("Conectando via WebRTC...");

              pc = new RTCPeerConnection(ICE_SERVERS);
              pc.addTransceiver("video", { direction: "recvonly" });
              pc.ontrack = (e) => {
                if (e.streams && e.streams[0]) {
                  document.getElementById("remoteVideo").srcObject = e.streams[0];
                  setStatus("● AO VIVO (Vídeo liso WebRTC)");
                }
              };

              const offer = await pc.createOffer();
              await pc.setLocalDescription(offer);
              await waitIceGathering(pc, 2000);

              const offerId = String(Date.now());
              const roomPath = DB_URL + "/vigicam/" + encodeURIComponent(ROOM) + "/webrtc";
              await fetch(roomPath + ".json", {
                method: "PUT",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ offerId: offerId, offer: pc.localDescription.sdp })
              });

              let tries = 0;
              pollTimer = setInterval(async () => {
                tries++;
                if (tries > 30) { clearInterval(pollTimer); setStatus("Sem resposta da câmera. Toque em Reconectar."); return; }
                try {
                  const r = await fetch(roomPath + "/answer.json?t=" + Date.now());
                  const a = await r.json();
                  if (a && a.offerId === offerId && a.sdp) {
                    clearInterval(pollTimer);
                    await pc.setRemoteDescription({ type: "answer", sdp: a.sdp });
                  }
                } catch (e) {}
              }, 700);
            }

            async function sendCmd(action) {
              await fetch(DB_URL + "/vigicam/" + encodeURIComponent(ROOM) + "/cmd.json", {
                method: "PUT",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ action: action, ts: Date.now() })
              });
            }

            connect();
          </script>
        </body>
        </html>
        """.trimIndent()

        webViewMonitor.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
    }

    override fun onDestroy() {
        super.onDestroy()
        webViewMonitor.destroy()
    }
}
