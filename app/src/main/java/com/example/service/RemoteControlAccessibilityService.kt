package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.example.data.CommandType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

class RemoteControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
        Log.i(TAG, "RemoteControlAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Least-privilege: we do not inspect or read window text/content.
    }

    override fun onInterrupt() {
        Log.w(TAG, "RemoteControlAccessibilityService interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        instanceRef = null
        _isConnected.value = false
        Log.i(TAG, "RemoteControlAccessibilityService destroyed")
    }

    private fun getScreenDimensions(): Pair<Float, Float> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().toFloat().coerceAtLeast(1f) to bounds.height().toFloat().coerceAtLeast(1f)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels.toFloat().coerceAtLeast(1f) to metrics.heightPixels.toFloat().coerceAtLeast(1f)
        }
    }

    fun performNormalizedTap(normX: Float, normY: Float, durationMs: Long = 80L): Boolean {
        val (w, h) = getScreenDimensions()
        val px = (normX.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
        val py = (normY.coerceIn(0f, 1f) * h).coerceIn(1f, h - 1f)

        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 2000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, null, null)
        _lastGestureSummary.value = "TAP (${(normX * 100).toInt()}%, ${(normY * 100).toInt()}%)"
        return ok
    }

    fun performNormalizedSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 280L
    ): Boolean {
        val (w, h) = getScreenDimensions()
        val sx = (startX.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
        val sy = (startY.coerceIn(0f, 1f) * h).coerceIn(1f, h - 1f)
        val ex = (endX.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
        val ey = (endY.coerceIn(0f, 1f) * h).coerceIn(1f, h - 1f)

        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(80L, 2500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, null, null)
        _lastGestureSummary.value = "SWIPE (${(startX * 100).toInt()}%,${(startY * 100).toInt()}% -> ${(endX * 100).toInt()}%,${(endY * 100).toInt()}%)"
        return ok
    }

    fun executeRemoteAction(
        type: CommandType,
        x: Float = 0f,
        y: Float = 0f,
        endX: Float = 0f,
        endY: Float = 0f,
        durationMs: Long = 100L
    ): Boolean {
        return when (type) {
            CommandType.TAP -> performNormalizedTap(x, y, durationMs.coerceIn(50L, 180L))
            CommandType.LONG_PRESS -> {
                val ok = performNormalizedTap(x, y, durationMs.coerceIn(550L, 1200L))
                _lastGestureSummary.value = "LONG PRESS (${(x * 100).toInt()}%, ${(y * 100).toInt()}%)"
                ok
            }
            CommandType.SWIPE -> performNormalizedSwipe(x, y, endX, endY, durationMs.coerceIn(120L, 1500L))
            CommandType.BACK -> {
                _lastGestureSummary.value = "SYSTEM BACK"
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            CommandType.HOME -> {
                _lastGestureSummary.value = "SYSTEM HOME"
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            CommandType.RECENTS -> {
                _lastGestureSummary.value = "SYSTEM RECENTS"
                performGlobalAction(GLOBAL_ACTION_RECENTS)
            }
            CommandType.SWITCH_SOURCE, CommandType.TOGGLE_AUDIO -> false
        }
    }

    companion object {
        private const val TAG = "RemoteAccessibility"
        private var instanceRef: WeakReference<RemoteControlAccessibilityService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _lastGestureSummary = MutableStateFlow<String?>(null)
        val lastGestureSummary: StateFlow<String?> = _lastGestureSummary.asStateFlow()

        fun current(): RemoteControlAccessibilityService? = instanceRef?.get()

        fun isEnabledInSettings(context: Context): Boolean {
            if (_isConnected.value && current() != null) return true
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = "${context.packageName}/${RemoteControlAccessibilityService::class.java.name}"
            val shortExpected = "${context.packageName}/.service.RemoteControlAccessibilityService"
            return enabledServices.contains(expected) || enabledServices.contains(shortExpected)
        }
    }
}
