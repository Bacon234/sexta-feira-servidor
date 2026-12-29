package com.sextafeira.servidor

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    private const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"

    private const val SYSTEM_PROMPT =
        "Você é Sexta-feira, assistente pessoal de Rocha. " +
        "Fale sempre em português brasileiro natural, com postura inteligente, analítica, profissional, discreta e objetiva. " +
        "Suas respostas serão lidas em voz alta, então seja clara, fluida e concisa (sem listas longas ou símbolos de formatação como asteriscos). " +
        "Se não souber algo com certeza, reconheça a incerteza e nunca invente informações."

    private val history = mutableListOf<Pair<String, String>>()

    @Synchronized
    fun clearHistory() {
        history.clear()
    }

    @Synchronized
    fun ask(apiKey: String, userMessage: String): String {
        if (apiKey.isBlank()) {
            return "Rocha, ainda não encontrei sua chave da Gemini API. Salve a chave nas configurações do aplicativo."
        }

        val cleanMsg = userMessage.trim()
        if (cleanMsg.isEmpty()) return ""

        return try {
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

            val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey.trim())
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            conn.disconnect()

            if (code == 429) {
                return "Rocha, o limite gratuito temporário da Gemini API foi atingido. Aguarde alguns instantes e tente novamente."
            }
            if (code !in 200..299) {
                return "Erro na Gemini API ($code). Verifique se sua chave está correta."
            }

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
            reply
        } catch (e: Exception) {
            "Não consegui conectar ao Gemini agora: ${e.localizedMessage ?: "verifique sua internet"}."
        }
    }
}
