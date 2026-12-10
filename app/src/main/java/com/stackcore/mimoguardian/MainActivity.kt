package com.stackcore.mimoguardian

import android.bluetooth.BluetoothManager
import android.location.LocationManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.core.content.ContextCompat
import com.stackcore.mimoguardian.dispatch.GuardianProfileStore
import com.stackcore.mimoguardian.data.EmergencyEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.stackcore.mimoguardian.mesh.GuardianMeshService
import com.stackcore.mimoguardian.voice.TransientVoiceTranscript
import com.stackcore.mimoguardian.platform.GuardianPermissionPolicy
import com.stackcore.mimoguardian.ui.TrustedContactsDialog
import com.stackcore.mimoguardian.ui.FirstAidAssistantDialog
import com.stackcore.mimoguardian.ui.MimoOnboardingScreen
import kotlinx.coroutines.delay

private val Ink = Color(0xFFEAF3FF)
private val Navy = Color(0xFF06152F)
private val NavySoft = Color(0xFF0B2B58)
private val Blue = Color(0xFF1675D1)
private val Teal = Color(0xFF16B8E8)
private val Mint = Color(0xFF0B3150)
private val Gold = Color(0xFFF5C45D)
private val Canvas = Color(0xFF050D20)
private val Muted = Color(0xFFA7B8D0)
private val Line = Color(0xFF1B3557)
private val White = Color(0xFFFFFFFF)
private val SurfaceDark = Color(0xFF0C1B35)
private val Danger = Color(0xFFFF435B)
private val SoftBlue = Color(0xFF102B4A)
private val SoftAmber = Color(0xFF382B18)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GuardianApplicationUi() }
    }
}

@Composable
private fun GuardianApplicationUi() {
    val context = LocalContext.current
    var relayEnabled by remember { mutableStateOf(false) }
    var fallEnabled by remember { mutableStateOf(false) }
    var bluetoothEnabled by remember { mutableStateOf(false) }
    var connectedPeerCount by remember { mutableIntStateOf(0) }
    var meshConnectionsEstablished by remember { mutableLongStateOf(0L) }
    var meshDisconnections by remember { mutableLongStateOf(0L) }
    var meshTxAccepted by remember { mutableLongStateOf(0L) }
    var meshTxFailed by remember { mutableLongStateOf(0L) }
    var meshRxCount by remember { mutableLongStateOf(0L) }
    var meshTxNoPeer by remember { mutableLongStateOf(0L) }
    var meshLastError by remember { mutableStateOf("") }
    var serviceStatus by remember { mutableStateOf("لم تبدأ الخدمة") }
    var showContacts by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var showDemo by remember { mutableStateOf(false) }
    var showMedic by remember { mutableStateOf(false) }
    var activeSosId by remember { mutableStateOf<String?>(null) }
    var voiceEnabled by remember { mutableStateOf(false) }
    var voiceListening by remember { mutableStateOf(false) }
    var voicePartial by remember { mutableStateOf("") }
    var voiceLastActivityAt by remember { mutableLongStateOf(0L) }
    var voiceEnrolled by remember { mutableStateOf(com.stackcore.mimoguardian.voice.VoiceBiometricStore(context).hasProfile()) }
    var fallPending by remember { mutableStateOf(false) }
    var fallSecondsRemaining by remember { mutableIntStateOf(0) }
    var pendingVoiceAction by remember { mutableStateOf(GuardianMeshService.ACTION_ENROLL_VOICE) }
    var activeTab by remember { mutableIntStateOf(0) }
    var recentHistory by remember { mutableStateOf<List<EmergencyEntity>>(emptyList()) }
    var hasActiveLocalIncident by remember { mutableStateOf(false) }
    val profileStore = remember { GuardianProfileStore(context) }
    var profileName by remember { mutableStateOf(profileStore.read().displayName) }
    var profileEmail by remember { mutableStateOf(profileStore.read().email) }
    val onboardingPrefs = remember { context.getSharedPreferences("mimo_first_run", android.content.Context.MODE_PRIVATE) }
    var onboardingComplete by remember { mutableStateOf(onboardingPrefs.getBoolean("complete_v1", false)) }
    var voiceSkippedThisSession by remember { mutableStateOf(false) }
    var locationEnabled by remember { mutableStateOf(false) }
    var setupPermissionsGranted by remember { mutableStateOf(false) }

    fun adapterEnabled(): Boolean = runCatching {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    val enableBluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        bluetoothEnabled = adapterEnabled()
        if (result.resultCode == android.app.Activity.RESULT_OK && bluetoothEnabled) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
            relayEnabled = true
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) {
            if (!adapterEnabled()) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else {
                ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
                relayEnabled = true
            }
        } else serviceStatus = "يلزم منح صلاحيات الأجهزة القريبة لتشغيل الشبكة"
    }
    val onboardingPermissionsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { !it }) serviceStatus = "يمكنك منح الصلاحيات لاحقًا من إعدادات الهاتف. بعض وظائف الاتصال والموقع ستظل غير متاحة."
    }
    val manualSosLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
        } else serviceStatus = "لم تُمنح كل صلاحيات إرسال الاستغاثة"
    }
    val voicePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(pendingVoiceAction))
        else serviceStatus = "لم يتم منح إذن الميكروفون"
    }
    // Ask for microphone access on the first app launch, before the user reaches voice setup.
    // Granting permission alone never starts recording or the microphone service.
    val startupMicPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        serviceStatus = if (granted) "إذن الميكروفون جاهز — لن يبدأ التسجيل إلا عند تفعيلك له."
        else "لم يُمنح إذن الميكروفون؛ يمكنك منحه لاحقًا عند إعداد الاستغاثة الصوتية."
    }
    val fallPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL))
            relayEnabled = true
            fallEnabled = true
        } else serviceStatus = "يلزم منح صلاحيات الموقع والأجهزة القريبة لتفعيل اكتشاف السقوط"
    }

    LaunchedEffect(Unit) {
        val micPrefs = context.getSharedPreferences("mimo_first_run", android.content.Context.MODE_PRIVATE)
        val alreadyAsked = micPrefs.getBoolean("microphone_permission_prompted_v1", false)
        val micGranted = ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!alreadyAsked && !micGranted) {
            micPrefs.edit().putBoolean("microphone_permission_prompted_v1", true).apply()
            startupMicPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(Unit) {
        val repository = (context.applicationContext as GuardianApplication).emergencyRepository
        val localOriginId = com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator(com.stackcore.mimoguardian.security.GuardianCrypto()).localOriginId()
        while (true) {
            val history = runCatching { repository.recentHistory(30) }.getOrDefault(recentHistory)
            recentHistory = history
            val activePackets = runCatching {
                repository.activeForOrigin(localOriginId, System.currentTimeMillis())
            }.getOrDefault(emptyList())
            val newestActivePacket = activePackets.maxByOrNull { it.createdAtEpochMs }
            val newestLocalHistory = history
                .filter { it.originId == localOriginId }
                .maxByOrNull { it.createdAtEpochMs }
            activeSosId = newestActivePacket?.sosId ?: newestLocalHistory?.sosId
            hasActiveLocalIncident = activePackets.isNotEmpty()
            if (newestActivePacket != null) {
                val medicalPrefs = context.getSharedPreferences("mimo_medical_assistant", android.content.Context.MODE_PRIVATE)
                val alreadyPrompted = medicalPrefs.getString("last_prompted_sos_id", null)
                if (alreadyPrompted != newestActivePacket.sosId) showMedic = true
            }
            bluetoothEnabled = adapterEnabled()
            setupPermissionsGranted = GuardianPermissionPolicy.missing(
                context,
                (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
            ).isEmpty()
            locationEnabled = runCatching {
                val manager = context.getSystemService(LocationManager::class.java)
                manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true || manager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
            }.getOrDefault(false)
            val runtime = context.getSharedPreferences(GuardianMeshService.RUNTIME_PREFS, android.content.Context.MODE_PRIVATE)
            relayEnabled = runtime.getBoolean(GuardianMeshService.KEY_MESH_ENABLED, false)
            fallEnabled = runtime.getBoolean(GuardianMeshService.KEY_FALL_ENABLED, false)
            voiceEnabled = runtime.getBoolean(GuardianMeshService.KEY_VOICE_ENABLED, false)
            voiceListening = runtime.getBoolean(GuardianMeshService.KEY_VOICE_LISTENING, false)
            val voiceTranscript = TransientVoiceTranscript.snapshot()
            voicePartial = voiceTranscript.text
            voiceLastActivityAt = voiceTranscript.updatedAtEpochMs
            fallPending = runtime.getBoolean(GuardianMeshService.KEY_FALL_PENDING, false)
            val fallStartedAt = runtime.getLong(GuardianMeshService.KEY_FALL_STARTED_AT, 0L)
            fallSecondsRemaining = if (fallPending && fallStartedAt > 0L) {
                ((20_000L - (System.currentTimeMillis() - fallStartedAt)).coerceAtLeast(0L) / 1000L).toInt()
            } else 0
            voiceEnrolled = com.stackcore.mimoguardian.voice.VoiceBiometricStore(context).hasProfile()
            connectedPeerCount = runtime.getInt(GuardianMeshService.KEY_PEER_COUNT, 0)
            meshConnectionsEstablished = runtime.getLong(GuardianMeshService.KEY_MESH_CONNECTIONS_ESTABLISHED, 0L)
            meshDisconnections = runtime.getLong(GuardianMeshService.KEY_MESH_DISCONNECTIONS, 0L)
            meshTxAccepted = runtime.getLong(GuardianMeshService.KEY_MESH_TX_ACCEPTED, 0L)
            meshTxFailed = runtime.getLong(GuardianMeshService.KEY_MESH_TX_FAILED, 0L)
            meshRxCount = runtime.getLong(GuardianMeshService.KEY_MESH_RX_COUNT, 0L)
            meshTxNoPeer = runtime.getLong(GuardianMeshService.KEY_MESH_TX_NO_PEER, 0L)
            meshLastError = runtime.getString(GuardianMeshService.KEY_MESH_LAST_ERROR, "").orEmpty()
            serviceStatus = runtime.getString(GuardianMeshService.KEY_LAST_STATUS, "لم تبدأ الخدمة") ?: "لم تبدأ الخدمة"
            delay(1500)
        }
    }

    val setupPermissions = remember { (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray() }
    val setupPermissionsReady = setupPermissionsGranted
    val setupInitialStage = when {
        profileName.isBlank() || profileEmail.isBlank() -> 0
        !setupPermissionsReady || !bluetoothEnabled || !locationEnabled -> 1
        !voiceEnrolled -> 2
        else -> 3
    }

    if (showContacts) TrustedContactsDialog(onDismiss = { showContacts = false })
    if (showMedic) FirstAidAssistantDialog(onDismiss = { showMedic = false }, sosId = activeSosId)

    if (showProfile) {
        AlertDialog(
            onDismissRequest = { showProfile = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("ملف الطوارئ", fontWeight = FontWeight.ExtraBold, color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("تساعد هذه البيانات في تعريف بلاغك عند إرساله عبر الاتصال السحابي.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(profileName, { profileName = it }, label = { Text("الاسم الكامل") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(profileEmail, { profileEmail = it }, label = { Text("البريد الإلكتروني") }, singleLine = true, shape = RoundedCornerShape(14.dp), isError = profileEmail.isNotBlank() && !android.util.Patterns.EMAIL_ADDRESS.matcher(profileEmail.trim()).matches(), supportingText = { if (profileEmail.isNotBlank() && !android.util.Patterns.EMAIL_ADDRESS.matcher(profileEmail.trim()).matches()) Text("أدخل بريدًا إلكترونيًا صحيحًا") })
                }
            },
            confirmButton = { Button(onClick = { profileStore.save(profileName.trim(), profileEmail.trim()); showProfile = false }, enabled = profileName.isNotBlank() && android.util.Patterns.EMAIL_ADDRESS.matcher(profileEmail.trim()).matches()) { Text("حفظ البيانات") } },
            dismissButton = { TextButton(onClick = { showProfile = false }) { Text("إلغاء") } }
        )
    }
    if (showDemo) {
        AlertDialog(
            onDismissRequest = { showDemo = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("كيف تعمل شبكة التمرير؟", fontWeight = FontWeight.Bold) },
            text = { Text("ينشئ الجهاز A البلاغ ويحفظه محليًا، ثم يتحقق الجهاز B من سلامته ويعيد تمريره، حتى يصل إلى الجهاز C. هذا شرح بصري للمفهوم وليس اختبار اتصال لاسلكي فعلي بين ثلاثة هواتف.") },
            confirmButton = { TextButton(onClick = { showDemo = false }) { Text("فهمت") } }
        )
    }

    val scheme = darkColorScheme(
        primary = Blue, onPrimary = Color.White, secondary = Teal, onSecondary = Color.White,
        background = Canvas, onBackground = Ink, surface = SurfaceDark, onSurface = Ink,
        error = Danger, outline = Line
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            if (!onboardingComplete || (!voiceEnrolled && !voiceSkippedThisSession)) {
                MimoOnboardingScreen(
                    initialStage = setupInitialStage,
                    savedName = profileName,
                    savedEmail = profileEmail,
                    permissionsReady = setupPermissionsReady,
                    bluetoothReady = bluetoothEnabled,
                    locationReady = locationEnabled,
                    voiceEnrolled = voiceEnrolled,
                    voiceListening = voiceListening,
                    voiceStatus = serviceStatus,
                    onSaveProfile = { name, email ->
                        profileStore.save(name, email)
                        profileName = name
                        profileEmail = email
                    },
                    onPrepareDevices = {
                        val missing = GuardianPermissionPolicy.missing(context, setupPermissions)
                        when {
                            missing.isNotEmpty() -> onboardingPermissionsLauncher.launch(missing.toTypedArray())
                            !adapterEnabled() -> enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                            !locationEnabled -> context.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        }
                    },
                    onStartVoiceEnrollment = {
                        val action = if (voiceListening) GuardianMeshService.ACTION_FINISH_VOICE_ENROLLMENT
                            else GuardianMeshService.ACTION_ENROLL_VOICE
                        pendingVoiceAction = GuardianMeshService.ACTION_ENROLL_VOICE
                        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(action))
                        else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    },
                    onSkipVoice = {
                        voiceSkippedThisSession = true
                        context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_VOICE))
                    },
                    onFinish = {
                        onboardingPrefs.edit().putBoolean("complete_v1", true).apply()
                        onboardingComplete = true
                    }
                )
            } else {
                OnePageDashboard(
                    profileName = profileName,
                    profileEmail = profileEmail,
                    relayEnabled = relayEnabled,
                    fallEnabled = fallEnabled,
                    bluetoothEnabled = bluetoothEnabled,
                    locationEnabled = locationEnabled,
                    voiceEnabled = voiceEnabled,
                    voiceEnrolled = voiceEnrolled,
                    voiceListening = voiceListening,
                    voicePartial = voicePartial.takeIf {
                        System.currentTimeMillis() - voiceLastActivityAt < 4_000L
                    }.orEmpty(),
                    fallPending = fallPending,
                    fallSecondsRemaining = fallSecondsRemaining,
                    connectedPeerCount = connectedPeerCount,
                    meshConnectionsEstablished = meshConnectionsEstablished,
                    meshDisconnections = meshDisconnections,
                    meshTxAccepted = meshTxAccepted,
                    meshTxFailed = meshTxFailed,
                    meshRxCount = meshRxCount,
                    meshTxNoPeer = meshTxNoPeer,
                    meshLastError = meshLastError,
                    serviceStatus = serviceStatus,
                    hasActiveIncident = hasActiveLocalIncident,
                    recentHistory = recentHistory.take(3),
                    onManualSos = {
                        val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                        val missing = GuardianPermissionPolicy.missing(context, required)
                        if (missing.isEmpty()) {
                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
                        } else manualSosLauncher.launch(missing.toTypedArray())
                    },
                    onToggleFall = {
                        if (!fallEnabled) {
                            val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                            val missing = GuardianPermissionPolicy.missing(context, required)
                            if (missing.isEmpty()) {
                                ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL))
                                relayEnabled = true
                                fallEnabled = true
                            } else fallPermissionLauncher.launch(missing.toTypedArray())
                        } else {
                            context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_FALL))
                            fallEnabled = false
                        }
                    },
                    onToggleVoice = {
                        if (voiceEnabled) {
                            context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_VOICE))
                            voiceEnabled = false
                            voiceListening = false
                        } else {
                            pendingVoiceAction = if (voiceEnrolled) GuardianMeshService.ACTION_ENABLE_VOICE else GuardianMeshService.ACTION_ENROLL_VOICE
                            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(pendingVoiceAction))
                            } else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onToggleNetwork = {
                        if (relayEnabled) {
                            context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_STOP))
                            relayEnabled = false
                            fallEnabled = false
                            voiceEnabled = false
                            voiceListening = false
                        } else {
                            val missing = GuardianPermissionPolicy.missing(context, GuardianPermissionPolicy.relayPermissions())
                            if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
                            else if (!adapterEnabled()) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                            else {
                                ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
                                relayEnabled = true
                            }
                        }
                    },
                    onCancelFall = {
                        context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_CANCEL_FALL))
                        fallPending = false
                    },
                    onResolveIncident = {
                        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_RESOLVE_INCIDENT))
                    },
                    onProfile = { showProfile = true },
                    onContacts = { showContacts = true },
                    onMedic = { showMedic = true },
                    onNetworkHelp = { showDemo = true },
                    onEnableBluetooth = {
                        val missing = GuardianPermissionPolicy.missing(context, GuardianPermissionPolicy.relayPermissions())
                        when {
                            missing.isNotEmpty() -> permissionLauncher.launch(missing.toTypedArray())
                            !adapterEnabled() -> enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                            else -> context.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                    },
                    onOpenLocationSettings = {
                        context.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                )
            }
        }
    }
}

private enum class DashboardSection { VOICE, FALL, NETWORK, BLUETOOTH, LOCATION, PEERS }

@Composable
private fun OnePageDashboard(
    profileName: String,
    profileEmail: String,
    relayEnabled: Boolean,
    fallEnabled: Boolean,
    bluetoothEnabled: Boolean,
    locationEnabled: Boolean,
    voiceEnabled: Boolean,
    voiceEnrolled: Boolean,
    voiceListening: Boolean,
    voicePartial: String,
    fallPending: Boolean,
    fallSecondsRemaining: Int,
    connectedPeerCount: Int,
    meshConnectionsEstablished: Long,
    meshDisconnections: Long,
    meshTxAccepted: Long,
    meshTxFailed: Long,
    meshRxCount: Long,
    meshTxNoPeer: Long,
    meshLastError: String,
    serviceStatus: String,
    hasActiveIncident: Boolean,
    recentHistory: List<EmergencyEntity>,
    onManualSos: () -> Unit,
    onToggleFall: () -> Unit,
    onToggleVoice: () -> Unit,
    onToggleNetwork: () -> Unit,
    onCancelFall: () -> Unit,
    onResolveIncident: () -> Unit,
    onProfile: () -> Unit,
    onContacts: () -> Unit,
    onMedic: () -> Unit,
    onNetworkHelp: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenLocationSettings: () -> Unit
) {
    var activeSection by remember { mutableStateOf<DashboardSection?>(null) }
    BackHandler(enabled = activeSection != null) { activeSection = null }
    if (activeSection != null) {
        DashboardFeatureScreen(
            section = activeSection!!,
            relayEnabled = relayEnabled,
            fallEnabled = fallEnabled,
            bluetoothEnabled = bluetoothEnabled,
            locationEnabled = locationEnabled,
            voiceEnabled = voiceEnabled,
            voiceEnrolled = voiceEnrolled,
            voiceListening = voiceListening,
            voicePartial = voicePartial,
            fallPending = fallPending,
            fallSecondsRemaining = fallSecondsRemaining,
            connectedPeerCount = connectedPeerCount,
            meshConnectionsEstablished = meshConnectionsEstablished,
            meshDisconnections = meshDisconnections,
            meshTxAccepted = meshTxAccepted,
            meshTxFailed = meshTxFailed,
            meshRxCount = meshRxCount,
            meshTxNoPeer = meshTxNoPeer,
            meshLastError = meshLastError,
            serviceStatus = serviceStatus,
            onBack = { activeSection = null },
            onToggleFall = onToggleFall,
            onToggleVoice = onToggleVoice,
            onToggleNetwork = onToggleNetwork,
            onCancelFall = onCancelFall,
            onEnableBluetooth = onEnableBluetooth,
            onOpenLocationSettings = onOpenLocationSettings,
            onNetworkHelp = onNetworkHelp
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Canvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(17.dp)
    ) {
        HeaderBlock("مركز الأمان الشخصي")
        HeroEmergencyCard(
            protected = relayEnabled || fallEnabled || voiceEnabled,
            onSos = onManualSos
        )

        SectionHeading("التحكم في الحماية", "اضغط على أي بطاقة لفتح إعداداتها والتحكم بها")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureNavigationCard(
                title = "الاستغاثة الصوتية",
                status = when {
                    voiceListening -> "تستمع الآن"
                    voiceEnabled -> "قيد التشغيل"
                    voiceEnrolled -> "البصمة جاهزة"
                    else -> "تحتاج إعدادًا"
                },
                symbol = "◖",
                active = voiceEnabled,
                modifier = Modifier.weight(1f),
                onClick = { activeSection = DashboardSection.VOICE }
            )
            FeatureNavigationCard(
                title = "اكتشاف السقوط",
                status = if (fallPending) "إنذار جارٍ" else if (fallEnabled) "الحماية مفعلة" else "متوقف",
                symbol = "⌁",
                active = fallEnabled,
                modifier = Modifier.weight(1f),
                onClick = { activeSection = DashboardSection.FALL }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureNavigationCard(
                title = "شبكة الاستغاثة",
                status = if (relayEnabled) "الخدمة نشطة" else "متوقفة",
                symbol = "⌘",
                active = relayEnabled,
                modifier = Modifier.weight(1f),
                onClick = { activeSection = DashboardSection.NETWORK }
            )
            FeatureNavigationCard(
                title = "البلوتوث",
                status = if (bluetoothEnabled) "مفعّل" else "غير مفعّل",
                symbol = "ᛒ",
                active = bluetoothEnabled,
                modifier = Modifier.weight(1f),
                onClick = { activeSection = DashboardSection.BLUETOOTH }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureNavigationCard(
                title = "خدمات الموقع",
                status = if (locationEnabled) "جاهز" else "يحتاج تفعيلًا",
                symbol = "◎",
                active = locationEnabled,
                modifier = Modifier.weight(1f),
                onClick = { activeSection = DashboardSection.LOCATION }
            )
            FeatureNavigationCard(
                title = "الأجهزة القريبة",
                status = if (connectedPeerCount == 0) "لا يوجد اتصال" else "$connectedPeerCount متصل",
                symbol = "⌘",
                active = connectedPeerCount > 0,
                modifier = Modifier.weight(1f),
                onClick = { activeSection = DashboardSection.PEERS }
            )
        }

        if (fallPending) {
            Surface(
                color = SoftAmber,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, Color(0xFFF0D9A9)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("إنذار سقوط محتمل — هل أنت بخير؟", color = Danger, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    Text("ستنطلق الاستغاثة بعد $fallSecondsRemaining ثانية إذا لم تُلغِ. اضغط للإلغاء إذا كنت بخير.", color = Ink, fontSize = 12.sp, lineHeight = 19.sp)
                    Button(
                        onClick = onCancelFall,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Danger)
                    ) { Text("أنا بخير — إلغاء الاستغاثة", fontWeight = FontWeight.Bold) }
                }
            }
        }

        if (hasActiveIncident) {
            FeatureCard(
                "بلاغ طوارئ نشط",
                "يوجد بلاغ صادر من هذا الهاتف ما زال نشطًا. لا تُنهِ البلاغ إلا بعد التأكد من انتهاء حالة الطوارئ.",
                "إنهاء البلاغ بعد التأكد",
                true,
                onResolveIncident
            )
        }

        Surface(
            color = SurfaceDark,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("طريقة الاستخدام", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                QuickStartStep("1", "جهّز الاتصال", "فعّل البلوتوث والموقع ثم شغّل شبكة الاستغاثة.")
                QuickStartStep("2", "فعّل الحماية", "شغّل اكتشاف السقوط وسجّل بصمة الصوت لتفعيل الاستغاثة الصوتية.")
                QuickStartStep("3", "عند الطوارئ", "اضغط زر SOS أو اترك آليات الحماية المفعّلة تعمل تلقائيًا.")
            }
        }

        SectionHeading("آخر البلاغات", "أحدث البلاغات المحفوظة على هذا الهاتف")
        EmergencyHistoryList(recentHistory)

        SectionHeading("الحساب والمساعدة", "إعداداتك وجهات الاتصال والمساندة")
        ProfilePanel(profileName, profileEmail, onProfile)
        ActionTile("جهات الاتصال الموثوقة", "إدارة الأشخاص الذين يمكنهم تلقي البلاغات", "‹", onContacts)
        ActionTile("مساعد الإسعافات الأولية", "إرشادات أولية عند وقوع حالة طارئة", "‹", onMedic)
        Surface(color = SoftAmber, shape = RoundedCornerShape(18.dp)) {
            Text(
                "تنبيه: MIMO Guardian أداة مساعدة قيد الاختبار وليست بديلًا عن خدمات الطوارئ الرسمية. يجب اختبار كشف السقوط والتعرف على اللهجة المصرية عمليًا على الهاتف.",
                color = Color(0xFF80633C),
                fontSize = 11.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(14.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DashboardFeatureScreen(
    section: DashboardSection,
    relayEnabled: Boolean,
    fallEnabled: Boolean,
    bluetoothEnabled: Boolean,
    locationEnabled: Boolean,
    voiceEnabled: Boolean,
    voiceEnrolled: Boolean,
    voiceListening: Boolean,
    voicePartial: String,
    fallPending: Boolean,
    fallSecondsRemaining: Int,
    connectedPeerCount: Int,
    meshConnectionsEstablished: Long,
    meshDisconnections: Long,
    meshTxAccepted: Long,
    meshTxFailed: Long,
    meshRxCount: Long,
    meshTxNoPeer: Long,
    meshLastError: String,
    serviceStatus: String,
    onBack: () -> Unit,
    onToggleFall: () -> Unit,
    onToggleVoice: () -> Unit,
    onToggleNetwork: () -> Unit,
    onCancelFall: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onNetworkHelp: () -> Unit
) {
    val title = when (section) {
        DashboardSection.VOICE -> "الاستغاثة الصوتية"
        DashboardSection.FALL -> "اكتشاف السقوط"
        DashboardSection.NETWORK -> "شبكة الاستغاثة"
        DashboardSection.BLUETOOTH -> "البلوتوث والأجهزة القريبة"
        DashboardSection.LOCATION -> "خدمات الموقع"
        DashboardSection.PEERS -> "الأجهزة القريبة"
    }
    val status = when (section) {
        DashboardSection.VOICE -> when {
            voiceListening -> "الميكروفون يستمع الآن"
            voiceEnabled -> "الخدمة مفعلة — تحقق من حالة الاستماع"
            voiceEnrolled -> "بصمة الصوت مسجلة"
            else -> "بصمة الصوت غير مسجلة"
        }
        DashboardSection.FALL -> if (fallPending) "إنذار سقوط قيد التأكيد" else if (fallEnabled) "اكتشاف السقوط مفعّل" else "اكتشاف السقوط متوقف"
        DashboardSection.NETWORK -> if (relayEnabled) "شبكة التمرير نشطة" else "شبكة التمرير متوقفة"
        DashboardSection.BLUETOOTH -> if (bluetoothEnabled) "البلوتوث مفعّل على الهاتف" else "البلوتوث متوقف"
        DashboardSection.LOCATION -> if (locationEnabled) "خدمات الموقع مفعّلة" else "خدمات الموقع متوقفة"
        DashboardSection.PEERS -> if (connectedPeerCount == 0) "لا توجد أجهزة متصلة حاليًا" else "$connectedPeerCount جهاز متصل"
    }
    val description = when (section) {
        DashboardSection.VOICE -> "يسمع الهاتف عبارات الاستغاثة باللغة العربية، ثم يتحقق من بصمة صوت صاحب الحساب قبل إنشاء بلاغ صوتي. هذا المسار يحتاج تسجيل البصمة وإذن الميكروفون."
        DashboardSection.FALL -> "يحلل الهاتف تسلسل الحركة والسقوط والاصطدام والدوران والسكون. هذه الحماية مستقلة تمامًا عن الميكروفون وبصمة الصوت، وتتيح مهلة إلغاء قبل إرسال البلاغ."
        DashboardSection.NETWORK -> "تسمح الشبكة للأجهزة القريبة المتوافقة بتمرير البلاغات فيما بينها. نشاط الخدمة لا يعني بالضرورة وجود هاتف آخر متصل."
        DashboardSection.BLUETOOTH -> "يستخدم التطبيق اتصال الأجهزة القريبة للمساعدة في اكتشاف الأجهزة وتمرير الاستغاثات. تفعيل البلوتوث وحده لا يعني أن شبكة التمرير بدأت."
        DashboardSection.LOCATION -> "يساعد الموقع في إرفاق إحداثيات الهاتف ببلاغ الطوارئ وتحديث موقع البلاغ عندما تسمح صلاحيات النظام."
        DashboardSection.PEERS -> "هنا ترى عدد الأجهزة القريبة المتصلة فعليًا. إذا كان العدد صفرًا فهذا لا يمنع إنشاء بلاغ محليًا، لكنه يعني عدم وجود جهاز متصل لتمريره في هذه اللحظة."
    }
    val symbol = when (section) {
        DashboardSection.VOICE -> "◖"
        DashboardSection.FALL -> "⌁"
        DashboardSection.NETWORK -> "⌘"
        DashboardSection.BLUETOOTH -> "ᛒ"
        DashboardSection.LOCATION -> "◎"
        DashboardSection.PEERS -> "⌘"
    }
    Column(
        Modifier.fillMaxSize().background(Canvas).verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("رجوع", color = Teal, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.weight(1f))
            Text("MIMO", color = Teal, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        }
        Surface(
            color = SurfaceDark,
            shape = RoundedCornerShape(26.dp),
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Box(
                    Modifier.size(58.dp).clip(RoundedCornerShape(19.dp)).background(Mint),
                    contentAlignment = Alignment.Center
                ) { Text(symbol, color = Teal, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
                Text(title, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Black)
                StatusPill(status, when (section) {
                    DashboardSection.VOICE -> voiceListening
                    DashboardSection.FALL -> fallEnabled
                    DashboardSection.NETWORK -> relayEnabled
                    DashboardSection.BLUETOOTH -> bluetoothEnabled
                    DashboardSection.LOCATION -> locationEnabled
                    DashboardSection.PEERS -> connectedPeerCount > 0
                })
                Text(description, color = Muted, fontSize = 13.sp, lineHeight = 22.sp)
                when (section) {
                    DashboardSection.VOICE -> {
                        Text(
                            if (voiceEnrolled) "حالة البصمة: مسجلة على هذا الهاتف." else "لم تُسجل بصمة صوت صاحب الحساب بعد.",
                            color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                        if (voiceListening) {
                            Surface(
                                color = Color(0xFFE8F6EE),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        Modifier.size(11.dp).clip(CircleShape).background(Color(0xFF16A36A))
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("الميكروفون يستمع الآن", color = Color(0xFF146B49), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                        Text("تحليل الكلام محليًا على الهاتف", color = Color(0xFF4F7865), fontSize = 10.sp)
                                    }
                                }
                            }
                        } else if (voiceEnabled) {
                            Text("المراقبة مفعّلة لكن الميكروفون ليس في حالة استماع. راجع حالة الخدمة أدناه.", color = Danger, fontSize = 11.sp, lineHeight = 17.sp)
                        }
                        if (voicePartial.isNotBlank()) {
                            Surface(color = Mint, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
                                Text("آخر نص التقطه الميكروفون: $voicePartial", color = Teal, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                            }
                        }
                        Button(
                            onClick = onToggleVoice,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (voiceEnabled) NavySoft else Teal)
                        ) {
                            Text(
                                when {
                                    voiceEnabled -> "إيقاف الاستماع الصوتي"
                                    voiceEnrolled -> "تشغيل الاستغاثة الصوتية"
                                    else -> "تسجيل بصمة صوت صاحب الهاتف"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    DashboardSection.FALL -> {
                        if (fallPending) {
                            Surface(color = SoftAmber, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("متبقي $fallSecondsRemaining ثانية", color = Danger, fontWeight = FontWeight.ExtraBold)
                                    Text("يصدر الهاتف إنذارًا صوتيًا واهتزازًا قبل إنشاء الاستغاثة.", color = Ink, fontSize = 12.sp)
                                    Button(
                                        onClick = onCancelFall,
                                        modifier = Modifier.fillMaxWidth().height(48.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Danger)
                                    ) { Text("أنا بخير — إلغاء الاستغاثة", fontWeight = FontWeight.Bold) }
                                }
                            }
                        } else {
                            Button(
                                onClick = onToggleFall,
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = if (fallEnabled) NavySoft else Teal)
                            ) { Text(if (fallEnabled) "إيقاف اكتشاف السقوط" else "تفعيل اكتشاف السقوط", fontWeight = FontWeight.Bold) }
                        }
                    }
                    DashboardSection.NETWORK -> {
                        Text("الأجهزة المتصلة حاليًا: $connectedPeerCount", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Surface(
                            color = Mint,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text("مؤشرات أداء الشبكة", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                                Text("اتصالات ناجحة منذ تشغيل الخدمة: $meshConnectionsEstablished", color = Ink, fontSize = 12.sp)
                                Text("انقطاعات مسجلة: $meshDisconnections", color = Ink, fontSize = 12.sp)
                                Text("طلبات إرسال قبلها نظام الاتصال: $meshTxAccepted", color = Ink, fontSize = 12.sp)
                                Text("طلبات إرسال فشلت: $meshTxFailed", color = Ink, fontSize = 12.sp)
                                Text("رسائل استُقبلت: $meshRxCount", color = Ink, fontSize = 12.sp)
                                Text("محاولات إرسال لم تجد جهازًا متصلًا: $meshTxNoPeer", color = Ink, fontSize = 12.sp)
                                if (meshLastError.isNotBlank()) {
                                    Text("آخر خطأ: $meshLastError", color = Danger, fontSize = 11.sp, lineHeight = 17.sp)
                                }
                                Text(
                                    "هذه عدادات تشخيصية محلية. قبول طلب الإرسال من Android لا يثبت وصول البلاغ للطرف الآخر؛ تأكيد الاستلام يُعرض منفصلًا.",
                                    color = Muted, fontSize = 10.sp, lineHeight = 16.sp
                                )
                            }
                        }
                        Button(
                            onClick = onToggleNetwork,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (relayEnabled) NavySoft else Teal)
                        ) {
                            Text(if (relayEnabled) "إيقاف الخدمة وجميع المراقبات" else "تشغيل شبكة الاستغاثة", fontWeight = FontWeight.Bold)
                        }
                        Text("إيقاف الخدمة يوقف مراقبة السقوط والصوت أيضًا.", color = Muted, fontSize = 11.sp)
                        ActionTile("كيف تنتقل الاستغاثة؟", "شرح مبسط لتمرير البلاغ بين الأجهزة", "‹", onNetworkHelp)
                    }
                    DashboardSection.BLUETOOTH -> {
                        Button(
                            onClick = onEnableBluetooth,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Teal)
                        ) { Text(if (bluetoothEnabled) "فتح إعدادات البلوتوث" else "تفعيل البلوتوث", fontWeight = FontWeight.Bold) }
                        Text("بعد تفعيل البلوتوث، ارجع إلى هذه الشاشة وشغّل شبكة الاستغاثة من بطاقة الشبكة.", color = Muted, fontSize = 12.sp, lineHeight = 19.sp)
                    }
                    DashboardSection.LOCATION -> {
                        Button(
                            onClick = onOpenLocationSettings,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Teal)
                        ) { Text(if (locationEnabled) "إدارة إعدادات الموقع" else "تفعيل خدمات الموقع", fontWeight = FontWeight.Bold) }
                        Text("قد يحتاج التطبيق أيضًا إلى صلاحيات الموقع من إعدادات أذونات التطبيق.", color = Muted, fontSize = 11.sp)
                    }
                    DashboardSection.PEERS -> {
                        Text(
                            connectedPeerCount.toString(),
                            color = Teal,
                            fontSize = 42.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text("عدد الأجهزة المتصلة في هذه اللحظة. قد يظل العدد صفرًا حتى يقترب هاتف آخر يعمل بالتطبيق.", color = Muted, fontSize = 12.sp, lineHeight = 20.sp)
                    }
                }
                Divider(color = Line)
                Text("آخر حالة من الخدمة", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(serviceStatus, color = Muted, fontSize = 11.sp, lineHeight = 18.sp)
            }
        }
        Button(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(15.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Navy)
        ) { Text("العودة إلى لوحة الحماية", fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun FeatureNavigationCard(
    title: String,
    status: String,
    symbol: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val stateColor = if (active) Color(0xFF35D6A1) else Color(0xFFFFB84D)
    Surface(
        modifier = modifier.heightIn(min = 122.dp).clickable(onClick = onClick),
        color = SurfaceDark,
        shape = RoundedCornerShape(21.dp),
        border = BorderStroke(1.dp, if (active) Color(0xFF167B83) else Line),
        shadowElevation = if (active) 5.dp else 1.dp
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(13.dp))
                        .background(if (active) Color(0xFF0D4050) else SoftBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Text(symbol, color = if (active) Color(0xFF51D9FF) else Muted, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Surface(color = if (active) Color(0xFF103F3C) else Color(0xFF3B2C1A), shape = CircleShape) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(stateColor))
                        Text(if (active) "يعمل" else "متوقف", color = stateColor, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
            Text(title, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            Text(status, color = if (active) Color(0xFF70DDBB) else Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun QuickStartStep(number: String, title: String, description: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) {
            Text(number, color = Teal, fontSize = 12.sp, fontWeight = FontWeight.Black)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(description, color = Muted, fontSize = 10.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun HeaderBlock(subtitle: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("MIMO GUARDIAN", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 1.1.sp)
            Text(subtitle, color = Muted, fontSize = 11.sp)
        }
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF153D67), Color(0xFF0B1B32))))
                .border(1.dp, Color(0xFF27577E), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text("〰", color = Teal, fontSize = 28.sp, fontWeight = FontWeight.Black)
        }
    }
}@Composable
private fun HeroEmergencyCard(protected: Boolean, onSos: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF102E50), Color(0xFF0B1C35), Color(0xFF071426))))
            .border(1.dp, Color(0xFF23486B), RoundedCornerShape(28.dp))
    ) {
        Box(
            Modifier.size(190.dp).align(Alignment.TopEnd).offset(x = 55.dp, y = (-55).dp)
                .clip(CircleShape).background(Brush.radialGradient(listOf(Color(0x5537BDEB), Color.Transparent)))
        )
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = Color(0xFF163B5A), shape = RoundedCornerShape(30.dp)) {
                    Text(
                        "PERSONAL SAFETY SYSTEM",
                        color = Color(0xFF8EDCF5), fontSize = 8.sp, fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp, modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (protected) Color(0xFF4ED6A0) else Gold))
                Spacer(Modifier.width(6.dp))
                Text(if (protected) "مفعّل" else "جاهز", color = if (protected) Color(0xFF72E0B2) else Gold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Text("سلامتك أولويتنا.", color = Ink, fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.Black)
            Text(
                if (protected) "وسائل الحماية التي فعّلتها متاحة الآن. يمكنك الوصول إلى المساعدة بضغطة واحدة."
                else "اضبط وسائل الحماية واحتفظ بخيار الاستغاثة اليدوي متاحًا عند الحاجة.",
                color = Color(0xFFB7C9DE), fontSize = 11.sp, lineHeight = 19.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (protected) "نظام الحماية" else "حالة النظام", color = Muted, fontSize = 10.sp)
                Spacer(Modifier.weight(1f))
                Text(if (protected) "PROTECTION ON" else "STANDBY", color = Color(0xFF8EDCF5), fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp)
            }
            Button(
                onClick = onSos,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(17.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE84961), contentColor = Color.White),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 5.dp)
            ) {
                Text("طلب المساعدة الآن", fontSize = 15.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(9.dp))
                Text("SOS", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            }
            Text("لا تضغط إلا عند وجود حالة طوارئ فعلية", color = Color(0xFF8FA8C3), fontSize = 9.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Text(subtitle, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun MetricCard(label: String, value: String, active: Boolean, modifier: Modifier = Modifier, symbol: String) {
    Surface(modifier, color = SurfaceDark, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(vertical = 13.dp, horizontal = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(symbol, color = if (active) Teal else Muted, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(value, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(label, color = Muted, fontSize = 9.sp, textAlign = TextAlign.Center)
            Text(
                if (active) "● يعمل" else "● متوقف",
                color = if (active) Color(0xFF35D6A1) else Color(0xFFFFB84D),
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Box(Modifier.width(25.dp).height(3.dp).clip(CircleShape).background(if (active) Teal else Line))
        }
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean) {
    Surface(color = if (active) Mint else SoftAmber, shape = CircleShape) {
        Text(text, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp), color = if (active) Teal else Color(0xFFFFC36B), fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FeatureSummary(title: String, description: String, active: Boolean, action: String, onClick: () -> Unit) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(if (active) Mint else Canvas), contentAlignment = Alignment.Center) {
                Text(if (active) "✓" else "◇", color = if (active) Teal else Blue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(description, color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            }
            Text(action, color = Teal, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun FeatureCard(title: String, description: String, action: String, active: Boolean, onClick: () -> Unit) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                StatusPill(if (active) "نشط" else "متاح", active)
            }
            Text(description, color = Muted, fontSize = 11.sp, lineHeight = 18.sp)
            Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(47.dp), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = if (active) NavySoft else Blue)) {
                Text(action, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ActionTile(title: String, subtitle: String, trailing: String, onClick: () -> Unit) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = Muted, fontSize = 10.sp)
            }
            Text(trailing, color = Teal, fontSize = 24.sp, fontWeight = FontWeight.Light)
        }
    }
}

@Composable
private fun ProfilePanel(name: String, email: String, onClick: () -> Unit) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(17.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) {
                Text("M", color = Teal, fontSize = 22.sp, fontWeight = FontWeight.Black)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name.ifBlank { "أضف اسمك" }, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(email.ifBlank { "أضف بريدك الإلكتروني" }, color = Muted, fontSize = 11.sp)
            }
            Text("تعديل", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}


@Composable
private fun EmergencyHistoryList(items: List<EmergencyEntity>) {
    if (items.isEmpty()) {
        Surface(color = SurfaceDark, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(25.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("◎", color = Teal, fontSize = 30.sp)
                Text("لا توجد بلاغات محفوظة بعد", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("ستظهر هنا البلاغات التي ينشئها هذا الهاتف أو يستقبلها عبر الشبكة.", color = Muted, fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 18.sp)
            }
        }
    } else {
        val formatter = remember { SimpleDateFormat("dd MMM yyyy • HH:mm", Locale("ar")) }
        items.forEach { item ->
            val kindLabel = when (item.kind) {
                "POSSIBLE_FALL" -> "اكتشاف سقوط محتمل"
                "MANUAL_SOS" -> "استغاثة يدوية"
                "VOICE_DISTRESS" -> "استغاثة صوتية"
                else -> "بلاغ طوارئ"
            }
            val isActive = item.status == "ACTIVE"
            Surface(color = SurfaceDark, shape = RoundedCornerShape(19.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(kindLabel, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        StatusPill(if (isActive) "نشط" else when (item.status) { "RESOLVED" -> "تم الحل"; "CANCELLED" -> "أُلغي"; "EXPIRED" -> "انتهت الصلاحية"; else -> item.status }, isActive)
                    }
                    Text(formatter.format(Date(item.createdAtEpochMs)), color = Muted, fontSize = 10.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("عدد القفزات: ${item.hopCount}", color = Blue, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text(if (item.latitude != null && item.longitude != null) "الموقع محفوظ" else "لا يوجد موقع", color = Muted, fontSize = 10.sp)
                    }
                    Text("معرّف البلاغ: ${item.sosId.take(18)}", color = Muted, fontSize = 9.sp)
                }
            }
        }
    }
}
