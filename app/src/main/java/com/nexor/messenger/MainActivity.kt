package com.nexor.messenger

import android.os.Bundle
import android.media.MediaRecorder
import android.graphics.BitmapFactory
import android.net.Uri
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID
import java.security.MessageDigest
import java.security.SecureRandom

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNexorNotificationChannel(applicationContext)
        val store = LocalProfileStore(applicationContext)
        migrateLegacyProfile(store)
        val result = store.read()
        val profile = (result as? ProfileReadResult.Loaded)?.profile
        val unreadable = result is ProfileReadResult.Unreadable

        val incomingInviteId = intent?.data?.takeIf { it.scheme == "nexter" && it.host == "invite" }?.getQueryParameter("from").orEmpty()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = androidx.compose.ui.graphics.Color(0xFF75E0C1),
                background = androidx.compose.ui.graphics.Color(0xFF101416),
                surface = androidx.compose.ui.graphics.Color(0xFF1A2225)
            )) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    NexorApp(
                        initialProfile = profile,
                        profileUnreadable = unreadable,
                        initialInviteId = incomingInviteId,
                        onSaveProfile = store::save,
                        onResetProfile = store::clear,
                        adminStore = AdminCredentialStore(applicationContext),
                        moderatorStore = ModeratorCredentialStore(applicationContext),
                        trustedContactStore = TrustedContactStore(applicationContext)
                    )
                }
            }
        }
    }

    private fun migrateLegacyProfile(store: LocalProfileStore) {
        if (store.read() !is ProfileReadResult.Empty) return
        val old = getSharedPreferences("nexor_profile", MODE_PRIVATE)
        val nickname = old.getString("nickname", null)?.trim().orEmpty()
        val userId = old.getString("user_id", null).orEmpty()
        if (ProfileRules.isValidNickname(nickname) && userId.isNotBlank()) {
            try {
                store.save(UserProfile(nickname, userId))
                if (store.read() is ProfileReadResult.Loaded) old.edit().clear().apply()
            } catch (_: Exception) {
                // Keep the legacy profile if migration fails.
            }
        }
    }
}

@Composable
private fun NexorApp(
    initialProfile: UserProfile?,
    profileUnreadable: Boolean,
    initialInviteId: String,
    onSaveProfile: (UserProfile) -> Unit,
    onResetProfile: () -> Unit,
    adminStore: AdminCredentialStore,
    moderatorStore: ModeratorCredentialStore,
    trustedContactStore: TrustedContactStore
) {
    var nickname by remember { mutableStateOf(initialProfile?.nickname.orEmpty()) }
    var userId by remember { mutableStateOf(initialProfile?.userId.orEmpty()) }
    var nicknameInput by remember { mutableStateOf("") }

    if (userId.isBlank() || nickname.isBlank()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("NEXOR", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text("Твой мессенджер.", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Создай профиль Nexor. Номер телефона можно добавить по желанию или пропустить.")
            if (profileUnreadable) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Не удалось расшифровать сохранённый профиль. Создание нового профиля заменит старую запись.",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = nicknameInput,
                onValueChange = { nicknameInput = it.take(24) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Никнейм") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None)
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    val clean = nicknameInput.trim()
                    if (ProfileRules.isValidNickname(clean)) {
                        val profile = UserProfile(
                            clean,
                            UUID.randomUUID().toString().replace("-", "").take(12).uppercase(),
                            null
                        )
                        onSaveProfile(profile)
                        nickname = profile.nickname
                        userId = profile.userId
                    }
                },
                enabled = ProfileRules.isValidNickname(nicknameInput.trim()),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Создать профиль") }
            Spacer(Modifier.height(12.dp))
            Text(
                "Профиль шифруется на устройстве. Он пока не зарегистрирован на сервере.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                fontSize = 12.sp
            )
        }
    } else {
        HomeScreen(
            nickname = nickname,
            userId = userId,
            initialPhoneNumber = initialProfile?.phoneNumber.orEmpty(),
            onSavePhoneNumber = { phone -> onSaveProfile(UserProfile(nickname, userId, phone)) },
            adminStore = adminStore,
            moderatorStore = moderatorStore,
            trustedContactStore = trustedContactStore,
            initialInviteId = initialInviteId,
            onReset = {
                onResetProfile()
                nickname = ""
                userId = ""
                nicknameInput = ""
            }
        )
    }
}

@Composable
private fun HomeScreen(
    nickname: String,
    userId: String,
    initialPhoneNumber: String,
    onSavePhoneNumber: (String?) -> Unit,
    adminStore: AdminCredentialStore,
    moderatorStore: ModeratorCredentialStore,
    trustedContactStore: TrustedContactStore,
    initialInviteId: String,
    onReset: () -> Unit
) {
    val appContext = LocalContext.current.applicationContext
    var selectedTab by remember { mutableIntStateOf(0) }
    var contactIdInput by remember { mutableStateOf(initialInviteId) }
    var contactLookupMessage by remember { mutableStateOf(if (initialInviteId.isNotBlank()) "Приглашение получено от Nexter ID: $initialInviteId" else "") }
    var avatarUri by remember { mutableStateOf("") }
    var adminDialog by remember { mutableStateOf(false) }
    var adminPassword by remember { mutableStateOf("") }
    var adminConfirmPassword by remember { mutableStateOf("") }
    var adminConfigured by remember { mutableStateOf(adminStore.isConfigured()) }
    var adminError by remember { mutableStateOf("") }
    var adminUnlocked by remember { mutableStateOf(false) }
    var moderatorDialog by remember { mutableStateOf(false) }
    var moderatorSetupDialog by remember { mutableStateOf(false) }
    var moderatorPasswordChange by remember { mutableStateOf(false) }
    var moderatorPassword by remember { mutableStateOf("") }
    var moderatorConfirmPassword by remember { mutableStateOf("") }
    var moderatorConfigured by remember { mutableStateOf(moderatorStore.isConfigured()) }
    var moderatorUnlocked by remember { mutableStateOf(false) }
    var moderatorError by remember { mutableStateOf("") }
    val contributionStore = remember(appContext) { StorageContributionStore(appContext) }
    val savedContribution = remember(appContext) { contributionStore.read() }
    val nodeRuntimeStore = remember(appContext) { StorageNodeRuntimeStore(appContext) }
    val nodeSecretStore = remember(appContext) { StorageNodeSecretStore(appContext) }
    val initialNodeRuntime = remember(appContext) { nodeRuntimeStore.read() }
    var nodeKey by remember { mutableStateOf("") }
    var nodeKeyVisible by remember { mutableStateOf(false) }
    var nodeRunning by remember { mutableStateOf(initialNodeRuntime.running) }
    var nodeEndpoint by remember { mutableStateOf(initialNodeRuntime.endpoint) }
    var nodeRuntimeMessage by remember { mutableStateOf(initialNodeRuntime.message) }
    var contributionGb by remember { mutableStateOf(if (savedContribution.gigabytes > 0.0) savedContribution.gigabytes.toString() else "1.0") }
    var contributionEnabled by remember { mutableStateOf(savedContribution.enabled) }
    var contributionRole by remember { mutableStateOf(savedContribution.role) }
    var storageConsentDialog by remember { mutableStateOf(false) }
    var contributionNodeId by remember { mutableStateOf(savedContribution.nodeId.orEmpty()) }
    var contributionStatus by remember { mutableStateOf(
        if (savedContribution.enabled && initialNodeRuntime.running) "Сервер Nexor запущен на этом устройстве."
        else if (savedContribution.enabled) "Пожертвование сохранено; сервер пока не запущен."
        else "Память не предоставляется."
    ) }
    var safetyDraft by remember { mutableStateOf("") }
    var safetyReport by remember { mutableStateOf<List<String>?>(null) }
    var transparencyExpanded by remember { mutableStateOf(false) }
    var licensesExpanded by remember { mutableStateOf(false) }
    var vodozemacRuntimeStatus by remember { mutableStateOf("Нативный модуль ещё не проверен на устройстве.") }
    var contactBundleDraft by remember { mutableStateOf("") }
    var contactFingerprintInput by remember { mutableStateOf("") }
    var contactCandidate by remember { mutableStateOf<ContactIdentityBundle?>(null) }
    var contactTrustMessage by remember { mutableStateOf("") }
    var pendingKeyChange by remember { mutableStateOf<ContactIdentityBundle?>(null) }
    var trustedContacts by remember { mutableStateOf<List<ContactIdentityBundle>>(emptyList()) }
    var localIdentityBundleJson by remember { mutableStateOf("") }
    var localIdentityStatus by remember { mutableStateOf("") }
    var directoryStatus by remember { mutableStateOf("") }
    var localPeerDescription by remember { mutableStateOf("") }
    var remotePeerDescription by remember { mutableStateOf("") }
    var initiator by remember { mutableStateOf(true) }
    var p2pStatus by remember { mutableStateOf("Не подключено") }
    var p2pError by remember { mutableStateOf("") }
    var p2pCreating by remember { mutableStateOf(false) }
    var chatDraft by remember { mutableStateOf("") }
    var sendWarningText by remember { mutableStateOf<String?>(null) }
    var sendWarningReasons by remember { mutableStateOf<List<String>>(emptyList()) }
    var chatLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeConversationId by remember { mutableStateOf("") }
    var p2pSession by remember { mutableStateOf<P2PMessageSession?>(null) }
    var dhtSignalChannel by remember { mutableStateOf<DhtSignalingChannel?>(null) }
    var dhtSignalApplied by remember { mutableStateOf(false) }
    var notificationStatus by remember { mutableStateOf("") }
    var attachmentToSave by remember { mutableStateOf<ChatAttachment?>(null) }
    var receivedFileToSave by remember { mutableStateOf<File?>(null) }
    var fileTransferProgress by remember { mutableStateOf<String?>(null) }
    var audioCallStatus by remember { mutableStateOf("Аудиозвонок не активен.") }
    var audioPrepared by remember { mutableStateOf(false) }
    var pendingAudioCall by remember { mutableStateOf(false) }
    var videoPrepared by remember { mutableStateOf(false) }
    var videoCameraEnabled by remember { mutableStateOf(true) }
    var remoteVideoReady by remember { mutableStateOf(false) }
    var mediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var mediaRecordingFile by remember { mutableStateOf<File?>(null) }
    var mediaRecordingKind by remember { mutableStateOf<String?>(null) }
    var mediaRecordingStatus by remember { mutableStateOf("") }
    var mediaSending by remember { mutableStateOf(false) }
    var pendingMediaKind by remember { mutableStateOf<String?>(null) }
    var videoCallStatus by remember { mutableStateOf("Видеозвонок не активен.") }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val fileTransferReceiver = remember(appContext) { P2PFileTransferReceiver(File(appContext.filesDir, "received_files")) }
    val fallbackRelayConfigStore = remember(appContext) { FallbackRelayConfigStore(appContext) }
    val savedFallbackRelayConfig = remember(appContext) { fallbackRelayConfigStore.read() }
    var fallbackRelayBaseUrl by remember { mutableStateOf(savedFallbackRelayConfig?.baseUrl.orEmpty()) }
    var fallbackRelayToken by remember { mutableStateOf(savedFallbackRelayConfig?.bearerToken.orEmpty()) }
    var fallbackRelayStatus by remember { mutableStateOf(if (savedFallbackRelayConfig != null) "Настройки сохранены в зашифрованном виде на этом устройстве." else "Резервная доставка не настроена.") }
    var storagePoolStats by remember { mutableStateOf<StorageCoordinatorStats?>(null) }
    var storagePoolNodes by remember { mutableStateOf<List<StorageCoordinatorNode>>(emptyList()) }
    var storagePoolStatsStatus by remember { mutableStateOf("Статистика ещё не загружена.") }
    var serverMetrics by remember { mutableStateOf<StorageServerMetrics?>(null) }
    var serverMetricsStatus by remember { mutableStateOf("Мониторинг сервера ещё не загружен.") }
    val turnConfigStore = remember(appContext) { TurnServerConfigStore(appContext) }
    val savedTurnConfig = remember(appContext) { turnConfigStore.read() }
    var turnUrl by remember { mutableStateOf(savedTurnConfig?.url.orEmpty()) }
    var turnUsername by remember { mutableStateOf(savedTurnConfig?.username.orEmpty()) }
    var turnCredential by remember { mutableStateOf(savedTurnConfig?.credential.orEmpty()) }
    var turnStatus by remember { mutableStateOf(if (savedTurnConfig != null) "TURN-настройки сохранены, но строгий режим их не использует." else "В строгом режиме STUN и TURN не используются.") }
    val dhtDiscovery = remember(appContext) { DhtPeerDiscovery(appContext) }
    var dhtStatus by remember { mutableStateOf("DHT отключена: прямое соединение без серверов.") }
    var dhtSearchStatus by remember { mutableStateOf("") }
    var dhtSearchResults by remember { mutableStateOf<List<DhtPeerDiscovery.PeerResult>>(emptyList()) }
    LaunchedEffect(userId) {
        dhtStatus = "DHT-сигнализация запустится при подключении к контакту."
    }
    DisposableEffect(dhtDiscovery) {
        onDispose {
            Thread({ dhtDiscovery.close() }, "Nexor-DHT-stop").start()
        }
    }
    LaunchedEffect(p2pSession, dhtSignalChannel) {
        val session = p2pSession ?: return@LaunchedEffect
        val signalChannel = dhtSignalChannel ?: return@LaunchedEffect
        while (true) {
            try {
                val remoteDescription = withContext(Dispatchers.IO) {
                    signalChannel.pollRemoteDescription()
                }
                if (remoteDescription != null) {
                    val applied = session.applyRemoteDescription(remoteDescription)
                    if (applied) {
                        remotePeerDescription = remoteDescription
                        dhtSignalApplied = true
                        dhtStatus = "Зашифрованная DHT-сигнализация: получено описание WebRTC."
                        p2pError = ""
                    }
                }
            } catch (error: Exception) {
                dhtStatus = "DHT-сигнализация временно недоступна: " + (error.message ?: "ошибка сети")
            }
            delay(3_000)
        }
    }

    LaunchedEffect(p2pSession, p2pStatus) {
        val session = p2pSession ?: return@LaunchedEffect
        while (true) {
            // The local encrypted outbox is authoritative. Retry unacknowledged
            // messages even while the channel stays open: OPEN is not delivery.
            try {
                withContext(Dispatchers.IO) { session.retryPending() }
            } catch (error: Exception) {
                p2pError = "Повторная отправка: " + (error.message ?: "временная ошибка")
            }

            // The reserve mailbox is strictly secondary and is not polled while
            // the direct data channel is healthy.
            if (p2pStatus != "DATA_CHANNEL_OPEN") {
                try {
                    withContext(Dispatchers.IO) { session.pollFallbackMailbox() }
                } catch (error: Exception) {
                    p2pError = "Резервная доставка: " + (error.message ?: "временная ошибка")
                }
            }
            delay(15_000)
        }
    }

    // Strict serverless mode does not poll a DHT or any hosted signaling endpoint.

    val avatarPrefs = remember(appContext) { appContext.getSharedPreferences("nexter_profile_ui", Context.MODE_PRIVATE) }
    val profilePrefs = remember(appContext) { appContext.getSharedPreferences("nexter_profile_details", Context.MODE_PRIVATE) }
    var profileDescription by remember { mutableStateOf(profilePrefs.getString("description", "").orEmpty()) }
    var profilePhone by remember { mutableStateOf(initialPhoneNumber) }
    var profilePhoneStatus by remember { mutableStateOf("Номер не обязателен. Пока хранится только на этом устройстве.") }
    if (avatarUri.isEmpty()) avatarUri = avatarPrefs.getString("avatar_uri", "").orEmpty()
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            avatarUri = uri.toString()
            avatarPrefs.edit().putString("avatar_uri", avatarUri).apply()
        }
    }
    val coroutineScope = rememberCoroutineScope()
    val refreshStoragePoolStats: () -> Unit = {
        coroutineScope.launch {
            try {
                val config = withContext(Dispatchers.IO) { fallbackRelayConfigStore.read() }
                    ?: throw IllegalStateException("Сначала настрой HTTPS-адрес координатора и токен аккаунта в настройках.")
                val snapshot = withContext(Dispatchers.IO) {
                    val client = StorageCoordinatorClient(config)
                    client.fetchStats() to client.fetchNodes()
                }
                storagePoolStats = snapshot.first
                storagePoolNodes = snapshot.second
                storagePoolStatsStatus = "Данные координатора обновлены."
            } catch (error: Exception) {
                storagePoolStatsStatus = error.message ?: "Не удалось загрузить статистику."
            }
        }
    }
    val refreshServerMetrics: () -> Unit = {
        coroutineScope.launch {
            try {
                val config = withContext(Dispatchers.IO) { fallbackRelayConfigStore.read() }
                    ?: throw IllegalStateException("Сначала настрой HTTPS-адрес координатора и токен аккаунта в настройках.")
                serverMetrics = withContext(Dispatchers.IO) { StorageCoordinatorClient(config).fetchServerMetrics() }
                serverMetricsStatus = "Мониторинг обновлён."
            } catch (error: Exception) {
                serverMetricsStatus = error.message ?: "Не удалось загрузить мониторинг сервера."
            }
        }
    }
    val applyStorageContribution: (Double, StorageContributorRole) -> Unit = { amount, role ->
        coroutineScope.launch {
            try {
                require(amount.isFinite() && amount >= 1.0) { "Минимальный объём — 1 ГБ." }
                require(amount <= contributionStore.maxSafeContributionGiB()) {
                    "Оставь не менее 1 ГБ свободным для работы телефона."
                }
                if (nodeRunning) {
                    StorageNodeService.stop(appContext)
                    delay(300)
                }
                val state = withContext(Dispatchers.IO) { contributionStore.enable(amount, role) }
                contributionEnabled = state.enabled
                contributionRole = state.role
                contributionGb = state.gigabytes.toString()
                contributionNodeId = state.nodeId.orEmpty()
                StorageNodeService.start(appContext)
                var runtime = withContext(Dispatchers.IO) { nodeRuntimeStore.read() }
                repeat(12) {
                    if (runtime.running || runtime.message.startsWith("Не удалось")) return@repeat
                    delay(300)
                    runtime = withContext(Dispatchers.IO) { nodeRuntimeStore.read() }
                }
                nodeRunning = runtime.running
                nodeEndpoint = runtime.endpoint
                nodeRuntimeMessage = runtime.message
                contributionStatus = if (runtime.running) {
                    "Узел запущен с квотой ${state.gigabytes} ГБ."
                } else runtime.message.ifBlank { "Не удалось подтвердить запуск узла." }
            } catch (error: Exception) {
                contributionStatus = error.message ?: "Не удалось обновить квоту узла."
            }
        }
    }
    LaunchedEffect(Unit) {
        trustedContacts = withContext(Dispatchers.IO) { trustedContactStore.listAll() }
    }
    LaunchedEffect(initialInviteId) {
        if (initialInviteId.isNotBlank()) {
            selectedTab = 1
            contactIdInput = initialInviteId.filter { it.isLetterOrDigit() }.take(32)
            contactLookupMessage = "Приглашение получено. Каталог отключён: попроси отправителя передать публичный JSON-набор ключей, вставь его ниже и сверь SHA-256 отпечаток."
        }
    }
        fun sendTextNow(text: String) {
        val session = p2pSession ?: return
        chatDraft = ""
        coroutineScope.launch {
            try {
                withContext(Dispatchers.IO) { session.send(text) }
                val records = withContext(Dispatchers.IO) {
                    EncryptedMessageHistoryStore(appContext).readConversation(activeConversationId)
                }
                chatLines = formatChatHistory(records)
            } catch (error: Exception) {
                p2pError = error.message ?: "Не удалось сохранить сообщение."
            }
        }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationStatus = if (granted) "Уведомления разрешены." else "Разрешение на уведомления не выдано."
    }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val session = p2pSession
        if (granted && session != null) {
            audioPrepared = session.prepareAudioCall()
            if (audioPrepared && pendingAudioCall) {
                val started = session.startAudioCall()
                audioCallStatus = if (started) "Вызов отправлен через зашифрованную DHT-сигнализацию." else "Не удалось начать звонок."
            } else {
                audioCallStatus = if (audioPrepared) "Микрофон готов." else "Не удалось подготовить микрофон."
            }
        } else {
            audioPrepared = false
            audioCallStatus = "Доступ к микрофону не предоставлен."
        }
        pendingAudioCall = false
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val session = p2pSession
        if (granted && session != null) {
            videoPrepared = session.prepareVideoCall()
            videoCameraEnabled = videoPrepared
            videoCallStatus = if (videoPrepared) "Камера готова. Подготовь микрофон и создай видео-предложение." else "Не удалось подготовить камеру."
        } else {
            videoPrepared = false
            videoCallStatus = "Доступ к камере не предоставлен."
        }
    }
    fun sendRecordedMedia(file: File, kind: String) {
        val session = p2pSession ?: run {
            mediaRecordingStatus = "Сначала подключись к собеседнику."
            return
        }
        coroutineScope.launch {
            mediaSending = true
            try {
                withContext(Dispatchers.IO) {
                    P2PFileTransferSender().send(
                        openInput = { file.inputStream() },
                        fileName = file.name,
                        mimeType = if (kind == "voice") "audio/mp4" else "video/mp4",
                        fileSize = file.length(),
                        sendFrame = { frame ->
                            val started = System.currentTimeMillis()
                            var accepted = false
                            while (!accepted && System.currentTimeMillis() - started < 30_000L) {
                                accepted = session.sendFileTransferFrame(frame)
                                if (!accepted) Thread.sleep(10)
                            }
                            accepted
                        },
                        onProgress = { progress ->
                            mainHandler.post {
                                mediaRecordingStatus = "Отправка: ${(progress.transferredBytes * 100 / progress.totalBytes).coerceIn(0, 100)}%"
                            }
                        }
                    )
                }
                mediaRecordingStatus = if (kind == "voice") "Голосовое отправлено. Получатель сможет сохранить файл." else "Видеокружочек отправлен. Получатель сможет сохранить файл."
                file.delete()
            } catch (error: Exception) {
                mediaRecordingStatus = error.message ?: "Не удалось отправить запись."
            } finally {
                mediaSending = false
            }
        }
    }

    fun startMediaRecording(kind: String) {
        if (p2pSession == null || p2pStatus != "DATA_CHANNEL_OPEN") {
            mediaRecordingStatus = "Сначала установи P2P-соединение с собеседником."
            return
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mediaRecordingStatus = "Разреши доступ к микрофону."
            return
        }
        if (kind == "video" && ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            mediaRecordingStatus = "Для видеокружочка требуется разрешение камеры."
            return
        }
        try {
            val file = File(appContext.cacheDir, "nexor_${kind}_${System.currentTimeMillis()}.mp4")
            val recorder = MediaRecorder()
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            if (kind == "video") {
                recorder.setVideoSource(MediaRecorder.VideoSource.CAMERA)
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                recorder.setVideoSize(480, 640)
                recorder.setVideoFrameRate(24)
                recorder.setVideoEncodingBitRate(650_000)
            } else {
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            }
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioEncodingBitRate(96_000)
            recorder.setAudioSamplingRate(44_100)
            recorder.setOutputFile(file.absolutePath)
            recorder.prepare()
            recorder.start()
            mediaRecorder = recorder
            mediaRecordingFile = file
            mediaRecordingKind = kind
            mediaRecordingStatus = if (kind == "voice") "Идёт запись голосового сообщения…" else "Идёт запись видеокружочка…"
        } catch (error: Exception) {
            runCatching { mediaRecorder?.release() }
            mediaRecorder = null
            mediaRecordingFile?.delete()
            mediaRecordingFile = null
            mediaRecordingStatus = error.message ?: "Не удалось начать запись."
        }
    }

    fun stopMediaRecording(send: Boolean) {
        val recorder = mediaRecorder ?: return
        val file = mediaRecordingFile
        val kind = mediaRecordingKind
        mediaRecorder = null
        mediaRecordingFile = null
        mediaRecordingKind = null
        try {
            recorder.stop()
            recorder.release()
            if (send && file != null && kind != null && file.length() > 0L) {
                sendRecordedMedia(file, kind)
            } else {
                file?.delete()
                mediaRecordingStatus = "Запись отменена."
            }
        } catch (error: Exception) {
            runCatching { recorder.release() }
            file?.delete()
            mediaRecordingStatus = "Запись слишком короткая или не завершилась. Попробуй ещё раз."
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { mediaRecorder?.stop() }
            runCatching { mediaRecorder?.release() }
            mediaRecordingFile?.delete()
            mediaRecorder = null
            mediaRecordingFile = null
        }
    }

    val mediaCameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val kind = pendingMediaKind
        if (granted && kind == "video") startMediaRecording("video")
        else if (!granted) mediaRecordingStatus = "Доступ к камере не предоставлен."
        pendingMediaKind = null
    }
    val mediaMicPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val kind = pendingMediaKind
        if (granted && kind == "video" &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            mediaCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        } else if (granted && kind != null) {
            startMediaRecording(kind)
            pendingMediaKind = null
        } else {
            mediaRecordingStatus = "Доступ к микрофону не предоставлен."
            pendingMediaKind = null
        }
    }
    fun requestMediaRecording(kind: String) {
        pendingMediaKind = kind
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mediaMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else if (kind == "video" &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            mediaCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        } else {
            startMediaRecording(kind)
            pendingMediaKind = null
        }
    }

    val attachmentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    val session = p2pSession ?: error("Сначала подключись к контакту.")
                    val metadata = withContext(Dispatchers.IO) {
                        appContext.contentResolver.query(
                            uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                cursor.getString(0) to if (cursor.isNull(1)) null else cursor.getLong(1)
                            } else null
                        }
                    }
                    val name = metadata?.first ?: uri.lastPathSegment ?: "attachment.bin"
                    val size = metadata?.second
                        ?: appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                        ?: -1L
                    require(size in 1..P2PFileTransferProtocol.MAX_FILE_BYTES) {
                        "Не удалось определить размер файла или он превышает 500 МБ."
                    }
                    val mime = appContext.contentResolver.getType(uri) ?: "application/octet-stream"
                    fileTransferProgress = "Подготовка файла…"
                    withContext(Dispatchers.IO) {
                        P2PFileTransferSender().send(
                            openInput = {
                                appContext.contentResolver.openInputStream(uri)
                                    ?: error("Не удалось открыть выбранный файл.")
                            },
                            fileName = name,
                            mimeType = mime,
                            fileSize = size,
                            sendFrame = { frame ->
                                val started = System.currentTimeMillis()
                                var accepted = false
                                while (!accepted && System.currentTimeMillis() - started < 30_000L) {
                                    accepted = session.sendFileTransferFrame(frame)
                                    if (!accepted) Thread.sleep(10)
                                }
                                accepted
                            },
                            onProgress = { progress ->
                                mainHandler.post {
                                    fileTransferProgress = "Отправка: ${(progress.transferredBytes * 100 / progress.totalBytes).coerceIn(0, 100)}%"
                                }
                            }
                        )
                    }
                    fileTransferProgress = "Файл отправлен. Ожидается подтверждение получателя."
                } catch (error: Exception) {
                    fileTransferProgress = null
                    p2pError = error.message ?: "Не удалось отправить файл."
                }
            }
        }
    }
    val attachmentSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val attachment = attachmentToSave
        val receivedFile = receivedFileToSave
        attachmentToSave = null
        receivedFileToSave = null
        if (uri != null && (attachment != null || receivedFile != null)) {
            coroutineScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        appContext.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                            if (attachment != null) output.write(attachment.bytes)
                            else receivedFile!!.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("Не удалось сохранить файл.")
                    }
                    p2pStatus = "Файл сохранён."
                } catch (error: Exception) {
                    p2pError = error.message ?: "Не удалось сохранить вложение."
                }
            }
        }
    }
    if (sendWarningText != null) {
        AlertDialog(
            onDismissRequest = { sendWarningText = null; sendWarningReasons = emptyList() },
            title = { Text("Проверь сообщение перед отправкой") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sendWarningReasons.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
                    Text("Проверка выполняется только на устройстве и может ошибаться. Она не является антивирусом и не гарантирует безопасность.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val text = sendWarningText
                    sendWarningText = null
                    sendWarningReasons = emptyList()
                    if (!text.isNullOrBlank()) sendTextNow(text)
                }) { Text("Всё равно отправить") }
            },
            dismissButton = {
                TextButton(onClick = { sendWarningText = null; sendWarningReasons = emptyList() }) { Text("Отмена") }
            }
        )
    }
    if (storageConsentDialog) {
        AlertDialog(
            onDismissRequest = { storageConsentDialog = false },
            title = { Text("Помочь серверам Nexor?") },
            text = {
                Text("Вы выделите ровно 1 ГиБ под временные зашифрованные блоки сообщений. Nexor не будет заполнять память случайными данными и не будет читать фотографии или личные файлы. Место займут только реальные данные, если общая сеть хранения будет подключена. Сейчас автоматическая передача между телефонами ещё не работает. Для доступа к чатам участие обязательно; отказаться можно, но чаты останутся закрыты.")
            },
            confirmButton = {
                TextButton(onClick = {
                    storageConsentDialog = false
                    if (contributionStore.maxSafeContributionGiB() < 1.0) {
                        contributionStatus = "Недостаточно свободного места. Nexor оставляет минимум 1 ГиБ свободным для телефона."
                    } else {
                        applyStorageContribution(1.0, StorageContributorRole.USER)
                    }
                }) { Text("ОК, выделить 1 ГиБ") }
            },
            dismissButton = {
                TextButton(onClick = { storageConsentDialog = false }) { Text("Не сейчас") }
            }
        )
    }
    if (!contributionEnabled || !nodeRunning) {
        Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            Text("NEXOR · УЗЕЛ ХРАНЕНИЯ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            Text(
                if (contributionRole == StorageContributorRole.USER) "Пожалуйста, выделите 1 ГБ памяти для улучшения серверов Nexor. Это обязательное условие доступа к чатам."
                else "Ваш узел хранения Nexor остановлен. Запустите его снова, чтобы продолжить работу.",
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            Text(
                (if (contributionRole == StorageContributorRole.USER) "После подтверждения Nexor выделит под узел ровно 1 ГиБ. Это верхний предел обычного пользователя в этой версии."
                else "Сохранённая квота вашего узла: $contributionGb ГиБ. Администратор и модератор могут добровольно выбрать больше, в пределах свободной памяти устройства.") +
                    " По плану, после подключения общей сети, свободное место будет использоваться для зашифрованных копий сообщений офлайн-получателей; после подтверждённого получения копия удаляется. Сейчас автоматическая запись сообщений на телефонные узлы ещё не подключена. Личные фотографии и загрузки не читаются. Nexor оставляет минимум 1 ГиБ свободным для телефона."
            )
            Spacer(Modifier.height(10.dp))
            Text("Важно: общий координатор и автоматическая передача блоков между телефонами ещё не подключены. Поэтому сейчас узел не может автоматически хранить сообщения для всех пользователей Nexor.", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(16.dp))
            Text("Свободно на устройстве: ${"%.2f".format(java.util.Locale.US, contributionStore.availableGiB())} ГБ", fontSize = 13.sp)
            Text(
                if (contributionRole == StorageContributorRole.USER) "Ваш вклад: ровно 1 ГиБ."
                else "Квота узла: $contributionGb ГиБ (роль ${contributionRole.name.lowercase()}).",
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val role = contributionRole
                    if (role == StorageContributorRole.USER) {
                        storageConsentDialog = true
                    } else {
                        val amount = contributionGb.replace(',', '.').toDoubleOrNull() ?: 1.0
                        applyStorageContribution(amount, role)
                    }
                },
                enabled = !nodeRunning,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (contributionEnabled) "Перезапустить узел · $contributionGb ГиБ" else "Отдать гигабайт и запустить узел") }
            if (contributionStatus.isNotBlank()) Text(contributionStatus, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Text("Если не хочешь предоставлять память, не запускай узел — доступ к чатам останется закрыт. Ты можешь удалить приложение или профиль, чтобы прекратить участие.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
        }
    } else {
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Text("💬") }, label = { Text("Чаты") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Text("👥") }, label = { Text("Контакты") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Text("👤") }, label = { Text("Профиль") })
            }
        }
    ) { innerPadding ->
    Column(Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp)) {
        if (selectedTab == 2) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val avatarBitmap = remember(avatarUri) {
                    runCatching { if (avatarUri.isBlank()) null else appContext.contentResolver.openInputStream(Uri.parse(avatarUri))?.use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
                }
                Box(Modifier.size(54.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).clickable { avatarPicker.launch(arrayOf("image/*")) }, contentAlignment = Alignment.Center) {
                    if (avatarBitmap != null) Image(bitmap = avatarBitmap, contentDescription = "Аватар профиля", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Image(painter = painterResource(id = R.drawable.ic_nexter_logo), contentDescription = "Аватар Nexter", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                Column {
                    Text(nickname, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("Nexter ID: $userId", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("Нажми на фото, чтобы изменить", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
            Text("0.4.0", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        }
        if (selectedTab == 2) {
        Button(onClick = { adminDialog = true; adminPassword = ""; adminConfirmPassword = ""; adminError = "" }, modifier = Modifier.fillMaxWidth()) { Text("Панель администратора") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { moderatorDialog = true; moderatorPassword = ""; moderatorError = "" },
            enabled = moderatorConfigured,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Панель модератора") }
        if (moderatorSetupDialog) {
            AlertDialog(
                onDismissRequest = {
                    moderatorSetupDialog = false
                    adminDialog = true
                    moderatorPassword = ""
                    moderatorConfirmPassword = ""
                },
                title = { Text(if (moderatorPasswordChange) "Сменить пароль модератора" else "Создать пароль модератора") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (moderatorPasswordChange) "Администратор меняет отдельный локальный пароль модератора. Старый пароль после сохранения перестанет подходить. Минимум 12 символов." else "Этот пароль отдельный от пароля администратора. Минимум 12 символов. Пароль проверяется локально на этом устройстве.")
                        OutlinedTextField(
                            value = moderatorPassword,
                            onValueChange = { moderatorPassword = it.take(256) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Пароль модератора") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = moderatorConfirmPassword,
                            onValueChange = { moderatorConfirmPassword = it.take(256) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Повтори пароль") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true
                        )
                        if (moderatorError.isNotBlank()) Text(moderatorError, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val candidate = moderatorPassword.toCharArray()
                            val confirmation = moderatorConfirmPassword.toCharArray()
                            moderatorPassword = ""
                            moderatorConfirmPassword = ""
                            coroutineScope.launch {
                                try {
                                    val matchesAdmin = withContext(Dispatchers.IO) {
                                        adminStore.matchesConfiguredPassword(candidate.copyOf())
                                    }
                                    require(!matchesAdmin) { "Пароль модератора должен отличаться от пароля администратора." }
                                    withContext(Dispatchers.IO) {
                                        if (moderatorPasswordChange) moderatorStore.replace(candidate, confirmation)
                                        else moderatorStore.setup(candidate, confirmation)
                                    }
                                    moderatorConfigured = true
                                    moderatorUnlocked = false
                                    moderatorPasswordChange = false
                                    moderatorSetupDialog = false
                                    adminDialog = true
                                    moderatorError = ""
                                } catch (error: Exception) {
                                    moderatorError = error.message ?: "Не удалось создать пароль модератора."
                                } finally {
                                    candidate.fill('\u0000')
                                    confirmation.fill('\u0000')
                                }
                            }
                        },
                        enabled = moderatorPassword.length >= 12 && moderatorPassword == moderatorConfirmPassword
                    ) { Text(if (moderatorPasswordChange) "Сменить пароль" else "Создать") }
                },
                dismissButton = {
                    TextButton(onClick = { moderatorSetupDialog = false; moderatorPasswordChange = false; adminDialog = true; moderatorPassword = ""; moderatorConfirmPassword = "" }) { Text("Отмена") }
                }
            )
        }
        if (moderatorDialog) {
            AlertDialog(
                onDismissRequest = {
                    moderatorDialog = false
                    moderatorPassword = ""
                    if (moderatorUnlocked) moderatorStore.clearSession()
                    moderatorUnlocked = false
                },
                title = { Text(if (moderatorUnlocked) "Панель модератора" else "Вход модератора") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (moderatorUnlocked) {
                            Text("Ограниченные права модератора. Нет доступа к настройкам владельца и управлению паролями.")
                            Text("Состояние пожертвования: " + if (contributionEnabled) "$contributionGb ГБ заявлено" else "выключено")
                            Text(if (nodeRunning) "Локальный узел хранения активен." else "Локальный узел хранения сейчас остановлен.")
                            Text("Пул серверов Nexor", fontWeight = FontWeight.SemiBold)
                            Button(onClick = refreshStoragePoolStats, modifier = Modifier.fillMaxWidth()) { Text("Обновить статистику серверов") }
                            storagePoolStats?.let { stats ->
                                Text("Всего зарегистрировано: ${stats.totalNodes}")
                                Text("Онлайн: ${stats.onlineNodes} · Офлайн: ${stats.offlineNodes}")
                                Text("Выделено: ${"%.2f".format(java.util.Locale.US, stats.totalQuotaBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ")
                                Text("Занято: ${"%.2f".format(java.util.Locale.US, stats.usedBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ")
                                Text("Зарезервировано под загрузку: ${"%.2f".format(java.util.Locale.US, stats.reservedBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ")
                            }
                            storagePoolNodes.forEach { node ->
                                Text("${node.nodeId} · " + if (node.online) "онлайн" else "офлайн", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Роль: ${node.role} · квота: ${"%.2f".format(java.util.Locale.US, node.quotaBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ · занято: ${"%.2f".format(java.util.Locale.US, node.usedBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ", fontSize = 11.sp)
                            }
                            Text(storagePoolStatsStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                            Text("Модератор может добровольно выделить больше 1 ГиБ. Доступный предел рассчитывается по свободной памяти; Nexor оставляет минимум 1 ГиБ свободным телефону.")
                            OutlinedTextField(
                                value = contributionGb,
                                onValueChange = { contributionGb = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(10) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Квота узла, ГиБ") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            Button(
                                onClick = {
                                    val amount = contributionGb.replace(',', '.').toDoubleOrNull()
                                    if (amount == null || !amount.isFinite() || amount < 1.0) {
                                        moderatorError = "Укажи не меньше 1 ГиБ."
                                    } else applyStorageContribution(amount, StorageContributorRole.MODERATOR)
                                },
                                enabled = contributionGb.replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it >= 1.0 && it <= contributionStore.maxSafeContributionGiB() } == true,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сохранить квоту модератора и запустить узел") }
                            Text("Пароль открывает панель только на этом телефоне. Повышенную квоту координатор разрешит лишь если этот Nexor ID заранее назначен MODERATOR в серверной конфигурации.")
                            OutlinedButton(
                                onClick = {
                                    coroutineScope.launch {
                                        try {
                                            StorageNodeService.stop(appContext)
                                            val state = withContext(Dispatchers.IO) { contributionStore.disable() }
                                            contributionEnabled = state.enabled
                                            contributionRole = state.role
                                            contributionGb = state.gigabytes.toString()
                                            nodeRunning = false
                                            nodeRuntimeMessage = "Узел остановлен модератором."
                                            contributionStatus = "Пожертвование отключено на этом устройстве."
                                        } catch (error: Exception) {
                                            moderatorError = error.message ?: "Не удалось отключить пожертвование."
                                        }
                                    }
                                },
                                enabled = contributionEnabled,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Приостановить пожертвование этого устройства") }
                        } else {
                            Text("Введи отдельный пароль модератора. Если пароля ещё нет, попроси администратора создать его.")
                            OutlinedTextField(
                                value = moderatorPassword,
                                onValueChange = { moderatorPassword = it.take(256) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Пароль модератора") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true
                            )
                        }
                        if (moderatorError.isNotBlank()) Text(moderatorError, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    if (moderatorUnlocked) {
                        TextButton(onClick = { moderatorStore.clearSession(); moderatorUnlocked = false; moderatorDialog = false }) { Text("Закрыть") }
                    } else {
                        TextButton(
                            onClick = {
                                val candidate = moderatorPassword.toCharArray()
                                moderatorPassword = ""
                                coroutineScope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { moderatorStore.login(candidate) }
                                        moderatorUnlocked = true
                                        moderatorError = ""
                                    } catch (error: Exception) {
                                        moderatorError = error.message ?: "Не удалось войти."
                                    } finally {
                                        candidate.fill('\u0000')
                                    }
                                }
                            },
                            enabled = moderatorPassword.length >= 12
                        ) { Text("Войти") }
                    }
                },
                dismissButton = {
                    if (!moderatorUnlocked) TextButton(onClick = { moderatorDialog = false; moderatorPassword = "" }) { Text("Отмена") }
                }
            )
        }
        if (adminDialog) {
            AlertDialog(
                onDismissRequest = {
                    adminDialog = false
                    adminPassword = ""
                    adminConfirmPassword = ""
                    if (adminUnlocked) adminStore.clearSession()
                    adminUnlocked = false
                },
                title = { Text(if (adminUnlocked) "Панель администратора" else if (adminConfigured) "Вход владельца" else "Создание пароля владельца") },
                text = {
                    Column {
                        Text(
                            if (adminUnlocked) "Локальная блокировка снята. Пароль хранится только на этом устройстве; сетевой сервер авторизации не используется. Эта панель не получает доступ к личным перепискам и не расшифровывает сообщения."
                            else if (adminConfigured) "Введите локальный пароль владельца. Проверка выполняется на этом устройстве без Railway и внешнего сервера."
                            else "Задай пароль владельца длиной не менее 12 символов и подтверди его. Проверка будет выполняться локально на этом устройстве."
                        )
                        if (!adminUnlocked) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(value = adminPassword, onValueChange = { adminPassword = it.take(256) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль владельца") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                            if (!adminConfigured) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(value = adminConfirmPassword, onValueChange = { adminConfirmPassword = it.take(256) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                            }
                        }
                        if (adminUnlocked) {
                            Spacer(Modifier.height(12.dp))
                            Text("Управление доступом", fontWeight = FontWeight.SemiBold)
                            Text(if (moderatorConfigured) "Отдельный пароль модератора уже настроен." else "Создай отдельный пароль модератора. Он не совпадает с паролем администратора.")
                            OutlinedButton(
                                onClick = {
                                    moderatorPassword = ""
                                    moderatorConfirmPassword = ""
                                    moderatorError = ""
                                    moderatorPasswordChange = moderatorConfigured
                                    adminDialog = false
                                    moderatorSetupDialog = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (moderatorConfigured) "Сменить пароль модератора" else "Создать пароль модератора") }
                            Spacer(Modifier.height(8.dp))
                            Text("Состояние памяти: " + if (contributionEnabled) "$contributionGb ГиБ выделено" else "узел не включён")
                            Text("ID узла: " + contributionNodeId.ifBlank { "ещё не создан" }, fontSize = 11.sp)
                            Text("Общий пул серверов Nexor", fontWeight = FontWeight.SemiBold)
                            Button(onClick = refreshStoragePoolStats, modifier = Modifier.fillMaxWidth()) { Text("Обновить статистику серверов") }
                            Spacer(Modifier.height(10.dp))
                            Text("Мониторинг сервера", fontWeight = FontWeight.SemiBold)
                            Button(onClick = refreshServerMetrics, modifier = Modifier.fillMaxWidth()) { Text("Обновить нагрузку сервера") }
                            serverMetrics?.let { metrics ->
                                fun gib(bytes: Long): String = "%.2f".format(java.util.Locale.US, bytes / (1024.0 * 1024.0 * 1024.0))
                                fun mib(bytes: Long): String = "%.1f".format(java.util.Locale.US, bytes / (1024.0 * 1024.0))
                                Text("Работает: ${metrics.uptimeSeconds / 3600} ч ${(metrics.uptimeSeconds % 3600) / 60} мин")
                                Text("CPU процесса: ${metrics.processCpuPercent}% · ядер хоста: ${metrics.hostCpuCores}")
                                Text("Память процесса: RSS ${mib(metrics.processRssBytes)} МиБ · Heap ${mib(metrics.heapUsedBytes)} / ${mib(metrics.heapTotalBytes)} МиБ")
                                Text("Память сервера: занято ${gib(metrics.hostTotalMemoryBytes - metrics.hostFreeMemoryBytes)} / ${gib(metrics.hostTotalMemoryBytes)} ГиБ · свободно ${gib(metrics.hostFreeMemoryBytes)} ГиБ")
                                Text("Средняя нагрузка ОС: ${metrics.hostLoadAverage.joinToString(" · ") { value -> "%.2f".format(java.util.Locale.US, value) }}")
                                Text("PostgreSQL: соединения всего ${metrics.databaseTotalConnections ?: "н/д"}, свободно ${metrics.databaseIdleConnections ?: "н/д"}, ожидание ${metrics.databaseWaitingRequests ?: "н/д"}")
                                Text("HTTP: запросов ${metrics.requests} · входящие данные ${mib(metrics.requestBytes)} МиБ · исходящие ${mib(metrics.responseBytes)} МиБ")
                                Text("Ошибок сервера 5xx: ${metrics.serverErrors5xx}")
                                Text("Снимок: ${metrics.sampledAt}", fontSize = 10.sp)
                            }
                            Text(serverMetricsStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                            storagePoolStats?.let { stats ->
                                Text("Всего зарегистрировано: ${stats.totalNodes}")
                                Text("Онлайн: ${stats.onlineNodes} · Офлайн: ${stats.offlineNodes}")
                                Text("Общая квота: ${"%.2f".format(java.util.Locale.US, stats.totalQuotaBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ")
                                Text("Используется: ${"%.2f".format(java.util.Locale.US, stats.usedBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ")
                                Text("Зарезервировано: ${"%.2f".format(java.util.Locale.US, stats.reservedBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ")
                            }
                            storagePoolNodes.forEach { node ->
                                Text("${node.nodeId} · " + if (node.online) "онлайн" else "офлайн", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Роль: ${node.role} · квота: ${"%.2f".format(java.util.Locale.US, node.quotaBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ · занято: ${"%.2f".format(java.util.Locale.US, node.usedBytes / (1024.0 * 1024.0 * 1024.0))} ГиБ", fontSize = 11.sp)
                            }
                            Text(storagePoolStatsStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                            Text("Администратор может добровольно выбрать любой объём от 1 ГиБ в пределах свободного места. Приложение оставляет минимум 1 ГиБ свободным телефону.")
                            OutlinedTextField(
                                value = contributionGb,
                                onValueChange = { contributionGb = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(10) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Квота узла администратора, ГиБ") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            Button(
                                onClick = {
                                    val amount = contributionGb.replace(',', '.').toDoubleOrNull()
                                    if (amount == null || !amount.isFinite() || amount < 1.0) {
                                        adminError = "Укажи не меньше 1 ГиБ."
                                    } else applyStorageContribution(amount, StorageContributorRole.ADMIN)
                                },
                                enabled = contributionGb.replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it >= 1.0 && it <= contributionStore.maxSafeContributionGiB() } == true,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сохранить квоту администратора и запустить узел") }
                            Text("Локальный пароль открывает панель только на этом устройстве. Для повышенной квоты и доступа к общей статистике координатор должен распознавать этот Nexor ID как ADMIN в серверной конфигурации.")
                        }
                        if (adminError.isNotBlank()) Text(adminError, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    if (adminUnlocked) TextButton(onClick = { adminStore.clearSession(); adminUnlocked = false; adminDialog = false }) { Text("Закрыть") }
                    else TextButton(onClick = {
                        val candidate = adminPassword.toCharArray()
                        val confirmation = adminConfirmPassword.toCharArray()
                        adminPassword = ""
                        adminConfirmPassword = ""
                        adminError = if (adminConfigured) "Проверяю пароль…" else "Сохраняю пароль локально…"
                        coroutineScope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (adminConfigured) adminStore.login(candidate)
                                    else adminStore.setup(candidate, confirmation)
                                }
                                adminConfigured = true
                                adminUnlocked = true
                                adminError = ""
                            } catch (error: Exception) {
                                adminError = error.message ?: "Не удалось проверить пароль."
                            } finally {
                                candidate.fill('\u0000')
                                confirmation.fill('\u0000')
                            }
                        }
                    }, enabled = adminPassword.length >= 12 && (adminConfigured || adminConfirmPassword == adminPassword)) {
                        Text(if (adminConfigured) "Войти" else "Создать пароль")
                    }
                },
                dismissButton = { if (!adminUnlocked) TextButton(onClick = { adminDialog = false; adminPassword = ""; adminConfirmPassword = "" }) { Text("Отмена") } }
            )
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Узел хранения Nexor", fontWeight = FontWeight.SemiBold)
                Text("Обычный пользователь выделяет ровно 1 ГиБ — это максимум в текущей версии. Администратор или модератор может добровольно выбрать больший объём в своей панели. Целевой сценарий: временно хранить зашифрованную копию сообщения, если получатель не в сети, и удалить её после подтверждённого получения. Эта автоматическая передача на телефонные узлы пока не подключена. Личные файлы не читаются.")
                Text("Текущая квота: ${contributionGb} ГБ", fontWeight = FontWeight.SemiBold)
                Text("Свободно: примерно ${"%.1f".format(java.util.Locale.US, contributionStore.availableGiB())} ГБ · безопасно выделить: ${"%.1f".format(java.util.Locale.US, contributionStore.maxSafeContributionGiB())} ГБ", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                Button(
                    onClick = { applyStorageContribution(1.0, StorageContributorRole.USER) },
                    enabled = !nodeRunning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Выделить ровно 1 ГиБ (обычный пользователь)") }
                if (nodeRunning) {
                    Text("СЕРВЕР АКТИВЕН", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text("Адрес локальной сети: " + nodeEndpoint, fontSize = 12.sp)
                    Text("Порт: 39147 · ID: " + contributionNodeId, fontSize = 11.sp)
                } else {
                    Text("Сервер не запущен.", fontSize = 12.sp)
                }
                if (nodeRuntimeMessage.isNotBlank()) Text(nodeRuntimeMessage, fontSize = 11.sp)
                OutlinedButton(
                    onClick = {
                        nodeKeyVisible = !nodeKeyVisible
                        if (nodeKeyVisible && nodeKey.isBlank()) {
                            coroutineScope.launch {
                                nodeKey = withContext(Dispatchers.IO) { nodeSecretStore.getOrCreateToken() }
                            }
                        }
                    },
                    enabled = nodeRunning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (nodeKeyVisible) "Скрыть ключ подключения" else "Показать ключ подключения") }
                if (nodeKeyVisible && nodeKey.isNotBlank()) {
                    SelectionContainer { Text(nodeKey, fontSize = 11.sp) }
                    Text("Ключ даёт право хранить и удалять блоки на этом узле. Передавай его только доверенному устройству через сквозное шифрование.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(
                    onClick = {
                        StorageNodeService.stop(appContext)
                        coroutineScope.launch {
                            delay(300)
                            val runtime = withContext(Dispatchers.IO) { nodeRuntimeStore.read() }
                            nodeRunning = runtime.running
                            nodeEndpoint = runtime.endpoint
                            nodeRuntimeMessage = runtime.message
                        }
                    },
                    enabled = nodeRunning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Остановить сервер") }
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            try {
                                StorageNodeService.stop(appContext)
                                val state = withContext(Dispatchers.IO) { contributionStore.disable() }
                                contributionEnabled = state.enabled
                                contributionRole = state.role
                                contributionGb = state.gigabytes.toString()
                                nodeRunning = false
                                nodeRuntimeMessage = "Узел остановлен."
                                contributionStatus = "Пожертвование отключено. Файлы пользователя не затрагиваются."
                            } catch (error: Exception) {
                                contributionStatus = error.message ?: "Не удалось отключить пожертвование."
                            }
                        }
                    },
                    enabled = contributionEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Отозвать пожертвование") }
                Text(contributionStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                if (contributionNodeId.isNotBlank()) Text("ID узла: $contributionNodeId", fontSize = 10.sp)
                Text("Сервер принимает до 1 МБ за один блок и хранит блоки в закрытой папке приложения. Сейчас подключение доступно только устройствам в той же локальной сети; глобальный координатор, автоматическое распределение и передача между телефонами ещё не подключены.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
        }
        Spacer(Modifier.height(20.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Твой Nexter ID", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(userId, color = MaterialTheme.colorScheme.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Это твой идентификатор для поиска и добавления контактов.")
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Описание профиля", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = profileDescription,
                    onValueChange = {
                        profileDescription = it.take(160)
                        profilePrefs.edit().putString("description", profileDescription).apply()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Расскажи немного о себе") },
                    placeholder = { Text("Например: привет! Я в Nexter.") },
                    minLines = 2,
                    maxLines = 4
                )
                Text("До 160 символов. Описание хранится на этом устройстве.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Номер телефона (необязательно)", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = profilePhone,
                    onValueChange = { profilePhone = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' || ch == '-' || ch == '(' || ch == ')' }.take(24) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Международный номер") },
                    placeholder = { Text("+49 123 456789") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                )
                Button(
                    onClick = {
                        val normalized = profilePhone.trim().takeIf { it.isNotBlank() }
                        if (normalized == null || ProfileRules.isValidOptionalPhone(normalized)) {
                            onSavePhoneNumber(normalized)
                            profilePhoneStatus = if (normalized == null) "Номер удалён из локального профиля." else "Номер сохранён в зашифрованном локальном профиле."
                        } else {
                            profilePhoneStatus = "Проверь формат: нужен международный номер, например +49123456789."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Сохранить номер") }
                Text(profilePhoneStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                Text("Номер не нужен для входа и сейчас не публикуется: поиск по номеру ещё не подключён.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Как пользоваться Nexter", fontWeight = FontWeight.SemiBold)
                Text("1. Открой «Контакты» и введи Nexter ID собеседника.")
                Text("2. Найди профиль и сверь полный отпечаток ключа с человеком по другому каналу.")
                Text("3. Сохрани проверенный контакт — он появится в списке чатов.")
                Text("4. Открой «Чаты», чтобы перейти к переписке.")
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Мой ключевой набор", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Создай публичный набор устройства. Он включает ключи профиля и предварительный ключ Olm; приватные ключи не экспортируются. После проверки отпечатка переписка использует Olm ratchet поверх P2P-соединения.")
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        coroutineScope.launch {
                            localIdentityStatus = "Создаю или загружаю ключи…"
                            try {
                                val bundle = withContext(Dispatchers.IO) {
                                    val encryption = MessageCryptoIdentityStore(appContext).loadOrCreate()
                                    val signing = MessageSigningIdentityStore(appContext).loadOrCreate()
                                    val olmPublicBundle = VodozemacCryptoCore(appContext).localPublicBundle()
                                    ContactIdentityBundle(
                                        nexorId = userId,
                                        encryptionPublicKeyJson = encryption.exportPublicKey(),
                                        signingPublicKeyJson = signing.exportPublicKey(),
                                        olmPublicBundleJson = olmPublicBundle.toString()
                                    )
                                }
                                localIdentityBundleJson = bundle.encode()
                                localIdentityStatus = "Публичный набор готов. Передавай его собеседнику, а отпечаток сверяйте отдельно."
                            } catch (error: Exception) {
                                localIdentityStatus = error.message ?: "Не удалось создать ключи на этом устройстве."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Создать мой публичный набор") }
                Text("Центральный каталог профилей отключён. Контакты добавляются напрямую по публичному набору ключей.", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                if (localIdentityStatus.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(localIdentityStatus, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                }
                if (localIdentityBundleJson.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    val localBundle = runCatching { ContactIdentityBundle.decode(localIdentityBundleJson) }.getOrNull()
                    if (localBundle != null) {
                        Text("Мой отпечаток: ${localBundle.fingerprint()}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    SelectionContainer {
                        Text(localIdentityBundleJson, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                    }
                    Text("Нажми и удерживай текст, чтобы скопировать публичный набор.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
        }
        }
        if (selectedTab == 1) {
        Spacer(Modifier.height(16.dp))
        Text("Контакты", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Добавить контакт", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = contactIdInput, onValueChange = { contactIdInput = it.filter { ch -> ch.isLetterOrDigit() }.take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Nexter ID (для сверки)") }, singleLine = true)
                Text("Сеть: $dhtStatus", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                Button(
                    onClick = {
                        val targetId = contactIdInput.trim()
                        if (targetId.length !in 6..32) {
                            dhtSearchStatus = "Введи корректный Nexter ID получателя."
                        } else if (targetId.equals(userId, ignoreCase = true)) {
                            dhtSearchStatus = "Нельзя создать приглашение самому себе."
                        } else {
                            val inviteLink = "nexter://invite?from=$userId&to=$targetId"
                            val inviteText = buildString {
                                append("Приглашение в Nexor Messenger\n")
                                append("Для Nexter ID: $targetId\n")
                                append("Отправитель: $userId\n")
                                append("Открой ссылку на устройстве с Nexor Messenger: $inviteLink\n\n")
                                append("Публичный набор ключей отправителя:\n")
                                append(localIdentityBundleJson)
                                append("\nСверь SHA-256 отпечаток с отправителем через доверенный канал.")
                            }
                            dhtSearchStatus = "Приглашение подготовлено для Nexter ID: $targetId"
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, inviteText)
                            }
                            appContext.startActivity(Intent.createChooser(shareIntent, "Отправить приглашение в Nexor").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    enabled = contactIdInput.length in 6..32,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Создать приглашение") }
                if (dhtSearchStatus.isNotBlank()) Text(dhtSearchStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                if (contactLookupMessage.isNotBlank()) Text(contactLookupMessage, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                OutlinedButton(onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Мой Nexter ID: " + userId + "\nПубличный набор ключей:\n" + localIdentityBundleJson + "\nСверь SHA-256 отпечаток через другой доверенный канал.")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    appContext.startActivity(Intent.createChooser(shareIntent, "Передать публичные ключи").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, modifier = Modifier.fillMaxWidth()) { Text("Передать мой публичный набор") }
                Text("Чтобы подтвердить личность собеседника, вставь его JSON-набор и сверь отпечаток. DHT находит сетевые узлы по Nexter ID и используется для зашифрованного обмена WebRTC-сигналами; найденный узел сам по себе не считается подтверждением личности.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f))
            }
        }
        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.height(8.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Проверенные контакты", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                if (trustedContacts.isEmpty()) {
                    Text("Пока нет сохранённых контактов. Добавь публичный набор ниже и сверь отпечаток через другой канал.")
                } else {
                    trustedContacts.forEach { contact ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(contact.nexorId, fontWeight = FontWeight.Medium)
                                Text(contact.fingerprint().take(16) + "…", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                            }
                            TextButton(onClick = {
                                contactCandidate = contact
                                contactBundleDraft = contact.encode()
                                contactFingerprintInput = ""
                                contactTrustMessage = "Выбран сохранённый контакт. Его ключ уже хранится как проверенный на этом устройстве."
                            }) { Text("Выбрать") }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Проверка ключа контакта", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Вставь набор публичных ключей контакта. Сверь полный отпечаток с человеком через другой доверенный канал. Сам по себе QR или текстовый набор ещё не доказывает личность.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = contactBundleDraft,
                    onValueChange = { contactBundleDraft = it.take(32_768); contactCandidate = null; contactTrustMessage = "" },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Набор контакта (JSON)") },
                    minLines = 3
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        try {
                            contactCandidate = ContactIdentityBundle.decode(contactBundleDraft.trim())
                            contactFingerprintInput = ""
                            contactTrustMessage = "Набор прочитан. Теперь сравни отпечаток ниже с контактом."
                        } catch (error: Exception) {
                            contactCandidate = null
                            contactTrustMessage = "Не удалось прочитать набор: ${error.message ?: "неверный формат"}"
                        }
                    },
                    enabled = contactBundleDraft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Проверить набор") }
                contactCandidate?.let { candidate ->
                    Spacer(Modifier.height(10.dp))
                    Text("Nexor ID: ${candidate.nexorId}", fontWeight = FontWeight.SemiBold)
                    Text("Отпечаток SHA-256:", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    Text(candidate.fingerprint(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = contactFingerprintInput,
                        onValueChange = { contactFingerprintInput = it.take(100) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Введи сверенный отпечаток") },
                        minLines = 2
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            try {
                                val existing = trustedContactStore.find(candidate.nexorId)
                                when (ContactTrustPolicy.evaluate(existing, candidate)) {
                                    ContactTrustStatus.KEY_CHANGED -> {
                                        if (ContactTrustPolicy.matchesDisplayedFingerprint(candidate, contactFingerprintInput)) {
                                            pendingKeyChange = candidate
                                        } else {
                                            contactTrustMessage = "Отпечаток не совпадает. Ключ не сохранён."
                                        }
                                    }
                                    else -> {
                                        trustedContactStore.saveAfterFingerprintConfirmation(candidate, contactFingerprintInput)
                                        trustedContacts = (trustedContacts.filterNot { it.nexorId == candidate.nexorId } + candidate).sortedBy { it.nexorId }
                                        contactTrustMessage = "Контакт сохранён как проверенный на этом устройстве."
                                    }
                                }
                            } catch (error: Exception) {
                                contactTrustMessage = error.message ?: "Не удалось сохранить контакт."
                            }
                        },
                        enabled = contactFingerprintInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Сохранить после сверки") }
                }
                if (contactTrustMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(contactTrustMessage, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                }
            }
        }
        if (pendingKeyChange != null) {
            AlertDialog(
                onDismissRequest = { pendingKeyChange = null },
                title = { Text("Ключ контакта изменился") },
                text = { Text("Отпечаток нового ключа совпал с введённым. Замена старого доверенного ключа может означать переустановку устройства или подмену. Продолжай только если отдельно подтвердил новый отпечаток с этим человеком.") },
                confirmButton = {
                    TextButton(onClick = {
                        val candidate = pendingKeyChange
                        if (candidate != null) {
                            try {
                                trustedContactStore.saveAfterFingerprintConfirmation(
                                    candidate, contactFingerprintInput, explicitlyConfirmedKeyChange = true
                                )
                                trustedContacts = (trustedContacts.filterNot { it.nexorId == candidate.nexorId } + candidate).sortedBy { it.nexorId }
                                contactTrustMessage = "Новый ключ сохранён после явного подтверждения."
                            } catch (error: Exception) {
                                contactTrustMessage = error.message ?: "Не удалось обновить ключ."
                            }
                        }
                        pendingKeyChange = null
                    }) { Text("Подтверждаю замену") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingKeyChange = null }) { Text("Отмена") }
                }
            )
        }
        }
        if (selectedTab == 0 && trustedContacts.isEmpty()) {
            Text("Чаты", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        if (selectedTab == 0 && trustedContacts.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        Text("Все чаты", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(12.dp)) {
                trustedContacts.forEach { contact ->
                    val conversationId = stableConversationId(userId, contact.nexorId)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            activeConversationId = conversationId
                            coroutineScope.launch {
                                chatLines = withContext(Dispatchers.IO) {
                                    formatChatHistory(EncryptedMessageHistoryStore(appContext).readConversation(conversationId))
                                }
                            }
                        }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            Text(contact.nexorId.take(1), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(contact.nexorId, fontWeight = FontWeight.SemiBold)
                            Text(if (activeConversationId == conversationId) "Выбранный чат" else "Открыть переписку", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f))
                        }
                        Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    if (contact != trustedContacts.last()) Divider()
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("P2P-переписка", fontWeight = FontWeight.SemiBold)
                if (activeConversationId.isNotBlank()) {
                    Text("Выбранный чат: " + trustedContacts.firstOrNull { stableConversationId(userId, it.nexorId) == activeConversationId }?.nexorId.orEmpty(), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(6.dp))
                Text("Сигнализация WebRTC автоматически передаётся через зашифрованные записи DHT. Сам чат и звонки идут напрямую между устройствами. Для надёжной работы через мобильные сети и NAT всё ещё может понадобиться TURN; без него соединение лучше всего работает в одной Wi-Fi сети или при прямой доступности устройств.")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = remotePeerDescription, onValueChange = { remotePeerDescription = it.take(50000) }, modifier = Modifier.fillMaxWidth(), label = { Text("Вставь предложение/ответ собеседника") }, minLines = 3)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Роль WebRTC выбирается автоматически по Nexor ID, чтобы на двух устройствах не возникло двух одновременных offer.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                Spacer(Modifier.height(6.dp))
                Text("Состояние: $p2pStatus", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                if (p2pError.isNotBlank()) Text(p2pError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                Button(
                    onClick = {
                        val contact = trustedContacts.firstOrNull {
                            stableConversationId(userId, it.nexorId) == activeConversationId
                        }
                        if (contact == null) {
                            p2pError = "Сначала выбери и подтверди контакт."
                        } else {
                            p2pError = ""
                            // Deterministic role selection: exactly one device initiates
                            // the first WebRTC offer for this contact pair.
                            initiator = userId < contact.nexorId
                            p2pCreating = true
                            p2pSession?.close()
                            p2pSession = null
                            dhtSignalChannel = null
                            dhtSignalApplied = false
                            localPeerDescription = ""
                            remotePeerDescription = ""
                            p2pStatus = "Подготавливаю защищённую P2P-сессию…"
                            coroutineScope.launch {
                                try {
                                    val created = withContext(Dispatchers.IO) {
                                        val cryptoIdentity = MessageCryptoIdentityStore(appContext).loadOrCreate()
                                        val signingIdentity = MessageSigningIdentityStore(appContext).loadOrCreate()
                                        val signalChannel = runCatching {
                                            dhtDiscovery.startAndAnnounce(userId)
                                            DhtSignalingChannel(
                                                discovery = dhtDiscovery,
                                                localUserId = userId,
                                                remoteUserId = contact.nexorId,
                                                conversationId = activeConversationId,
                                                localEncryptionIdentity = cryptoIdentity,
                                                remoteEncryptionPublicKeyJson = contact.encryptionPublicKeyJson,
                                                localSigningIdentity = signingIdentity,
                                                trustedRemoteSigningPublicKeyJson = contact.signingPublicKeyJson
                                            )
                                        }.getOrNull()
                                        val session = P2PMessageSession(
                                            context = appContext,
                                            initiator = initiator,
                                            localUserId = userId,
                                            remoteUserId = contact.nexorId,
                                            conversationId = activeConversationId,
                                            localSigningIdentity = signingIdentity,
                                            remoteOlmPublicBundleJson = contact.olmPublicBundleJson
                                                ?: throw IllegalStateException("У контакта старый набор ключей. Попроси его создать и передать новый набор Olm."),
                                            trustedRemoteSigningPublicKeyJson = contact.signingPublicKeyJson,
                                            replayGuard = SharedPreferencesMessageReplayGuard(appContext),
                                            historyStore = EncryptedMessageHistoryStore(appContext),
                                            listener = object : P2PMessageSession.Listener {
                                                override fun onLocalDescription(descriptionJson: String) {
                                                    mainHandler.post {
                                                        localPeerDescription = descriptionJson
                                                        p2pStatus = "Описание WebRTC создано."
                                                    }
                                                    signalChannel?.let { channel ->
                                                        Thread({
                                                            try {
                                                                channel.publishLocalDescription(descriptionJson)
                                                                mainHandler.post {
                                                                    dhtStatus = "Зашифрованная DHT-сигнализация: описание опубликовано."
                                                                }
                                                            } catch (error: Exception) {
                                                                mainHandler.post {
                                                                    dhtStatus = "Не удалось опубликовать описание в DHT: " + (error.message ?: "ошибка")
                                                                }
                                                            }
                                                        }, "Nexor-DHT-publish").start()
                                                    }
                                                }
                                                override fun onConnectionState(state: String) {
                                                    mainHandler.post {
                                                        p2pStatus = state
                                                        if (state == "REMOTE_VIDEO_TRACK_READY") {
                                                            remoteVideoReady = true
                                                            videoCallStatus = "Видеопоток собеседника подключён."
                                                        }
                                                        if (state == "REMOTE_AUDIO_TRACK_READY") {
                                                            audioCallStatus = "Аудиоканал собеседника подключён."
                                                        }
                                                        if (state == "ICE_CONNECTED") {
                                                            if (audioPrepared || videoPrepared) {
                                                                audioCallStatus = "Звонок соединён напрямую."
                                                                videoCallStatus = "Медиасоединение установлено."
                                                            }
                                                        }
                                                        if (state == "VIDEO_STOPPED") {
                                                            videoPrepared = false
                                                            remoteVideoReady = false
                                                        }
                                                    }
                                                }
                                                override fun onMessageReceived(message: ReceivedMessage) {
                                                    mainHandler.post {
                                                        coroutineScope.launch {
                                                            chatLines = withContext(Dispatchers.IO) {
                                                                formatChatHistory(EncryptedMessageHistoryStore(appContext).readConversation(activeConversationId))
                                                            }
                                                        }
                                                    }
                                                }
                                                override fun onAudioCallEnded() {
                                                    mainHandler.post {
                                                        audioPrepared = false
                                                        audioCallStatus = "Собеседник завершил аудиозвонок."
                                                    }
                                                }
                                                override fun onFileTransferPayload(frame: String) {
                                                    try {
                                                        val completed = fileTransferReceiver.accept(frame)
                                                        if (completed != null) {
                                                            mainHandler.post {
                                                                receivedFileToSave = completed
                                                                p2pStatus = "Файл получен: ${completed.name}"
                                                            }
                                                        }
                                                    } catch (error: Exception) {
                                                        mainHandler.post {
                                                            p2pError = error.message ?: "Ошибка при получении файла."
                                                            fileTransferReceiver.cancel()
                                                        }
                                                    }
                                                }
                                                override fun onMessageRejected(reason: String) {
                                                    mainHandler.post { p2pError = "Сообщение отклонено: $reason" }
                                                }
                                                override fun onDeliveryConfirmed(messageId: String) {
                                                    mainHandler.post {
                                                        coroutineScope.launch {
                                                            chatLines = withContext(Dispatchers.IO) {
                                                                formatChatHistory(EncryptedMessageHistoryStore(appContext).readConversation(activeConversationId))
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            fallbackRelayClient = fallbackRelayConfigStore.read()?.let {
                                                FallbackRelayClient(it.baseUrl, it.bearerToken)
                                            },
                                            turnServerConfig = null,
                                            strictServerless = true
                                        )
                                        session to signalChannel
                                    }
                                    val session = created.first
                                    p2pSession?.close()
                                    p2pSession = session
                                    dhtSignalChannel = created.second
                                    dhtSignalApplied = false
                                    dhtStatus = if (created.second != null) {
                                        "DHT-узел запущен. Ожидаю зашифрованный сигнал собеседника."
                                    } else {
                                        "DHT не запустилась; доступен ручной обмен SDP-кодами."
                                    }
                                    chatLines = withContext(Dispatchers.IO) {
                                        formatChatHistory(EncryptedMessageHistoryStore(appContext).readConversation(activeConversationId))
                                    }
                                    p2pStatus = "Сессия создана; ожидаю WebRTC-соединение…"
                                } catch (error: Exception) {
                                    p2pStatus = "Не подключено"
                                    p2pError = error.message ?: "Не удалось создать P2P-сессию."
                                } finally {
                                    p2pCreating = false
                                }
                            }
                        }
                    },
                    enabled = activeConversationId.isNotBlank() && !p2pCreating,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (p2pCreating) "Создаю соединение…" else if (p2pSession == null) "Подключиться к выбранному контакту" else "Переподключить P2P") }
                if (p2pSession != null) {
                    Button(
                        onClick = {
                            val session = p2pSession
                            if (session == null) {
                                audioCallStatus = "Сначала подключись к контакту."
                            } else if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                pendingAudioCall = true
                                microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                audioPrepared = session.prepareAudioCall()
                                val started = audioPrepared && session.startAudioCall()
                                audioCallStatus = if (started) "Вызов отправлен через зашифрованную DHT-сигнализацию." else "Не удалось подготовить микрофон или начать звонок."
                            }
                        },
                        enabled = p2pStatus == "DATA_CHANNEL_OPEN",
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (audioPrepared) "Позвонить ещё раз" else "Позвонить") }
                    OutlinedButton(
                        onClick = {
                            val notified = p2pSession?.endAudioCall() == true
                            audioPrepared = false
                            audioCallStatus = if (notified) "Запрос завершения звонка отправлен собеседнику." else "Микрофон выключен локально, но уведомить собеседника не удалось."
                        },
                        enabled = audioPrepared,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Выключить микрофон") }
                    Text(audioCallStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    OutlinedButton(
                        onClick = {
                            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                videoPrepared = p2pSession?.prepareVideoCall() == true
                                videoCameraEnabled = videoPrepared
                                videoCallStatus = if (videoPrepared) "Камера готова. Подготовь микрофон и создай видео-предложение." else "Не удалось подготовить камеру."
                            } else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (videoPrepared) "Камера подготовлена" else "Разрешить камеру для видеозвонка") }
                    Button(
                        onClick = {
                            val started = p2pSession?.startVideoCall() == true
                            videoCallStatus = if (started) "Создано SDP-предложение с аудио и видео. Передай его собеседнику." else "Сначала подготовь камеру."
                        },
                        enabled = videoPrepared && audioPrepared && p2pStatus == "DATA_CHANNEL_OPEN",
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Начать видеозвонок / создать offer") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                videoCameraEnabled = !videoCameraEnabled
                                p2pSession?.setCameraEnabled(videoCameraEnabled)
                            },
                            enabled = videoPrepared,
                            modifier = Modifier.weight(1f)
                        ) { Text(if (videoCameraEnabled) "Выключить камеру" else "Включить камеру") }
                        OutlinedButton(
                            onClick = {
                                val switched = p2pSession?.switchCamera() == true
                                videoCallStatus = if (switched) "Переключение камеры запрошено." else "Не удалось переключить камеру."
                            },
                            enabled = videoPrepared,
                            modifier = Modifier.weight(1f)
                        ) { Text("Сменить камеру") }
                    }
                    OutlinedButton(
                        onClick = {
                            p2pSession?.stopVideoCall()
                            videoPrepared = false
                            remoteVideoReady = false
                            videoCallStatus = "Видеокамера выключена."
                        },
                        enabled = videoPrepared,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Завершить видеопередачу") }
                    if (videoPrepared || remoteVideoReady) {
                        Text("Видео собеседника", fontWeight = FontWeight.SemiBold)
                        AndroidView(
                            factory = { context -> p2pSession!!.createVideoRenderer(context, false) },
                            modifier = Modifier.fillMaxWidth().height(220.dp)
                        )
                        if (videoPrepared) {
                            Text("Твоё изображение", fontWeight = FontWeight.SemiBold)
                            AndroidView(
                                factory = { context -> p2pSession!!.createVideoRenderer(context, true) },
                                modifier = Modifier.fillMaxWidth().height(140.dp)
                            )
                        }
                    }
                    Text(videoCallStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    if (localPeerDescription.isNotBlank()) {
                        Text("Резервный код подключения (если DHT недоступна):", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        SelectionContainer { Text(localPeerDescription, fontSize = 10.sp, color = MaterialTheme.colorScheme.primary) }
                    }
                    Text(dhtStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    OutlinedButton(
                        onClick = {
                            if (remotePeerDescription.contains("m=audio") && !audioPrepared) {
                                p2pError = "Сначала разреши микрофон и подготовь аудиозвонок, затем прими аудио-предложение."
                                return@OutlinedButton
                            }
                            if (remotePeerDescription.contains("m=video") && !videoPrepared) {
                                p2pError = "Для двустороннего видеозвонка сначала разреши камеру и подготовь видео."
                                return@OutlinedButton
                            }
                            val accepted = p2pSession?.applyRemoteDescription(remotePeerDescription.trim()) == true
                            p2pError = if (accepted) "" else "Не удалось принять описание. Проверь полный JSON от собеседника."
                        },
                        enabled = remotePeerDescription.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Принять код вручную (резервный способ)") }
                    OutlinedButton(
                        onClick = {
                            p2pSession?.close()
                            p2pSession = null
                            dhtSignalChannel = null
                            dhtSignalApplied = false
                            localPeerDescription = ""
                            remotePeerDescription = ""
                            p2pStatus = "Отключено"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Отключиться") }
                }
                if (p2pSession != null) {
                    Spacer(Modifier.height(10.dp))
                    if (chatLines.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Сообщений пока нет. Напиши первым!",
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 360.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            chatLines.takeLast(60).forEach { line ->
                                val outgoing = line.startsWith("Я:")
                                val statusOnly = line.startsWith("✓ Доставлено:")
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start
                                ) {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(if (statusOnly) 0.72f else 0.86f),
                                        shape = RoundedCornerShape(
                                            topStart = 16.dp,
                                            topEnd = 16.dp,
                                            bottomStart = if (outgoing) 16.dp else 4.dp,
                                            bottomEnd = if (outgoing) 4.dp else 16.dp
                                        ),
                                        colors = CardDefaults.cardColors(
                                            containerColor = when {
                                                statusOnly -> MaterialTheme.colorScheme.surfaceVariant
                                                outgoing -> MaterialTheme.colorScheme.primaryContainer
                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        )
                                    ) {
                                        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                            val body = chatBody(line)
                                            val attachment = runCatching { ChatAttachmentCodec.decodeOrNull(body) }.getOrNull()
                                            Text(
                                                if (attachment != null) "📎 ${attachment.fileName} · ${attachment.bytes.size} байт" else body,
                                                fontSize = 14.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (attachment != null) {
                                                TextButton(
                                                    onClick = {
                                                        attachmentToSave = attachment
                                                        attachmentSaveLauncher.launch(attachment.fileName)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                                ) { Text("Сохранить файл") }
                                            }
                                            if (outgoing && !statusOnly) {
                                                Text(
                                                    when {
                                                        line.contains("доставлено", ignoreCase = true) -> "✓✓ Доставлено"
                                                        line.contains("ожидает отправки", ignoreCase = true) ||
                                                            line.contains("сохранено", ignoreCase = true) ||
                                                            line.contains("ожидает соединения", ignoreCase = true) -> "◷ Ожидает отправки"
                                                        else -> "✓ Отправлено · ждём подтверждения"
                                                    },
                                                    modifier = Modifier.align(Alignment.End).padding(top = 3.dp),
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        TextButton(onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                            Text("Включить уведомления")
                        }
                    }
                    if (fileTransferProgress != null) {
                        Text(fileTransferProgress!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    if (mediaRecordingStatus.isNotBlank()) {
                        Text(mediaRecordingStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    if (receivedFileToSave != null) {
                        ReceivedMediaPreview(file = receivedFileToSave!!)
                        TextButton(onClick = { attachmentSaveLauncher.launch(receivedFileToSave!!.name) }) {
                            Text("Сохранить полученный файл: ${receivedFileToSave!!.name}")
                        }
                    }
                    if (notificationStatus.isNotBlank()) {
                        Text(notificationStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                    }
                    Text("Файлы до 500 МБ передаются частями напрямую по P2P и шифруются через Olm. Оба устройства должны быть подключены.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (mediaRecorder == null) requestMediaRecording("voice")
                                else if (mediaRecordingKind == "voice") stopMediaRecording(true)
                            },
                            enabled = !mediaSending && (mediaRecorder == null || mediaRecordingKind == "voice"),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (mediaRecordingKind == "voice") "Отправить голосовое" else "🎙 Голосовое") }
                        OutlinedButton(
                            onClick = {
                                if (mediaRecorder == null) requestMediaRecording("video")
                                else if (mediaRecordingKind == "video") stopMediaRecording(true)
                            },
                            enabled = !mediaSending && (mediaRecorder == null || mediaRecordingKind == "video"),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (mediaRecordingKind == "video") "Отправить кружочек" else "◉ Кружочек") }
                    }
                    if (mediaRecorder != null) {
                        TextButton(onClick = { stopMediaRecording(false) }) { Text("Отменить запись") }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { attachmentPicker.launch(arrayOf("*/*")) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp)
                        ) { Text("＋") }
                        Spacer(Modifier.width(6.dp))
                        OutlinedTextField(
                            value = chatDraft,
                            onValueChange = { chatDraft = it.take(8_000) },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Сообщение…") },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val text = chatDraft.trim()
                                if (p2pSession != null && text.isNotEmpty()) {
                                    val warnings = messageSafetyWarnings(text)
                                    if (warnings.isNotEmpty()) {
                                        sendWarningText = text
                                        sendWarningReasons = warnings
                                    } else {
                                        sendTextNow(text)
                                    }
                                }
                            },
                            enabled = chatDraft.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                            shape = RoundedCornerShape(20.dp)
                        ) { Text("➤") }
                    }
                    OutlinedButton(
                        onClick = {
                            val session = p2pSession
                            if (session != null) coroutineScope.launch {
                                val count = withContext(Dispatchers.IO) { session.retryPending() }
                                p2pStatus = "Повторная отправка: принято каналом $count"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Повторить недоставленные") }
                }
                Spacer(Modifier.height(6.dp))
                Text("Важно: прямой P2P может раскрыть сетевой адрес собеседнику. Если собеседник офлайн, сообщение останется только на устройстве отправителя до повторной отправки. Не отправляй секреты через тестовую сборку.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                Spacer(Modifier.height(14.dp))
                ChatLocalAssistantPanel(
                    conversationId = activeConversationId,
                    appContext = appContext
                )

            }
        }
        }
        if (selectedTab == 2) {
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Локальная проверка текста", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Поиск возможных паролей, кодов и номеров выполняется только на этом устройстве. Сообщения не отправляются.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = safetyDraft, onValueChange = { safetyDraft = it; safetyReport = null }, modifier = Modifier.fillMaxWidth(), label = { Text("Текст для проверки") }, minLines = 3)
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    val findings = MessageSafetyChecks.findSensitiveData(safetyDraft).map { it.explanation }.toMutableList()
                    val urls = Regex("""https?://[^\s<>()]+""", RegexOption.IGNORE_CASE).findAll(safetyDraft).map { it.value }.toList()
                    urls.forEach { url ->
                        val link = MessageSafetyChecks.inspectUrl(url)
                        if (link.shouldWarn) findings += "Ссылка требует внимания: " + link.risks.joinToString { it.name }
                    }
                    safetyReport = findings.distinct()
                }, enabled = safetyDraft.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Проверить на устройстве") }
                safetyReport?.let { findings ->
                    Spacer(Modifier.height(8.dp))
                    if (findings.isEmpty()) Text("Явных совпадений не найдено. Это не гарантирует безопасность текста или ссылок.", color = MaterialTheme.colorScheme.primary)
                    else findings.forEach { Text("• $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 3.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                Text("Проверка эвристическая: возможны пропуски и ложные срабатывания. Это не антивирус и не отправка сообщения.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("TURN-сервер для сложных сетей", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("TURN помогает передавать WebRTC-трафик через сервер, если прямое соединение блокируется NAT или мобильной сетью. Здесь задаются данные уже размещённого TURN-сервера; сам сервер приложение не создаёт.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = turnUrl,
                    onValueChange = { turnUrl = it.take(512) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("TURN URL (например turn:host:3478 или turns:host:5349)") },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = turnUsername,
                    onValueChange = { turnUsername = it.take(256) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Имя пользователя TURN") },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = turnCredential,
                    onValueChange = { turnCredential = it.take(512) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Временный пароль / credential TURN") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        try {
                            if (turnUrl.isBlank()) {
                                turnConfigStore.clear()
                                turnUsername = ""
                                turnCredential = ""
                                turnStatus = "TURN отключён. В строгом режиме остаётся только прямое соединение."
                            } else {
                                turnConfigStore.save(TurnServerConfig(turnUrl.trim(), turnUsername.trim(), turnCredential))
                                turnStatus = "TURN сохранён зашифрованно, но строгий режим его не применяет."
                            }
                            p2pSession?.close()
                            p2pSession = null
                            p2pStatus = "Переподключись для применения ICE-настроек."
                        } catch (error: Exception) {
                            turnStatus = error.message ?: "Не удалось сохранить TURN-настройки."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Сохранить TURN-настройки") }
                Text(turnStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                Spacer(Modifier.height(4.dp))
                Text("Не вставляй сюда пароль администратора. Используй только отдельные временные TURN-учётные данные. Без размещённого TURN-сервера это поле само по себе соединение не улучшит.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Резервная доставка при сбое P2P", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("HTTPS-адрес используется для регистрации телефонного узла в общем пуле Nexor и для статистики в панели администратора/модератора. Резервная очередь сообщений в строгом P2P-режиме пока не включена.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = fallbackRelayBaseUrl,
                    onValueChange = { fallbackRelayBaseUrl = it.take(512) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("HTTPS-адрес координатора Nexor") },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = fallbackRelayToken,
                    onValueChange = { fallbackRelayToken = it.take(512) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Персональный токен аккаунта Nexor") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        try {
                            fallbackRelayConfigStore.save(FallbackRelayConfig(fallbackRelayBaseUrl.trim(), fallbackRelayToken.trim()))
                            fallbackRelayStatus = "HTTPS-адрес и токен сохранены в Android Keystore. Узел сможет зарегистрироваться в координаторе; резервная очередь сообщений пока не используется."
                            p2pSession?.close()
                            p2pSession = null
                            p2pStatus = "Переподключись для применения настроек резервной доставки."
                        } catch (error: Exception) {
                            fallbackRelayStatus = error.message ?: "Не удалось сохранить настройки."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Сохранить резервные настройки") }
                OutlinedButton(
                    onClick = {
                        fallbackRelayConfigStore.clear()
                        fallbackRelayBaseUrl = ""
                        fallbackRelayToken = ""
                        fallbackRelayStatus = "Резервная доставка отключена."
                        p2pSession?.close()
                        p2pSession = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Отключить резервную доставку") }
                Text(fallbackRelayStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                Spacer(Modifier.height(4.dp))
                Text("Пока сервер не размещён и личные токены не выданы, функция не активна. Токен хранится с шифрованием Android Keystore; не отправляй его никому.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Nexor — прозрачность защиты", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Помощник объясняет только те функции, которые действительно есть в текущей сборке.")
                TextButton(onClick = { transparencyExpanded = !transparencyExpanded }) {
                    Text(if (transparencyExpanded) "Скрыть объяснение" else "Что защищено сейчас?")
                }
                if (transparencyExpanded) {
                    Text("• Профиль хранится в зашифрованном виде в приватном хранилище приложения; ключ создаёт Android Keystore.")
                    Text("• Пароль панели администратора хранится как солёный PBKDF2-HMAC-SHA256-верификатор, а не как открытый текст.")
                    Text("• Проверка текста и ссылок выполняется локально эвристиками; она может ошибаться и не является антивирусом.")
                    Text("• В строгом режиме приложение не запускает DHT и не обращается к серверам сигналинга, STUN, TURN или резервного хранения. Offer/answer передаются вручную между контактами. Сообщения остаются в зашифрованной локальной очереди до прямого соединения; доставка подтверждается только квитанцией получателя.")
                    Text("• Небольшие вложения до 96 КБ проходят через тот же зашифрованный конверт. Большие файлы пока не поддерживаются.")
                    Text("• Уведомления приходят только при активной P2P-сессии; push при закрытом приложении не настроен. В строгом режиме STUN/TURN и резервный сервер намеренно отключены.")
                    Text("• Локальный пароль администратора не защищает сервер и может быть обойдён при модификации приложения или компрометации устройства.")
                    Text("Не отправляй секретные данные через эту тестовую сборку.")
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp)) {
                Text("Состояние защиты", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                StatusLine("Локальный профиль", "Зашифрован")
                StatusLine("Ключ профиля", "Android Keystore")
                StatusLine("WebRTC P2P-транспорт", "Интегрирован; тест двух устройств нужен")
                StatusLine("Подтверждения и повторы", "Реализованы; тест двух устройств нужен")
                StatusLine("Шифрование сообщений", "HPKE-прототип; E2EE не подтверждено")
                StatusLine("vodozemac Olm / Double Ratchet", "Экспериментальное ядро; не подключено к чатам")
                StatusLine("Проверка ключа контакта", "Ручная сверка отпечатка")
                StatusLine("Вложения", "До 96 КБ")
                StatusLine("Уведомления", "Только при активной сессии")
                StatusLine("TURN fallback", "Не настроен")
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Сторонние библиотеки и лицензии", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { licensesExpanded = !licensesExpanded }) {
                        Text(if (licensesExpanded) "Скрыть" else "Подробнее")
                    }
                }
                Text("Nexor Messenger сохраняет собственный бренд и исходный код. Для сторонних компонентов действуют их собственные лицензии.")
                if (licensesExpanded) {
                    Divider()
                    Text("vodozemac 0.12.0", fontWeight = FontWeight.SemiBold)
                    Text("Назначение: экспериментальное криптографическое ядро Olm / Double Ratchet.")
                    Text("Авторство: vodozemac contributors / Matrix.org.")
                    Text("Лицензия: Apache License 2.0.")
                    Text("Исходный проект: https://github.com/matrix-org/vodozemac")
                    Text("Текст лицензии включён в пакет проекта: LICENSES/Apache-2.0.txt.")
                    Text("Статус интеграции: Rust JNI-библиотеки собраны для arm64-v8a и x86_64; Kotlin-фасад и Android Keystore подключены. Активный P2P-чат пока не переведён на vodozemac.")
                    Button(
                        onClick = {
                            vodozemacRuntimeStatus = "Проверяю нативный модуль…"
                            coroutineScope.launch {
                                vodozemacRuntimeStatus = try {
                                    withContext(Dispatchers.IO) {
                                        val core = VodozemacCryptoCore(appContext)
                                        val version = core.engineVersion().optString("version", "unknown")
                                        val account = core.loadOrCreateAccount()
                                        val publicBundle = account.getJSONObject("public_bundle")
                                        "Модуль загружен. vodozemac $version; ключи аккаунта созданы и сохранены. Отпечаток локального публичного ключа: " +
                                            publicBundle.getString("curve25519_identity_key").take(16) + "…"
                                    }
                                } catch (error: Exception) {
                                    "Проверка не пройдена: " + (error.message ?: error.javaClass.simpleName)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Проверить криптомодуль на устройстве") }
                    Text(vodozemacRuntimeStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                    Text("Остальные зависимости и их лицензии должны быть перечислены здесь перед публикацией релизной сборки.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Сбросить локальный профиль") }
        Spacer(Modifier.height(8.dp))
        Text(
            "Локальное шифрование профиля не является сквозным шифрованием переписки. Не используй эту версию для передачи секретов.",
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            fontSize = 12.sp
        )
        }
    }
    }
    }
}


private fun generateRoomToken(): String {
    val bytes = ByteArray(32)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}


private const val NEXOR_NOTIFICATION_CHANNEL = "nexor_messages"

private fun createNexorNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            NEXOR_NOTIFICATION_CHANNEL,
            "Сообщения Nexor",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Уведомления о новых сообщениях Nexor" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

private fun postIncomingNotification(context: Context, senderId: String) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pendingIntent = PendingIntent.getActivity(
        context, 0, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notification = NotificationCompat.Builder(context, NEXOR_NOTIFICATION_CHANNEL)
        .setSmallIcon(android.R.drawable.sym_action_chat)
        .setContentTitle("Nexor")
        .setContentText("Новое сообщение от $senderId")
        .setContentIntent(pendingIntent)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .build()
    runCatching { NotificationManagerCompat.from(context).notify(senderId.hashCode(), notification) }
}

private fun messageSafetyWarnings(text: String): List<String> {
    val warnings = MessageSafetyChecks.findSensitiveData(text).map { it.explanation }.toMutableList()
    val urls = Regex("""https?://[^\s<>()]+""", RegexOption.IGNORE_CASE).findAll(text).map { it.value }.toList()
    urls.forEach { url ->
        val finding = MessageSafetyChecks.inspectUrl(url)
        if (finding.shouldWarn) {
            warnings += "Ссылка требует внимания: " + finding.risks.joinToString { it.name }
        }
    }
    return warnings.distinct()
}

private fun chatBody(line: String): String {
    var body = line.substringAfter(": ", line)
    listOf(" · доставлено", " · ожидает отправки", " · ожидает подтверждения").forEach {
        body = body.removeSuffix(it)
    }
    return body
}

private fun stableConversationId(firstUserId: String, secondUserId: String): String {
    val canonical = listOf(firstUserId, secondUserId).sorted().joinToString(":")
    return MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

private fun formatChatHistory(records: List<LocalMessageRecord>): List<String> =
    records.map { record ->
        val prefix = if (record.direction == MessageDirection.OUTGOING) "Я" else record.senderId
        val suffix = when (record.deliveryState) {
            MessageDeliveryState.DELIVERED -> " · доставлено"
            MessageDeliveryState.PENDING -> " · ожидает отправки"
            MessageDeliveryState.SENT_TO_TRANSPORT -> " · ожидает подтверждения"
            MessageDeliveryState.RECEIVED -> ""
        }
        "$prefix: ${record.plaintext}$suffix"
    }

@Composable
private fun StatusLine(label: String, status: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f))
        Text(status, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
    }
}
