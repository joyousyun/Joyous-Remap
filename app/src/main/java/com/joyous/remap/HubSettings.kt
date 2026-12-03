package com.joyous.remap

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch

class HubSettings : Activity() {
    private val prefs by lazy { hubPrefs() }
    private var expanded = false
    private var scroll: ScrollView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        expanded = savedInstanceState?.getBoolean("expanded") ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("expanded", expanded)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        draw()
    }

    private fun draw() {
        val scrollY = scroll?.scrollY ?: 0
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hubDp(20), hubDp(12), hubDp(20), hubDp(24))
        }
        val overlayAllowed = Settings.canDrawOverlays(this)
        val listenerAllowed = MediaRemote.listenerEnabled(this)
        val accent = ColorStateList.valueOf(Prefs.color(this))
        fun reserveHubSpace(view: ScrollView) {
            val active = prefs.getBoolean("enabled", false) && overlayAllowed && listenerAllowed
            view.setPadding(0, if (active) hubDp(54) else 0, 0, 0)
        }
        fun section(title: String): LinearLayout {
            content.addView(hubLabel(title, 11f, HUB_MUTED, true).apply {
                setPadding(hubDp(4), hubDp(20), 0, hubDp(8))
            })
            return hubCard().also { content.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        }
        fun line(box: LinearLayout) {
            box.addView(View(this).apply { setBackgroundColor(0xff333333.toInt()) },
                LinearLayout.LayoutParams(-1, hubDp(1)))
        }
        fun toggle(box: LinearLayout, key: String, label: String, default: Boolean) {
            box.addView(Switch(this).apply {
                text = label
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 14f
                setTextColor(Color.WHITE)
                minHeight = hubDp(48)
                setPadding(0, hubDp(8), 0, hubDp(8))
                switchPadding = hubDp(12)
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Prefs.color(this@HubSettings), HUB_MUTED)
                )
                isChecked = prefs.getBoolean(key, default)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(key, checked).apply()
                    if (key == "enabled") scroll?.let(::reserveHubSpace)
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        fun slider(box: LinearLayout, key: String, label: String, range: IntRange, default: Int) {
            val value = prefs.getInt(key, default).coerceIn(range)
            val readout = hubLabel("$label  $value", 12f).apply { setPadding(0, hubDp(8), 0, 0) }
            box.addView(readout)
            box.addView(SeekBar(this).apply {
                contentDescription = label
                max = range.last - range.first
                progress = value - range.first
                minHeight = hubDp(44)
                progressTintList = accent
                thumbTintList = accent
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        val adjusted = progress + range.first
                        readout.text = "$label  $adjusted"
                        if (fromUser) prefs.edit().putInt(key, adjusted).apply()
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            })
        }

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(DotIconView(this, DotIconView.QUICK, Prefs.color(this)),
            LinearLayout.LayoutParams(hubDp(34), hubDp(34)).apply { marginEnd = hubDp(12) })
        header.addView(hubLabel("JOYOUS HUB", 19f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(hubButton(hubText("Volver", "Back")) { finish() })
        content.addView(header)

        val access = section(hubText("ESTADO Y PERMISOS", "STATUS AND PERMISSIONS"))
        toggle(access, "enabled", hubText("Activar Hub", "Enable Hub"), false)
        line(access)
        access.addView(hubButton(hubText("Superposición", "Display over apps") + if (overlayAllowed) "  ✓" else "  ›") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = hubDp(8) })
        access.addView(hubButton(hubText("Acceso a notificaciones", "Notification access") + if (listenerAllowed) "  ✓" else "  ›") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = hubDp(8) })
        if (!overlayAllowed || !listenerAllowed) {
            access.addView(hubLabel(hubText("Concede ambos permisos para mostrar el Hub sobre otras apps.",
                "Grant both permissions to show Hub over other apps."), 12f, HUB_MUTED).apply {
                setPadding(0, hubDp(8), 0, 0)
            })
        }

        val features = section(hubText("ACTIVIDAD", "ACTIVITY"))
        toggle(features, "music", hubText("Reproducción", "Now playing"), true)
        line(features)
        toggle(features, "battery", hubText("Conectar o desconectar el cargador", "Charger connected or disconnected"), true)
        line(features)
        toggle(features, "ringer", hubText("Cambios de modo de sonido", "Ringer mode changes"), true)
        line(features)
        toggle(features, "alerts", hubText("Avisos con la pantalla desbloqueada", "Alerts while unlocked"), false)

        val player = section(hubText("REPRODUCTOR", "PLAYER"))
        val playerStatus = hubLabel("", 12f, HUB_MUTED).apply {
            visibility = View.GONE
            setPadding(0, hubDp(8), 0, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        player.addView(hubButton(hubText("♫  Abrir reproductor", "♫  Open player")) {
            val message = when {
                !prefs.getBoolean("enabled", false) -> hubText("Activa el Hub.", "Enable Hub.")
                !overlayAllowed || !listenerAllowed -> hubText("Concede ambos permisos.", "Grant both permissions.")
                !prefs.getBoolean("music", true) -> hubText("Activa Reproducción.", "Enable Now playing.")
                JoyousHub.openActivePlayer() -> null
                else -> hubText("Reproduce una canción y vuelve a intentarlo.", "Play a track and try again.")
            }
            playerStatus.text = message.orEmpty()
            playerStatus.visibility = if (message == null) View.GONE else View.VISIBLE
        })
        player.addView(playerStatus)

        val layout = section(hubText("APARIENCIA", "APPEARANCE"))
        layout.addView(hubButton(
            if (expanded) hubText("Ocultar ajustes de diseño", "Hide layout settings")
            else hubText("Ajustes de diseño", "Layout settings")
        ) { expanded = !expanded; draw() })
        if (expanded) {
            slider(layout, "x", hubText("Desplazamiento horizontal", "Horizontal offset"), -150..150, 0)
            slider(layout, "y", hubText("Separación de la barra", "Gap below status bar"), 0..100, 0)
            slider(layout, "width", hubText("Anchura del panel", "Panel width"), 220..380, 320)
            slider(layout, "motion", hubText("Rebote", "Spring"), 0..100, 25)
            slider(layout, "font", hubText("Tamaño del texto", "Text size"), 12..22, 15)
            layout.addView(hubButton(hubText("Restablecer apariencia", "Reset appearance")) {
                prefs.edit().remove("x").remove("y").remove("width").remove("motion").remove("font").apply()
                draw()
            })
        }

        val background = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(DotMatrixView(this@HubSettings).apply { color = Prefs.color(this@HubSettings) },
                FrameLayout.LayoutParams(-1, -1))
        }
        val next = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
            reserveHubSpace(this)
        }
        background.addView(next, FrameLayout.LayoutParams(-1, -1))
        scroll = next
        setContentView(background)
        next.post { next.scrollTo(0, scrollY) }
    }
}
