package com.stackcore.mimoguardian.mesh

import android.Manifest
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
import android.os.VibrationEffect
import android.os.Vibrator
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.stackcore.mimoguardian.GuardianApplication
import com.stackcore.mimoguardian.dispatch.EmergencyDispatchWorker
import com.stackcore.mimoguardian.dispatch.EmergencyDispatchClient
import com.stackcore.mimoguardian.dispatch.GuardianProfileStore
import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator
import com.stackcore.mimoguardian.security.GuardianCrypto
import com.stackcore.mimoguardian.sensor.FallCountdownRecovery
import com.stackcore.mimoguardian.sensor.GuardianSensorMonitor
import com.stackcore.mimoguardian.sensor.PossibleFallCandidate
import com.stackcore.mimoguardian.platform.GuardianLocationTracker
import com.stackcore.mimoguardian.voice.VoiceDistressEngine
import com.stackcore.mimoguardian.voice.VoiceModelInstaller
import com.stackcore.mimoguardian.voice.TransientVoiceTranscript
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
    @Volatile private var voicePipelineGeneration: Int = 0
    private var fallWarningRingtone: Ringtone? = null
    private var fallWarningVibrator: Vibrator? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannels()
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
            ACTION_FINISH_VOICE_ENROLLMENT -> voiceEngine?.finishEnrollmentRecording()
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
                if (runtimePrefs().getBoolean(KEY_VOICE_ENABLED, false) &&
                    runtimePrefs().getBoolean(KEY_VOICE_ENROLLED, false)) {
                    startVoicePipeline(false)
                }
            }
        }
        return START_STICKY
    }

    private fun startRelay() {
        if (::transport.isInitialized) {
            transport.start()
            restorePendingFallCountdown()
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
                persistMeshDiagnostics()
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
        restorePendingFallCountdown()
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
        val startedAt = System.currentTimeMillis()
        persistPendingFallCandidate(candidate, startedAt)
        scheduleFallPublication(candidate, startedAt)
    }

    /**
     * Recover a pending confirmation after Android recreates the foreground service.
     * The persisted wall-clock timestamp keeps the original cancellation window rather
     * than silently restarting a fresh 20-second countdown.
     */
    private fun restorePendingFallCountdown() {
        if (pendingFallJob?.isActive == true) return
        val prefs = runtimePrefs()
        if (!prefs.getBoolean(KEY_FALL_PENDING, false)) return

        val startedAt = prefs.getLong(KEY_FALL_STARTED_AT, 0L)
        val remaining = FallCountdownRecovery.remainingMillis(startedAt, System.currentTimeMillis())
        if (remaining == null) {
            stopFallWarningAlarm()
            clearFallPendingState()
            notificationManager.cancel(FALL_NOTIFICATION_ID)
            updateServiceNotification("تم تنظيف إنذار سقوط قديم غير مكتمل؛ لم يتم إرسال بلاغ قديم بعد انتهاء فترة الاستعادة.")
            return
        }

        val candidate = PossibleFallCandidate(
            impactAtElapsedMs = prefs.getLong(KEY_FALL_IMPACT_ELAPSED, 0L),
            detectedAtElapsedMs = prefs.getLong(KEY_FALL_DETECTED_ELAPSED, 0L),
            confidence = prefs.getFloat(KEY_FALL_CONFIDENCE, 0.78f).toDouble().coerceIn(0.0, 1.0),
            peakImpactG = prefs.getFloat(KEY_FALL_PEAK_IMPACT_G, 3.0f).toDouble().coerceAtLeast(0.0),
            peakAngularVelocityRadPerSec = prefs.getFloat(KEY_FALL_PEAK_ROTATION, 0f).toDouble().coerceAtLeast(0.0),
            freeFallDurationMs = prefs.getLong(KEY_FALL_FREEFALL_MS, 0L).coerceAtLeast(0L),
            stillnessDurationMs = prefs.getLong(KEY_FALL_STILLNESS_MS, 0L).coerceAtLeast(0L)
        )
        updateServiceNotification("تمت استعادة عدّاد سقوط لم يكتمل بعد إعادة تشغيل خدمة الحماية.")
        scheduleFallPublication(candidate, startedAt)
    }

    private fun persistPendingFallCandidate(candidate: PossibleFallCandidate, startedAt: Long) {
        runtimePrefs().edit()
            .putBoolean(KEY_FALL_PENDING, true)
            .putLong(KEY_FALL_STARTED_AT, startedAt)
            .putLong(KEY_FALL_IMPACT_ELAPSED, candidate.impactAtElapsedMs)
            .putLong(KEY_FALL_DETECTED_ELAPSED, candidate.detectedAtElapsedMs)
            .putFloat(KEY_FALL_CONFIDENCE, candidate.confidence.toFloat())
            .putFloat(KEY_FALL_PEAK_IMPACT_G, candidate.peakImpactG.toFloat())
            .putFloat(KEY_FALL_PEAK_ROTATION, candidate.peakAngularVelocityRadPerSec.toFloat())
            .putLong(KEY_FALL_FREEFALL_MS, candidate.freeFallDurationMs)
            .putLong(KEY_FALL_STILLNESS_MS, candidate.stillnessDurationMs)
            .apply()
    }

    private fun scheduleFallPublication(candidate: PossibleFallCandidate, startedAt: Long) {
        if (pendingFallJob?.isActive == true) return
        val remaining = FallCountdownRecovery.remainingMillis(startedAt, System.currentTimeMillis())
            ?: return
        showFallCountdown(candidate, remaining)
        pendingFallJob = serviceScope.launch {
            if (remaining > 0L) delay(remaining)
            stopFallWarningAlarm()
            // Keep the persisted candidate until the incident is durably published. If the
            // process dies during publication, service recovery can safely resume the due alert.
            if (!isActive || !::router.isInitialized) return@launch
            incidentRestoreJob?.join()
            // Another SOS source may have fired during the fall countdown. Never create
            // a second incident for the same emergency window.
            if (!reserveIncidentPublication()) {
                clearFallPendingState()
                notificationManager.cancel(FALL_NOTIFICATION_ID)
                pendingFallJob = null
                updateServiceNotification("تم منع إنشاء بلاغ مكرر لوجود استغاثة أخرى نشطة أو قيد الإنشاء")
                return@launch
            }
            try {
                val now = System.currentTimeMillis()
                val initialLocation = prepareInitialLocation()
                // Build the packet once. Every retry reuses the same SOS ID, making
                // repository publication idempotent if the previous attempt committed
                // but the caller did not observe its result.
                val packet = EmergencyPacketFactory(
                    EmergencyEnvelopeAuthenticator(GuardianCrypto())
                ).possibleFall(now, initialLocation)
                var retryDelayMs = 15_000L
                while (isActive) {
                    val published = runCatching { router.publish(packet, System.currentTimeMillis()) }
                        .onFailure { error ->
                            updateServiceNotification(
                                "تعذر حفظ استغاثة السقوط مؤقتًا: ${error.message?.take(70) ?: "خطأ غير معروف"}. ستتم إعادة المحاولة."
                            )
                        }
                        .getOrDefault(false)

                    if (published) {
                        // Clear the durable countdown only after the router confirms
                        // that this exact incident is durably accepted.
                        clearFallPendingState()
                        activeIncident = packet
                        startIncidentLocationTracking()
                        dispatchCloudReport(
                            packet,
                            "Sensor fusion detected free-fall (${candidate.freeFallDurationMs}ms), impact ${"%.2f".format(candidate.peakImpactG)}g, peak rotation ${"%.2f".format(candidate.peakAngularVelocityRadPerSec)}rad/s, then ${candidate.stillnessDurationMs}ms stillness. Heuristic score: ${(candidate.confidence * 100).toInt()}%. No cancellation was received."
                        )
                        notificationManager.cancel(FALL_NOTIFICATION_ID)
                        updateServiceNotification("تم حفظ استغاثة السقوط — بدأ تحديث الموقع والتمرير عبر Mesh")
                        pendingFallJob = null
                        return@launch
                    }

                    updateServiceNotification(
                        "لم يؤكد مخزن الاستغاثات حفظ البلاغ؛ ستتم إعادة المحاولة تلقائيًا. لم يتم حذف إنذار السقوط."
                    )
                    delay(retryDelayMs)
                    retryDelayMs = (retryDelayMs * 2).coerceAtMost(5 * 60_000L)
                }
            } finally {
                // If the service is stopped or the coroutine is cancelled, the
                // persisted candidate remains available for safe service recovery.
                releaseIncidentPublication()
            }
        }
    }

    private fun startVoicePipeline(enroll: Boolean) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            updateServiceNotification("يلزم منح إذن الميكروفون من واجهة التطبيق أولًا")
            return
        }

        // A rapid enable/disable or repeated tap must never let an older model-install
        // coroutine start a stale microphone engine after the user's latest choice.
        val generation = ++voicePipelineGeneration
        voiceSetupJob?.cancel()
        voiceEngine?.stop()
        voiceEngine = null

        startRelay()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(SERVICE_NOTIFICATION_ID, serviceNotification("تهيئة المراقبة الصوتية المحلية"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }

        lateinit var engine: VoiceDistressEngine
        engine = VoiceDistressEngine(applicationContext,
            onStatus = { status ->
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    if (status.startsWith("توقفت المراقبة الصوتية")) {
                        runtimePrefs().edit()
                            .putBoolean(KEY_VOICE_ENABLED, false)
                            .putBoolean(KEY_VOICE_LISTENING, false)
                            .apply()
                    }
                    updateServiceNotification(status)
                }
            },
            onEnrolled = {
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    runtimePrefs().edit()
                        .putBoolean(KEY_VOICE_ENROLLED, true)
                        .putBoolean(KEY_VOICE_ENABLED, false)
                        .putBoolean(KEY_VOICE_LISTENING, false)
                        .apply()
                    updateServiceNotification("اكتمل استخراج بصمة صاحب الحساب وحُفظت مشفرة على الهاتف. فعّل مراقبة الاستغاثة الصوتية بصورة منفصلة عند الحاجة.")
                }
            },
            onOwnerDistress = { phrase, score ->
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    updateServiceNotification("تم التحقق من بصمة صاحب الحساب وعبارة الاستغاثة — جارٍ إنشاء البلاغ")
                    publishVoiceDistress(phrase, score)
                }
            },
            onListeningChanged = { listening ->
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    runtimePrefs().edit().putBoolean(KEY_VOICE_LISTENING, listening).apply()
                }
            },
            onPartialSpeech = { partial ->
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    TransientVoiceTranscript.publish(partial)
                    runtimePrefs().edit()
                        .putLong(KEY_VOICE_LAST_ACTIVITY, System.currentTimeMillis())
                        .apply()
                }
            },
            onAcousticEvidence = { label, score ->
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    updateServiceNotification(
                        "تم رصد صوت متكرر يشبه ${label} (درجة النموذج ${"%.2f".format(score)}). هذه إشارة صوتية للمراجعة وليست بلاغ طوارئ تلقائيًا."
                    )
                }
            })
        voiceEngine = engine
        TransientVoiceTranscript.clear()
        runtimePrefs().edit()
            .putBoolean(KEY_VOICE_LISTENING, false)
            .apply()

        voiceSetupJob = serviceScope.launch {
            try {
                val models = VoiceModelInstaller(applicationContext).ensureInstalled { status ->
                    if (voicePipelineGeneration == generation && voiceEngine === engine) {
                        updateServiceNotification(status)
                    }
                }
                if (voicePipelineGeneration != generation || voiceEngine !== engine || !isActive) return@launch
                engine.start(models.moonshineModelRootPath, models.speakerSpeechModelPath, models.speakerModelPath, enroll)
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    runtimePrefs().edit().putBoolean(KEY_VOICE_ENABLED, !enroll).apply()
                }
            } catch (error: Exception) {
                if (voicePipelineGeneration == generation && voiceEngine === engine) {
                    runtimePrefs().edit()
                        .putBoolean(KEY_VOICE_ENABLED, false)
                        .putBoolean(KEY_VOICE_LISTENING, false)
                        .apply()
                    updateServiceNotification("تعذر تجهيز الصوت المحلي: ${error.message ?: "خطأ غير معروف"}")
                }
            }
        }
    }

    private fun stopVoicePipeline() {
        // Invalidate callbacks and cancel any pending asset installation before
        // releasing the recorder/model handles.
        voicePipelineGeneration++
        voiceSetupJob?.cancel()
        voiceSetupJob = null
        voiceEngine?.stop()
        voiceEngine = null
        TransientVoiceTranscript.clear()
        runtimePrefs().edit()
            .putBoolean(KEY_VOICE_ENABLED, false)
            .putBoolean(KEY_VOICE_LISTENING, false)
            .apply()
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
        // WorkManager persists the request independently of this foreground service.
        // A process kill, service stop, reboot or temporary loss of connectivity no
        // longer destroys the cloud-delivery retry loop.
        runCatching {
            EmergencyDispatchWorker.enqueue(applicationContext, packet, summary)
        }.onSuccess {
            updateServiceNotification(
                "تم حفظ الاستغاثة محليًا — أُضيف البلاغ السحابي إلى قائمة الإرسال الموثوق"
            )
        }.onFailure { error ->
            updateServiceNotification(
                "تعذر جدولة الإبلاغ السحابي: ${error.message?.take(90) ?: "خطأ غير معروف"} — الاستغاثة ما زالت محفوظة عبر Mesh"
            )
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

    private fun showFallCountdown(candidate: PossibleFallCandidate, remainingMs: Long) {
        val cancelIntent = Intent(this, GuardianMeshService::class.java).setAction(ACTION_CANCEL_FALL)
        val cancelPendingIntent = PendingIntent.getService(
            this, FALL_CANCEL_REQUEST, cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, FALL_WARNING_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("هل تعرضت لسقوط؟")
            .setContentText("اشتباه سقوط (${(candidate.confidence * 100).toInt()}%) — استغاثة بعد ${((remainingMs + 999L) / 1_000L)} ثانية إن لم تُلغِ.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "رصد الهاتف تسلسلًا غير معتاد وقد يكون سقوطًا. يصدر الهاتف إنذارًا صوتيًا واهتزازًا قبل إرسال الاستغاثة. إذا كنت بخير اضغط «أنا بخير — إلغاء» الآن. لن تُرسل الاستغاثة إلا بعد انتهاء مهلة التأكيد."
            ))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .addAction(0, "أنا بخير — إلغاء", cancelPendingIntent)
            .setAutoCancel(false)
            .setOngoing(true)
            .build()
        notificationManager.notify(FALL_NOTIFICATION_ID, notification)
        startFallWarningAlarm()
    }

    private fun startFallWarningAlarm() {
        stopFallWarningAlarm()
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        fallWarningRingtone = alarmUri?.let { RingtoneManager.getRingtone(applicationContext, it) }
        fallWarningRingtone?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
            play()
        }
        fallWarningVibrator = getSystemService(Vibrator::class.java)
        if (fallWarningVibrator?.hasVibrator() == true) {
            fallWarningVibrator?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 650, 300, 650), 0)
            )
        }
    }

    private fun stopFallWarningAlarm() {
        runCatching { fallWarningRingtone?.stop() }
        fallWarningRingtone = null
        runCatching { fallWarningVibrator?.cancel() }
        fallWarningVibrator = null
    }

    private fun clearFallPendingState() {
        runtimePrefs().edit()
            .putBoolean(KEY_FALL_PENDING, false)
            .remove(KEY_FALL_STARTED_AT)
            .remove(KEY_FALL_IMPACT_ELAPSED)
            .remove(KEY_FALL_DETECTED_ELAPSED)
            .remove(KEY_FALL_CONFIDENCE)
            .remove(KEY_FALL_PEAK_IMPACT_G)
            .remove(KEY_FALL_PEAK_ROTATION)
            .remove(KEY_FALL_FREEFALL_MS)
            .remove(KEY_FALL_STILLNESS_MS)
            .apply()
    }

    private fun cancelPendingFallForAnotherSos() {
        pendingFallJob?.cancel()
        pendingFallJob = null
        stopFallWarningAlarm()
        clearFallPendingState()
        notificationManager.cancel(FALL_NOTIFICATION_ID)
    }

    private fun cancelPendingFall() {
        pendingFallJob?.cancel()
        pendingFallJob = null
        stopFallWarningAlarm()
        clearFallPendingState()
        notificationManager.cancel(FALL_NOTIFICATION_ID)
        updateServiceNotification("تم إلغاء تنبيه السقوط")
    }

    override fun onPeerConnected(endpointId: String) {
        persistMeshDiagnostics()
        serviceScope.launch {
            if (::router.isInitialized) router.replayPending(System.currentTimeMillis())
        }
        runtimePrefs().edit().putBoolean(KEY_MESH_ENABLED, true).putInt(KEY_PEER_COUNT, if (::transport.isInitialized) transport.connectedPeerCount() else 1).apply()
        updateServiceNotification("الشبكة نشطة — تم الاتصال بهاتف قريب")
    }

    override fun onPeerDisconnected(endpointId: String) {
        persistMeshDiagnostics()
        runtimePrefs().edit().putInt(KEY_PEER_COUNT, if (::transport.isInitialized) transport.connectedPeerCount() else 0).apply()
        updateServiceNotification("شبكة الاستغاثة تعمل — بانتظار أجهزة قريبة")
    }

    override fun onBytesReceived(endpointId: String, bytes: ByteArray) {
        persistMeshDiagnostics()
        serviceScope.launch {
            if (!::router.isInitialized) return@launch
            if (MeshAcknowledgementCodec.isAcknowledgement(bytes)) {
                runCatching { MeshAcknowledgementCodec.decodeAndVerify(bytes) }
                    .onSuccess { ack ->
                        val localOriginId = EmergencyEnvelopeAuthenticator(GuardianCrypto()).localOriginId()
                        val app = application as GuardianApplication
                        val localIncident = app.emergencyRepository.get(ack.sosId)
                        val matchesLocalIncident =
                            ack.targetOriginId == localOriginId &&
                                localIncident != null &&
                                localIncident.originId == localOriginId &&
                                localIncident.revision == ack.revision

                        if (matchesLocalIncident) {
                            updateServiceNotification(
                                "استلم جهاز قريب البلاغ ${ack.sosId.take(8)} — الإصدار ${ack.revision} (تأكيد مباشر فقط)"
                            )
                        } else {
                            // Do not accept receipts for unknown, stale, or foreign incidents.
                            updateServiceNotification("تم تجاهل تأكيد لا يطابق بلاغًا محليًا")
                        }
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
                        GuardianCrypto(),
                        packet.originId
                    )
                }.getOrNull() ?: return@launch
                transport.sendTo(endpointId, ackBytes)
            }
        }
    }

    private fun persistMeshDiagnostics() {
        if (!::transport.isInitialized) return
        val snapshot = transport.diagnosticsSnapshot()
        runtimePrefs().edit()
            .putLong(KEY_MESH_CONNECTION_ATTEMPTS, snapshot.connectionAttempts)
            .putLong(KEY_MESH_CONNECTIONS_ESTABLISHED, snapshot.connectionsEstablished)
            .putLong(KEY_MESH_DISCONNECTIONS, snapshot.disconnections)
            .putLong(KEY_MESH_TX_ACCEPTED, snapshot.payloadSendRequestsAccepted)
            .putLong(KEY_MESH_TX_FAILED, snapshot.payloadSendRequestFailures)
            .putLong(KEY_MESH_RX_COUNT, snapshot.payloadsReceived)
            .putLong(KEY_MESH_TX_BYTES, snapshot.bytesAcceptedForSending)
            .putLong(KEY_MESH_RX_BYTES, snapshot.bytesReceived)
            .putLong(KEY_MESH_TX_NO_PEER, snapshot.sendsDroppedWithoutPeer)
            .putLong(KEY_MESH_LAST_PEER_EVENT, snapshot.lastPeerEventAtEpochMs ?: 0L)
            .putLong(KEY_MESH_LAST_PAYLOAD, snapshot.lastPayloadAtEpochMs ?: 0L)
            .putString(KEY_MESH_LAST_ERROR, snapshot.lastError.orEmpty())
            .apply()
    }

    override fun onTransportError(message: String) {
        persistMeshDiagnostics()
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
        val fallWarningChannel = NotificationChannel(
            FALL_WARNING_CHANNEL,
            "إنذار تأكيد السقوط",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إنذار صوتي واهتزازي قبل إرسال استغاثة السقوط، مع إمكانية الإلغاء."
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 650, 300, 650)
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            setSound(
                alarmUri,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(serviceChannel)
        notificationManager.createNotificationChannel(emergencyChannel)
        notificationManager.createNotificationChannel(fallWarningChannel)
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
        stopFallWarningAlarm()
        // ACTION_STOP explicitly clears the pending fall state. A system-driven service
        // recreation must retain it so the original confirmation countdown can resume.
        sensorMonitor?.stop()
        sensorMonitor = null
        pendingFallJob?.cancel()
        pendingFallJob = null
        // Release the microphone engine without clearing the user's monitoring preference.
        // START_STICKY recreation can then reinitialize it from the persisted enrollment.
        voicePipelineGeneration++
        voiceSetupJob?.cancel()
        voiceSetupJob = null
        voiceEngine?.stop()
        voiceEngine = null
        runtimePrefs().edit().putBoolean(KEY_VOICE_LISTENING, false).apply()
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
        const val ACTION_FINISH_VOICE_ENROLLMENT = "com.stackcore.mimoguardian.mesh.FINISH_VOICE_ENROLLMENT"
        const val ACTION_ENABLE_VOICE = "com.stackcore.mimoguardian.mesh.ENABLE_VOICE"
        const val ACTION_DISABLE_VOICE = "com.stackcore.mimoguardian.mesh.DISABLE_VOICE"
        const val ACTION_RESOLVE_INCIDENT = "com.stackcore.mimoguardian.mesh.RESOLVE_INCIDENT"
        const val RUNTIME_PREFS = "guardian_runtime_status"
        const val KEY_MESH_ENABLED = "mesh_enabled"
        const val KEY_FALL_ENABLED = "fall_enabled"
        const val KEY_VOICE_ENABLED = "voice_enabled"
        const val KEY_VOICE_ENROLLED = "voice_enrolled"
        const val KEY_VOICE_LISTENING = "voice_listening"
        const val KEY_VOICE_LAST_ACTIVITY = "voice_last_activity"
        const val KEY_FALL_PENDING = "fall_pending"
        const val KEY_FALL_STARTED_AT = "fall_started_at"
        private const val KEY_FALL_IMPACT_ELAPSED = "fall_impact_elapsed"
        private const val KEY_FALL_DETECTED_ELAPSED = "fall_detected_elapsed"
        private const val KEY_FALL_CONFIDENCE = "fall_confidence"
        private const val KEY_FALL_PEAK_IMPACT_G = "fall_peak_impact_g"
        private const val KEY_FALL_PEAK_ROTATION = "fall_peak_rotation"
        private const val KEY_FALL_FREEFALL_MS = "fall_freefall_ms"
        private const val KEY_FALL_STILLNESS_MS = "fall_stillness_ms"
        const val KEY_PEER_COUNT = "peer_count"
        const val KEY_LAST_STATUS = "last_status"
        const val KEY_MESH_CONNECTION_ATTEMPTS = "mesh_connection_attempts"
        const val KEY_MESH_CONNECTIONS_ESTABLISHED = "mesh_connections_established"
        const val KEY_MESH_DISCONNECTIONS = "mesh_disconnections"
        const val KEY_MESH_TX_ACCEPTED = "mesh_tx_accepted"
        const val KEY_MESH_TX_FAILED = "mesh_tx_failed"
        const val KEY_MESH_RX_COUNT = "mesh_rx_count"
        const val KEY_MESH_TX_BYTES = "mesh_tx_bytes"
        const val KEY_MESH_RX_BYTES = "mesh_rx_bytes"
        const val KEY_MESH_TX_NO_PEER = "mesh_tx_no_peer"
        const val KEY_MESH_LAST_PEER_EVENT = "mesh_last_peer_event"
        const val KEY_MESH_LAST_PAYLOAD = "mesh_last_payload"
        const val KEY_MESH_LAST_ERROR = "mesh_last_error"
        private const val SERVICE_CHANNEL = "guardian_mesh_service"
        private const val EMERGENCY_CHANNEL = "guardian_emergency_alerts"
        private const val FALL_WARNING_CHANNEL = "mimo_fall_warning"
        private const val SERVICE_NOTIFICATION_ID = 4101
        private const val FALL_NOTIFICATION_ID = 4102
        private const val FALL_CONFIRMATION_WINDOW_MS = FallCountdownRecovery.CONFIRMATION_WINDOW_MS
        private const val RELAY_RETRY_INTERVAL_MS = 30_000L
        private const val FALL_CANCEL_REQUEST = 4103
    }
}
