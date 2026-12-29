package com.sextafeira.servidor

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    private val MODELS = listOf(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-flash-latest"
    )

    private const val SYSTEM_PROMPT =
        "Você é Sexta-feira, assistente pessoal de Rocha. " +
        "Fale sempre em português brasileiro natural, com postura inteligente, analítica, profissional, discreta e objetiva. " +
        "Suas respostas serão lidas em voz alta, então seja clara, fluida e concisa (sem listas longas ou símbolos como asteriscos). " +
        "Se não souber algo com certeza, reconheça a incerteza e nunca invente informações."

    private val history = mutableListOf<Pair<String, String>>()

    @Synchronized
    fun clearHistory() {
        history.clear()
    }

    @Synchronized
    fun ask(apiKey: String, userMessage: String): String {
        val cleanKey = apiKey.replace(Regex("\\s+"), "")
        if (cleanKey.isBlank()) {
            return "Rocha, ainda não encontrei sua chave da Gemini API. Toque em Chave API e cole apenas o código AQ..."
        }
        if (cleanKey.contains("curl") || cleanKey.contains("http")) {
            return "Rocha, parece que foi colado um comando inteiro no campo da chave. Cole apenas o código que começa com AQ."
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

        val payload = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
            )
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("maxOutputTokens", 350))

        var lastError = "Os servidores do Gemini demoraram para responder. Tente novamente em alguns segundos."

        for (model in MODELS) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12000
                    readTimeout = 25000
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
                    if (history.size > 16) {
                        history.subList(0, history.size - 16).clear()
                    }
                    return reply
                }

                if (code == 429) {
                    lastError = "Limite gratuito temporário atingido. Aguarde alguns segundos e tente de novo."
                    continue
                }
                if (code == 503 || code == 500 || code == 404) {
                    lastError = "Servidor temporariamente ocupado ($code). Tente novamente."
                    continue
                }
                return "Erro na Gemini API ($code). Verifique se colou apenas a chave AQ..."
            } catch (_: Exception) {
                lastError = "Tempo esgotado ao conectar com o Gemini. Tente novamente."
            }
        }
        return lastError
    }
}
