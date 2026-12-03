package com.joyous.remap

import android.app.KeyguardManager
import android.app.Notification
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.Shader
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import java.text.NumberFormat

internal class JoyousHub(private val context: MediaListener) {
    companion object {
        private var connectedHub: JoyousHub? = null

        fun openActivePlayer(): Boolean = connectedHub?.openPlayer() == true
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.hubPrefs()
    private val windows = context.getSystemService(WindowManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val keyboard = context.getSystemService(InputMethodManager::class.java)
    private var root: View? = null
    private var signature: List<Any?>? = null
    private var closed = false
    private var expanded = false
    private var replying = false
    private var alert: StatusBarNotification? = null
    private var alertUntil = 0L
    private var notice: String? = null
    private var noticeUntil = 0L
    private var plugged: Boolean? = null
    private var lastPlaying: MediaSession.Token? = null
    private var lastPlayingAt = 0L

    private enum class Mode { PLAYER_CHIP, PLAYER, EVENT, ALERT_CHIP, ALERT }

    private fun now() = SystemClock.elapsedRealtime()
    private fun dp(value: Int) = context.hubDp(value)
    private fun tr(es: String, en: String) = context.hubText(es, en)
    private fun on(key: String, default: Boolean = true) = prefs.getBoolean(key, default)
    private fun unlocked() = power.isInteractive && !keyguard.isKeyguardLocked

    private fun canShow() = !closed && on("enabled", false) && unlocked() &&
        Settings.canDrawOverlays(context)

    private val tick = object : Runnable {
        override fun run() {
            if (closed) return
            refresh()
            handler.postDelayed(this, if (root == null) 1000 else 500)
        }
    }
    private val preferenceChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> reset()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> refresh()
                Intent.ACTION_BATTERY_CHANGED -> chargingChanged(intent)
                AudioManager.RINGER_MODE_CHANGED_ACTION -> if (on("ringer") && !isInitialStickyBroadcast) {
                    val text = when (intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)) {
                        AudioManager.RINGER_MODE_SILENT -> tr("Silencio", "Silent")
                        AudioManager.RINGER_MODE_VIBRATE -> tr("Vibración", "Vibrate")
                        AudioManager.RINGER_MODE_NORMAL -> tr("Sonido activado", "Sound on")
                        else -> return
                    }
                    showNotice(text)
                }
            }
        }
    }

    fun start() {
        context.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }, Context.RECEIVER_NOT_EXPORTED)
        prefs.registerOnSharedPreferenceChangeListener(preferenceChange)
        connectedHub = this
        handler.post(tick)
    }

    fun close() {
        closed = true
        if (connectedHub === this) connectedHub = null
        handler.removeCallbacksAndMessages(null)
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceChange)
        runCatching { context.unregisterReceiver(receiver) }
        reset()
    }

    fun posted(item: StatusBarNotification) {
        handler.post {
            val n = item.notification
            if (closed || !on("enabled", false) || !on("alerts", false) || !unlocked() ||
                expanded || item.packageName == context.packageName ||
                item.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0 ||
                n.category == Notification.CATEGORY_TRANSPORT ||
                n.visibility == Notification.VISIBILITY_SECRET) return@post
            if (alert?.key == item.key) return@post
            if (n.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() &&
                n.extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank()) return@post
            alert = item
            alertUntil = now() + 5000
            refresh()
        }
    }

    fun removed(key: String) {
        handler.post {
            if (alert?.key == key) {
                dismissAlert()
                refresh()
            }
        }
    }

    private fun chargingChanged(intent: Intent) {
        val connected = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val changed = plugged?.let { it != connected } == true
        plugged = connected
        if (!changed || !on("battery")) return
        if (!connected) {
            showNotice(tr("Cargador desconectado", "Charger disconnected"))
            return
        }
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val microamps = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val millivolts = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val text = buildList {
            val charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_CHARGING
            add(if (charging) tr("Cargando", "Charging") else tr("Cargador conectado", "Charger connected"))
            if (level in 0..scale) add("${level * 100 / scale}%")
            if (charging && microamps > 0 && millivolts > 0) {
                val watts = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
                    .format(microamps.toDouble() * millivolts / 1e9)
                add(tr("≈ $watts W en batería", "≈ $watts W at battery"))
            }
        }
        showNotice(text.joinToString(" · "))
    }

    private fun showNotice(text: String) {
        if (closed || !on("enabled", false) || !unlocked() || expanded) return
        notice = text
        noticeUntil = now() + 4000
        refresh()
    }

    private fun dismissAlert() {
        if (alert == null) return
        alert = null
        expanded = false
        replying = false
    }

    private fun reset() {
        alert = null
        notice = null
        expanded = false
        replying = false
        lastPlaying = null
        detach()
    }

    private fun detach() {
        root?.let { view ->
            if (view.hasFocus()) keyboard.hideSoftInputFromWindow(view.windowToken, 0)
            runCatching { windows.removeViewImmediate(view) }
        }
        root = null
        signature = null
    }

    private fun refresh() {
        try {
            render()
        } catch (e: RuntimeException) {
            android.util.Log.w("JoyousHub", "Could not render the overlay", e)
            reset()
        }
    }

    private fun openPlayer(): Boolean {
        if (!canShow() || replying || !on("music")) return false
        val title = MediaRemote.target(context)?.metadata?.description?.title
        if (title.isNullOrBlank()) return false
        dismissAlert()
        notice = null
        expanded = true
        refresh()
        return signature?.firstOrNull() == Mode.PLAYER
    }

    private fun render() {
        if (!canShow()) {
            reset()
            return
        }
        val time = now()
        if (!on("alerts", false) || (!replying && time >= alertUntil)) dismissAlert()
        if (time >= noticeUntil) notice = null

        val controller = if (on("music")) MediaRemote.target(context) else null
        val metadata = controller?.metadata
        val playback = controller?.playbackState
        val title = metadata?.description?.title?.toString()?.takeIf { it.isNotBlank() }
        val artist = metadata?.description?.subtitle?.toString().orEmpty()
        val playing = playback?.state == PlaybackState.STATE_PLAYING || playback?.state == PlaybackState.STATE_BUFFERING
        val token = controller?.sessionToken
        if (playing && token != null && title != null) {
            lastPlaying = token
            lastPlayingAt = time
        }
        val mediaAvailable = controller != null && title != null
        val canResume = token != null && token == lastPlaying && time - lastPlayingAt < 12_000L
        if (alert == null && !mediaAvailable) expanded = false
        val item = alert
        val mode = when {
            item != null -> if (expanded) Mode.ALERT else Mode.ALERT_CHIP
            expanded && mediaAvailable -> Mode.PLAYER
            notice != null -> Mode.EVENT
            mediaAvailable && (playing || canResume) -> Mode.PLAYER_CHIP
            else -> { detach(); return }
        }
        val metrics = windows.currentWindowMetrics
        val bounds = metrics.bounds
        val cutout = metrics.windowInsets.displayCutout
        val safe = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val margin = dp(8)
        val available = bounds.width() - safe.left - safe.right - 2 * margin
        if (available < dp(48)) { detach(); return }
        val panel = mode == Mode.PLAYER || mode == Mode.ALERT
        val width = minOf(available, dp(when {
            panel -> prefs.getInt("width", 320).coerceIn(220, 380)
            mode == Mode.PLAYER_CHIP -> 52
            else -> 232
        }))
        val cameraX = cutout?.boundingRectTop?.takeUnless { it.isEmpty }?.centerX()
        val x = ((cameraX ?: bounds.width() / 2) + dp(prefs.getInt("x", 0).coerceIn(-150, 150)) - width / 2)
            .coerceIn(safe.left + margin, bounds.width() - safe.right - width - margin)
        val top = maxOf(dp(28), safe.top, cutout?.safeInsetTop ?: 0)
        val maxHeight = bounds.height() - top - safe.bottom - 2 * margin
        if (maxHeight < dp(44)) { detach(); return }
        val gap = minOf(dp(prefs.getInt("y", 0).coerceIn(0, 100)), (maxHeight - dp(44)) / 3)
        val y = top + margin + gap
        val maxPanelHeight = maxHeight - gap
        val art = if (mode == Mode.PLAYER) metadata?.description?.iconBitmap else null
        val font = prefs.getInt("font", 15).coerceIn(12, 22).toFloat()
        val key = listOf(mode, replying, item?.key, notice.takeIf { mode == Mode.EVENT },
            token.takeIf { mode == Mode.PLAYER }, title.takeIf { mode == Mode.PLAYER },
            artist.takeIf { mode == Mode.PLAYER }, metadata?.description?.mediaId?.takeIf { mode == Mode.PLAYER },
            (art != null), playing.takeIf { mode == Mode.PLAYER || mode == Mode.PLAYER_CHIP },
            playback?.actions?.takeIf { mode == Mode.PLAYER }, metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)
                ?.takeIf { mode == Mode.PLAYER }, width, x, y, maxPanelHeight, font, Prefs.color(context), Lang.get(context))
        if (signature == key && root != null) {
            if (mode == Mode.PLAYER) updateSeek(root?.findViewWithTag("seek"), metadata, playback)
            return
        }

        val previousMode = signature?.firstOrNull()
        detach()
        val content = when (mode) {
            Mode.PLAYER_CHIP -> context.hubButton(if (playing) "♫" else "▶") {
                notice = null
                expanded = true
                refresh()
            }.apply {
                contentDescription = tr("Abrir controles de reproducción", "Open playback controls")
            }
            Mode.EVENT -> chip(notice.orEmpty(), font)
            Mode.ALERT_CHIP -> {
                val n = requireNotNull(item).notification
                val summary = n.extras.getCharSequence(Notification.EXTRA_TITLE)
                    ?: n.extras.getCharSequence(Notification.EXTRA_TEXT)
                    ?: tr("Notificación", "Notification")
                chip(summary, font).apply {
                    setOnClickListener {
                        expanded = true
                        alertUntil = now() + 30_000L
                        refresh()
                    }
                }
            }
            Mode.PLAYER -> player(requireNotNull(controller), metadata, playback, title.orEmpty(), artist, playing, font)
            Mode.ALERT -> alertCard(requireNotNull(item), font)
        }

        val view = if (panel) FrameLayout(context).apply {
            background = context.hubSurface()
            clipToOutline = true
            if (art != null) {
                addView(ImageView(context).apply {
                    setImageBitmap(art)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = .20f
                    setRenderEffect(RenderEffect.createBlurEffect(dp(22).toFloat(), dp(22).toFloat(), Shader.TileMode.CLAMP))
                }, FrameLayout.LayoutParams(-1, -1))
            }
            addView(object : ScrollView(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val limit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED)
                        maxPanelHeight else minOf(MeasureSpec.getSize(heightMeasureSpec), maxPanelHeight)
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
                }
            }.apply { addView(content); overScrollMode = View.OVER_SCROLL_NEVER }, FrameLayout.LayoutParams(-1, -2))
        } else content
        val params = WindowManager.LayoutParams(width, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                (if (replying) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.x = x
            this.y = y
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            setTitle("Joyous Hub")
        }
        windows.addView(view, params)
        root = view
        signature = key
        if (!replying && previousMode != mode && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            val motion = prefs.getInt("motion", 25).coerceIn(0, 100)
            view.alpha = 0f
            view.translationY = dp(5).toFloat()
            view.animate().alpha(1f).translationY(0f).setDuration(180)
                .setInterpolator(OvershootInterpolator(motion / 55f)).start()
        }
    }

    private fun chip(text: CharSequence, size: Float) = context.hubLabel(text, size.coerceAtMost(16f)).apply {
        background = context.hubSurface(18)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        minHeight = dp(44)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }

    private fun panelBody() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun player(controller: MediaController, metadata: MediaMetadata?, playback: PlaybackState?,
                       title: String, artist: String, playing: Boolean, font: Float): View {
        val body = panelBody()
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        metadata?.description?.iconBitmap?.let { art ->
            header.addView(ImageView(context).apply {
                background = context.hubSurface(9)
                clipToOutline = true
                setImageBitmap(art)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, LinearLayout.LayoutParams(dp(45), dp(45)).apply { marginEnd = dp(10) })
        }
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.hubLabel(title, font, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (artist.isNotBlank()) addView(context.hubLabel(artist, 12f, HUB_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        header.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(context.hubButton("×") { expanded = false; refresh() }.apply {
            contentDescription = tr("Cerrar reproductor", "Close player")
        }, LinearLayout.LayoutParams(dp(44), -2).apply { marginStart = dp(6) })
        body.addView(header)
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val actions = playback?.actions ?: 0L
        if (duration > 0L) {
            body.addView(SeekBar(context).apply {
                tag = "seek"
                contentDescription = tr("Posición de reproducción", "Playback position")
                max = 1000
                isEnabled = actions and PlaybackState.ACTION_SEEK_TO != 0L
                val accent = ColorStateList.valueOf(Prefs.color(context))
                progressTintList = accent
                thumbTintList = accent
                updateSeek(this, metadata, playback)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = Unit
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) {
                        runCatching { controller.transportControls.seekTo((duration * (bar.progress / 1000.0)).toLong()) }
                    }
                })
            }, LinearLayout.LayoutParams(-1, dp(40)))
        }
        val controls = LinearLayout(context).apply { gravity = Gravity.CENTER }
        fun control(symbol: String, label: String, mask: Long, action: MediaAct) {
            controls.addView(context.hubButton(symbol) {
                runCatching { MediaRemote.send(controller, action) }
                handler.postDelayed({ refresh() }, 120)
            }.apply {
                contentDescription = label
                isEnabled = actions and mask != 0L
                textSize = 17f
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
        }
        control("│◀", tr("Anterior", "Previous"), PlaybackState.ACTION_SKIP_TO_PREVIOUS, MediaAct.PREV)
        val toggle = PlaybackState.ACTION_PLAY_PAUSE or (if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY)
        control(if (playing) "Ⅱ" else "▶", if (playing) tr("Pausar", "Pause") else tr("Reproducir", "Play"),
            toggle, MediaAct.PLAY_PAUSE)
        control("▶│", tr("Siguiente", "Next"), PlaybackState.ACTION_SKIP_TO_NEXT, MediaAct.NEXT)
        body.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        return body
    }

    private fun updateSeek(seek: SeekBar?, metadata: MediaMetadata?, playback: PlaybackState?) {
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (seek == null || seek.isPressed || playback == null || duration <= 0L) return
        val elapsed = if (playback.state == PlaybackState.STATE_PLAYING && playback.lastPositionUpdateTime > 0)
            ((now() - playback.lastPositionUpdateTime).coerceAtLeast(0) * playback.playbackSpeed).toLong() else 0L
        seek.progress = (((playback.position + elapsed).toDouble() / duration) * 1000).toInt().coerceIn(0, 1000)
    }

    private fun alertCard(item: StatusBarNotification, font: Float): View {
        val n = item.notification
        val body = panelBody()
        n.extras.getCharSequence(Notification.EXTRA_TITLE)?.let {
            body.addView(context.hubLabel(it, font, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        }
        (n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.let {
            body.addView(context.hubLabel(it, font, HUB_MUTED).apply { maxLines = 5; ellipsize = TextUtils.TruncateAt.END })
        }
        val action = n.actions?.firstOrNull { candidate -> candidate.remoteInputs?.any { it.allowFreeFormInput } == true }
        val input = action?.remoteInputs?.firstOrNull { it.allowFreeFormInput }
        if (action != null && input != null) {
            if (!replying) body.addView(context.hubButton(tr("Responder", "Reply")) {
                replying = true
                refresh()
            }) else {
                val field = EditText(context).apply {
                    hint = tr("Escribe tu respuesta", "Type your reply")
                    setTextColor(Color.WHITE)
                    setHintTextColor(HUB_MUTED)
                    setSingleLine()
                    textSize = font
                }
                body.addView(field)
                field.requestFocus()
                field.postDelayed({ if (field.isAttachedToWindow && unlocked()) keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT) }, 150)
                body.addView(context.hubButton(tr("Enviar", "Send")) {
                    if (field.text.isBlank() || !unlocked()) return@hubButton
                    val fill = Intent()
                    RemoteInput.addResultsToIntent(arrayOf(input), fill, Bundle().apply {
                        putCharSequence(input.resultKey, field.text.toString())
                    })
                    runCatching { action.actionIntent.send(context, 0, fill) }.onSuccess {
                        dismissAlert()
                        refresh()
                    }.onFailure {
                        Toast.makeText(context, tr("No se pudo enviar", "Could not send"), Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
        body.addView(context.hubButton(tr("Cerrar", "Close")) {
            dismissAlert()
            refresh()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        return body
    }
}
