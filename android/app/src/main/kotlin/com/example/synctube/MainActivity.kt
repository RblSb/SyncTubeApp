package com.example.synctube

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private var playback: Intent? = null
    private val playing get() = playback?.getBooleanExtra("playing", false) == true
    private var serviceStarted = false
    private val handler = Handler(Looper.getMainLooper())
    private val stopPlayback = Runnable {
        stopService(Intent(this, PlaybackService::class.java))
        serviceStarted = false
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "synctube/playback")
        PlaybackService.onControl = { method, value -> channel.invokeMethod(method, value) }
        channel.setMethodCallHandler { call, result ->
            if (call.method == "updatePlayback") {
                val wasPlaying = playing
                playback = call.argument<String>("title")?.let { title ->
                    Intent(this, PlaybackService::class.java).apply {
                        putExtra("title", title)
                        putExtra("playing", call.argument<Boolean>("playing") == true)
                        putExtra("duration", call.argument<Number>("duration")?.toLong() ?: 0L)
                        putExtra("position", call.argument<Number>("position")?.toLong() ?: 0L)
                        putExtra("speed", call.argument<Number>("speed")?.toFloat() ?: 0f)
                        call.argument<Boolean>("leader")?.let { putExtra("leader", it) }
                    }
                }
                updateService(wasPlaying)
                result.success(null)
            } else {
                result.notImplemented()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (playing && !serviceStarted) updateService(false)
    }

    private fun updateService(wasPlaying: Boolean) {
        val intent = playback
        if (intent == null || playing) handler.removeCallbacks(stopPlayback)
        if (intent == null) {
            if (serviceStarted) stopPlayback.run()
            return
        }
        if (!serviceStarted && (!playing || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))) return
        try {
            if (serviceStarted) startService(intent) else ContextCompat.startForegroundService(this, intent)
            serviceStarted = true
        } catch (e: IllegalStateException) {
            // Android can move the activity to the background during startup. Retry on resume.
            serviceStarted = false
            Log.w("SyncTube", "Could not start playback service", e)
        }
        // Keep the service across short room pauses and player changes while the screen is off.
        if (wasPlaying && !playing && serviceStarted) handler.postDelayed(stopPlayback, 30_000)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        handler.removeCallbacks(stopPlayback)
        if (serviceStarted) stopPlayback.run()
        PlaybackService.onControl = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
