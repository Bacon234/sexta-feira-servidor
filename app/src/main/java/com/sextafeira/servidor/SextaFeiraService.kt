package com.sextafeira.servidor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.util.Locale

class SextaFeiraService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "sexta_feira_servidor_channel"
        const val NOTIFICATION_ID = 1001
        @Volatile
        var isRunning: Boolean = false
    }

    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTriggerMs: Long = 0L
    private val greetings = listOf("Olá, Rocha.", "Olá, Rocha, como vai?")

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("pt", "BR")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Carregando modelo de voz em português..."),
            serviceType
        )

        if (!isRunning) {
            isRunning = true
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
                startWakeWordListening(loadedModel)
            },
            { err ->
                updateNotification("Erro ao carregar modelo: ${err.message}")
            }
        )
    }

    private fun startWakeWordListening(loadedModel: Model) {
        try {
            val grammar = "[\"sexta feira\", \"sexta-feira\", \"ok sexta feira\", \"ok sexta-feira\", \"[unk]\"]"
            val recognizer = Recognizer(loadedModel, 16000.0f, grammar)
            speechService = SpeechService(recognizer, 16000.0f)
            speechService?.startListening(this)
            updateNotification("Ouvindo: diga \"Sexta-feira\"")
        } catch (e: Exception) {
            updateNotification("Erro no microfone: ${e.message}")
        }
    }

    override fun onPartialResult(hypothesis: String?) {
        checkWakeWord(hypothesis)
    }

    override fun onResult(hypothesis: String?) {
        checkWakeWord(hypothesis)
    }

    override fun onFinalResult(hypothesis: String?) {
        checkWakeWord(hypothesis)
    }

    override fun onError(exception: Exception?) {
        updateNotification("Erro no reconhecimento: ${exception?.message}")
    }

    override fun onTimeout() {
        // Continua escutando normalmente
    }

    private fun checkWakeWord(hypothesis: String?) {
        val text = hypothesis?.lowercase(Locale.ROOT) ?: return
        if (!text.contains("sexta")) return

        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < 3500L) return
        lastTriggerMs = now

        val reply = greetings.random()
        speechService?.setPause(true)
        updateNotification("Sexta-feira: $reply")
        tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "wake_reply")

        mainHandler.postDelayed({
            speechService?.setPause(false)
            updateNotification("Ouvindo: diga \"Sexta-feira\"")
        }, 2800L)
    }

    override fun onDestroy() {
        isRunning = false
        speechService?.stop()
        speechService?.shutdown()
        model?.close()
        tts?.stop()
        tts?.shutdown()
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
            description = "Mantém a escuta da palavra de ativação Sexta-feira."
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }
}
