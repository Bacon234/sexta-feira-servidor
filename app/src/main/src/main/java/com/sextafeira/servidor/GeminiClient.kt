package com.sextafeira.servidor

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    private val MODELS = listOf(
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-flash-latest"
    )

    private const val SYSTEM_PROMPT =
        "Você é Sexta-feira, assistente pessoal de Rocha. " +
        "Fale sempre em português brasileiro natural, com postura inteligente, analítica, profissional, discreta e objetiva. " +
        "Suas respostas serão lidas em voz alta, então seja direta, fluida e concisa (sem listas longas ou asteriscos). " +
        "Se não souber algo com certeza, reconheça a incerteza e nunca invente informações."

    private val history = mutableListOf<Pair<String, String>>()
    private var historyLoaded = false

    @Synchronized
    fun loadHistory(file: File) {
        if (historyLoaded) return
        historyLoaded = true
        if (!file.exists()) return
        try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            history.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                history.add(obj.getString("role") to obj.getString("text"))
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun saveHistory(file: File?) {
        if (file == null) return
        try {
            val arr = JSONArray()
            for ((role, text) in history.takeLast(20)) {
                arr.put(JSONObject().put("role", role).put("text", text))
            }
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun clearHistory(file: File? = null) {
        history.clear()
        file?.delete()
    }

    @Synchronized
    fun ask(apiKey: String, userMessage: String, historyFile: File? = null): String {
        if (historyFile != null) loadHistory(historyFile)

        val cleanKey = apiKey.replace(Regex("\\s+"), "")
        if (cleanKey.isBlank()) {
            return "Rocha, ainda não encontrei sua chave da Gemini API. Salve a chave no servidor."
        }
        if (cleanKey.contains("curl") || cleanKey.contains("http")) {
            return "Rocha, cole apenas o código da chave que começa com AQ."
        }

        val cleanMsg = userMessage.trim()
        if (cleanMsg.isEmpty()) return ""

        val contents = JSONArray()
        for ((role, text) in history.takeLast(10)) {
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", cleanMsg)))
        )

        var lastError = "Tempo esgotado ao conectar com o Gemini. Tente novamente."

        for (model in MODELS) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val genConfig = JSONObject().put("maxOutputTokens", 300)
            if (model == "gemini-2.5-flash") {
                genConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            }

            val payload = JSONObject()
                .put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
                )
                .put("contents", contents)
                .put("generationConfig", genConfig)

            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("x-goog-api-key", cleanKey)
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } else ""
                conn.disconnect()

                if (code in 200..299) {
                    val json = JSONObject(body)
                    val reply = json.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .replace("*", "")
                        .trim()

                    history.add("user" to cleanMsg)
                    history.add("model" to reply)
                    if (history.size > 20) {
                        history.subList(0, history.size - 20).clear()
                    }
                    saveHistory(historyFile)
                    return reply
                }

                if (code == 429 || code == 503 || code == 500 || code == 404) {
                    lastError = "Servidor do Gemini ocupado ($code). Tente novamente."
                    continue
                }
                return "Erro na Gemini API ($code). Verifique sua chave."
            } catch (_: Exception) {
                lastError = "Tempo esgotado ao conectar com o Gemini. Tente novamente."
            }
        }
        return lastError
    }
}
