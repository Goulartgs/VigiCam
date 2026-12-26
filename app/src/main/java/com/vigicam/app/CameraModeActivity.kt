package com.vigicam.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class CameraModeActivity : AppCompatActivity() {

    private lateinit var webViewCamera: WebView
    private lateinit var screenOffOverlay: FrameLayout
    private var firebaseUrl: String = ""
    private var roomCode: String = "sala01"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_camera_mode)

        webViewCamera = findViewById(R.id.webViewCamera)
        screenOffOverlay = findViewById(R.id.screenOffOverlay)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        firebaseUrl = prefs.getString("firebase_url", MainActivity.DEFAULT_FIREBASE_URL) ?: MainActivity.DEFAULT_FIREBASE_URL
        roomCode = prefs.getString("room_code", "sala01") ?: "sala01"

        findViewById<TextView>(R.id.tvCameraSubtitle).text = "MODO CÂMERA | Código: $roomCode"

        webViewCamera.settings.javaScriptEnabled = true
        webViewCamera.settings.domStorageEnabled = true
        webViewCamera.settings.mediaPlaybackRequiresUserGesture = false
        webViewCamera.webViewClient = WebViewClient()
        webViewCamera.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    request.grant(request.resources)
                }
            }
        }

        findViewById<Button>(R.id.btnScreenOff).setOnClickListener {
            screenOffOverlay.visibility = View.VISIBLE
            setScreenBrightness(0.01f)
        }

        screenOffOverlay.setOnClickListener {
            screenOffOverlay.visibility = View.GONE
            setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }

        findViewById<Button>(R.id.btnSwitchCamera).setOnClickListener {
            webViewCamera.evaluateJavascript("window.switchCamera && window.switchCamera();", null)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            loadCameraPage()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 101)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadCameraPage()
        } else {
            Toast.makeText(this, "Permissão de câmera necessária", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun setScreenBrightness(level: Float) {
        val params = window.attributes
        params.screenBrightness = level
        window.attributes = params
    }

    private fun loadCameraPage() {
        val html = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <style>
            body { margin: 0; background: #000; color: #fff; font-family: Arial, sans-serif; display: flex; flex-direction: column; height: 100vh; }
            video { width: 100%; flex: 1; object-fit: cover; background: #000; }
            #status { padding: 10px; font-size: 13px; text-align: center; background: #0f172a; color: #4ade80; }
          </style>
        </head>
        <body>
          <video id="localVideo" autoplay playsinline muted></video>
          <div id="status">Iniciando câmera WebRTC...</div>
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

            let localStream = null;
            let pc = null;
            let facingMode = "environment";
            let lastOfferId = null;

            function setStatus(msg) {
              document.getElementById("status").innerText = msg;
            }

            async function startCamera() {
              if (localStream) {
                localStream.getTracks().forEach(t => t.stop());
              }
              try {
                localStream = await navigator.mediaDevices.getUserMedia({
                  video: { facingMode: facingMode, width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 24 } },
                  audio: false
                });
                document.getElementById("localVideo").srcObject = localStream;
                setStatus("● Câmera pronta (WebRTC) | Aguardando monitor...");

                if (pc) {
                  const videoTrack = localStream.getVideoTracks()[0];
                  const sender = pc.getSenders().find(s => s.track && s.track.kind === "video");
                  if (sender && videoTrack) sender.replaceTrack(videoTrack);
                }
              } catch (e) {
                setStatus("Erro ao abrir câmera: " + e.message);
              }
            }

            window.switchCamera = function() {
              facingMode = (facingMode === "environment") ? "user" : "environment";
              startCamera();
            };

            function waitIceGathering(peer, timeoutMs = 2000) {
              return new Promise((resolve) => {
                if (peer.iceGatheringState === "complete") return resolve();
                const timer = setTimeout(resolve, timeoutMs);
                peer.onicegatheringstatechange = () => {
                  if (peer.iceGatheringState === "complete") {
                    clearTimeout(timer);
                    resolve();
                  }
                };
              });
            }

            async function handleOffer(offerId, offerSdp) {
              if (!localStream) return;
              if (pc) { pc.close(); pc = null; }

              setStatus("Monitor conectado! Enviando vídeo ao vivo...");
              pc = new RTCPeerConnection(ICE_SERVERS);
              localStream.getTracks().forEach(track => pc.addTrack(track, localStream));

              pc.onconnectionstatechange = () => {
                if (!pc) return;
                if (pc.connectionState === "connected") {
                  setStatus("● TRANSMITINDO AO VIVO (Vídeo Liso)");
                } else if (pc.connectionState === "disconnected" || pc.connectionState === "failed") {
                  setStatus("● Câmera pronta | Aguardando monitor...");
                }
              };

              await pc.setRemoteDescription({ type: "offer", sdp: offerSdp });
              const answer = await pc.createAnswer();
              await pc.setLocalDescription(answer);
              await waitIceGathering(pc, 2000);

              const roomPath = DB_URL + "/vigicam/" + encodeURIComponent(ROOM) + "/webrtc/answer.json";
              await fetch(roomPath, {
                method: "PUT",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ offerId: offerId, sdp: pc.localDescription.sdp })
              });
            }

            async function pollSignals() {
              try {
                const res = await fetch(DB_URL + "/vigicam/" + encodeURIComponent(ROOM) + "/webrtc.json?t=" + Date.now());
                const data = await res.json();
                if (data && data.offerId && data.offer && data.offerId !== lastOfferId) {
                  lastOfferId = data.offerId;
                  await handleOffer(data.offerId, data.offer);
                }
              } catch (e) {}

              try {
                const cmdRes = await fetch(DB_URL + "/vigicam/" + encodeURIComponent(ROOM) + "/cmd.json?t=" + Date.now());
                const cmd = await cmdRes.json();
                if (cmd && cmd.action === "switch") {
                  await fetch(DB_URL + "/vigicam/" + encodeURIComponent(ROOM) + "/cmd.json", { method: "DELETE" });
                  window.switchCamera();
                }
              } catch (e) {}
            }

            startCamera().then(() => {
              setInterval(pollSignals, 1000);
            });
          </script>
        </body>
        </html>
        """.trimIndent()

        webViewCamera.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
    }

    override fun onDestroy() {
        super.onDestroy()
        webViewCamera.destroy()
    }
}
