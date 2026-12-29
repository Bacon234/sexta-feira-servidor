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
import java.util.Locale
import java.util.concurrent.Executors

class SextaFeiraService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "sexta_feira_channel"
        const val NOTIFICATION_ID = 1001
        const val PREFS_NAME = "sexta_feira_prefs"
        const val KEY_API = "gemini_api_key"
        const val KEY_VOICE_GENDER = "voice_gender"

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
    }

    private enum class Mode { WAITING_WAKE, LISTENING_COMMAND, PROCESSING }

    private var mode: Mode = Mode.WAITING_WAKE
    private var model: Model? = null
    private var speechService: SpeechService? = null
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

                override fun onDone(utteranceId: String?) {
                    handleTtsFinished(utteranceId)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handleTtsFinished(utteranceId)
                }
            })
        }
    }

    private fun applyVoicePreference() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val gender = prefs.getString(KEY_VOICE_GENDER, "F") ?: "F"
        val ptBr = Locale("pt", "BR")
        tts?.language = ptBr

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

        if (preferred != null) {
            tts?.voice = preferred
        }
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
                speechService?.setPause(true)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "typed_reply")
            }
            return START_STICKY
        }

        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Carregando modelo de voz..."),
            serviceType
        )

        if (!isRunning) {
            isRunning = true
            setStatus("CARREGANDO MODELO...")
            initVoskModel()
        }
        return START_STICKY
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

    private fun startListeningMode(wakeMode: Boolean) {
        val loadedModel = model ?: return
        worker.execute {
            try {
                speechService?.stop()
                speechService?.shutdown()
                speechService = null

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

    override fun onPartialResult(hypothesis: String?) {
        // Ignorado de propósito para evitar falsos acionamentos no meio da fala
    }

    override fun onResult(hypothesis: String?) {
        val spoken = extractText(hypothesis)
        if (spoken.isEmpty()) return

        when (mode) {
            Mode.WAITING_WAKE -> handleWakeCheck(spoken)
            Mode.LISTENING_COMMAND -> handleVoiceCommand(spoken)
            Mode.PROCESSING -> Unit
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        onResult(hypothesis)
    }

    override fun onError(exception: Exception?) {
        if (isRunning) {
            startListeningMode(wakeMode = true)
        }
    }

    override fun onTimeout() {
        if (mode == Mode.LISTENING_COMMAND) {
            startListeningMode(wakeMode = true)
        }
    }

    private fun extractText(hypothesis: String?): String {
        if (hypothesis.isNullOrBlank()) return ""
        return try {
            JSONObject(hypothesis).optString("text", "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun handleWakeCheck(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT)
        val matched = lower.contains("sexta-feira") || lower.contains("sexta feira")
        if (!matched) return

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
            val bye = "Certo, Rocha. Estarei por aqui."
            addMessage(true, spoken)
            addMessage(false, bye)
            tts?.speak(bye, TextToSpeech.QUEUE_FLUSH, null, "goodbye")
            return
        }

        mode = Mode.PROCESSING
        speechService?.setPause(true)
        addMessage(true, spoken)
        setStatus("PENSANDO (GEMINI)...")
        updateNotification("Consultando Gemini...")

        val apiKey = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API, "") ?: ""

        worker.execute {
            val answer = GeminiClient.ask(apiKey, spoken)
            if (answer.isNotBlank()) {
                addMessage(false, answer)
                setStatus("RESPONDENDO...")
                updateNotification("Sexta-feira respondendo...")
                tts?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "gemini_reply")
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
        speechService?.stop()
        speechService?.shutdown()
        model?.close()
        tts?.stop()
        tts?.shutdown()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sexta-feira")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sexta-feira",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantém a assistente Sexta-feira ativa."
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
