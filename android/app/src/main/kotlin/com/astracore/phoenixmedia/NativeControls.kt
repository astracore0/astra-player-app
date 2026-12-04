package com.astracore.phoenixmedia

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import kotlin.math.abs

/**
 * Native player controls (plain Android Views) drawn over the video while the player is fullscreen.
 * Buttons, seekbar, gestures and the brightness / volume indicators all live here, so touches
 * never go through the WebView.
 *
 * Gestures: single tap shows/hides controls, double tap left/right = -10 s / +10 s,
 * drag horizontally = seek, drag vertically on the left half = brightness, on the right half = volume.
 * The indicator appears on the OPPOSITE side of the drag.
 */
@UnstableApi
class NativeControls(
    private val act: Activity,
    private val player: () -> ExoPlayer?,
    private val cb: Callbacks
) : FrameLayout(act) {

    interface Callbacks {
        fun prev()
        fun next()
        fun back()
        fun menu()
        fun fit(zoom: Boolean)
        fun title(done: (String) -> Unit)
    }

    private val orange = Color.parseColor("#FF7A1A")
    private val h = Handler(Looper.getMainLooper())
    private val dm = act.resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density).toInt()

    private val topBar = LinearLayout(act)
    private val center = LinearLayout(act)
    private val bottom = LinearLayout(act)
    private val titleTv = TextView(act)
    private val posTv = TextView(act)
    private val durTv = TextView(act)
    private val bar = DefaultTimeBar(act)
    private val playBtn: ImageButton
    private val lockBtn: ImageButton
    private val speedBtn = TextView(act)
    private val fitBtn: ImageButton
    private val seekToast = TextView(act)
    private val ind = LinearLayout(act)
    private val indIcon = ImageView(act)
    private val indFill = View(act)
    private val indTrack = FrameLayout(act)
    private val indTv = TextView(act)

    private var shown = true
    private var locked = false
    private var zoom = false
    private var scrubbing = false
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var speedIdx = 2

    private val tick = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 250) }
    }
    private val hide = Runnable { if (!scrubbing) setShown(false) }

    init {
        visibility = GONE
        // touch layer (below the controls)
        val touch = View(act)
        addView(touch, LayoutParams(-1, -1))
        setupGestures(touch)

        // top bar
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(dp(8), dp(8), dp(8), dp(24))
        topBar.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xCC000000.toInt(), 0))
        topBar.addView(icon(R.drawable.nc_back) { cb.back() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        titleTv.setTextColor(Color.WHITE); titleTv.textSize = 15f; titleTv.maxLines = 1
        titleTv.ellipsize = android.text.TextUtils.TruncateAt.END
        titleTv.setPadding(dp(6), 0, dp(6), 0)
        topBar.addView(titleTv, LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(icon(R.drawable.nc_more) { cb.menu() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        addView(topBar, LayoutParams(-1, -2, Gravity.TOP))

        // centre buttons
        center.orientation = LinearLayout.HORIZONTAL
        center.gravity = Gravity.CENTER
        center.addView(icon(R.drawable.nc_prev) { cb.prev() }, LinearLayout.LayoutParams(dp(52), dp(52)))
        center.addView(icon(R.drawable.nc_rew) { seekBy(-10_000) }, LinearLayout.LayoutParams(dp(52), dp(52)))
        playBtn = icon(R.drawable.nc_pause) { togglePlay() }
        val pl = LinearLayout.LayoutParams(dp(72), dp(72)); pl.setMargins(dp(16), 0, dp(16), 0)
        playBtn.setPadding(dp(14), dp(14), dp(14), dp(14))
        playBtn.background = GradientDrawable().also { it.shape = GradientDrawable.OVAL; it.setColor(0x99000000.toInt()); it.setStroke(dp(2), orange) }
        center.addView(playBtn, pl)
        center.addView(icon(R.drawable.nc_fwd) { seekBy(10_000) }, LinearLayout.LayoutParams(dp(52), dp(52)))
        center.addView(icon(R.drawable.nc_next) { cb.next() }, LinearLayout.LayoutParams(dp(52), dp(52)))
        addView(center, LayoutParams(-2, -2, Gravity.CENTER))

        // bottom: seekbar + row
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setPadding(dp(16), dp(24), dp(16), dp(8))
        bottom.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0))
        val times = LinearLayout(act); times.orientation = LinearLayout.HORIZONTAL; times.gravity = Gravity.CENTER_VERTICAL
        for (t in listOf(posTv, durTv)) { t.setTextColor(Color.WHITE); t.textSize = 12f; t.text = "0:00" }
        times.addView(posTv, LinearLayout.LayoutParams(-2, -2))
        bar.setPlayedColor(orange); bar.setScrubberColor(orange)
        bar.setBufferedColor(0x66FFFFFF); bar.setUnplayedColor(0x33FFFFFF)
        bar.addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(t: TimeBar, position: Long) { scrubbing = true; h.removeCallbacks(hide) }
            override fun onScrubMove(t: TimeBar, position: Long) { posTv.text = fmt(position) }
            override fun onScrubStop(t: TimeBar, position: Long, canceled: Boolean) {
                scrubbing = false
                if (!canceled) player()?.seekTo(position)
                poke()
            }
        })
        times.addView(bar, LinearLayout.LayoutParams(0, dp(36), 1f).also { it.setMargins(dp(8), 0, dp(8), 0) })
        times.addView(durTv, LinearLayout.LayoutParams(-2, -2))
        bottom.addView(times, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(act); row.orientation = LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER_VERTICAL
        lockBtn = icon(R.drawable.nc_lock) { setLocked(true) }
        row.addView(lockBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        speedBtn.text = "1x"; speedBtn.setTextColor(Color.WHITE); speedBtn.textSize = 14f; speedBtn.gravity = Gravity.CENTER
        speedBtn.setOnClickListener { cycleSpeed() }
        row.addView(speedBtn, LinearLayout.LayoutParams(dp(56), dp(44)))
        fitBtn = icon(R.drawable.nc_fit) { zoom = !zoom; cb.fit(zoom); poke() }
        row.addView(fitBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        bottom.addView(row, LinearLayout.LayoutParams(-1, -2))
        addView(bottom, LayoutParams(-1, -2, Gravity.BOTTOM))

        // seek toast
        seekToast.setTextColor(Color.WHITE); seekToast.textSize = 22f; seekToast.gravity = Gravity.CENTER
        seekToast.setPadding(dp(16), dp(8), dp(16), dp(8)); seekToast.visibility = GONE
        seekToast.background = GradientDrawable().also { it.cornerRadius = dp(12).toFloat(); it.setColor(0xAA000000.toInt()) }
        addView(seekToast, LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).also { it.topMargin = dp(70) })

        // brightness / volume indicator
        ind.orientation = LinearLayout.VERTICAL; ind.gravity = Gravity.CENTER_HORIZONTAL
        ind.setPadding(dp(10), dp(12), dp(10), dp(12)); ind.visibility = GONE
        ind.background = GradientDrawable().also { it.cornerRadius = dp(16).toFloat(); it.setColor(0xAA000000.toInt()) }
        indTv.setTextColor(Color.WHITE); indTv.textSize = 12f; indTv.gravity = Gravity.CENTER
        ind.addView(indTv, LinearLayout.LayoutParams(-2, -2))
        indTrack.background = GradientDrawable().also { it.cornerRadius = dp(3).toFloat(); it.setColor(0x44FFFFFF) }
        indFill.background = GradientDrawable().also { it.cornerRadius = dp(3).toFloat(); it.setColor(orange) }
        indTrack.addView(indFill, LayoutParams(-1, 0, Gravity.BOTTOM))
        ind.addView(indTrack, LinearLayout.LayoutParams(dp(6), dp(120)).also { it.setMargins(0, dp(8), 0, dp(8)) })
        ind.addView(indIcon, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(ind, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
    }

    private fun icon(res: Int, click: () -> Unit): ImageButton {
        val b = ImageButton(act)
        b.setImageResource(res)
        b.setBackgroundColor(Color.TRANSPARENT)
        b.scaleType = ImageView.ScaleType.CENTER_INSIDE
        b.setPadding(dp(10), dp(10), dp(10), dp(10))
        b.setOnClickListener { click(); poke() }
        return b
    }

    // ---------- show / hide ----------
    fun open() {
        visibility = VISIBLE
        locked = false
        setLocked(false)
        setShown(true)
        cb.title { titleTv.text = it }
        h.removeCallbacks(tick); h.post(tick)
    }

    fun close() {
        visibility = GONE
        h.removeCallbacks(tick); h.removeCallbacks(hide)
        ind.visibility = GONE; seekToast.visibility = GONE
    }

    /** Menu (web settings) is open: step aside so the web page gets touches. */
    fun suspend() { visibility = GONE; h.removeCallbacks(hide) }
    fun resumeFromMenu() { if (parent != null) { visibility = VISIBLE; setShown(true); cb.title { titleTv.text = it } } }

    private fun setShown(on: Boolean) {
        shown = on
        val v = if (on && !locked) VISIBLE else GONE
        topBar.visibility = v; center.visibility = v
        bottom.visibility = if (on) VISIBLE else GONE
        // when locked only the lock button row stays (so the user can unlock)
        for (i in 0 until bottom.childCount) bottom.getChildAt(i).visibility = if (locked && i == 0) GONE else VISIBLE
        lockBtn.visibility = VISIBLE
        h.removeCallbacks(hide)
        if (on && !locked) h.postDelayed(hide, 3500)
        if (on && locked) h.postDelayed(hide, 2500)
    }

    private fun poke() { if (shown) setShown(true) }

    private fun setLocked(l: Boolean) {
        locked = l
        lockBtn.setImageResource(if (l) R.drawable.nc_unlock else R.drawable.nc_lock)
        lockBtn.setOnClickListener { setLocked(!locked) }
        setShown(true)
    }

    // ---------- actions ----------
    private fun togglePlay() {
        val p = player() ?: return
        if (p.playbackState == Player.STATE_ENDED) { p.seekTo(0); p.playWhenReady = true } else p.playWhenReady = !p.playWhenReady
        refresh()
    }

    private fun seekBy(ms: Long) {
        val p = player() ?: return
        val d = if (p.duration == C.TIME_UNSET) Long.MAX_VALUE else p.duration
        p.seekTo((p.currentPosition + ms).coerceIn(0, d))
        flash(if (ms > 0) "+${ms / 1000}s" else "${ms / 1000}s")
    }

    private fun cycleSpeed() {
        speedIdx = (speedIdx + 1) % speeds.size
        player()?.playbackParameters = androidx.media3.common.PlaybackParameters(speeds[speedIdx])
        speedBtn.text = (if (speeds[speedIdx] % 1f == 0f) speeds[speedIdx].toInt().toString() else speeds[speedIdx].toString()) + "x"
        poke()
    }

    private fun flash(text: String) {
        seekToast.text = text; seekToast.visibility = VISIBLE
        h.removeCallbacks(hideToast); h.postDelayed(hideToast, 700)
    }
    private val hideToast = Runnable { seekToast.visibility = GONE }
    private val hideInd = Runnable { ind.visibility = GONE }

    private fun refresh() {
        val p = player() ?: return
        playBtn.setImageResource(if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) R.drawable.nc_pause else R.drawable.nc_play)
        if (scrubbing) return
        val d = if (p.duration == C.TIME_UNSET) 0L else p.duration
        bar.setDuration(d)
        bar.setPosition(p.currentPosition)
        bar.setBufferedPosition(p.bufferedPosition)
        posTv.text = fmt(p.currentPosition)
        durTv.text = fmt(d)
    }

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val hh = s / 3600; val mm = (s % 3600) / 60; val ss = s % 60
        return if (hh > 0) String.format("%d:%02d:%02d", hh, mm, ss) else String.format("%d:%02d", mm, ss)
    }

    // ---------- gestures ----------
    private fun setupGestures(v: View) {
        val slop = ViewConfiguration.get(act).scaledTouchSlop
        val am = act.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        var downX = 0f; var downY = 0f
        var mode = 0 // 0 none, 1 seek, 2 brightness, 3 volume
        var startPos = 0L; var startBright = 0f; var startVol = 0f
        var lastTapT = 0L; var lastTapX = 0f
        var pendingTap: Runnable? = null
        var target = 0L

        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y; mode = 0
                    startPos = player()?.currentPosition ?: 0
                    startBright = currentBrightness()
                    startVol = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (locked) return@setOnTouchListener true
                    val dx = e.x - downX; val dy = e.y - downY
                    if (mode == 0 && (abs(dx) > slop * 2 || abs(dy) > slop * 2)) {
                        mode = if (abs(dx) > abs(dy)) 1 else if (downX < view.width / 2f) 2 else 3
                        pendingTap?.let { h.removeCallbacks(it) }
                    }
                    when (mode) {
                        1 -> {
                            val p = player() ?: return@setOnTouchListener true
                            val d = if (p.duration == C.TIME_UNSET) 0L else p.duration
                            target = (startPos + (dx / view.width * 120_000f).toLong()).coerceIn(0, d)
                            val diff = (target - startPos) / 1000
                            flash(fmt(target) + "  (" + (if (diff >= 0) "+" else "") + diff + "s)")
                        }
                        2 -> {
                            val f = (startBright - dy / (view.height * 0.8f)).coerceIn(0.01f, 1f)
                            setBrightness(f); showInd(true, f)
                        }
                        3 -> {
                            val f = (startVol - dy / (view.height * 0.8f)).coerceIn(0f, 1f)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(f * am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
                            showInd(false, f)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (mode == 1) { player()?.seekTo(target); h.removeCallbacks(hideToast); h.postDelayed(hideToast, 500) }
                    else if (mode == 0 && abs(e.x - downX) < slop * 2 && abs(e.y - downY) < slop * 2) {
                        val now = System.currentTimeMillis()
                        if (!locked && now - lastTapT < 280 && abs(e.x - lastTapX) < dp(80)) {
                            pendingTap?.let { h.removeCallbacks(it) }
                            seekBy(if (e.x < view.width / 2f) -10_000 else 10_000)
                            lastTapT = 0
                        } else {
                            lastTapT = now; lastTapX = e.x
                            val r = Runnable { setShown(!shown) }
                            pendingTap = r
                            h.postDelayed(r, 280)
                        }
                    }
                    mode = 0
                    true
                }
                else -> true
            }
        }
    }

    /** Indicator on the opposite side of the finger: brightness (left drag) → right edge, volume (right drag) → left edge. */
    private fun showInd(brightness: Boolean, f: Float) {
        indIcon.setImageResource(if (brightness) R.drawable.nc_bright else R.drawable.nc_vol)
        indTv.text = "${Math.round(f * 100)}%"
        val lp = ind.layoutParams as LayoutParams
        lp.gravity = Gravity.CENTER_VERTICAL or (if (brightness) Gravity.END else Gravity.START)
        lp.marginStart = dp(24); lp.marginEnd = dp(24)
        ind.layoutParams = lp
        val fl = indFill.layoutParams; fl.height = (dp(120) * f).toInt(); indFill.layoutParams = fl
        ind.visibility = VISIBLE
        h.removeCallbacks(hideInd); h.postDelayed(hideInd, 900)
    }

    private fun currentBrightness(): Float {
        val b = act.window.attributes.screenBrightness
        if (b >= 0) return b
        return try { Settings.System.getInt(act.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f } catch (e: Exception) { 0.5f }
    }

    private fun setBrightness(f: Float) {
        val lp = act.window.attributes
        lp.screenBrightness = f
        act.window.attributes = lp
    }
}
