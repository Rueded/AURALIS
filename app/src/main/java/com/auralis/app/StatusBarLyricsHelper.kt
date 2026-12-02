package com.auralis.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * OEM Status Bar Lyrics broadcaster supporting Flyme / SuperLyric / standard Android ticker
 * broadcasts, gated cleanly behind `status_bar_lyrics_enabled` in Settings.
 */
object StatusBarLyricsHelper {
    const val KEY_ENABLED = "status_bar_lyrics_enabled"
    private const val CHANNEL_ID = "auralis_status_lyric"
    private const val NOTIF_ID = 49102
    private const val FLAG_ALWAYS_SHOW_TICKER = 0x01000000
    private const val FLAG_ONLY_UPDATE_TICKER = 0x02000000

    data class StatusSnapshot(
        val activeLine: String = "",
        val broadcastCount: Int = 0,
        val lastSentAtMs: Long = 0L,
        val isTest: Boolean = false
    )

    private val _statusFlow = MutableStateFlow(StatusSnapshot())
    val statusFlow: StateFlow<StatusSnapshot> = _statusFlow.asStateFlow()

    private var lastPublished = ""

    fun update(context: Context, lyric: String, isPlaying: Boolean) {
        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        if (!enabled || !isPlaying || lyric.isBlank()) {
            clear(context)
            return
        }
        val clean = lyric.trim()
        if (clean == lastPublished) return
        dispatchLyric(context, clean, isTest = false)
    }

    /**
     * Immediately sends a test lyric broadcast through all supported protocols
     * (SuperLyric, LyricGetter, Flyme Ticker) so the user can verify module/ROM reception.
     */
    fun sendTestBroadcast(context: Context, sampleLine: String = context.getString(R.string.status_bar_lyrics_test_sample)) {
        dispatchLyric(context, sampleLine.trim(), isTest = true)
    }

    private fun dispatchLyric(context: Context, clean: String, isTest: Boolean) {
        lastPublished = clean
        _statusFlow.value = StatusSnapshot(
            activeLine = clean,
            broadcastCount = _statusFlow.value.broadcastCount + 1,
            lastSentAtMs = System.currentTimeMillis(),
            isTest = isTest
        )

        // 1. Broadcast standard LyricGetter / SuperLyric intents for ColorOS / HyperOS / Xposed plugins
        runCatching {
            val superIntent = Intent("com.hchen.superlyric.LYRIC_SEND").apply {
                putExtra("lyric", clean)
                putExtra("package", context.packageName)
            }
            context.sendBroadcast(superIntent)
        }
        runCatching {
            val getterIntent = Intent("Lyric_Server").apply {
                putExtra("Lyric_Type", "app")
                putExtra("Lyric_Data", clean)
                putExtra("Lyric_PackName", context.packageName)
            }
            context.sendBroadcast(getterIntent)
        }

        // 2. Flyme / OEM Notification ticker fallback
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.status_bar_lyrics_channel),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setTicker(clean)
                .setContentTitle(clean)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .build().apply {
                    flags = flags or FLAG_ALWAYS_SHOW_TICKER or FLAG_ONLY_UPDATE_TICKER
                }
            nm.notify(NOTIF_ID, notif)
        }
    }

    fun clear(context: Context) {
        if (lastPublished.isEmpty()) return
        lastPublished = ""
        _statusFlow.value = _statusFlow.value.copy(activeLine = "", isTest = false)
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIF_ID)
        }
        runCatching {
            context.sendBroadcast(Intent("com.hchen.superlyric.LYRIC_STOP").apply {
                putExtra("package", context.packageName)
            })
        }
        runCatching {
            context.sendBroadcast(Intent("Lyric_Server").apply {
                putExtra("Lyric_Type", "app_stop")
                putExtra("Lyric_PackName", context.packageName)
            })
        }
    }
}
