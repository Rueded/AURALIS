package com.auralis.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * 进程级局域网传输协程作用域与前台保活服务：
 * - 解决传输方退出设置页/NearbyScreen 或锁屏后协程被取消、系统限流导致传输卡住的问题；
 * - 发送方（AuralisServer.FastFileResponse 上传）、接收方（downloadBatch 下载）和
 *   Google Nearby Connections 传输期间统一计数保活，全部结束后自动退出前台服务。
 */
object AuralisTransferRuntime {
    private const val TAG = "LanTransfer"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val activeSessions = AtomicInteger(0)
    @Volatile private var stopGraceJob: Job? = null

    data class LiveStatus(
        val activeCount: Int = 0,
        val label: String = "",
        val speedBps: Long = 0L,
        val fraction: Float = -1f
    )

    private val _status = MutableStateFlow(LiveStatus())
    val status: StateFlow<LiveStatus> = _status.asStateFlow()

    fun beginSession(context: Context, label: String) {
        val app = context.applicationContext
        stopGraceJob?.cancel()
        stopGraceJob = null
        val count = activeSessions.incrementAndGet()
        TransferLocks.acquire(app, 30 * 60 * 1000L)
        _status.value = _status.value.copy(activeCount = count, label = label.ifBlank { _status.value.label })
        try {
            val intent = Intent(app, LanTransferService::class.java).apply {
                action = LanTransferService.ACTION_START_OR_UPDATE
                putExtra(LanTransferService.EXTRA_LABEL, label)
            }
            ContextCompat.startForegroundService(app, intent)
        } catch (e: Exception) {
            // Android 12+ 后台启动前台服务若被系统限制，不阻断实际数据传输（仍有 TransferLocks 兜底）
            Log.w(TAG, "启动传输前台服务受限: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun updateProgress(label: String, fraction: Float = -1f, speedBps: Long = 0L) {
        val cur = activeSessions.get()
        if (cur <= 0) return
        _status.value = LiveStatus(activeCount = cur, label = label, speedBps = speedBps, fraction = fraction)
    }

    fun endSession(context: Context) {
        val app = context.applicationContext
        TransferLocks.release()
        val remaining = activeSessions.decrementAndGet().coerceAtLeast(0)
        if (remaining > 0) {
            _status.value = _status.value.copy(activeCount = remaining)
            return
        }
        _status.value = LiveStatus()
        stopGraceJob?.cancel()
        stopGraceJob = scope.launch {
            delay(1500)
            if (activeSessions.get() <= 0) {
                try {
                    app.stopService(Intent(app, LanTransferService::class.java))
                } catch (_: Exception) {}
            }
        }
    }

    fun isTransferActive(): Boolean = activeSessions.get() > 0
}

class LanTransferService : Service() {
    companion object {
        const val ACTION_START_OR_UPDATE = "com.auralis.app.LAN_TRANSFER_ACTIVE"
        const val EXTRA_LABEL = "extra_label"
        private const val CHANNEL_ID = "auralis_lan_transfer_channel"
        private const val NOTIFICATION_ID = 1042
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        val lang = LocalizationManager.readSavedLanguage(newBase)
        super.attachBaseContext(LocalizationManager.wrapContext(newBase, lang))
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.lan_transfer_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        collectorJob = uiScope.launch {
            var lastPushMs = 0L
            AuralisTransferRuntime.status.collect { st ->
                if (st.activeCount <= 0) return@collect
                val now = System.currentTimeMillis()
                if (now - lastPushMs < 350L) return@collect
                lastPushMs = now
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, buildNotification(st.label, st.fraction, st.speedBps))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!AuralisTransferRuntime.isTransferActive()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val st = AuralisTransferRuntime.status.value
        val label = intent?.getStringExtra(EXTRA_LABEL)?.takeIf { it.isNotBlank() }
            ?: st.label.ifBlank { getString(R.string.lan_transfer_notif_active) }
        val notif = buildNotification(label, st.fraction, st.speedBps)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(label: String, fraction: Float, speedBps: Long): Notification {
        val text = buildString {
            append(label.ifBlank { getString(R.string.lan_transfer_notif_active) })
            if (speedBps > 0L) {
                append(" · ")
                append(formatTransferBytes(speedBps))
                append("/s")
            }
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.lan_transfer_notif_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (fraction in 0f..1f) {
            builder.setProgress(100, (fraction * 100).toInt(), false)
        } else {
            builder.setProgress(100, 0, true)
        }
        return builder.build()
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
