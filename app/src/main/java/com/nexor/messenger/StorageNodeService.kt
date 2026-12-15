package com.nexor.messenger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** User-started foreground service hosting this phone's local-network storage node. */
class StorageNodeService : Service() {
    @Volatile private var nodeServer: StorageNodeServer? = null
    @Volatile private var cpuWakeLock: PowerManager.WakeLock? = null
    private val runtime by lazy { StorageNodeRuntimeStore(applicationContext) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var coordinatorJob: Job? = null
    private var taskJob: Job? = null
    private val coordinatorTokenStore by lazy { StorageCoordinatorTokenStore(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android may recreate a sticky foreground service with a null Intent after process reclaim.
        // Resume only when the user had explicitly enabled storage contribution.
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                stopNode()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (nodeServer != null) return START_STICKY
                val contribution = StorageContributionStore(applicationContext).read()
                if (!contribution.enabled || contribution.gigabytes <= 0 || contribution.nodeId.isNullOrBlank()) {
                    runtime.set(false, message = "Сначала укажи объём и подтверди участие в хранилище.")
                    stopSelf()
                    return START_NOT_STICKY
                }
                try {
                    // Starting a foreground service can be rejected by Android/OEM policy.
                    // Keep this inside the guarded block so a denied start cannot crash the app.
                    startForeground(NOTIFICATION_ID, notification("Запуск узла Nexor…"))
                    val token = StorageNodeSecretStore(applicationContext).getOrCreateToken()
                    val server = StorageNodeServer(
                        applicationContext,
                        contribution.nodeId,
                        (contribution.gigabytes * 1024.0 * 1024.0 * 1024.0).toLong(),
                        token
                    )
                    server.start()
                    nodeServer = server
                    acquireCpuWakeLock()
                    runtime.set(true, message = "Локальный узел запущен. Экран можно выключить; узел продолжит работу, пока Android не ограничит службу. " + DeviceCompatibility.userGuidance(applicationContext))
                    startCoordinatorHeartbeat(contribution, server)
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification("Узел активен · экран можно выключить · порт " + StorageNodeServer.DEFAULT_PORT))
                } catch (error: Exception) {
                    nodeServer?.let { runCatching { it.close() } }
                    nodeServer = null
                    coordinatorJob?.cancel()
                    taskJob?.cancel()
                    releaseCpuWakeLock()
                    runtime.set(false, message = "Не удалось запустить узел: " + (error.message ?: "ошибка"))
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf()
                }
            }
        }
        // Keep the user-started foreground node eligible for system restart after process reclaim.
        // The partial wake lock keeps CPU work possible while the display is off.
        // Both mechanisms remain best-effort under Android/OEM power policies.
        return if (nodeServer != null) START_STICKY else START_NOT_STICKY
    }

    private fun acquireCpuWakeLock() {
        if (cpuWakeLock?.isHeld == true) return
        val powerManager = getSystemService(PowerManager::class.java)
        cpuWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Nexor:StorageNode"
        ).apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseCpuWakeLock() {
        val lock = cpuWakeLock
        cpuWakeLock = null
        if (lock?.isHeld == true) {
            runCatching { lock.release() }
        }
    }

    private fun startCoordinatorHeartbeat(contribution: StorageContribution, server: StorageNodeServer) {
        coordinatorJob?.cancel()
        coordinatorJob = serviceScope.launch {
            val config = FallbackRelayConfigStore(applicationContext).read()
            if (config == null) {
                runtime.set(true, message = "Локальный узел активен. HTTPS-координатор не настроен; общий пул пока недоступен.")
                return@launch
            }
            val coordinator = StorageCoordinatorClient(config)
            var token: String? = try {
                coordinatorTokenStore.read()
            } catch (error: Exception) {
                runtime.set(
                    true,
                    message = "Сохранённый токен координатора повреждён или недоступен. Узел не будет автоматически регистрироваться заново; требуется явное восстановление."
                )
                return@launch
            }
            taskJob?.cancel()
            taskJob = serviceScope.launch {
                while (isActive) {
                    val activeToken = coordinatorTokenStore.read()
                    if (activeToken != null) {
                        try {
                            val task = coordinator.claimTask(contribution.nodeId!!, activeToken)
                            if (task != null) {
                                try {
                                    val resultBytes = when (task.operation) {
                                        "put" -> {
                                            val encoded = task.dataBase64 ?: throw IllegalStateException("Нет данных блока.")
                                            val bytes = StorageNodeTaskPayloadDecoder.decodeChunk(encoded)
                                            server.storeChunk(task.chunkId, bytes)
                                            null
                                        }
                                        "get" -> server.readChunk(task.chunkId)
                                            ?: throw IllegalStateException("Блок отсутствует на этом узле.")
                                        "delete" -> {
                                            server.deleteChunk(task.chunkId)
                                            null
                                        }
                                        else -> throw IllegalStateException("Неизвестная операция узла.")
                                    }
                                    coordinator.completeTask(contribution.nodeId!!, activeToken, task, true, resultBytes)
                                } catch (_: Exception) {
                                    runCatching {
                                        coordinator.completeTask(contribution.nodeId!!, activeToken, task, false)
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            // A later poll retries after transient coordinator/network failures.
                        }
                    }
                    delay(5_000)
                }
            }
            while (isActive) {
                try {
                    if (token == null) {
                        val quotaBytes = (contribution.gigabytes * 1024.0 * 1024.0 * 1024.0).toLong()
                        token = coordinator.register(contribution.nodeId!!, quotaBytes).nodeToken
                        coordinatorTokenStore.save(token!!)
                    }
                    coordinator.heartbeat(
                        contribution.nodeId!!,
                        token!!,
                        server.storageUsedBytes(),
                        enabled = true
                    )
                    runtime.set(true, message = "Узел зарегистрирован в общем пуле Nexor. Сигнал онлайн обновлён.")
                } catch (error: Exception) {
                    runtime.set(true, message = "Локальный узел активен; координатор недоступен: ${error.message ?: "ошибка сети"}")
                }
                delay(30_000)
            }
        }
    }

    private fun stopNode() {
        coordinatorJob?.cancel()
        taskJob?.cancel()
        nodeServer?.let { runCatching { it.close() } }
        nodeServer = null
        releaseCpuWakeLock()
        runtime.set(false, message = "Узел остановлен. Координатор отметит его офлайн после окончания срока сигнала.")
    }

    override fun onDestroy() {
        val wasRunning = runtime.read().running
        nodeServer?.let { runCatching { it.close() } }
        nodeServer = null
        releaseCpuWakeLock()
        if (wasRunning) runtime.set(false, message = "Служба узла остановлена системой.")
        coordinatorJob?.cancel()
        taskJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Nexor storage node", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(message: String): Notification {
        val open = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Nexor · сервер хранения")
            .setContentText(message)
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "nexor_storage_node"
        private const val NOTIFICATION_ID = 39147
        private const val ACTION_START = "com.nexor.messenger.storage.START"
        private const val ACTION_STOP = "com.nexor.messenger.storage.STOP"

        fun start(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, StorageNodeService::class.java).setAction(ACTION_START)
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (_: Exception) {
                // Android 12+ and some OEM builds may reject a foreground-service
                // start when the app is not in an allowed launch state. This is
                // an optional feature: report the pause instead of crashing chat.
                runCatching {
                    StorageNodeRuntimeStore(appContext).set(
                        false,
                        message = "Android или прошивка устройства ограничила запуск фонового узла. Переписка остаётся доступна; открой приложение и попробуй запустить узел вручную."
                    )
                }
            }
        }

        fun stop(context: Context) {
            // stopService is allowed for stopping an existing service even when
            // Android restricts starting new background services.
            context.stopService(Intent(context, StorageNodeService::class.java))
        }
    }
}
