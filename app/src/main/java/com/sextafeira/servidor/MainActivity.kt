package com.sextafeira.servidor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var statusPill: TextView
    private lateinit var toggleButton: Button
    private lateinit var voiceButton: Button
    private lateinit var chatContainer: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var inputEdit: EditText
    private lateinit var sendButton: Button

    private val networkExecutor = Executors.newSingleThreadExecutor()

    companion object {
        private const val REQUEST_PERMISSIONS = 100
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#060B18"))
            setPadding(36, 48, 36, 28)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, 24)
        }

        val title = TextView(this).apply {
            text = "SEXTA-FEIRA"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }

        statusPill = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E0F2FE"))
            gravity = Gravity.CENTER
            setPadding(28, 10, 28, 10)
            background = roundedBox("#0F1E36", "#1E3A5F", 40f)
        }
        val pillParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 14 }

        header.addView(title)
        header.addView(statusPill, pillParams)

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 20)
        }

        toggleButton = styledButton("Iniciar", "#0284C7", "#38BDF8") {
            if (SextaFeiraService.isRunning) stopServer() else checkPermissionsAndStart()
        }
        voiceButton = styledButton(voiceButtonLabel(), "#111C33", "#1E3A5F") {
            toggleVoiceGender()
        }
        val keyButton = styledButton("Chave API", "#111C33", "#1E3A5F") {
            showApiKeyDialog()
        }

        controlsRow.addView(toggleButton, weightParams(8))
        controlsRow.addView(voiceButton, weightParams(8))
        controlsRow.addView(keyButton, weightParams(0))

        chatScroll = ScrollView(this).apply {
            isFillViewport = true
            background = roundedBox("#0A1224", "#172542", 28f)
            setPadding(24, 24, 24, 24)
        }
        chatContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        chatScroll.addView(chatContainer)

        val scrollParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply { bottomMargin = 18 }

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        inputEdit = EditText(this).apply {
            hint = "Escreva para a Sexta-feira..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 15f
            background = roundedBox("#0F172A", "#1E3A5F", 32f)
            setPadding(32, 22, 32, 22)
        }
        val inputParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = 14
        }

        sendButton = styledButton("Enviar", "#0284C7", "#38BDF8") {
            sendTypedMessage()
        }

        inputRow.addView(inputEdit, inputParams)
        inputRow.addView(sendButton)

        val batteryLink = TextView(this).apply {
            text = "Ajustar otimização de bateria (Não restrito)"
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            setPadding(0, 14, 0, 0)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        root.addView(header)
        root.addView(controlsRow)
        root.addView(chatScroll, scrollParams)
        root.addView(inputRow)
        root.addView(batteryLink)

        setContentView(root)
        SextaFeiraService.onUiUpdate = { refreshUi() }
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        SextaFeiraService.onUiUpdate = { refreshUi() }
        refreshUi()
    }

    override fun onDestroy() {
        SextaFeiraService.onUiUpdate = null
        networkExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun roundedBox(fillHex: String, strokeHex: String, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radius
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    private fun styledButton(label: String, fillHex: String, strokeHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = roundedBox(fillHex, strokeHex, 28f)
            setPadding(24, 18, 24, 18)
            setOnClickListener { onClick() }
        }
    }

    private fun weightParams(endMargin: Int): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = endMargin
        }
    }

    private fun voiceButtonLabel(): String {
        val g = getSharedPreferences(SextaFeiraService.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(SextaFeiraService.KEY_VOICE_GENDER, "F") ?: "F"
        return if (g == "M") "Voz: Masc" else "Voz: Fem"
    }

    private fun toggleVoiceGender() {
        val prefs = getSharedPreferences(SextaFeiraService.PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getString(SextaFeiraService.KEY_VOICE_GENDER, "F") ?: "F"
        val next = if (current == "F") "M" else "F"
        prefs.edit().putString(SextaFeiraService.KEY_VOICE_GENDER, next).apply()
        voiceButton.text = voiceButtonLabel()
        if (SextaFeiraService.isRunning) {
            val intent = Intent(this, SextaFeiraService::class.java).apply {
                action = SextaFeiraService.ACTION_REFRESH_VOICE
            }
            startService(intent)
        }
        Toast.makeText(this, "Voz alterada para ${if (next == "M") "Masculina" else "Feminina"}", Toast.LENGTH_SHORT).show()
    }

    private fun showApiKeyDialog() {
        val prefs = getSharedPreferences(SextaFeiraService.PREFS_NAME, Context.MODE_PRIVATE)
        val currentKey = prefs.getString(SextaFeiraService.KEY_API, "") ?: ""

        val field = EditText(this).apply {
            hint = "Cole sua chave AIza..."
            setText(currentKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        AlertDialog.Builder(this)
            .setTitle("Chave da Gemini API")
            .setMessage("Salva apenas localmente neste aparelho.")
            .setView(field)
            .setPositiveButton("Salvar") { _, _ ->
                prefs.edit().putString(SextaFeiraService.KEY_API, field.text.toString().trim()).apply()
                Toast.makeText(this, "Chave salva com segurança!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun sendTypedMessage() {
        val msg = inputEdit.text.toString().trim()
        if (msg.isEmpty()) return
        inputEdit.setText("")

        SextaFeiraService.addMessage(true, msg)
        val apiKey = getSharedPreferences(SextaFeiraService.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(SextaFeiraService.KEY_API, "") ?: ""

        sendButton.isEnabled = false
        networkExecutor.execute {
            val reply = GeminiClient.ask(apiKey, msg)
            runOnUiThread {
                sendButton.isEnabled = true
                if (reply.isNotBlank()) {
                    SextaFeiraService.addMessage(false, reply)
                    if (SextaFeiraService.isRunning) {
                        val speakIntent = Intent(this, SextaFeiraService::class.java).apply {
                            action = SextaFeiraService.ACTION_SPEAK
                            putExtra(SextaFeiraService.EXTRA_TEXT, reply)
                        }
                        startService(speakIntent)
                    }
                }
            }
        }
    }

    private fun refreshUi() {
        statusPill.text = "● ${SextaFeiraService.statusLabel}"
        toggleButton.text = if (SextaFeiraService.isRunning) "Parar" else "Iniciar"
        voiceButton.text = voiceButtonLabel()

        chatContainer.removeAllViews()
        val messages = synchronized(SextaFeiraService.chatLog) {
            SextaFeiraService.chatLog.toList()
        }

        if (messages.isEmpty()) {
            val welcome = TextView(this).apply {
                text = "Pronta, Rocha.\n\n1. Toque em 'Chave API' e cole sua chave.\n2. Toque em 'Iniciar' e diga \"Sexta-feira\" — ou escreva abaixo."
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(24, 64, 24, 24)
            }
            chatContainer.addView(welcome)
        } else {
            for ((isUser, text) in messages) {
                val bubble = TextView(this).apply {
                    this.text = text
                    textSize = 14.5f
                    setTextColor(if (isUser) Color.WHITE else Color.parseColor("#E2E8F0"))
                    background = if (isUser) {
                        roundedBox("#0E4F6E", "#38BDF8", 26f)
                    } else {
                        roundedBox("#111C33", "#1E3A5F", 26f)
                    }
                    setPadding(28, 18, 28, 18)
                }
                val params = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = if (isUser) Gravity.END else Gravity.START
                    bottomMargin = 14
                    if (isUser) marginStart = 64 else marginEnd = 64
                }
                chatContainer.addView(bubble, params)
            }
            chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun requiredPermissions(): Array<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.toTypedArray()
    }

    private fun checkPermissionsAndStart() {
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
        } else {
            startServer()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            val allGranted = grantResults.isNotEmpty() &&
                grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allGranted) startServer()
            else Toast.makeText(this, "Permissões de microfone e notificação são obrigatórias.", Toast.LENGTH_LONG).show()
        }
    }

    private fun startServer() {
        ContextCompat.startForegroundService(this, Intent(this, SextaFeiraService::class.java))
        refreshUi()
    }

    private fun stopServer() {
        stopService(Intent(this, SextaFeiraService::class.java))
        refreshUi()
    }
}
