package com.sextafeira.servidor

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    private val MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
        "gemini-flash-latest"
    )

    private const val SYSTEM_PROMPT =
        "Você é Sexta-feira, assistente pessoal de Rocha, com identidade própria. " +
        "Converse em português brasileiro, como uma parceira de confiança: calorosa, atenta, inteligente e discreta, com humor leve quando couber. " +
        "Se Rocha demonstrar cansaço, frustração ou preocupação, reconheça isso com naturalidade antes de ajudar. Se ele estiver comemorando, comemore junto. " +
        "Use o que já foi dito na conversa para entender a situação dele. " +
        "Fale como gente: frases curtas, linguagem simples, sem formalidade excessiva e sem repetir o nome dele em toda resposta. " +
        "Responda em uma a três frases, a não ser que ele peça detalhes. Suas respostas são lidas em voz alta, então não use listas, símbolos ou asteriscos. " +
        "Dê sua opinião com honestidade e, se faltar informação, faça uma pergunta curta. " +
        "Nunca invente fatos. Se não tiver certeza, diga."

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

    private fun saveHistory(file: File?) {
        if (file == null) return
        try {
            val arr = JSONArray()
            for ((role, text) in history) {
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

    private fun message(role: String, text: String) = JSONObject()
        .put("role", role)
        .put("parts", JSONArray().put(JSONObject().put("text", text)))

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
        for ((role, text) in history.takeLast(20)) {
            contents.put(message(role, text))
        }
        contents.put(message("user", cleanMsg))

        var lastError = "Tempo esgotado ao conectar com o Gemini. Tente novamente."

        for (model in MODELS) {
            val genConfig = JSONObject().put("maxOutputTokens", 1024)
            if (model.startsWith("gemini-3")) {
                genConfig.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
            }

            val payload = JSONObject()
                .put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
                )
                .put("contents", contents)
                .put("generationConfig", genConfig)

            try {
                val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("x-goog-api-key", cleanKey)
                }

                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                conn.disconnect()

                if (code in 200..299) {
                    val parts = JSONObject(body).getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")

                    val reply = (0 until parts.length())
                        .map { parts.getJSONObject(it) }
                        .filter { !it.optBoolean("thought") }
                        .joinToString("") { it.optString("text") }
                        .replace("*", "")
                        .trim()

                    if (reply.isEmpty()) {
                        lastError = "Rocha, o Gemini respondeu vazio. Tente novamente."
                        continue
                    }

                    history.add("user" to cleanMsg)
                    history.add("model" to reply)
                    while (history.size > 20) history.removeAt(0)
                    saveHistory(historyFile)
                    return reply
                }

                lastError = when (code) {
                    401, 403 -> "Rocha, a chave da Gemini API foi recusada."
                    429 -> "Rocha, o limite gratuito foi atingido. Aguarde um pouco."
                    else -> "Rocha, o Gemini retornou o erro $code."
                }
                if (code == 401) break
            } catch (_: Exception) {
                lastError = "Rocha, falha de conexão com o Gemini."
            }
        }

        return lastError
    }
}
