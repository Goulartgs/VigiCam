package com.vigicam.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class CameraBackgroundService : Service() {

    companion object {
        const val CHANNEL_ID = "vigicam_bg_channel"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.vigicam.app.ACTION_START"
        const val ACTION_STOP = "com.vigicam.app.ACTION_STOP"
        const val BROADCAST_STOPPED = "com.vigicam.app.CAMERA_STOPPED"

        @Volatile
        var isRunning: Boolean = false
        var activeCameraName: String = ""
        var activeCameraId: String = ""
        var activeFirebaseUrl: String = ""
        var sharedWebView: WebView? = null
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private val bgExecutor = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCameraCompletely()
            return START_NOT_STICKY
        }

        val startMode = intent?.getStringExtra("start_mode") ?: "online"
        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        val url = prefs.getString("firebase_url", MainActivity.DEFAULT_FIREBASE_URL) ?: MainActivity.DEFAULT_FIREBASE_URL
        val name = prefs.getString("camera_name", "Sala") ?: "Sala"
        val id = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "cam1" }

        activeFirebaseUrl = url.trimEnd('/')
        activeCameraName = name
        activeCameraId = id

        createNotificationChannel()
        val notification = buildNotification(name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        acquireWakeLock()

        if (!isRunning || sharedWebView == null) {
            isRunning = true
            initWebView(activeFirebaseUrl, activeCameraId, activeCameraName, startMode)
        } else {
            if (startMode == "online") {
                sharedWebView?.evaluateJavascript("window.turnOnCamera && window.turnOnCamera();", null)
            } else if (startMode == "standby") {
                sharedWebView?.evaluateJavascript("window.turnOffCamera && window.turnOffCamera();", null)
            }
        }

        return START_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VigiCam::CameraWakeLock")
            wakeLock?.acquire()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebView(dbUrl: String, camId: String, camName: String, initialMode: String) {
        val wv = WebView(applicationContext)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mediaPlaybackRequiresUserGesture = false
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.grant(request.resources)
            }
        }

        val safeName = camName.replace(Regex("[\"'<>]"), "")
        val html = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <style>
            body { margin: 0; background: #070B14; color: #F8FAFC; font-family: sans-serif; display: flex; flex-direction: column; height: 100vh; }
            .wrap { flex: 1; position: relative; display: flex; align-items: center; justify-content: center; background: #000; }
            video { width: 100%; height: 100%; object-fit: cover; background: #000; }
            #standbyBox { position: absolute; text-align: center; padding: 24px; color: #FBBF24; display: none; }
            #standbyBox h3 { margin: 0 0 8px 0; font-size: 18px; }
            #standbyBox p { margin: 0; font-size: 13px; color: #94A3B8; }
            #status { padding: 10px; font-size: 12px; text-align: center; background: #111827; color: #34D399; }
          </style>
        </head>
        <body>
          <div class="wrap">
            <video id="localVideo" autoplay playsinline muted></video>
            <div id="standbyBox">
              <h3>MODO ESPERA ATIVO</h3>
              <p>Câmera desligada economizando bateria.<br>Clique em <b>Ligar Câmera</b> no monitor para ativar à distância.</p>
            </div>
          </div>
          <div id="status">Iniciando...</div>
          <script>
            const DB_URL = "$dbUrl";
            const CAM_ID = "$camId";
            const CAM_NAME = "$safeName";
            const INITIAL_MODE = "$initialMode";
            const BASE = DB_URL + "/vigicam/cameras/" + encodeURIComponent(CAM_ID);
            const ICE_SERVERS = {
              iceServers: [
                { urls: "stun:stun.l.google.com:19302" },
                { urls: "stun:stun1.l.google.com:19302" },
                { urls: "stun:stun2.l.google.com:19302" }
              ]
            };

            let localStream = null;
            let facingMode = "environment";
            let camState = INITIAL_MODE === "standby" ? "standby" : "online";
            const peers = {};

            function setStatus(msg) {
              const el = document.getElementById("status");
              if (el) el.innerText = msg;
            }

            async function sendHeartbeat() {
              try {
                await fetch(BASE + "/info.json", {
                  method: "PUT",
                  headers: { "Content-Type": "application/json" },
                  body: JSON.stringify({ id: CAM_ID, name: CAM_NAME, status: camState, lastSeen: Date.now() })
                });
              } catch (e) {}
            }

            async function startCamera() {
              if (localStream) localStream.getTracks().forEach(t => t.stop());
              try {
                localStream = await navigator.mediaDevices.getUserMedia({
                  video: { facingMode: facingMode, width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 24 } },
                  audio: false
                });
                const vid = document.getElementById("localVideo");
                vid.srcObject = localStream;
                vid.style.display = "block";
                document.getElementById("standbyBox").style.display = "none";
                camState = "online";
                setStatus("● Câmera LIGADA em 2º plano (" + CAM_NAME + ")");
                sendHeartbeat();

                const newTrack = localStream.getVideoTracks()[0];
                for (const key of Object.keys(peers)) {
                  const sender = peers[key].pc.getSenders().find(s => s.track && s.track.kind === "video");
                  if (sender && newTrack) sender.replaceTrack(newTrack);
                }
              } catch (e) {
                setStatus("Erro câmera: " + e.message);
              }
            }

            window.turnOnCamera = function() {
              startCamera();
            };

            window.turnOffCamera = function() {
              camState = "standby";
              if (localStream) {
                localStream.getTracks().forEach(t => t.stop());
                localStream = null;
              }
              for (const key of Object.keys(peers)) {
                try { peers[key].pc.close(); } catch (e) {}
                delete peers[key];
              }
              const vid = document.getElementById("localVideo");
              vid.srcObject = null;
              vid.style.display = "none";
              document.getElementById("standbyBox").style.display = "block";
              setStatus("● Em espera (pronto para ligar pelo monitor)");
              sendHeartbeat();
            };

            window.switchCamera = function() {
              facingMode = (facingMode === "environment") ? "user" : "environment";
              if (camState === "online") startCamera();
            };

            window.shutdownCamera = function() {
              if (localStream) localStream.getTracks().forEach(t => t.stop());
              for (const key of Object.keys(peers)) {
                try { peers[key].pc.close(); } catch(e) {}
              }
            };

            function waitIceGathering(peer, timeoutMs = 1800) {
              return new Promise((resolve) => {
                if (peer.iceGatheringState === "complete") return resolve();
                const timer = setTimeout(resolve, timeoutMs);
                peer.onicegatheringstatechange = () => {
                  if (peer.iceGatheringState === "complete") { clearTimeout(timer); resolve(); }
                };
              });
            }

            async function handleViewerOffer(viewerId, offerId, sdp) {
              if (!localStream || camState !== "online") return;
              if (peers[viewerId]) {
                try { peers[viewerId].pc.close(); } catch (e) {}
              }
              const pc = new RTCPeerConnection(ICE_SERVERS);
              peers[viewerId] = { pc: pc, offerId: offerId };
              localStream.getTracks().forEach(track => pc.addTrack(track, localStream));

              pc.onconnectionstatechange = () => {
                if (pc.connectionState === "connected") {
                  setStatus("● Transmitindo ao vivo (" + Object.keys(peers).length + " assistindo)");
                } else if (pc.connectionState === "failed" || pc.connectionState === "closed") {
                  delete peers[viewerId];
                }
              };

              await pc.setRemoteDescription({ type: "offer", sdp: sdp });
              const answer = await pc.createAnswer();
              await pc.setLocalDescription(answer);
              await waitIceGathering(pc, 1800);

              await fetch(BASE + "/answers/" + encodeURIComponent(viewerId) + ".json", {
                method: "PUT",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ offerId: offerId, sdp: pc.localDescription.sdp })
              });
            }

            async function pollSignals() {
              try {
                const cRes = await fetch(BASE + "/cmd.json?t=" + Date.now());
                const cmd = await cRes.json();
                if (cmd && cmd.action) {
                  await fetch(BASE + "/cmd.json", { method: "DELETE" });
                  if (cmd.action === "start") {
                    window.turnOnCamera();
                  } else if (cmd.action === "stop") {
                    window.turnOffCamera();
                  } else if (cmd.action === "switch") {
                    window.switchCamera();
                  }
                }
              } catch (e) {}

              if (camState === "online" && localStream) {
                try {
                  const res = await fetch(BASE + "/offers.json?t=" + Date.now());
                  const offers = await res.json();
                  if (offers && typeof offers === "object") {
                    for (const [viewerId, data] of Object.entries(offers)) {
                      if (data && data.offerId && data.sdp) {
                        const existing = peers[viewerId];
                        if (!existing || existing.offerId !== data.offerId) {
                          handleViewerOffer(viewerId, data.offerId, data.sdp);
                        }
                      }
                    }
                  }
                } catch (e) {}
              }
            }

            if (INITIAL_MODE === "standby") {
              window.turnOffCamera();
            } else {
              startCamera();
            }
            setInterval(sendHeartbeat, 8000);
            setInterval(pollSignals, 1200);
          </script>
        </body>
        </html>
        """.trimIndent()

        wv.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
        sharedWebView = wv
    }

    private fun stopCameraCompletely() {
        isRunning = false

        val urlCopy = activeFirebaseUrl
        val idCopy = activeCameraId
        if (urlCopy.startsWith("http") && idCopy.isNotEmpty()) {
            bgExecutor.execute {
                try {
                    val safeId = URLEncoder.encode(idCopy, "UTF-8")
                    val conn = URL("$urlCopy/vigicam/cameras/$safeId.json").openConnection() as HttpURLConnection
                    conn.requestMethod = "DELETE"
                    conn.connectTimeout = 3000
                    conn.responseCode
                    conn.disconnect()
                } catch (_: Exception) {}
            }
        }

        sharedWebView?.let { wv ->
            try {
                wv.evaluateJavascript("window.shutdownCamera && window.shutdownCamera();", null)
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.loadUrl("about:blank")
                wv.destroy()
            } catch (_: Exception) {}
        }
        sharedWebView = null

        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null

        sendBroadcast(Intent(BROADCAST_STOPPED))
        stopForeground(true)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "VigiCam Pro Segundo Plano",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(camName: String): Notification {
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val openIntent = Intent(this, CameraModeActivity::class.java)
        val openPi = PendingIntent.getActivity(this, 0, openIntent, piFlags)

        val stopIntent = Intent(this, CameraBackgroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("VigiCam Pro • $camName")
            .setContentText("Controle remoto ativo em segundo plano.")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "DESATIVAR", stopPi)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isRunning) {
            stopCameraCompletely()
        }
    }
}
