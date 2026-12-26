package com.vigicam.app

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MjpegServer(
    private val port: Int = 8080,
    private val onToggleTorch: () -> Unit,
    private val onSwitchCamera: () -> Unit,
    private val getStatusJson: () -> String
) {
    private var serverSocket: ServerSocket? = null
    private val isRunning = AtomicBoolean(false)
    private val latestJpeg = AtomicReference<ByteArray?>(null)
    private val executor = Executors.newCachedThreadPool()

    fun updateFrame(jpegBytes: ByteArray) {
        latestJpeg.set(jpegBytes)
    }

    fun start() {
        if (isRunning.getAndSet(true)) return
        executor.execute {
            try {
                serverSocket = ServerSocket(port)
                while (isRunning.get()) {
                    val client = serverSocket?.accept() ?: break
                    executor.execute { handleClient(client) }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        isRunning.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val path = if (parts.size >= 2) parts[1] else "/"
            val output = socket.getOutputStream()

            when {
                path.startsWith("/stream") -> serveMjpegStream(output)
                path.startsWith("/snapshot") -> serveSnapshot(output)
                path.startsWith("/api/torch") -> {
                    onToggleTorch()
                    serveText(output, "application/json", """{"ok":true}""")
                }
                path.startsWith("/api/switch") -> {
                    onSwitchCamera()
                    serveText(output, "application/json", """{"ok":true}""")
                }
                path.startsWith("/api/status") -> {
                    serveText(output, "application/json", getStatusJson())
                }
                else -> serveHtmlPage(output)
            }
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun serveMjpegStream(output: OutputStream) {
        val header = (
            "HTTP/1.1 200 OK\r\n" +
            "Connection: close\r\n" +
            "Cache-Control: no-cache, private\r\n" +
            "Pragma: no-cache\r\n" +
            "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n\r\n"
        ).toByteArray()
        output.write(header)
        output.flush()

        while (isRunning.get()) {
            val frame = latestJpeg.get()
            if (frame != null) {
                val partHeader = (
                    "--frame\r\n" +
                    "Content-Type: image/jpeg\r\n" +
                    "Content-Length: ${frame.size}\r\n\r\n"
                ).toByteArray()
                output.write(partHeader)
                output.write(frame)
                output.write("\r\n".toByteArray())
                output.flush()
            }
            Thread.sleep(66)
        }
    }

    private fun serveSnapshot(output: OutputStream) {
        val frame = latestJpeg.get()
        if (frame == null) {
            serveText(output, "text/plain", "Sem imagem ainda")
            return
        }
        val header = (
            "HTTP/1.1 200 OK\r\n" +
            "Content-Type: image/jpeg\r\n" +
            "Content-Length: ${frame.size}\r\n" +
            "Content-Disposition: attachment; filename=\"vigicam_foto.jpg\"\r\n\r\n"
        ).toByteArray()
        output.write(header)
        output.write(frame)
        output.flush()
    }

    private fun serveText(output: OutputStream, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = (
            "HTTP/1.1 200 OK\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Content-Type: $contentType; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n\r\n"
        ).toByteArray()
        output.write(header)
        output.write(bytes)
        output.flush()
    }

    private fun serveHtmlPage(output: OutputStream) {
        val html = """
        <!DOCTYPE html>
        <html lang="pt-BR">
        <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <title>VigiCam - Monitor Web</title>
            <style>
                body { margin: 0; font-family: Arial, sans-serif; background: #0f172a; color: #fff; text-align: center; }
                header { background: #1A3A4A; padding: 14px; font-size: 20px; font-weight: bold; }
                .wrap { max-width: 820px; margin: 16px auto; padding: 0 12px; }
                img { width: 100%; border-radius: 10px; background: #000; border: 2px solid #1e293b; }
                .controls { display: flex; gap: 10px; justify-content: center; flex-wrap: wrap; margin-top: 14px; }
                button, a.btn {
                    background: #225368; color: #fff; border: none; padding: 12px 18px;
                    border-radius: 8px; cursor: pointer; font-size: 14px; font-weight: bold; text-decoration: none;
                }
                button:hover, a.btn:hover { background: #2c6b85; }
                #status { margin-top: 10px; font-size: 13px; color: #94a3b8; }
            </style>
        </head>
        <body>
            <header>VigiCam — Monitor Ao Vivo</header>
            <div class="wrap">
                <img src="/stream" alt="Transmissão ao vivo" />
                <div id="status">Conectado na rede local</div>
                <div class="controls">
                    <button onclick="fetch('/api/torch')">Lanterna</button>
                    <button onclick="fetch('/api/switch')">Alternar Câmera</button>
                    <a class="btn" href="/snapshot" download="vigicam_foto.jpg">Tirar Foto</a>
                </div>
            </div>
            <script>
                setInterval(() => {
                    fetch('/api/status').then(r => r.json()).then(d => {
                        document.getElementById('status').innerText =
                            'Bateria da câmera: ' + d.battery + '% | ' + (d.charging ? 'Carregando' : 'Na bateria');
                    }).catch(() => {});
                }, 5000);
            </script>
        </body>
        </html>
        """.trimIndent()
        serveText(output, "text/html", html)
    }
}
