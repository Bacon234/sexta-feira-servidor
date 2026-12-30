package com.sextafeira.servidor

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class LocalServer(
    private val port: Int = 8765,
    private val apiKeyProvider: () -> String = { "" },
    private val tokenProvider: () -> String,
    private val historyFile: File,
    private val onLog: (String) -> Unit,
    private val configProvider: (() -> GeminiClient.AiConfig)? = null
) {

    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        if (running) return
        running = true
        pool.execute {
            try {
                serverSocket = ServerSocket(port)
                onLog("Servidor ativo em http://${getLocalIpAddress()}:$port")
                while (running) {
                    val client = serverSocket?.accept() ?: break
                    pool.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                if (running) onLog("Erro no servidor: ${e.localizedMessage}")
            }
        }
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()

            val headerBytes = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return
                headerBytes.append(b.toChar())
                if (headerBytes.endsWith("\r\n\r\n")) break
                if (headerBytes.length > 16384) return
            }

            val lines = headerBytes.toString().split("\r\n")
            if (lines.isEmpty()) return
            val requestLine = lines[0].split(" ")
            if (requestLine.size < 2) return
            val method = requestLine[0]
            val path = requestLine[1]

            var contentLength = 0
            var receivedToken = ""
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    val name = lines[i].substring(0, idx).trim().lowercase()
                    val value = lines[i].substring(idx + 1).trim()
                    if (name == "content-length") contentLength = value.toIntOrNull() ?: 0
                    if (name == "x-sextafeira-token") receivedToken = value
                }
            }

            val expectedToken = tokenProvider().trim()
            if (expectedToken.isNotEmpty() && receivedToken != expectedToken) {
                sendJson(output, 401, JSONObject().put("error", "Token inválido"))
                return
            }

            if (method == "GET" && path == "/ping") {
                sendJson(output, 200, JSONObject().put("status", "ok"))
                return
            }

            if (method == "POST" && path == "/ask") {
                val bodyBuf = ByteArray(contentLength.coerceAtMost(65536))
                var readTotal = 0
                while (readTotal < bodyBuf.size) {
                    val r = input.read(bodyBuf, readTotal, bodyBuf.size - readTotal)
                    if (r == -1) break
                    readTotal += r
                }
                val bodyStr = String(bodyBuf, 0, readTotal, Charsets.UTF_8)
                val reqJson = try { JSONObject(bodyStr) } catch (_: Exception) { JSONObject() }
                val msg = reqJson.optString("message", "").trim()
                val reqProvider = reqJson.optString("provider", "").trim()
                val reqPersonality = reqJson.optString("personality", "").trim()

                if (msg.isEmpty()) {
                    sendJson(output, 400, JSONObject().put("error", "Mensagem vazia"))
                    return
                }

                val baseConfig = configProvider?.invoke()
                    ?: GeminiClient.AiConfig(geminiKey = apiKeyProvider())

                val effectiveConfig = baseConfig.copy(
                    provider = if (reqProvider.isNotEmpty()) reqProvider else baseConfig.provider,
                    personality = if (reqPersonality.isNotEmpty()) reqPersonality else baseConfig.personality
                )

                onLog("A57 perguntou (${effectiveConfig.provider}): $msg")
                val reply = GeminiClient.askMulti(effectiveConfig, msg, historyFile)
                onLog("M23 respondeu ao A57.")
                sendJson(output, 200, JSONObject().put("reply", reply))
                return
            }

            sendJson(output, 404, JSONObject().put("error", "Rota não encontrada"))
        }
    }

    private fun sendJson(output: OutputStream, status: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            else -> "Not Found"
        }
        val headers = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: application/json; charset=UTF-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    companion object {
        fun getLocalIpAddress(): String {
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: "127.0.0.1"
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return "127.0.0.1"
        }
    }
}
