package com.sextafeira.servidor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var toggleButton: Button

    companion object {
        private const val REQUEST_PERMISSIONS = 100
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B1020"))
            setPadding(64, 64, 64, 64)
        }

        val title = TextView(this).apply {
            text = "SEXTA-FEIRA"
            textSize = 28f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Servidor Dedicado — v0.1"
            textSize = 15f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 48)
        }

        statusText = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        toggleButton = Button(this).apply {
            setOnClickListener {
                if (SextaFeiraService.isRunning) {
                    stopServer()
                } else {
                    checkPermissionsAndStart()
                }
            }
        }

        val batteryButton = Button(this).apply {
            text = "Configurar Bateria (Não restrito)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(statusText)
        layout.addView(toggleButton)
        layout.addView(batteryButton)

        setContentView(layout)
        updateUi(SextaFeiraService.isRunning)
    }

    override fun onResume() {
        super.onResume()
        updateUi(SextaFeiraService.isRunning)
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
            if (allGranted) {
                startServer()
            } else {
                Toast.makeText(
                    this,
                    "Permissões de microfone e notificação são obrigatórias.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun startServer() {
        val intent = Intent(this, SextaFeiraService::class.java)
        ContextCompat.startForegroundService(this, intent)
        updateUi(true)
    }

    private fun stopServer() {
        stopService(Intent(this, SextaFeiraService::class.java))
        updateUi(false)
    }

    private fun updateUi(running: Boolean) {
        if (running) {
            statusText.text = "Status: ATIVO em primeiro plano"
            toggleButton.text = "Parar Servidor"
        } else {
            statusText.text = "Status: PARADO"
            toggleButton.text = "Iniciar Servidor"
        }
    }
}
