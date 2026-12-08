package com.stackcore.mimoguardian.mesh

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.stackcore.mimoguardian.GuardianApplication
import com.stackcore.mimoguardian.dispatch.EmergencyDispatchClient
import com.stackcore.mimoguardian.dispatch.GuardianProfileStore
import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator
import com.stackcore.mimoguardian.security.GuardianCrypto
import com.stackcore.mimoguardian.sensor.GuardianSensorMonitor
import com.stackcore.mimoguardian.sensor.PossibleFallCandidate
import com.stackcore.mimoguardian.platform.GuardianLocationTracker
import com.stackcore.mimoguardian.voice.VoiceDistressEngine
import com.stackcore.mimoguardian.voice.VoiceModelInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** User-started foreground service for nearby peer discovery and automatic emergency relay. */
class GuardianMeshService : Service(), NearbyMeshTransport.Listener {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var transport: NearbyMeshTransport
    private lateinit var router: EmergencyMeshRouter
    private lateinit var notificationManager: NotificationManager
    private var sensorMonitor: GuardianSensorMonitor? = null
    private var pendingFallJob: Job? = null
    private var relayRetryJob: Job? = null
    private var incidentRestoreJob: Job? = null
    private var locationTracker: GuardianLocationTracker? = null
    private var locationTrackingStarted = false
    @Volatile private var activeIncident: EmergencyPacket? = null
    private val incidentPublicationLock = Any()
    private var incidentPublicationInProgress = false
    private var voiceEngine: VoiceDistressEngine? = null
    private var voiceSetupJob: Job? = null

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            if (!::transport.isInitialized) return
            // Re-evaluate the radio immediately instead of waiting for the periodic retry.
            transport.start()
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannels()
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(this, bluetoothStateReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopFallMonitoring()
                stopVoicePipeline()
                stopIncidentLocationTracking()
                stopTransport()
                runtimePrefs().edit().putBoolean(KEY_MESH_ENABLED, false).putBoolean(KEY_FALL_ENABLED, false).putInt(KEY_PEER_COUNT, 0).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_FALL -> cancelPendingFall()
            ACTION_MANUAL_SOS -> publishManualSos()
            ACTION_RESOLVE_INCIDENT -> resolveActiveIncident()
            ACTION_DISABLE_FALL -> stopFallMonitoring()
            ACTION_ENROLL_VOICE -> startVoicePipeline(true)
            ACTION_ENABLE_VOICE -> startVoicePipeline(false)
            ACTION_DISABLE_VOICE -> stopVoicePipeline()
            ACTION_ENABLE_FALL -> {
                startRelay()
                startFallMonitoring()
            }
            ACTION_START, null -> {
                startRelay()
                // Android may recreate a START_STICKY service with a null Intent.
                // Restore the user's previously enabled fall monitor after the
                // foreground service has been promoted again.
                if (runtimePrefs().getBoolean(KEY_FALL_ENABLED, false)) {
                    startFallMonitoring()
                }
            }
        }
        return START_STICKY
    }

    private fun startRelay() {
        if (::transport.isInitialized) {
            transport.start()
            return
        }
        val notification = serviceNotification("شبكة الاستغاثة قيد التشغيل")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, notification)
        }

        val guardianApp = application as GuardianApplication
        val repository = guardianApp.emergencyRepository
        val authenticator = EmergencyEnvelopeAuthenticator(GuardianCrypto())
        router = EmergencyMeshRouter(
            repository = repository,
            authenticator = authenticator,
            trustedContacts = guardianApp.trustedContactRepository,
            broadcast = { bytes -> if (::transport.isInitialized) transport.sendToAll(bytes) },
            onFirstAlert = { packet -> showEmergencyRelayNotification(packet) },
            onRejected = { message -> updateServiceNotification("تعذر تمرير رسالة: $message") }
        )
        transport = NearbyMeshTransport(
            applicationContext,
            "MIMO Guardian",
            this
        )
        runtimePrefs().edit().putBoolean(KEY_MESH_ENABLED, true).apply()
        transport.start()

        // Durable store-and-forward retry: disconnected or temporarily unavailable peers
        // receive pending incidents on the next retry or immediately on reconnection.
        relayRetryJob?.cancel()
        relayRetryJob = serviceScope.launch {
            while (isActive) {
                delay(RELAY_RETRY_INTERVAL_MS)
                if (::transport.isInitialized) {
                    transport.start()
                    runtimePrefs().edit().putInt(KEY_PEER_COUNT, transport.connectedPeerCount()).apply()
                }
                if (::router.isInitialized) {
                    router.replayPending(System.currentTimeMillis())
                }
            }
        }

        // Restore an unexpired incident created by this phone after process recreation.
        incidentRestoreJob?.cancel()
        incidentRestoreJob = serviceScope.launch {
            val restored = repository.activeForOrigin(
                authenticator.localOriginId(),
                System.currentTimeMillis()
            ).maxByOrNull { it.revision }
            if (restored != null) {
                activeIncident = restored
                startIncidentLocationTracking()
                updateServiceNotification("تم استعادة استغاثة نشطة — جارٍ استمرار التحديث والتمرير")
                // The local Room record survives process death. Resume cloud dispatch
                // for this incident after the service has been recreated.
                dispatchCloudReport(
                    restored,
                    "Recovered active ${restored.kind.name.lowercase()} incident after service restart. SOS ID: ${restored.sosId}. Mesh relay remains enabled."
                )
            }
        }
    }

    private fun startFallMonitoring() {
        if (sensorMonitor != null) return
        sensorMonitor = GuardianSensorMonitor(
            applicationContext,
            onPossibleFall = { candidate -> onPossibleFall(candidate) },
            onUnavailable = { updateServiceNotification("هذا الهاتف لا يوفر مستشعر تسارع مناسبًا") },
            onStatus = { status -> updateServiceNotification(status) }
        ).also { monitor ->
            if (monitor.start()) { runtimePrefs().edit().putBoolean(KEY_FALL_ENABLED, true).apply(); updateServiceNotification("محرك تحليل المستشعرات يعمل محليًا") }
            else sensorMonitor = null
        }
    }

    private fun stopFallMonitoring() {
        sensorMonitor?.stop()
        sensorMonitor = null
        runtimePrefs().edit().putBoolean(KEY_FALL_ENABLED, false).apply()
        cancelPendingFall()
    }

    /** Atomically prevent simultaneous fall, voice, and manual triggers from creating duplicate incidents. */
    private fun reserveIncidentPublication(): Boolean = synchronized(incidentPublicationLock) {
        if (incidentPublicationInProgress || activeIncident?.status == EmergencyStatus.ACTIVE) {
            false
        } else {
            incidentPublicationInProgress = true
            true
        }
    }

    private fun releaseIncidentPublication() {
        synchronized(incidentPublicationLock) {
            incidentPublicationInProgress = false
        }
    }

    /** Fall is an independent emergency trigger: no microphone, speech, or owner voiceprint is required. */
    private fun onPossibleFall(candidate: PossibleFallCandidate) {
        if (pendingFallJob?.isActive == true || activeIncident?.status == EmergencyStatus.ACTIVE) return
        showFallCountdown(candidate)
        pendingFallJob = serviceScope.launch {
            delay(FALL_CONFIRMATION_WINDOW_MS)
            if (!isActive || !::router.isInitialized) return@launch
            incidentRestoreJob?.join()
            // Another SOS source may have fired during the fall countdown. Never create
            // a second incident for the same emergency window.
            if (!reserveIncidentPublication()) {
                notificationManager.cancel(FALL_NOTIFICATION_ID)
                pendingFallJob = null
                updateServiceNotification("تم منع إنشاء بلاغ مكرر لوجود استغاثة أخرى نشطة أو قيد الإنشاء")
                return@launch
            }
            try {
            val now = System.currentTimeMillis()
            val initialLocation = prepareInitialLocation()
            // Do not route fall events through VoiceDistressEngine or biometric checks.
            val packet = EmergencyPacketFactory(
                EmergencyEnvelopeAuthenticator(GuardianCrypto())
            ).possibleFall(now, initialLocation)
            val published = router.publish(packet, now)
            if (published) {
                activeIncident = packet
                startIncidentLocationTracking()
                dispatchCloudReport(
                    packet,
                    "Sensor fusion detected free-fall (${candidate.freeFallDurationMs}ms), impact ${"%.2f".format(candidate.peakImpactG)}g, peak rotation ${"%.2f".format(candidate.peakAngularVelocityRadPerSec)}rad/s, then ${candidate.stillnessDurationMs}ms stillness. Heuristic score: ${(candidate.confidence * 100).toInt()}%. No cancellation was received."
                )
            }
            notificationManager.cancel(FALL_NOTIFICATION_ID)
            updateServiceNotification(
                if (published) "تم إرسال استغاثة السقوط — بدأ تحديث الموقع والتمرير عبر Mesh"
                else "تعذر إنشاء استغاثة السقوط — تحقق من حالة الشبكة"
            )
            pendingFallJob = null
            } finally {
                releaseIncidentPublication()
            }
        }
    }

    private fun startVoicePipeline(enroll: Boolean) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            updateServiceNotification("يلزم منح إذن الميكروفون من واجهة التطبيق أولًا")
            return
        }
        startRelay()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                SERVICE_NOTIFICATION_ID,
                serviceNotification(if (enroll) "تجهيز تسجيل بصمة الصوت" else "تهيئة المراقبة الصوتية المحلية"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        }

        // Cancel any previous model download/initialization before replacing the engine.
        voiceSetupJob?.cancel()
        voiceEngine?.stop()
        runtimePrefs().edit().putBoolean(KEY_VOICE_ENABLED, false).apply()

        val engine = VoiceDistressEngine(
            applicationContext,
            onStatus = { updateServiceNotification(it) },
            onEnrolled = {
                runtimePrefs().edit()
                    .putBoolean(KEY_VOICE_ENROLLED, true)
                    .putBoolean(KEY_VOICE_ENABLED, false)
                    .apply()
                updateServiceNotification("اكتمل تسجيل بصمة صوت صاحب الحساب وحُفظت مشفرة على الهاتف. يمكنك الآن تشغيل المراقبة.")
            },
            onOwnerDistress = { phrase, score ->
                updateServiceNotification("تم التحقق من بصمة صاحب الحساب وعبارة الاستغاثة — جارٍ إنشاء البلاغ")
                publishVoiceDistress(phrase, score)
            }
        )
        voiceEngine = engine
        updateServiceNotification(if (enroll) "تحميل نماذج الصوت ثم بدء التسجيل — قد يستغرق الإعداد الأول وقتًا" else "تحميل نماذج الصوت ثم بدء المراقبة المحلية")

        voiceSetupJob = serviceScope.launch {
            try {
                val models = VoiceModelInstaller(applicationContext).ensureInstalled { progress ->
                    updateServiceNotification(progress)
                }
                if (!isActive || voiceEngine !== engine) return@launch
                engine.start(models.speechModelPath, models.speakerModelPath, enroll)
                if (!enroll) runtimePrefs().edit().putBoolean(KEY_VOICE_ENABLED, true).apply()
            } catch (error: Exception) {
                if (voiceEngine === engine) {
                    engine.stop()
                    voiceEngine = null
                    runtimePrefs().edit().putBoolean(KEY_VOICE_ENABLED, false).apply()
                    updateServiceNotification(
                        "تعذر تشغيل الصوت: ${error.localizedMessage ?: error.javaClass.simpleName}. تحقق من مساحة التخزين والإنترنت وإذن الميكروفون ثم أعد المحاولة."
                    )
                }
            }
        }
    }

    private fun stopVoicePipeline() {
        voiceSetupJob?.cancel()
        voiceSetupJob = null
        voiceEngine?.stop()
        voiceEngine = null
        runtimePrefs().edit().putBoolean(KEY_VOICE_ENABLED, false).apply()
        updateServiceNotification("تم إيقاف المراقبة الصوتية")
    }

    private fun publishVoiceDistress(phrase: String, score: Float) {
        cancelPendingFallForAnotherSos()
        serviceScope.launch {
            if (!::router.isInitialized) startRelay()
            incidentRestoreJob?.join()
            if (!reserveIncidentPublication()) {
                updateServiceNotification("توجد استغاثة نشطة أو قيد الإنشاء؛ تم منع تكرار البلاغ")
                return@launch
            }
            try {
            if (!::router.isInitialized) return@launch
            val now = System.currentTimeMillis()
            val initialLocation = prepareInitialLocation()
            val packet = EmergencyPacketFactory(EmergencyEnvelopeAuthenticator(GuardianCrypto())).voiceDistress(now, initialLocation)
            if (router.publish(packet, now)) {
                activeIncident = packet
                startIncidentLocationTracking()
                dispatchCloudReport(packet, "Owner voice biometric matched locally (score ${"%.3f".format(score)}). Recognized distress phrase: $phrase. No raw audio or voice vector was uploaded.")
                updateServiceNotification("تم إنشاء بلاغ استغاثة صوتي موثّق محليًا — جارٍ تمريره عبر Mesh")
            } else updateServiceNotification("تعذر إنشاء بلاغ الاستغاثة الصوتي")
            } finally {
                releaseIncidentPublication()
            }
        }
    }

    private fun publishManualSos() {
        cancelPendingFallForAnotherSos()
        serviceScope.launch {
            if (!::router.isInitialized) startRelay()
            incidentRestoreJob?.join()
            if (!reserveIncidentPublication()) {
                updateServiceNotification("توجد استغاثة نشطة أو قيد الإنشاء؛ تم منع تكرار البلاغ")
                return@launch
            }
            try {
            if (!::router.isInitialized) return@launch
            val now = System.currentTimeMillis()
            val initialLocation = prepareInitialLocation()
            val packet = EmergencyPacketFactory(EmergencyEnvelopeAuthenticator(GuardianCrypto())).manualSos(now, initialLocation)
            val published = router.publish(packet, now)
            if (published) {
                activeIncident = packet
                startIncidentLocationTracking()
                dispatchCloudReport(packet, "Manual SOS activated by the user. The emergency packet is also being relayed over the nearby MIMO Mesh.")
                updateServiceNotification("تم إنشاء استغاثة يدوية — جارٍ تحديث الموقع والإبلاغ السحابي عند توفر الإنترنت")
            } else updateServiceNotification("تعذر إنشاء الاستغاثة اليدوية")
            } finally {
                releaseIncidentPublication()
            }
        }
    }

    private fun dispatchCloudReport(packet: EmergencyPacket, summary: String) {
        serviceScope.launch {
            val profile = GuardianProfileStore(applicationContext).read()
            if (profile.displayName.isBlank() || profile.email.isBlank()) {
                updateServiceNotification("الاستغاثة محفوظة عبر Mesh؛ افتح ملف الطوارئ وأدخل الاسم والبريد لتفعيل البلاغ السحابي")
                return@launch
            }
            val language = resources.configuration.locales[0]?.language ?: "ar"
            val client = EmergencyDispatchClient()
            var lastFailure = "تعذر الاتصال بالخادم"
            var retryDelayMs = 15_000L
            var attempt = 0
            while (isActive) {
                val result = client.send(packet, profile, language, summary)
                attempt += 1
                if (result.accepted) {
                    updateServiceNotification("استلم خادم الإبلاغ الطلب للإرسال الآلي — رقم البلاغ ${packet.sosId.take(8)}")
                    return@launch
                }
                lastFailure = result.message
                val status = result.httpCode
                // Retry transient/network failures and throttling. Invalid client
                // payloads/auth/configuration errors need user or server correction.
                if (status != null && status in 400..499 && status != 408 && status != 429) break
                updateServiceNotification(
                    "تعذر الإبلاغ السحابي مؤقتًا (المحاولة $attempt): ${lastFailure.take(70)}. ستتم إعادة المحاولة تلقائيًا؛ Mesh مستمر."
                )
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(5 * 60_000L)
            }
            updateServiceNotification("تعذر الإبلاغ السحابي: ${lastFailure.take(90)}. الاستغاثة محفوظة ومستمرة عبر Mesh")
        }
    }

    private fun resolveActiveIncident() {
        // The service may be recreated directly by the resolution action.
        if (!::router.isInitialized) startRelay()
        if (!::router.isInitialized) {
            updateServiceNotification("تعذر تهيئة شبكة الاستغاثة")
            return
        }
        serviceScope.launch {
            val repository = (application as GuardianApplication).emergencyRepository
            val authenticator = EmergencyEnvelopeAuthenticator(GuardianCrypto())
            val current = activeIncident ?: repository.activeForOrigin(
                authenticator.localOriginId(),
                System.currentTimeMillis()
            ).maxByOrNull { it.revision }
            if (current == null || current.status != EmergencyStatus.ACTIVE) {
                updateServiceNotification("لا توجد استغاثة نشطة على هذا الهاتف")
                return@launch
            }
            val now = maxOf(System.currentTimeMillis(), current.updatedAtEpochMs)
            try {
                val resolved = EmergencyPacketFactory(authenticator).withStatusUpdate(
                    current,
                    EmergencyStatus.RESOLVED,
                    now
                )
                if (router.publish(resolved, now)) {
                    activeIncident = resolved
                    locationTracker?.stop()
                    locationTracker = null
                    locationTrackingStarted = false
                    updateServiceNotification("تم إنهاء الاستغاثة وإرسال تحديث الحالة إلى الشبكة")
                } else updateServiceNotification("لم يتم إرسال تحديث إنهاء الاستغاثة")
            } catch (error: Exception) {
                updateServiceNotification("تعذر إنهاء الاستغاثة: ${error.message ?: "خطأ غير معروف"}")
            }
        }
    }

    /** Create the location source before SOS publication so its fresh cached fix can
     * be included in the very first signed emergency snapshot. */
    private fun prepareInitialLocation(): LocationFix? {
        promoteToLocationForeground()
        val tracker = locationTracker ?: createLocationTracker().also { locationTracker = it }
        return tracker.bestEffortLastKnownFix()
    }

    private fun createLocationTracker(): GuardianLocationTracker =
        GuardianLocationTracker(applicationContext, onLocation = { fix ->
            serviceScope.launch {
                val current = activeIncident ?: return@launch
                if (!::router.isInitialized || current.status != EmergencyStatus.ACTIVE) return@launch
                try {
                    val factory = EmergencyPacketFactory(EmergencyEnvelopeAuthenticator(GuardianCrypto()))
                    val updated = factory.withLocationUpdate(current, fix)
                    if (router.publish(updated, System.currentTimeMillis())) {
                        activeIncident = updated
                        updateServiceNotification("تم تحديث موقع الاستغاثة")
                    }
                } catch (error: Exception) {
                    updateServiceNotification("تعذر تحديث موقع الاستغاثة: ${error.message ?: "خطأ غير معروف"}")
                }
            }
        }, onUnavailable = {
            updateServiceNotification("الموقع غير متاح حاليًا — ستظل الاستغاثة تعمل دون تحديث موقع جديد")
        })

    private fun startIncidentLocationTracking() {
        if (locationTrackingStarted) return
        val tracker = locationTracker ?: createLocationTracker().also { locationTracker = it }
        promoteToLocationForeground()
        locationTrackingStarted = tracker.start()
        if (!locationTrackingStarted) locationTracker = null
    }

    /**
     * Android 10+ requires the running foreground service to declare the location
     * type before continuous location updates are started. Keep CONNECTED_DEVICE
     * as the base type and add LOCATION only after a runtime location grant.
     */
    private fun promoteToLocationForeground() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val hasLocationPermission =
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasLocationPermission) return
        startForeground(
            SERVICE_NOTIFICATION_ID,
            serviceNotification("استغاثة نشطة — مشاركة الموقع قيد التشغيل"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        )
    }

    private fun stopIncidentLocationTracking() {
        locationTracker?.stop()
        locationTracker = null
        locationTrackingStarted = false
        activeIncident = null
    }

    private fun showFallCountdown(candidate: PossibleFallCandidate) {
        val cancelIntent = Intent(this, GuardianMeshService::class.java).setAction(ACTION_CANCEL_FALL)
        val cancelPendingIntent = PendingIntent.getService(
            this, FALL_CANCEL_REQUEST, cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, EMERGENCY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("هل تعرضت لسقوط؟")
            .setContentText("اشتباه سقوط (${(candidate.confidence * 100).toInt()}%) — استغاثة بعد 20 ثانية إن لم تُلغِ.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "حلّل MIMO نمطًا يجمع سقوطًا حرًا واصطدامًا ثم سكونًا، بدرجة اشتباه ${(candidate.confidence * 100).toInt()}%. إذا كنت بخير اضغط «أنا بخير». إذا لم يحدث تفاعل خلال 20 ثانية، سيُنشئ الهاتف استغاثة سقوط ويربطها بمشاركة الموقع ثم يمررها عبر Mesh تلقائيًا."
            ))
            .addAction(0, "أنا بخير — إلغاء", cancelPendingIntent)
            .setAutoCancel(false)
            .setOngoing(true)
            .build()
        notificationManager.notify(FALL_NOTIFICATION_ID, notification)
    }

    private fun cancelPendingFallForAnotherSos() {
        pendingFallJob?.cancel()
        pendingFallJob = null
        notificationManager.cancel(FALL_NOTIFICATION_ID)
    }

    private fun cancelPendingFall() {
        pendingFallJob?.cancel()
        pendingFallJob = null
        notificationManager.cancel(FALL_NOTIFICATION_ID)
        updateServiceNotification("تم إلغاء تنبيه السقوط")
    }

    override fun onPeerConnected(endpointId: String) {
        serviceScope.launch {
            if (::router.isInitialized) router.replayPending(System.currentTimeMillis())
        }
        runtimePrefs().edit().putBoolean(KEY_MESH_ENABLED, true).putInt(KEY_PEER_COUNT, if (::transport.isInitialized) transport.connectedPeerCount() else 1).apply()
        updateServiceNotification("الشبكة نشطة — تم الاتصال بهاتف قريب")
    }

    override fun onPeerDisconnected(endpointId: String) {
        runtimePrefs().edit().putInt(KEY_PEER_COUNT, if (::transport.isInitialized) transport.connectedPeerCount() else 0).apply()
        updateServiceNotification("شبكة الاستغاثة تعمل — بانتظار أجهزة قريبة")
    }

    override fun onBytesReceived(endpointId: String, bytes: ByteArray) {
        serviceScope.launch {
            if (!::router.isInitialized) return@launch
            if (MeshAcknowledgementCodec.isAcknowledgement(bytes)) {
                runCatching { MeshAcknowledgementCodec.decodeAndVerify(bytes) }
                    .onSuccess { ack ->
                        updateServiceNotification("تم تأكيد استلام البلاغ ${ack.sosId.take(8)} من جهاز قريب")
                    }
                    .onFailure { error ->
                        updateServiceNotification("تم تجاهل تأكيد غير صالح: ${error.message ?: "خطأ تحقق"}")
                    }
                return@launch
            }

            val packet = runCatching {
                EmergencyEnvelopeAuthenticator(GuardianCrypto()).open(
                    EmergencyEnvelopeAuthenticator(GuardianCrypto()).decode(bytes)
                )
            }.getOrNull() ?: return@launch

            val accepted = router.receive(bytes, System.currentTimeMillis())
            if (accepted) {
                // ACK means authenticated + durably accepted by this peer; it is not an
                // end-to-end delivery guarantee and is never forwarded by other relays.
                val ackBytes = runCatching {
                    MeshAcknowledgementCodec.create(
                        packet.sosId,
                        packet.revision,
                        System.currentTimeMillis(),
                        GuardianCrypto()
                    )
                }.getOrNull() ?: return@launch
                transport.sendTo(endpointId, ackBytes)
            }
        }
    }

    override fun onTransportError(message: String) {
        runtimePrefs().edit().putInt(KEY_PEER_COUNT, 0).apply()
        updateServiceNotification(message)
    }

    private fun stopTransport() {
        relayRetryJob?.cancel()
        relayRetryJob = null
        if (::transport.isInitialized) transport.stop()
    }

    private fun createNotificationChannels() {
        val serviceChannel = NotificationChannel(
            SERVICE_CHANNEL,
            "MIMO Guardian mesh",
            NotificationManager.IMPORTANCE_LOW
        )
        val emergencyChannel = NotificationChannel(
            EMERGENCY_CHANNEL,
            "Emergency relay alerts",
            NotificationManager.IMPORTANCE_HIGH
        )
        notificationManager.createNotificationChannel(serviceChannel)
        notificationManager.createNotificationChannel(emergencyChannel)
    }

    private fun serviceNotification(text: String): Notification =
        NotificationCompat.Builder(this, SERVICE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("MIMO Guardian")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun runtimePrefs() = getSharedPreferences(RUNTIME_PREFS, MODE_PRIVATE)

    private fun updateServiceNotification(text: String) {
        runtimePrefs().edit().putString(KEY_LAST_STATUS, text).apply()
        if (!::notificationManager.isInitialized) return
        notificationManager.notify(SERVICE_NOTIFICATION_ID, serviceNotification(text))
    }

    private fun showEmergencyRelayNotification(packet: EmergencyPacket) {
        val kindText = when (packet.kind) {
            EmergencyKind.POSSIBLE_FALL -> "احتمال سقوط"
            EmergencyKind.MANUAL_SOS -> "طلب استغاثة يدوي"
            EmergencyKind.VOICE_DISTRESS -> "إشارة استغاثة صوتية"
            EmergencyKind.OTHER -> "حالة طوارئ"
        }
        val notification = NotificationCompat.Builder(this, EMERGENCY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("استغاثة عبر شبكة MIMO Guardian — $kindText")
            .setContentText("هاتفك يمرر طلب الاستغاثة تلقائيًا إلى أجهزة أخرى. لا يلزمك أي إجراء.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "وصلت رسالة استغاثة عبر شبكة MIMO Guardian. سيواصل هاتفك تمريرها تلقائيًا إلى أجهزة أخرى. لا يلزمك قبول الرسالة أو الضغط على أي زر."
            ))
            .setAutoCancel(true)
            .build()
        notificationManager.notify(packet.sosId.hashCode(), notification)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(bluetoothStateReceiver) }
        stopFallMonitoring()
        stopVoicePipeline()
        stopIncidentLocationTracking()
        stopTransport()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.stackcore.mimoguardian.mesh.START"
        const val ACTION_STOP = "com.stackcore.mimoguardian.mesh.STOP"
        const val ACTION_ENABLE_FALL = "com.stackcore.mimoguardian.mesh.ENABLE_FALL"
        const val ACTION_DISABLE_FALL = "com.stackcore.mimoguardian.mesh.DISABLE_FALL"
        const val ACTION_CANCEL_FALL = "com.stackcore.mimoguardian.mesh.CANCEL_FALL"
        const val ACTION_MANUAL_SOS = "com.stackcore.mimoguardian.mesh.MANUAL_SOS"
        const val ACTION_ENROLL_VOICE = "com.stackcore.mimoguardian.mesh.ENROLL_VOICE"
        const val ACTION_ENABLE_VOICE = "com.stackcore.mimoguardian.mesh.ENABLE_VOICE"
        const val ACTION_DISABLE_VOICE = "com.stackcore.mimoguardian.mesh.DISABLE_VOICE"
        const val ACTION_RESOLVE_INCIDENT = "com.stackcore.mimoguardian.mesh.RESOLVE_INCIDENT"
        const val RUNTIME_PREFS = "guardian_runtime_status"
        const val KEY_MESH_ENABLED = "mesh_enabled"
        const val KEY_FALL_ENABLED = "fall_enabled"
        const val KEY_VOICE_ENABLED = "voice_enabled"
        const val KEY_VOICE_ENROLLED = "voice_enrolled"
        const val KEY_PEER_COUNT = "peer_count"
        const val KEY_LAST_STATUS = "last_status"
        private const val SERVICE_CHANNEL = "guardian_mesh_service"
        private const val EMERGENCY_CHANNEL = "guardian_emergency_alerts"
        private const val SERVICE_NOTIFICATION_ID = 4101
        private const val FALL_NOTIFICATION_ID = 4102
        private const val FALL_CONFIRMATION_WINDOW_MS = 20_000L
        private const val RELAY_RETRY_INTERVAL_MS = 30_000L
        private const val FALL_CANCEL_REQUEST = 4103
    }
}
