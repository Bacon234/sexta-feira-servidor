package com.sextafeira.servidor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class SextaFeiraService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "sexta_feira_channel"
        const val NOTIFICATION_ID = 1001
        const val PREFS_NAME = "sexta_feira_prefs"
        const val KEY_API = "gemini_api_key"
        const val KEY_VOICE_GENDER = "voice_gender"
        const val KEY_MODE = "device_mode"
        const val KEY_SERVER_URL = "m23_server_url"
        const val KEY_TOKEN = "m23_server_token"

        const val ACTION_SPEAK = "com.sextafeira.servidor.ACTION_SPEAK"
        const val ACTION_REFRESH_VOICE = "com.sextafeira.servidor.ACTION_REFRESH_VOICE"
        const val EXTRA_TEXT = "extra_text"

        private const val WAKE_GRAMMAR =
            "[\"sexta feira\", \"sexta-feira\", \"ok sexta feira\", \"ok sexta-feira\", \"[unk]\"]"

        @Volatile var isRunning: Boolean = false
        @Volatile var statusLabel: String = "PARADA"
        val chatLog = mutableListOf<Pair<Boolean, String>>()
        @Volatile var onUiUpdate: (() -> Unit)? = null

        private val uiHandler = Handler(Looper.getMainLooper())

        fun addMessage(isUser: Boolean, text: String) {
            synchronized(chatLog) {
                chatLog.add(isUser to text)
                if (chatLog.size > 40) chatLog.removeAt(0)
            }
            notifyUi()
        }

        fun notifyUi() {
            uiHandler.post { onUiUpdate?.invoke() }
        }

        fun readAiConfig(context: Context): GeminiClient.AiConfig {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return GeminiClient.AiConfig(
                provider = prefs.getString(MainActivity.KEY_AI_PROVIDER, "gemini") ?: "gemini",
                autoFallback = prefs.getBoolean(MainActivity.KEY_AI_FALLBACK, true),
                personality = prefs.getString(MainActivity.KEY_PERSONALITY_STYLE, "natural") ?: "natural",
                geminiKey = prefs.getString(KEY_API, "") ?: "",
                agnesKey = prefs.getString(MainActivity.KEY_API_AGNES, "") ?: "",
                nvidiaKey = prefs.getString(MainActivity.KEY_API_NVIDIA, "") ?: "",
                grokKey = prefs.getString(MainActivity.KEY_API_GROK, "") ?: "",
                claudeKey = prefs.getString(MainActivity.KEY_API_CLAUDE, "") ?: ""
            )
        }

        fun askBrain(context: Context, userMessage: String): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mode = prefs.getString(KEY_MODE, "A57") ?: "A57"
            val serverUrl = (prefs.getString(KEY_SERVER_URL, "") ?: "").trim()
            val token = (prefs.getString(KEY_TOKEN, "") ?: "").trim()
            val config = readAiConfig(context)

            if (mode == "A57" && serverUrl.isNotEmpty()) {
                return askRemoteM23(serverUrl, token, userMessage, config.provider, config.personality)
            }

            val historyFile = File(context.filesDir, "sexta_feira_history.json")
            return GeminiClient.askMulti(config, userMessage, historyFile)
        }

        fun testM23Connection(serverUrl: String, token: String): String {
            val base = normalizeUrl(serverUrl)
            return try {
                val conn = (URL("$base/ping").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 5000
                    if (token.isNotEmpty()) setRequestProperty("X-SextaFeira-Token", token)
                }
                val code = conn.responseCode
                conn.disconnect()
                when (code) {
                    200 -> "Conectado ao M23 com sucesso!"
                    401 -> "M23 encontrado, mas a Senha/Token está incorreta."
                    else -> "M23 respondeu com erro ($code)."
                }
            } catch (e: Exception) {
                "Não consegui alcançar o M23: ${e.localizedMessage ?: "verifique IP e Wi-Fi"}."
            }
        }

        private fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim().removeSuffix("/")
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "http://$trimmed"
            }
        }

        private fun askRemoteM23(
            serverUrl: String,
            token: String,
            message: String,
            provider: String,
            personality: String
        ): String {
            val base = normalizeUrl(serverUrl)
            return try {
                val conn = (URL("$base/ask").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    if (token.isNotEmpty()) setRequestProperty("X-SextaFeira-Token", token)
                }
                val body = JSONObject()
                    .put("message", message)
                    .put("provider", provider)
                    .put("personality", personality)
                    .toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val resp = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } else ""
                conn.disconnect()

                if (code == 401) return "Senha/Token recusada pelo servidor M23."
                if (code !in 200..299) return "Erro no servidor M23 ($code)."
                JSONObject(resp).optString("reply", "Sem resposta do M23.")
            } catch (_: Exception) {
                "Não consegui falar com o M23 no Wi-Fi. Verifique se o servidor está ativo."
            }
        }
    }

    private enum class Mode { WAITING_WAKE, LISTENING_COMMAND, PROCESSING, SPEAKING }

    @Volatile private var mode: Mode = Mode.WAITING_WAKE
    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var localServer: LocalServer? = null
    private var tts: TextToSpeech? = null
    private var lastTriggerMs: Long = 0L
    private val worker = Executors.newSingleThreadExecutor()
    private val greetings = listOf("Olá, Rocha.", "Olá, Rocha, como vai?")

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            applyVoicePreference()
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { handleTtsFinished(utteranceId) }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { handleTtsFinished(utteranceId) }
            })
        }
    }

    private fun applyVoicePreference() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val gender = prefs.getString(KEY_VOICE_GENDER, "F") ?: "F"
        tts?.language = Locale("pt", "BR")

        val voices = tts?.voices?.filter {
            it.locale.language.equals("pt", ignoreCase = true)
        }.orEmpty()

        val preferred = if (gender == "M") {
            voices.firstOrNull {
                val n = it.name.lowercase(Locale.ROOT)
                n.contains("male") || n.contains("-m-") || n.contains("ptd") || n.contains("ptb")
            }
        } else {
            voices.firstOrNull {
                val n = it.name.lowercase(Locale.ROOT)
                n.contains("female") || n.contains("-f-") || n.contains("pta") || n.contains("ptc")
            }
        }

        if (preferred != null) tts?.voice = preferred
        tts?.setPitch(if (gender == "M") 0.80f else 1.05f)
        tts?.setSpeechRate(1.03f)
    }

    private fun handleTtsFinished(utteranceId: String?) {
        when (utteranceId) {
            "wake_reply", "gemini_reply" -> startListeningMode(wakeMode = false)
            "goodbye", "typed_reply" -> startListeningMode(wakeMode = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH_VOICE) {
            applyVoicePreference()
            return START_STICKY
        }
        if (intent?.action == ACTION_SPEAK) {
            val text = intent.getStringExtra(EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                speakInterruptible(text, "typed_reply")
            }
            return START_STICKY
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val deviceMode = prefs.getString(KEY_MODE, "A57") ?: "A57"

        val serviceType = if (deviceMode == "M23") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else 0
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(if (deviceMode == "M23") "Iniciando servidor M23..." else "Carregando modelo de voz..."),
            serviceType
        )

        if (!isRunning) {
            isRunning = true
            if (deviceMode == "M23") {
                startM23Server()
            } else {
                setStatus("CARREGANDO MODELO...")
                initVoskModel()
            }
        }
        return START_STICKY
    }

    private fun startM23Server() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val historyFile = File(filesDir, "sexta_feira_history.json")
        localServer = LocalServer(
            port = 8765,
            apiKeyProvider = { prefs.getString(KEY_API, "") ?: "" },
            tokenProvider = { prefs.getString(KEY_TOKEN, "") ?: "" },
            historyFile = historyFile,
            onLog = { msg -> addMessage(false, msg) },
            configProvider = { readAiConfig(this) }
        )
        localServer?.start()
        val ip = LocalServer.getLocalIpAddress()
        setStatus("SERVIDOR M23 — $ip:8765")
        updateNotification("Servidor M23 ativo em $ip:8765")
    }

    private fun initVoskModel() {
        StorageService.unpack(
            this,
            "model-pt",
            "model",
            { loadedModel ->
                model = loadedModel
                startListeningMode(wakeMode = true)
            },
            { err ->
                setStatus("ERRO NO MODELO")
                updateNotification("Erro ao carregar modelo: ${err.message}")
            }
        )
    }

    private fun stopMic() {
        speechService?.stop()
        speechService?.shutdown()
        speechService = null
    }

    private fun startListeningMode(wakeMode: Boolean) {
        val loadedModel = model ?: return
        worker.execute {
            try {
                stopMic()

                if (wakeMode) {
                    mode = Mode.WAITING_WAKE
                    val rec = Recognizer(loadedModel, 16000.0f, WAKE_GRAMMAR)
                    speechService = SpeechService(rec, 16000.0f)
                    speechService?.startListening(this)
                    setStatus("ATIVA — DIGA \"SEXTA-FEIRA\"")
                    updateNotification("Ouvindo: diga \"Sexta-feira\"")
                } else {
                    mode = Mode.LISTENING_COMMAND
                    val rec = Recognizer(loadedModel, 16000.0f)
                    speechService = SpeechService(rec, 16000.0f)
                    speechService?.startListening(this, 12000)
                    setStatus("OUVINDO SUA PERGUNTA...")
                    updateNotification("Pode falar, Rocha...")
                }
            } catch (e: Exception) {
                setStatus("ERRO NO MICROFONE")
                updateNotification("Erro no microfone: ${e.message}")
            }
        }
    }

    private fun speakInterruptible(text: String, utteranceId: String) {
        worker.execute {
            val loadedModel = model
            mode = Mode.PROCESSING
            try {
                stopMic()
                if (loadedModel != null && !text.lowercase(Locale.ROOT).contains("sexta")) {
                    val rec = Recognizer(loadedModel, 16000.0f, WAKE_GRAMMAR)
                    speechService = SpeechService(rec, 16000.0f)
                    mode = Mode.SPEAKING
                    speechService?.startListening(this)
                }
            } catch (_: Exception) {
            }
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    private fun checkInterrupt(heard: String) {
        val lower = heard.lowercase(Locale.ROOT)
        if (!(lower.contains("sexta-feira") || lower.contains("sexta feira"))) return
        mode = Mode.PROCESSING
        tts?.stop()
        startListeningMode(wakeMode = false)
    }

    override fun onPartialResult(hypothesis: String?) {
        if (mode == Mode.SPEAKING) checkInterrupt(extractText(hypothesis, "partial"))
    }

    override fun onResult(hypothesis: String?) {
        val spoken = extractText(hypothesis)
        if (spoken.isEmpty()) return

        when (mode) {
            Mode.WAITING_WAKE -> handleWakeCheck(spoken)
            Mode.LISTENING_COMMAND -> handleVoiceCommand(spoken)
            Mode.SPEAKING -> checkInterrupt(spoken)
            Mode.PROCESSING -> Unit
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        onResult(hypothesis)
    }

    override fun onError(exception: Exception?) {
        if (isRunning && model != null) startListeningMode(wakeMode = true)
    }

    override fun onTimeout() {
        if (mode == Mode.LISTENING_COMMAND) startListeningMode(wakeMode = true)
    }

    private fun extractText(hypothesis: String?, key: String = "text"): String {
        if (hypothesis.isNullOrBlank()) return ""
        return try {
            JSONObject(hypothesis).optString(key, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun handleWakeCheck(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT)
        if (!(lower.contains("sexta-feira") || lower.contains("sexta feira"))) return

        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < 3500L) return
        lastTriggerMs = now

        mode = Mode.PROCESSING
        speechService?.setPause(true)
        val reply = greetings.random()
        setStatus("RESPONDENDO...")
        updateNotification("Sexta-feira: $reply")
        addMessage(false, reply)
        tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "wake_reply")
    }

    private fun handleVoiceCommand(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT)
        if (lower == "encerrar" || lower == "tchau" || lower == "obrigado" || lower == "obrigada") {
            mode = Mode.PROCESSING
            speechService?.setPause(true)
            val bye = "Certo. Estarei por aqui."
            addMessage(true, spoken)
            addMessage(false, bye)
            tts?.speak(bye, TextToSpeech.QUEUE_FLUSH, null, "goodbye")
            return
        }

        mode = Mode.PROCESSING
        speechService?.setPause(true)
        addMessage(true, spoken)
        setStatus("PENSANDO...")
        updateNotification("Consultando Sexta-feira...")

        worker.execute {
            val start = System.currentTimeMillis()
            val answer = askBrain(this, spoken)
            val seconds = (System.currentTimeMillis() - start) / 1000
            if (answer.isNotBlank()) {
                addMessage(false, answer)
                setStatus("FALANDO (${seconds}s)")
                updateNotification("Sexta-feira respondendo...")
                speakInterruptible(answer, "gemini_reply")
            } else {
                startListeningMode(wakeMode = true)
            }
        }
    }

    private fun setStatus(label: String) {
        statusLabel = label
        notifyUi()
    }

    override fun onDestroy() {
        isRunning = false
        setStatus("PARADA")
        localServer?.stop()
        localServer = null
        stopMic()
        model?.close()
        tts?.stop()
        tts?.shutdown()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, openAppIntent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sexta-feira")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(contentText: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sexta-feira",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Mantém a assistente Sexta-feira ativa." }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
