package com.cleo.cleos

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import com.cleo.cleos.ai.CallPhase
import com.cleo.cleos.ui.common.avatarLetter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A call with a TA made small: nothing but their round picture, under the app's own liquid
 * glass, floating over whatever else is on the screen. A tap brings the call page back;
 * dragging moves it; a long press ends the call. The call itself goes on as before
 * (CallService keeps the microphone up); this only changes where it is seen from.
 *
 * The glass is the real one ([liquidGlass]), laid over the picture as a backdrop — not a
 * second drawing of it — so it refracts, disperses and lights up under a finger exactly as
 * every other piece of glass in the app does.
 *
 * A plain started service, not a foreground one: KeepAliveService already holds the process
 * up, so this one needs no notification of its own. It is started while the app is in front
 * (the person tapped 缩小), which is when the phone lets a service start.
 *
 * The window is of the overlay kind, which the person has to allow once in the system
 * settings (显示在其他应用上层). Without it the call stays on its page.
 */
class CallBubbleService : Service() {
    private val container get() = (application as CleosApp).container
    private val windows get() = getSystemService(WindowManager::class.java)
    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private var bubble: BubbleHost? = null
    private var watching: Job? = null

    /** What the bubble shows; changed from the call's flows, read by Compose. */
    private val shown = mutableStateOf(BubbleState())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (bubble == null) show()
        return START_NOT_STICKY
    }

    private fun show() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val wm = windows ?: run { stopSelf(); return }
        val density = resources.displayMetrics.density
        val side = (BUBBLE_DP * density).roundToInt()
        // Keep the bubble fully on screen even after a rotation or a different-sized device.
        val maxX = (resources.displayMetrics.widthPixels - side).coerceAtLeast(0)
        val maxY = (resources.displayMetrics.heightPixels - side).coerceAtLeast(0)
        val defaultX = maxX - (10 * density).roundToInt()
        val defaultY = (84 * density).roundToInt().coerceAtMost(maxY)
        val params = WindowManager.LayoutParams(
            side, side,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Restore where the person last left it; top right and clear of the status bar first.
            x = prefs.getInt(KEY_X, defaultX).coerceIn(0, maxX)
            y = prefs.getInt(KEY_Y, defaultY).coerceIn(0, maxY)
        }
        val host = BubbleHost(this)
        host.onDrag = { dx, dy ->
            params.x = (params.x + dx).roundToInt().coerceIn(0, maxX)
            params.y = (params.y + dy).roundToInt().coerceIn(0, maxY)
            try { wm.updateViewLayout(host, params) } catch (_: Exception) { }
        }
        // Persist only when the finger lifts, not on every move frame.
        host.onDrop = {
            prefs.edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
        }
        // A long press ends the call; the state flow then tears the bubble down.
        host.onHangUp = { container.calls.hangUp() }
        host.onExpand = ::expand
        host.setContent { BubbleContent(host, shown.value) }
        try { wm.addView(host, params) } catch (_: Exception) { stopSelf(); return }
        bubble = host

        watching = container.appScope.launch {
            launch {
                container.calls.level.collect { loud ->
                    withContext(Dispatchers.Main) { shown.value = shown.value.copy(level = loud) }
                }
            }
            // Up for exactly as long as this call is the one made small: the call ends, or the
            // person comes back to it from its notification, and the bubble goes.
            combine(container.calls.state, container.minimizedCall) { st, small -> st to small }.collect { (st, small) ->
                val keep = st != null && st.phase != CallPhase.Ended && small == st.session
                if (!keep) {
                    withContext(Dispatchers.Main) { done() }
                    return@collect
                }
                val letter = st.avatarEmoji?.takeIf { it.isNotBlank() } ?: avatarLetter(st.name, "TA")
                val picture = withContext(Dispatchers.IO) { picture(st.avatar) }
                withContext(Dispatchers.Main) {
                    shown.value = BubbleState(
                        picture = picture,
                        letter = letter,
                        ringing = st.phase == CallPhase.Ringing,
                        speaking = st.phase == CallPhase.Speaking,
                        level = shown.value.level,
                    )
                }
            }
        }
    }

    /** The page comes back on top of whatever is there; MainActivity follows the intent to it. */
    private fun expand() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(Notifier.EXTRA_CALL, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        done()
    }

    private fun done() {
        watching?.cancel()
        watching = null
        bubble?.let { v -> runCatching { windows?.removeView(v) } }
        bubble = null
        container.minimizedCall.value = null
        stopSelf()
    }

    /** The TA's picture as a square, from a file name inside the image store; null without one. */
    private fun picture(name: String?): Bitmap? {
        val file = name?.let(container.images::file)?.takeIf { it.exists() } ?: return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= AVATAR_PX) sample *= 2
            val full = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val side = min(full.width, full.height)
            Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
        }.getOrNull()
    }

    override fun onDestroy() {
        watching?.cancel()
        watching = null
        bubble?.let { v -> runCatching { windows?.removeView(v) } }
        bubble = null
        super.onDestroy()
    }

    companion object {
        /**
         * 80dp: the glass itself is 64dp (12dp of padding a side), and the rest is room for
         * the voice rings, which reach past the glass and would otherwise be clipped.
         */
        private const val BUBBLE_DP = 88f
        private const val AVATAR_PX = 128
        private const val PREFS = "call_bubble"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"

        /**
         * The call page is leaving and the person asked for it small ([AppContainer.minimizeCall]
         * was just set). Called while the app is in front; without the overlay permission the
         * service stops at once and nothing is shown.
         */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, CallBubbleService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
