package com.vigicam.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity

class MonitorModeActivity : AppCompatActivity() {

    private lateinit var webViewMonitor: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor_mode)

        webViewMonitor = findViewById(R.id.webViewMonitor)

        val prefs = getSharedPreferences("vigicam_prefs", MODE_PRIVATE)
        val firebaseUrl = (prefs.getString("firebase_url", MainActivity.DEFAULT_FIREBASE_URL) ?: MainActivity.DEFAULT_FIREBASE_URL).trimEnd('/')

        webViewMonitor.settings.javaScriptEnabled = true
        webViewMonitor.settings.domStorageEnabled = true
        webViewMonitor.settings.mediaPlaybackRequiresUserGesture = false
        webViewMonitor.webViewClient = WebViewClient()

        val html = """
        <!DOCTYPE html>
        <html lang="pt-BR">
        <head>
          <meta charset="UTF-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            body { font-family: -apple-system, BlinkMacSystemFont, sans-serif; background: #070B14; color: #F8FAFC; padding: 14px; }
            .top { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; }
            .title { font-size: 18px; font-weight: 800; }
            .pill { font-size: 11px; font-weight: 700; padding: 5px 10px; border-radius: 99px; background: rgba(16,185,129,0.15); color: #34D399; border: 1px solid rgba(16,185,129,0.4); }
            .grid { display: grid; grid-template-columns: 1fr; gap: 14px; }
            .card { background: #111827; border: 1px solid #26334D; border-radius: 16px; overflow: hidden; }
            .chead { padding: 10px 14px; display: flex; justify-content: space-between; align-items: center; border-bottom: 1px solid #26334D; }
            .cname { font-size: 14px; font-weight: 700; }
            .badge { font-size: 10px; font-weight: 700; padding: 3px 8px; border-radius: 99px; background: #1E293B; color: #94A3B8; }
            .badge.live { background: rgba(239,68,68,0.2); color: #F87171; border: 1px solid #EF4444; }
            .badge.standby { background: rgba(245,158,11,0.2); color: #FBBF24; border: 1px solid #F59E0B; }
            .vwrap { position: relative; background: #000; aspect-ratio: 16/9; display: flex; align-items: center; justify-content: center; }
            video { width: 100%; height: 100%; object-fit: contain; }
            .ph { position: absolute; color: #94A3B8; font-size: 12px; text-align: center; padding: 12px; display: flex; flex-direction: column; align-items: center; gap: 10px; }
            .acts { display: flex; gap: 8px; padding: 10px; }
            button { flex: 1; background: #1E293B; color: #F8FAFC; border: 1px solid #26334D; padding: 10px; border-radius: 10px; font-size: 12px; font-weight: 700; }
            button.green { background: #10B981; border: none; color: #fff; }
            button.red { background: #EF4444; border: none; color: #fff; }
            .empty { text-align: center; padding: 48px 16px; color: #94A3B8; background: #111827; border: 1px dashed #26334D; border-radius: 16px; }
          </style>
        </head>
        <body>
          <div class="top">
            <div class="title">Central de Câmeras</div>
            <div class="pill" id="st">Buscando...</div>
          </div>
          <div class="grid" id="grid">
            <div class="empty">Nenhum aparelho conectado.<br><br>Ative o Modo Espera ou Modo Câmera nos celulares antigos.</div>
          </div>
          <script>
            const DB_URL = "$firebaseUrl";
            const VIEWER_ID = "mob_" + Math.random().toString(36).substring(2, 9);
            const ICE = { iceServers: [{ urls: "stun:stun.l.google.com:19302" }, { urls: "stun:stun1.l.google.com:19302" }] };
            const cams = {};

            function waitIce(pc, ms = 1800) {
              return new Promise(r => {
                if (pc.iceGatheringState === "complete") return r();
                const t = setTimeout(r, ms);
                pc.onicegatheringstatechange = () => { if (pc.iceGatheringState === "complete") { clearTimeout(t); r(); } };
              });
            }

            async function scan() {
              try {
                const res = await fetch(DB_URL + "/vigicam/cameras.json?t=" + Date.now());
                const data = await res.json();
                const now = Date.now();
                const found = [];
                if (data && typeof data === "object") {
                  for (const [id, obj] of Object.entries(data)) {
                    const info = obj && obj.info;
                    const okStatus = info && (info.status === "online" || info.status === "standby");
                    if (okStatus && (!info.lastSeen || (now - info.lastSeen) < 45000)) {
                      found.push(id);
                      if (!cams[id]) {
                        addCard(id, info.name || id, info.status);
                        if (info.status === "online") connect(id);
                      } else {
                        const prev = cams[id].status;
                        cams[id].status = info.status;
                        if (info.status === "online" && prev !== "online") {
                          renderMode(id, "online");
                          connect(id);
                        } else if (info.status === "standby" && prev !== "standby") {
                          closePeer(id);
                          renderMode(id, "standby");
                        }
                      }
                    }
                  }
                }
                for (const id of Object.keys(cams)) {
                  if (!found.includes(id)) {
                    closePeer(id);
                    delete cams[id];
                    const el = document.getElementById("c-" + id);
                    if (el) el.remove();
                  }
                }
                const grid = document.getElementById("grid");
                const emp = grid.querySelector(".empty");
                if (found.length === 0) {
                  document.getElementById("st").innerText = "0 aparelhos";
                  if (!emp) grid.innerHTML = '<div class="empty">Nenhum aparelho conectado.<br><br>Ative o Modo Espera ou Modo Câmera nos celulares antigos.</div>';
                } else {
                  if (emp) emp.remove();
                  document.getElementById("st").innerText = found.length + " disponível(is)";
                }
              } catch (e) {}
            }

            function addCard(id, name, status) {
              const grid = document.getElementById("grid");
              const emp = grid.querySelector(".empty");
              if (emp) emp.remove();
              const d = document.createElement("div");
              d.className = "card";
              d.id = "c-" + id;
              d.innerHTML =
                '<div class="chead"><span class="cname">' + name + '</span><span class="badge" id="b-' + id + '">...</span></div>' +
                '<div class="vwrap"><div class="ph" id="p-' + id + '"></div><video id="v-' + id + '" autoplay playsinline muted></video></div>' +
                '<div class="acts" id="a-' + id + '"></div>';
              grid.appendChild(d);
              cams[id] = { pc: null, timer: null, status: status };
              renderMode(id, status);
            }

            function renderMode(id, status) {
              const b = document.getElementById("b-" + id);
              const p = document.getElementById("p-" + id);
              const a = document.getElementById("a-" + id);
              const v = document.getElementById("v-" + id);
              if (status === "standby") {
                if (v) v.srcObject = null;
                if (b) { b.className = "badge standby"; b.innerText = "● EM ESPERA"; }
                if (p) {
                  p.style.display = "flex";
                  p.innerHTML = '<span>Câmera desligada</span><button class="green" style="padding:10px 18px;" onclick="wake(\'' + id + '\')">▶ ATIVAR CÂMERA</button>';
                }
                if (a) a.innerHTML = '<button class="green" onclick="wake(\'' + id + '\')">▶ Ligar Câmera</button>';
              } else {
                if (b) { b.className = "badge"; b.innerText = "CONECTANDO"; }
                if (p) { p.style.display = "flex"; p.innerHTML = '<span>Conectando vídeo...</span>'; }
                if (a) a.innerHTML = '<button class="red" onclick="sleepCam(\'' + id + '\')">■ Desligar</button><button onclick="cmd(\'' + id + '\',\'switch\')">Alternar</button>';
              }
            }

            function closePeer(id) {
              const e = cams[id]; if (!e) return;
              if (e.timer) { clearInterval(e.timer); e.timer = null; }
              if (e.pc) { e.pc.close(); e.pc = null; }
            }

            async function wake(id) {
              const b = document.getElementById("b-" + id);
              if (b) b.innerText = "LIGANDO...";
              await cmd(id, "start");
            }

            async function sleepCam(id) {
              closePeer(id);
              await cmd(id, "stop");
              if (cams[id]) cams[id].status = "standby";
              renderMode(id, "standby");
            }

            async function connect(id) {
              const e = cams[id]; if (!e) return;
              closePeer(id);
              const pc = new RTCPeerConnection(ICE);
              e.pc = pc;
              pc.addTransceiver("video", { direction: "recvonly" });
              pc.ontrack = (ev) => {
                if (ev.streams && ev.streams[0]) {
                  document.getElementById("v-" + id).srcObject = ev.streams[0];
                  document.getElementById("p-" + id).style.display = "none";
                  const b = document.getElementById("b-" + id);
                  b.className = "badge live"; b.innerText = "● AO VIVO";
                }
              };
              const offer = await pc.createOffer();
              await pc.setLocalDescription(offer);
              await waitIce(pc, 1800);
              const offerId = String(Date.now());
              const base = DB_URL + "/vigicam/cameras/" + encodeURIComponent(id);
              await fetch(base + "/offers/" + VIEWER_ID + ".json", {
                method: "PUT",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ offerId: offerId, sdp: pc.localDescription.sdp, ts: Date.now() })
              });
              let n = 0;
              e.timer = setInterval(async () => {
                if (++n > 25) { clearInterval(e.timer); return; }
                try {
                  const r = await fetch(base + "/answers/" + VIEWER_ID + ".json?t=" + Date.now());
                  const a = await r.json();
                  if (a && a.offerId === offerId && a.sdp) {
                    clearInterval(e.timer);
                    await pc.setRemoteDescription({ type: "answer", sdp: a.sdp });
                  }
                } catch (err) {}
              }, 700);
            }

            async function cmd(id, action) {
              await fetch(DB_URL + "/vigicam/cameras/" + encodeURIComponent(id) + "/cmd.json", {
                method: "PUT",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ action: action, ts: Date.now() })
              });
            }

            scan();
            setInterval(scan, 3000);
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
