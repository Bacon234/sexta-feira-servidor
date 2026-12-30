package com.sextafeira.servidor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.min

class MainActivity : Activity() {

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var toggleButton: TextView
    private lateinit var chatContainer: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var inputEdit: EditText
    private lateinit var sendButton: TextView

    private val networkExecutor = Executors.newSingleThreadExecutor()

    companion object {
        private const val REQUEST_PERMISSIONS = 100

        // Chaves extras para Multi-API e Personalidade (prontas para a próxima etapa)
        const val KEY_AI_PROVIDER = "ai_provider"
        const val KEY_AI_FALLBACK = "ai_auto_fallback"
        const val KEY_PERSONALITY_STYLE = "personality_style"
        const val KEY_API_AGNES = "api_key_agnes"
        const val KEY_API_NVIDIA = "api_key_nvidia"
        const val KEY_API_GROK = "api_key_grok"
        const val KEY_API_CLAUDE = "api_key_claude"

        private val PROVIDERS = arrayOf(
            "Gemini (Google)",
            "Agnes AI",
            "NVIDIA NIM",
            "Grok (xAI)",
            "Claude (Anthropic)"
        )
        private val PROVIDER_IDS = arrayOf("gemini", "agnes", "nvidia", "grok", "claude")

        private val PERSONALITIES = arrayOf(
            "Natural (informal, sem repetir nome)",
            "Direto ao ponto (curto e objetivo)",
            "Formal (profissional)"
        )
        private val PERSONALITY_IDS = arrayOf("natural", "direto", "formal")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#161618")
        window.navigationBarColor = Color.parseColor("#161618")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#161618"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        // --- TOP BAR MINIMALISTA (Logo no canto + Status + Ações) ---
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(12))
        }

        val logoSmall = LogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            contentDescription = "Sexta-feira"
        }

        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox("#222226", "#303036", dp(20).toFloat())
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }

        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(7)
            }
            background = circleDrawable("#64748B")
        }

        statusText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#D4D4D8"))
            maxLines = 1
        }
        statusPill.addView(statusDot)
        statusPill.addView(statusText)

        val centerWrapper = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        centerWrapper.addView(statusPill)

        toggleButton = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(8), dp(13), dp(8))
            background = roundedBox("#0284C7", "#38BDF8", dp(18).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                if (SextaFeiraService.isRunning) stopServer() else checkPermissionsAndStart()
            }
        }

        val settingsButton = TextView(this).apply {
            text = "⚙"
            textSize = 18f
            setTextColor(Color.parseColor("#E4E4E7"))
            gravity = Gravity.CENTER
            background = roundedBox("#222226", "#34343B", dp(18).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { showSettingsDialog() }
        }

        topBar.addView(logoSmall)
        topBar.addView(centerWrapper)
        topBar.addView(toggleButton)
        topBar.addView(settingsButton)

        // Linha divisória sutil
        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#26262B"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(8)
            }
        }

        // --- ÁREA DO CHAT (Estilo Claude) ---
        chatScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        chatContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(16))
        }
        chatScroll.addView(chatContainer)

        val scrollParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

        // --- BARRA DE ENTRADA FLUTUANTE ---
        val inputCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            background = roundedBox("#232327", "#34343B", dp(24).toFloat())
            setPadding(dp(16), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        inputEdit = EditText(this).apply {
            hint = "Mensagem para a Sexta-feira..."
            setHintTextColor(Color.parseColor("#71717A"))
            setTextColor(Color.parseColor("#F4F4F5"))
            textSize = 15f
            background = null
            maxLines = 4
            setPadding(0, dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        sendButton = TextView(this).apply {
            text = "↑"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = circleDrawable("#0284C7")
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            setOnClickListener { sendTypedMessage() }
        }

        inputCard.addView(inputEdit)
        inputCard.addView(sendButton)

        root.addView(topBar)
        root.addView(divider)
        root.addView(chatScroll, scrollParams)
        root.addView(inputCard)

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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun prefs() = getSharedPreferences(SextaFeiraService.PREFS_NAME, Context.MODE_PRIVATE)
    private fun currentMode() = prefs().getString(SextaFeiraService.KEY_MODE, "A57") ?: "A57"
    private fun currentProviderId() = prefs().getString(KEY_AI_PROVIDER, "gemini") ?: "gemini"
    private fun currentPersonalityId() = prefs().getString(KEY_PERSONALITY_STYLE, "natural") ?: "natural"

    private fun providerDisplayName(id: String): String {
        val idx = PROVIDER_IDS.indexOf(id).coerceAtLeast(0)
        return PROVIDERS[idx]
    }

    private fun personalityDisplayName(id: String): String {
        val idx = PERSONALITY_IDS.indexOf(id).coerceAtLeast(0)
        return PERSONALITIES[idx]
    }

    private fun roundedBox(fillHex: String, strokeHex: String, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radius
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun circleDrawable(fillHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
        }
    }

    private fun sectionTitle(label: String): TextView {
        return TextView(this).apply {
            text = label.uppercase()
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(16), 0, dp(6))
        }
    }

    private fun darkInput(hintText: String, initial: String, isSecret: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(initial)
            setHintTextColor(Color.parseColor("#71717A"))
            setTextColor(Color.parseColor("#F4F4F5"))
            textSize = 14f
            background = roundedBox("#1C1C20", "#32323A", dp(12).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (isSecret) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
    }

    private fun selectorRow(label: String, value: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox("#1C1C20", "#32323A", dp(12).toFloat())
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { onClick() }

            val left = TextView(context).apply {
                text = label
                textSize = 13.5f
                setTextColor(Color.parseColor("#A1A1AA"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val right = TextView(context).apply {
                text = "$value  ▾"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#F4F4F5"))
            }
            addView(left)
            addView(right)
        }
    }

    private fun showSettingsDialog() {
        var selectedMode = currentMode()
        var selectedVoice = prefs().getString(SextaFeiraService.KEY_VOICE_GENDER, "F") ?: "F"
        var selectedProvider = currentProviderId()
        var selectedPersonality = currentPersonalityId()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#161618"))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }
        scroll.addView(box)

        // 1. GERAL
        box.addView(sectionTitle("Dispositivo e Voz"))

        lateinit var modeRow: LinearLayout
        modeRow = selectorRow(
            "Modo",
            if (selectedMode == "M23") "M23 (Servidor)" else "A57 (Cliente)"
        ) {
            if (SextaFeiraService.isRunning) {
                Toast.makeText(this, "Pare o serviço antes de trocar o modo.", Toast.LENGTH_SHORT).show()
                return@selectorRow
            }
            selectedMode = if (selectedMode == "A57") "M23" else "A57"
            (modeRow.getChildAt(1) as TextView).text =
                if (selectedMode == "M23") "M23 (Servidor)  ▾" else "A57 (Cliente)  ▾"
        }
        box.addView(modeRow)

        lateinit var voiceRow: LinearLayout
        voiceRow = selectorRow("Voz", if (selectedVoice == "M") "Masculina" else "Feminina") {
            selectedVoice = if (selectedVoice == "F") "M" else "F"
            (voiceRow.getChildAt(1) as TextView).text =
                if (selectedVoice == "M") "Masculina  ▾" else "Feminina  ▾"
        }
        box.addView(voiceRow)

        // 2. INTELIGÊNCIA E PERSONALIDADE
        box.addView(sectionTitle("Modelo de IA e Personalidade"))

        lateinit var providerRow: LinearLayout
        providerRow = selectorRow("API principal", providerDisplayName(selectedProvider)) {
            val currentIdx = PROVIDER_IDS.indexOf(selectedProvider).coerceAtLeast(0)
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Escolher API")
                .setSingleChoiceItems(PROVIDERS, currentIdx) { dlg, which ->
                    selectedProvider = PROVIDER_IDS[which]
                    (providerRow.getChildAt(1) as TextView).text = "${PROVIDERS[which]}  ▾"
                    dlg.dismiss()
                }
                .show()
        }
        box.addView(providerRow)

        val fallbackSwitch = Switch(this).apply {
            text = "Fallback automático entre APIs"
            textSize = 13.5f
            setTextColor(Color.parseColor("#E4E4E7"))
            isChecked = prefs().getBoolean(KEY_AI_FALLBACK, true)
            setPadding(dp(4), dp(4), dp(4), dp(10))
        }
        box.addView(fallbackSwitch)

        lateinit var personalityRow: LinearLayout
        personalityRow = selectorRow("Estilo", personalityDisplayName(selectedPersonality)) {
            val currentIdx = PERSONALITY_IDS.indexOf(selectedPersonality).coerceAtLeast(0)
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Personalidade")
                .setSingleChoiceItems(PERSONALITIES, currentIdx) { dlg, which ->
                    selectedPersonality = PERSONALITY_IDS[which]
                    (personalityRow.getChildAt(1) as TextView).text = "${PERSONALITIES[which]}  ▾"
                    dlg.dismiss()
                }
                .show()
        }
        box.addView(personalityRow)

        // 3. CONEXÃO A57 <-> M23
        box.addView(sectionTitle("Servidor Local (Wi-Fi)"))

        val ipField = darkInput(
            "IP do M23 (ex: 192.168.1.50:8765)",
            prefs().getString(SextaFeiraService.KEY_SERVER_URL, "") ?: ""
        )
        val tokenField = darkInput(
            "Senha / Token privado",
            prefs().getString(SextaFeiraService.KEY_TOKEN, "") ?: "",
            isSecret = true
        )
        val localIpInfo = TextView(this).apply {
            text = "IP deste aparelho: ${LocalServer.getLocalIpAddress()}:8765"
            textSize = 12f
            setTextColor(Color.parseColor("#71717A"))
            setPadding(dp(2), 0, 0, dp(6))
        }
        box.addView(ipField)
        box.addView(tokenField)
        box.addView(localIpInfo)

        // 4. CHAVES DE API (salvas só localmente neste aparelho)
        box.addView(sectionTitle("Chaves de API (locais)"))

        val geminiKey = darkInput("Chave Gemini (Google)", prefs().getString(SextaFeiraService.KEY_API, "") ?: "", true)
        val agnesKey = darkInput("Chave Agnes AI", prefs().getString(KEY_API_AGNES, "") ?: "", true)
        val nvidiaKey = darkInput("Chave NVIDIA NIM", prefs().getString(KEY_API_NVIDIA, "") ?: "", true)
        val grokKey = darkInput("Chave Grok (xAI)", prefs().getString(KEY_API_GROK, "") ?: "", true)
        val claudeKey = darkInput("Chave Claude (Anthropic)", prefs().getString(KEY_API_CLAUDE, "") ?: "", true)

        box.addView(geminiKey)
        box.addView(agnesKey)
        box.addView(nvidiaKey)
        box.addView(grokKey)
        box.addView(claudeKey)

        // 5. SISTEMA
        box.addView(sectionTitle("Sistema"))

        val batteryBtn = Button(this).apply {
            text = "Ajustar bateria (Não restrito)"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.parseColor("#D4D4D8"))
            background = roundedBox("#222226", "#34343B", dp(12).toFloat())
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        box.addView(batteryBtn)

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Configurações")
            .setView(scroll)
            .setPositiveButton("Salvar") { _, _ ->
                val url = ipField.text.toString().trim()
                val tok = tokenField.text.toString().trim()

                prefs().edit()
                    .putString(SextaFeiraService.KEY_MODE, selectedMode)
                    .putString(SextaFeiraService.KEY_VOICE_GENDER, selectedVoice)
                    .putString(KEY_AI_PROVIDER, selectedProvider)
                    .putBoolean(KEY_AI_FALLBACK, fallbackSwitch.isChecked)
                    .putString(KEY_PERSONALITY_STYLE, selectedPersonality)
                    .putString(SextaFeiraService.KEY_SERVER_URL, url)
                    .putString(SextaFeiraService.KEY_TOKEN, tok)
                    .putString(SextaFeiraService.KEY_API, geminiKey.text.toString().trim())
                    .putString(KEY_API_AGNES, agnesKey.text.toString().trim())
                    .putString(KEY_API_NVIDIA, nvidiaKey.text.toString().trim())
                    .putString(KEY_API_GROK, grokKey.text.toString().trim())
                    .putString(KEY_API_CLAUDE, claudeKey.text.toString().trim())
                    .apply()

                if (SextaFeiraService.isRunning && selectedMode == "A57") {
                    startService(Intent(this, SextaFeiraService::class.java).apply {
                        action = SextaFeiraService.ACTION_REFRESH_VOICE
                    })
                }

                refreshUi()

                if (selectedMode == "A57" && url.isNotEmpty()) {
                    networkExecutor.execute {
                        val res = SextaFeiraService.testM23Connection(url, tok)
                        runOnUiThread {
                            Toast.makeText(this, res, Toast.LENGTH_LONG).show()
                        }
                    }
                } else {
                    Toast.makeText(this, "Configurações salvas.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Sexta-feira", text))
        Toast.makeText(this, "Texto copiado", Toast.LENGTH_SHORT).show()
    }

    private fun sendTypedMessage() {
        val msg = inputEdit.text.toString().trim()
        if (msg.isEmpty()) return
        inputEdit.setText("")

        SextaFeiraService.addMessage(true, msg)
        sendButton.isEnabled = false
        sendButton.alpha = 0.4f

        networkExecutor.execute {
            val reply = SextaFeiraService.askBrain(this, msg)
            runOnUiThread {
                sendButton.isEnabled = true
                sendButton.alpha = 1f
                if (reply.isNotBlank()) {
                    SextaFeiraService.addMessage(false, reply)
                    if (SextaFeiraService.isRunning && currentMode() == "A57") {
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
        val running = SextaFeiraService.isRunning
        statusText.text = SextaFeiraService.statusLabel
        statusDot.background = circleDrawable(if (running) "#22C7F7" else "#64748B")
        toggleButton.text = if (running) "Parar" else "Iniciar"
        toggleButton.background = if (running) {
            roundedBox("#2E1A1D", "#991B1B", dp(18).toFloat())
        } else {
            roundedBox("#0284C7", "#38BDF8", dp(18).toFloat())
        }

        chatContainer.removeAllViews()
        val messages = synchronized(SextaFeiraService.chatLog) {
            SextaFeiraService.chatLog.toList()
        }

        if (messages.isEmpty()) {
            val emptyState = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(80), dp(24), dp(24))
            }

            val heroLogo = LogoView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                    bottomMargin = dp(18)
                }
            }

            val headline = TextView(this).apply {
                text = if (currentMode() == "M23") "Servidor M23 pronto" else "Como posso ajudar?"
                textSize = 20f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Color.parseColor("#ECECE8"))
                gravity = Gravity.CENTER
            }

            val subtitle = TextView(this).apply {
                text = "${if (currentMode() == "M23") "M23 Servidor" else "A57 Cliente"} · ${providerDisplayName(currentProviderId())}"
                textSize = 13f
                setTextColor(Color.parseColor("#71717A"))
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            }

            emptyState.addView(heroLogo)
            emptyState.addView(headline)
            emptyState.addView(subtitle)
            chatContainer.addView(emptyState)
        } else {
            for ((isUser, text) in messages) {
                if (isUser) {
                    val userBubble = TextView(this).apply {
                        this.text = text
                        textSize = 15f
                        setTextColor(Color.parseColor("#F4F4F5"))
                        setTextIsSelectable(true)
                        background = roundedBox("#27272C", "#36363E", dp(18).toFloat())
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                    }
                    val params = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = Gravity.END
                        bottomMargin = dp(14)
                        marginStart = dp(48)
                    }
                    chatContainer.addView(userBubble, params)
                } else {
                    val aiBlock = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            bottomMargin = dp(18)
                            marginEnd = dp(16)
                        }
                    }

                    val aiHeader = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 0, 0, dp(6))
                    }
                    val miniLogo = LogoView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                            marginEnd = dp(8)
                        }
                    }
                    val copyBtn = TextView(this).apply {
                        text = "Copiar"
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#71717A"))
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                        background = roundedBox("#1E1E22", "#2D2D34", dp(10).toFloat())
                        setOnClickListener { copyToClipboard(text) }
                    }
                    aiHeader.addView(miniLogo)
                    aiHeader.addView(copyBtn)

                    val aiText = TextView(this).apply {
                        this.text = text
                        textSize = 15.5f
                        setLineSpacing(dp(3).toFloat(), 1.0f)
                        setTextColor(Color.parseColor("#ECECE8"))
                        setTextIsSelectable(true)
                        setPadding(dp(2), 0, dp(4), 0)
                    }

                    aiBlock.addView(aiHeader)
                    aiBlock.addView(aiText)
                    chatContainer.addView(aiBlock)
                }
            }
            chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun requiredPermissions(): Array<String> {
        val perms = mutableListOf<String>()
        if (currentMode() == "A57") {
            perms.add(Manifest.permission.RECORD_AUDIO)
        }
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
            else Toast.makeText(this, "Permissões necessárias foram recusadas.", Toast.LENGTH_LONG).show()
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

    // Desenho vetorial do logo da Sexta-feira (anéis concêntricos)
    private class LogoView(context: Context) : View(context) {
        private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#22C7F7")
        }
        private val middlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#0277BD")
        }
        private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#67D8FA")
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = min(width, height) / 2f

            outerPaint.strokeWidth = r * 0.14f
            middlePaint.strokeWidth = r * 0.22f

            canvas.drawCircle(cx, cy, r * 0.88f, outerPaint)
            canvas.drawCircle(cx, cy, r * 0.58f, middlePaint)
            canvas.drawCircle(cx, cy, r * 0.30f, innerPaint)
        }
    }
}
