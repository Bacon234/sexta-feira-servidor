package com.sextafeira.servidor

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    data class AiConfig(
        val provider: String = "gemini",
        val autoFallback: Boolean = true,
        val personality: String = "natural",
        val geminiKey: String = "",
        val agnesKey: String = "",
        val nvidiaKey: String = "",
        val grokKey: String = "",
        val claudeKey: String = ""
    )

    private val GEMINI_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
        "gemini-flash-latest"
    )

    private val AGNES_MODELS = listOf("agnes-3.0-flash", "agnes-2.5-flash")
    private val NVIDIA_MODELS = listOf("meta/llama-3.3-70b-instruct", "meta/llama-3.1-8b-instruct")
    private val GROK_MODELS = listOf("grok-4.7", "grok-4.6", "grok-4.5")
    private val CLAUDE_MODELS = listOf("claude-haiku-5-5", "claude-sonnet-5-6", "claude-sonnet-5-5")

    private fun buildSystemPrompt(personality: String): String {
        val baseRules =
            "Você é Sexta-feira, assistente pessoal em português brasileiro. " +
            "O usuário se chama Rocha. " +
            "Use o contexto da conversa para responder com inteligência e honestidade. " +
            "Suas respostas são lidas em voz alta, então nunca use listas, marcadores, símbolos ou asteriscos. " +
            "Nunca invente fatos; se não tiver certeza, diga claramente. "

        return when (personality) {
            "direto" -> baseRules +
                "Seja bem direta, prática e objetiva. Responda em uma ou duas frases curtas, sem rodeios. " +
                "NUNCA chame o usuário de Senhor ou Senhor Rocha. Só use o nome dele em momentos muito raros."

            "formal" -> baseRules +
                "Mantenha tom educado, claro e profissional, em até três frases salvo se ele pedir detalhes. " +
                "Evite repetir o nome do usuário em toda resposta; use apenas ocasionalmente."

            else -> baseRules +
                "Converse de forma bem informal, natural e descontraída, como uma parceira de confiança inteligente e de bom humor leve. " +
                "Se perceber cansaço, frustração ou comemoração, reaja com naturalidade antes de responder. " +
                "Responda em uma a três frases curtas, salvo se ele pedir detalhes. " +
                "REGRA OBRIGATÓRIA DE TRATAMENTO: NUNCA use 'Senhor' nem 'Senhor Rocha'. " +
                "NÃO comece nem termine respostas chamando pelo nome. Só cite 'Rocha' muito raramente (no máximo 1 vez a cada 5 ou 6 respostas)."
        }
    }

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

    // Compatibilidade mantida com chamadas antigas
    @Synchronized
    fun ask(apiKey: String, userMessage: String, historyFile: File? = null): String {
        return askMulti(
            config = AiConfig(provider = "gemini", autoFallback = false, personality = "natural", geminiKey = apiKey),
            userMessage = userMessage,
            historyFile = historyFile
        )
    }

    @Synchronized
    fun askMulti(config: AiConfig, userMessage: String, historyFile: File? = null): String {
        if (historyFile != null) loadHistory(historyFile)

        val cleanMsg = userMessage.trim()
        if (cleanMsg.isEmpty()) return ""

        val systemPrompt = buildSystemPrompt(config.personality)
        val allProviders = listOf("gemini", "agnes", "nvidia", "grok", "claude")
        val order = buildList {
            if (config.provider in allProviders) add(config.provider) else add("gemini")
            if (config.autoFallback) {
                for (p in allProviders) {
                    if (p != first() && keyFor(config, p).isNotBlank()) add(p)
                }
            }
        }

        var lastError = "Nenhuma chave de API configurada. Abra as Configurações e salve pelo menos uma chave."

        for (provider in order) {
            val key = keyFor(config, provider)
            if (key.isBlank()) {
                if (order.size == 1) {
                    return "Chave da API ${provider.uppercase()} não configurada. Salve nas Configurações."
                }
                continue
            }

            val (reply, error) = when (provider) {
                "gemini" -> callGemini(key, systemPrompt, cleanMsg)
                "agnes" -> callOpenAiCompatible("Agnes", "https://apihub.agnes-ai.com/v1/chat/completions", key, AGNES_MODELS, systemPrompt, cleanMsg)
                "nvidia" -> callOpenAiCompatible("NVIDIA", "https://integrate.api.nvidia.com/v1/chat/completions", key, NVIDIA_MODELS, systemPrompt, cleanMsg)
                "grok" -> callOpenAiCompatible("Grok", "https://api.x.ai/v1/chat/completions", key, GROK_MODELS, systemPrompt, cleanMsg)
                "claude" -> callClaude(key, systemPrompt, cleanMsg)
                else -> null to "Provedor desconhecido."
            }

            if (!reply.isNullOrBlank()) {
                history.add("user" to cleanMsg)
                history.add("model" to reply)
                while (history.size > 20) history.removeAt(0)
                saveHistory(historyFile)
                return reply
            }

            if (!error.isNullOrBlank()) {
                lastError = error
            }
        }

        return lastError
    }

    private fun keyFor(config: AiConfig, provider: String): String {
        val raw = when (provider) {
            "gemini" -> config.geminiKey
            "agnes" -> config.agnesKey
            "nvidia" -> config.nvidiaKey
            "grok" -> config.grokKey
            "claude" -> config.claudeKey
            else -> ""
        }
        return raw.replace(Regex("\\s+"), "")
    }

    private fun geminiMessage(role: String, text: String) = JSONObject()
        .put("role", role)
        .put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun callGemini(cleanKey: String, systemPrompt: String, cleanMsg: String): Pair<String?, String> {
        if (cleanKey.contains("curl") || cleanKey.contains("http")) {
            return null to "Cole apenas o código da chave Gemini, sem comando curl ou link."
        }

        val contents = JSONArray()
        for ((role, text) in history.takeLast(20)) {
            contents.put(geminiMessage(role, text))
        }
        contents.put(geminiMessage("user", cleanMsg))

        var lastError = "Tempo esgotado ao conectar com o Gemini."

        for (model in GEMINI_MODELS) {
            val genConfig = JSONObject().put("maxOutputTokens", 1024)
            if (model.startsWith("gemini-3")) {
                genConfig.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
            }

            val payload = JSONObject()
                .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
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

                    if (reply.isNotEmpty()) return reply to ""
                    lastError = "O Gemini respondeu vazio."
                    continue
                }

                lastError = when (code) {
                    401, 403 -> "Chave da Gemini API recusada."
                    429 -> "Limite gratuito do Gemini atingido."
                    else -> "Gemini retornou erro $code."
                }
                if (code == 401) break
            } catch (_: Exception) {
                lastError = "Falha de conexão com o Gemini."
            }
        }
        return null to lastError
    }

    private fun callOpenAiCompatible(
        providerName: String,
        endpoint: String,
        cleanKey: String,
        models: List<String>,
        systemPrompt: String,
        cleanMsg: String
    ): Pair<String?, String> {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
        for ((role, text) in history.takeLast(20)) {
            val mappedRole = if (role == "model") "assistant" else "user"
            messages.put(JSONObject().put("role", mappedRole).put("content", text))
        }
        messages.put(JSONObject().put("role", "user").put("content", cleanMsg))

        var lastError = "Falha ao conectar com $providerName."

        for (model in models) {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("max_tokens", 1024)

            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 25000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Authorization", "Bearer $cleanKey")
                }

                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                conn.disconnect()

                if (code in 200..299) {
                    val reply = JSONObject(body)
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .optString("content", "")
                        .replace("*", "")
                        .trim()

                    if (reply.isNotEmpty()) return reply to ""
                    lastError = "$providerName respondeu vazio."
                    continue
                }

                lastError = when (code) {
                    401, 403 -> "Chave da API $providerName recusada."
                    429 -> "Limite de uso da API $providerName atingido."
                    else -> "$providerName retornou erro $code."
                }
                if (code == 401) break
            } catch (_: Exception) {
                lastError = "Falha de conexão com $providerName."
            }
        }
        return null to lastError
    }

    private fun callClaude(cleanKey: String, systemPrompt: String, cleanMsg: String): Pair<String?, String> {
        val messages = JSONArray()
        for ((role, text) in history.takeLast(20)) {
            val mappedRole = if (role == "model") "assistant" else "user"
            messages.put(JSONObject().put("role", mappedRole).put("content", text))
        }
        messages.put(JSONObject().put("role", "user").put("content", cleanMsg))

        var lastError = "Falha ao conectar com o Claude."

        for (model in CLAUDE_MODELS) {
            val payload = JSONObject()
                .put("model", model)
                .put("max_tokens", 1024)
                .put("system", systemPrompt)
                .put("messages", messages)

            try {
                val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 25000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("x-api-key", cleanKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                }

                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                conn.disconnect()

                if (code in 200..299) {
                    val content = JSONObject(body).getJSONArray("content")
                    val reply = (0 until content.length())
                        .map { content.getJSONObject(it) }
                        .filter { it.optString("type") == "text" }
                        .joinToString("") { it.optString("text") }
                        .replace("*", "")
                        .trim()

                    if (reply.isNotEmpty()) return reply to ""
                    lastError = "O Claude respondeu vazio."
                    continue
                }

                lastError = when (code) {
                    401, 403 -> "Chave da API Claude recusada."
                    429 -> "Limite da API Claude atingido."
                    else -> "Claude retornou erro $code."
                }
                if (code == 401) break
            } catch (_: Exception) {
                lastError = "Falha de conexão com o Claude."
            }
        }
        return null to lastError
    }
}
