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
import com.stackcore.mimoguardian.platform.GuardianPermissionPolicy
import com.stackcore.mimoguardian.ui.TrustedContactsDialog
import com.stackcore.mimoguardian.ui.FirstAidAssistantDialog
import com.stackcore.mimoguardian.ui.MimoOnboardingScreen
import kotlinx.coroutines.delay

private val Ink = Color(0xFF173B35)
private val Navy = Color(0xFF123B36)
private val NavySoft = Color(0xFF24564E)
private val Blue = Color(0xFF287A78)
private val Teal = Color(0xFF168477)
private val Mint = Color(0xFFE2F2EC)
private val Gold = Color(0xFFE6B85C)
private val Canvas = Color(0xFFF3F7F4)
private val Muted = Color(0xFF71837D)
private val Line = Color(0xFFE1EAE5)
private val White = Color(0xFFFFFFFF)
private val Danger = Color(0xFFD94F5C)
private val SoftBlue = Color(0xFFE8F1F5)
private val SoftAmber = Color(0xFFFFF4DF)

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
    var nearbyPeerCount by remember { mutableIntStateOf(0) }
    var serviceStatus by remember { mutableStateOf("لم تبدأ الخدمة") }
    var showContacts by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var showDemo by remember { mutableStateOf(false) }
    var showMedic by remember { mutableStateOf(false) }
    var voiceEnabled by remember { mutableStateOf(false) }
    var voiceListening by remember { mutableStateOf(false) }
    var voicePartial by remember { mutableStateOf("") }
    var voiceLastActivityAt by remember { mutableLongStateOf(0L) }
    var voiceEnrolled by remember { mutableStateOf(true) }
    var fallPending by remember { mutableStateOf(false) }
    var fallSecondsRemaining by remember { mutableIntStateOf(0) }
    var pendingVoiceAction by remember { mutableStateOf(GuardianMeshService.ACTION_ENABLE_VOICE) }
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
    var meshPermissionsGranted by remember { mutableStateOf(false) }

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
            showMedic = true
        } else serviceStatus = "لم تُمنح كل صلاحيات إرسال الاستغاثة"
    }
    val voicePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(pendingVoiceAction))
        else serviceStatus = "لم يتم منح إذن الميكروفون"
    }
    val fallPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL))
            relayEnabled = true
            fallEnabled = true
        } else serviceStatus = "يلزم منح صلاحيات الموقع والأجهزة القريبة لتفعيل اكتشاف السقوط"
    }

    LaunchedEffect(Unit) {
        val repository = (context.applicationContext as GuardianApplication).emergencyRepository
        val localOriginId = com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator(com.stackcore.mimoguardian.security.GuardianCrypto()).localOriginId()
        while (true) {
            recentHistory = runCatching { repository.recentHistory(30) }.getOrDefault(recentHistory)
            hasActiveLocalIncident = runCatching { repository.activeForOrigin(localOriginId, System.currentTimeMillis()).any { it.status.name == "ACTIVE" } }.getOrDefault(hasActiveLocalIncident)
            bluetoothEnabled = adapterEnabled()
            meshPermissionsGranted = GuardianPermissionPolicy.missing(context, GuardianPermissionPolicy.relayPermissions()).isEmpty()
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
            voicePartial = runtime.getString(GuardianMeshService.KEY_VOICE_PARTIAL, "") ?: ""
            voiceLastActivityAt = runtime.getLong(GuardianMeshService.KEY_VOICE_LAST_ACTIVITY, 0L)
            fallPending = runtime.getBoolean(GuardianMeshService.KEY_FALL_PENDING, false)
            val fallStartedAt = runtime.getLong(GuardianMeshService.KEY_FALL_STARTED_AT, 0L)
            fallSecondsRemaining = if (fallPending && fallStartedAt > 0L) {
                ((20_000L - (System.currentTimeMillis() - fallStartedAt)).coerceAtLeast(0L) / 1000L).toInt()
            } else 0
            voiceEnrolled = true
            connectedPeerCount = runtime.getInt(GuardianMeshService.KEY_PEER_COUNT, 0)
            nearbyPeerCount = runtime.getInt(GuardianMeshService.KEY_DISCOVERED_PEER_COUNT, 0)
            serviceStatus = runtime.getString(GuardianMeshService.KEY_LAST_STATUS, "لم تبدأ الخدمة") ?: "لم تبدأ الخدمة"
            delay(1500)
        }
    }

    // Keep this phone available as a passive relay after setup, even when it has
    // not created an SOS itself. An explicit user stop is persisted by the service.
    LaunchedEffect(onboardingComplete, bluetoothEnabled, meshPermissionsGranted) {
        if (onboardingComplete && bluetoothEnabled && meshPermissionsGranted) {
            val prefs = context.getSharedPreferences(GuardianMeshService.RUNTIME_PREFS, android.content.Context.MODE_PRIVATE)
            val autoReceiveAllowed = prefs.getBoolean(GuardianMeshService.KEY_MESH_AUTO_RECEIVE, true)
            val meshAlreadyRunning = prefs.getBoolean(GuardianMeshService.KEY_MESH_ENABLED, false)
            if (autoReceiveAllowed && !meshAlreadyRunning) {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START)
                )
            }
        }
    }

    // Launch the AI Medic for active local emergencies too (automatic fall/voice SOS),
    // not only when the user presses the manual SOS button.
    LaunchedEffect(hasActiveLocalIncident) {
        if (hasActiveLocalIncident) showMedic = true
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
    if (showMedic) FirstAidAssistantDialog(
        onDismiss = { showMedic = false },
        onAssessmentReady = { assessment ->
            ContextCompat.startForegroundService(
                context,
                Intent(context, GuardianMeshService::class.java)
                    .setAction(GuardianMeshService.ACTION_MEDIC_ASSESSMENT)
                    .putExtra(GuardianMeshService.EXTRA_MEDIC_ASSESSMENT, assessment)
            )
        }
    )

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

    val scheme = lightColorScheme(
        primary = Blue, onPrimary = White, secondary = Teal, onSecondary = White,
        background = Canvas, onBackground = Ink, surface = White, onSurface = Ink,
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
                        pendingVoiceAction = GuardianMeshService.ACTION_ENABLE_VOICE
                        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_VOICE))
                        else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    },
                    onSkipVoice = {
                        voiceSkippedThisSession = true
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
                    nearbyPeerCount = nearbyPeerCount,
                    serviceStatus = serviceStatus,
                    hasActiveIncident = hasActiveLocalIncident,
                    recentHistory = recentHistory.take(3),
                    onManualSos = {
                        val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                        val missing = GuardianPermissionPolicy.missing(context, required)
                        if (missing.isEmpty()) {
                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
                            showMedic = true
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
                            pendingVoiceAction = GuardianMeshService.ACTION_ENABLE_VOICE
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
    nearbyPeerCount: Int,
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
            relayEnabled = relayEnabled, fallEnabled = fallEnabled,
            bluetoothEnabled = bluetoothEnabled, locationEnabled = locationEnabled,
            voiceEnabled = voiceEnabled, voiceEnrolled = voiceEnrolled,
            voiceListening = voiceListening, voicePartial = voicePartial,
            fallPending = fallPending, fallSecondsRemaining = fallSecondsRemaining,
            connectedPeerCount = connectedPeerCount, nearbyPeerCount = nearbyPeerCount, serviceStatus = serviceStatus,
            onBack = { activeSection = null }, onToggleFall = onToggleFall,
            onToggleVoice = onToggleVoice, onToggleNetwork = onToggleNetwork,
            onCancelFall = onCancelFall, onEnableBluetooth = onEnableBluetooth,
            onOpenLocationSettings = onOpenLocationSettings, onNetworkHelp = onNetworkHelp
        )
        return
    }

    val activeCount = listOf(relayEnabled, fallEnabled, voiceEnabled).count { it }
    Column(
        Modifier.fillMaxSize().background(Color(0xFFF5F8F5))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("مساحة الأمان الخاصة بك", color = Color(0xFF71837B), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Text("مرحبًا، ${profileName.substringBefore(" ").ifBlank { "بك" }}", color = Color(0xFF173B32), fontSize = 23.sp, fontWeight = FontWeight.Black)
            }
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF1B5949), Color(0xFF2E8870)))),
                contentAlignment = Alignment.Center
            ) { Text("M", color = Color(0xFFF4D69A), fontSize = 30.sp, fontWeight = FontWeight.Black) }
        }

        Surface(
            color = Color.White, shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, Color(0xFFE4ECE6)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (activeCount > 0) Color(0xFF2EA77C) else Color(0xFFE5B65E)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (activeCount > 0) "أنظمة الحماية تعمل" else "الحماية لم تُفعّل بالكامل", color = Color(0xFF193B32), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("$activeCount من 3 أنظمة حماية مفعّلة", color = Color(0xFF7A8982), fontSize = 10.sp)
                }
                Text("MIMO GUARDIAN", color = Color(0xFF438574), fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
            }
        }

        HeroEmergencyCard(protected = activeCount > 0, onSos = onManualSos)

        if (fallPending) {
            Surface(color = Color(0xFFFFF4E8), shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Color(0xFFF1D6B5)), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("تم رصد سقوط محتمل", color = Color(0xFFB44B45), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    Text("سيتم إرسال الاستغاثة بعد $fallSecondsRemaining ثانية إذا لم تؤكد أنك بخير.", color = Color(0xFF5E5145), fontSize = 12.sp, lineHeight = 19.sp)
                    Button(onClick = onCancelFall, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD95B55))) {
                        Text("أنا بخير — إلغاء الإنذار", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (hasActiveIncident) {
            FeatureCard("بلاغ طوارئ نشط", "يوجد بلاغ صادر من هذا الهاتف ما زال نشطًا. لا تُنهِ البلاغ إلا بعد التأكد من انتهاء حالة الطوارئ.", "إنهاء البلاغ بعد التأكد", true, onResolveIncident)
        }

        SectionHeading("وسائل الحماية", "تحكم في كل ميزة واعرف حالتها مباشرة")
        Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            FeatureNavigationCard("الاستغاثة الصوتية", when { voiceListening -> "الميكروفون يستمع"; voiceEnabled -> "مفعّلة"; voiceEnrolled -> "المحرك جاهز"; else -> "تحتاج إعدادًا" }, "♫", voiceEnabled, Modifier.weight(1f)) { activeSection = DashboardSection.VOICE }
            FeatureNavigationCard("اكتشاف السقوط", if (fallPending) "إنذار قيد التأكيد" else if (fallEnabled) "الحماية مفعّلة" else "متوقف", "⌁", fallEnabled, Modifier.weight(1f)) { activeSection = DashboardSection.FALL }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            FeatureNavigationCard("شبكة الاستغاثة", if (relayEnabled) "الخدمة نشطة" else "متوقفة", "⌘", relayEnabled, Modifier.weight(1f)) { activeSection = DashboardSection.NETWORK }
            FeatureNavigationCard("الأجهزة القريبة", when { nearbyPeerCount > connectedPeerCount -> "$nearbyPeerCount جهاز مكتشف"; connectedPeerCount > 0 -> "$connectedPeerCount جهاز متصل"; else -> "جارٍ البحث" }, "⌗", nearbyPeerCount > 0 || connectedPeerCount > 0, Modifier.weight(1f)) { activeSection = DashboardSection.PEERS }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            FeatureNavigationCard("البلوتوث", if (bluetoothEnabled) "مفعّل" else "غير مفعّل", "ᛒ", bluetoothEnabled, Modifier.weight(1f)) { activeSection = DashboardSection.BLUETOOTH }
            FeatureNavigationCard("خدمات الموقع", if (locationEnabled) "جاهزة" else "تحتاج تفعيلًا", "◎", locationEnabled, Modifier.weight(1f)) { activeSection = DashboardSection.LOCATION }
        }

        SectionHeading("سجل الطوارئ", "آخر البلاغات المحفوظة على هذا الهاتف")
        EmergencyHistoryList(recentHistory)

        SectionHeading("إعدادات ومساندة", "كل ما تحتاجه لإدارة حسابك")
        ProfilePanel(profileName, profileEmail, onProfile)
        ActionTile("جهات الاتصال الموثوقة", "إدارة الأشخاص الذين يمكنهم تلقي البلاغات", "‹", onContacts)
        ActionTile("مساعد الإسعافات الأولية", "إرشادات أولية صوتية أثناء حالات الطوارئ", "‹", onMedic)
        Surface(color = Color(0xFFFFF7E8), shape = RoundedCornerShape(17.dp), border = BorderStroke(1.dp, Color(0xFFF1E4C9))) {
            Text("تنبيه طبي: MIMO Guardian أداة مساعدة ولا تحل محل خدمات الطوارئ أو التقييم الطبي. اطلب المساعدة الطبية الرسمية عند الحاجة.", color = Color(0xFF806943), fontSize = 10.sp, lineHeight = 17.sp, modifier = Modifier.padding(14.dp))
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
    nearbyPeerCount: Int,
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
            voiceEnrolled -> "محرك Moonshine جاهز"
            else -> "محرك Moonshine غير جاهز"
        }
        DashboardSection.FALL -> if (fallPending) "إنذار سقوط قيد التأكيد" else if (fallEnabled) "اكتشاف السقوط مفعّل" else "اكتشاف السقوط متوقف"
        DashboardSection.NETWORK -> if (relayEnabled) "شبكة التمرير نشطة" else "شبكة التمرير متوقفة"
        DashboardSection.BLUETOOTH -> if (bluetoothEnabled) "البلوتوث مفعّل على الهاتف" else "البلوتوث متوقف"
        DashboardSection.LOCATION -> if (locationEnabled) "خدمات الموقع مفعّلة" else "خدمات الموقع متوقفة"
        DashboardSection.PEERS -> when {
            nearbyPeerCount > 0 || connectedPeerCount > 0 -> "$nearbyPeerCount جهاز مكتشف — $connectedPeerCount متصل"
            else -> "جارٍ البحث عن أجهزة قريبة"
        }
    }
    val description = when (section) {
        DashboardSection.VOICE -> "يسمع الهاتف عبارات الاستغاثة باللغة العربية باستخدام Moonshine محليًا. لا توجد بصمة صوت أو تحقق من هوية المتحدث؛ الاستغاثة اليدوية واكتشاف السقوط مستقلان."
        DashboardSection.FALL -> "يحلل الهاتف تسلسل الحركة والسقوط والاصطدام والدوران والسكون. هذه الحماية مستقلة تمامًا عن الميكروفون وبصمة الصوت، وتتيح مهلة إلغاء قبل إرسال البلاغ."
        DashboardSection.NETWORK -> "تسمح الشبكة للأجهزة القريبة المتوافقة بتمرير البلاغات فيما بينها. نشاط الخدمة لا يعني بالضرورة وجود هاتف آخر متصل."
        DashboardSection.BLUETOOTH -> "يستخدم التطبيق اتصال الأجهزة القريبة للمساعدة في اكتشاف الأجهزة وتمرير الاستغاثات. تفعيل البلوتوث وحده لا يعني أن شبكة التمرير بدأت."
        DashboardSection.LOCATION -> "يساعد الموقع في إرفاق إحداثيات الهاتف ببلاغ الطوارئ وتحديث موقع البلاغ عندما تسمح صلاحيات النظام."
        DashboardSection.PEERS -> "يعرض التطبيق الأجهزة التي اكتشفها Nearby Connections بصورة منفصلة عن الأجهزة التي اكتمل الاتصال بها. الاكتشاف لا يعني أن نقل البلاغ بين الهاتفين أصبح جاهزًا حتى يكتمل الاتصال والتبادل الآمن."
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
            Text(".mimo", color = Teal, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        }
        Surface(
            color = White,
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
                            "محرك Moonshine هو محرك الكلام الوحيد في هذا الإصدار. لا يتم إنشاء بصمة صوت أو التحقق من هوية المتحدث.",
                            color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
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
                                    else -> "تشغيل الاستغاثة الصوتية"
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
                        Text("الأجهزة القريبة المكتشفة: $nearbyPeerCount", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("الأجهزة المتصلة فعليًا: $connectedPeerCount", color = Teal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                            nearbyPeerCount.toString(),
                            color = Teal,
                            fontSize = 42.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text("هذا عدد الهواتف التي اكتشفها البحث القريب. المتصل فعليًا الآن: $connectedPeerCount. إذا ظل العدد صفرًا والهاتفان بجوار بعضهما، راجع حالة الخدمة والأذونات أدناه.", color = Muted, fontSize = 12.sp, lineHeight = 20.sp)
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
    Surface(
        modifier = modifier.heightIn(min = 112.dp).clickable(onClick = onClick),
        color = White,
        shape = RoundedCornerShape(21.dp),
        border = BorderStroke(1.dp, if (active) Color(0xFFC8E4D9) else Line),
        shadowElevation = 1.dp
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(if (active) Mint else SoftBlue),
                    contentAlignment = Alignment.Center
                ) { Text(symbol, color = if (active) Teal else Blue, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.weight(1f))
                Text("‹", color = Teal, fontSize = 22.sp)
            }
            Text(title, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            Text(status, color = if (active) Teal else Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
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
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(".mimo", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
            Text("GUARDIAN", color = Navy, fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            Text(subtitle, color = Muted, fontSize = 11.sp)
        }
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Navy, Blue))), contentAlignment = Alignment.Center) {
            Text("M", color = Gold, fontSize = 30.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun HeroEmergencyCard(protected: Boolean, onSos: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(29.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF153F34), Color(0xFF1D6651), Color(0xFF2B8067))))
    ) {
        Box(Modifier.size(190.dp).align(Alignment.TopEnd).offset(x = 65.dp, y = (-75).dp)
            .clip(CircleShape).background(Color(0x14FFFFFF)))
        Box(Modifier.size(130.dp).align(Alignment.BottomStart).offset(x = (-55).dp, y = 65.dp)
            .clip(CircleShape).background(Color(0x12FFFFFF)))
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x22FFFFFF)), contentAlignment = Alignment.Center) {
                    Text("M", color = Color(0xFFF1D69A), fontSize = 23.sp, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("MIMO GUARDIAN", color = Color(0xFFE7F4EC), fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.3.sp)
                    Text("رفيقك وقت الطوارئ", color = Color(0xFFB9D8C9), fontSize = 10.sp)
                }
                Surface(color = Color(0x20FFFFFF), shape = CircleShape) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (protected) Color(0xFF8BE0B3) else Color(0xFFF0C779)))
                        Spacer(Modifier.width(6.dp))
                        Text(if (protected) "الحماية نشطة" else "جاهز للتفعيل", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text("المساعدة،\nفي متناولك.", color = Color.White, fontSize = 30.sp, lineHeight = 37.sp, fontWeight = FontWeight.Black)
            Text(
                if (protected) "توجد وسائل حماية مفعّلة على هاتفك. يمكنك طلب المساعدة فورًا أو مراجعة حالتها." else "فعّل وسائل الحماية واحتفظ بزر الاستغاثة جاهزًا عند الحاجة.",
                color = Color(0xFFD4E9DE), fontSize = 12.sp, lineHeight = 20.sp
            )
            Button(
                onClick = onSos,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(17.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE45D5D), contentColor = Color.White),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 2.dp)
            ) {
                Text("طلب المساعدة الآن", fontSize = 15.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(9.dp))
                Text("SOS", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            }
            Text("اضغط فقط عند وجود حالة طارئة فعلية", color = Color(0xFFC6E1D3), fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Text(subtitle, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun MetricCard(label: String, value: String, active: Boolean, modifier: Modifier = Modifier, symbol: String) {
    Surface(modifier, color = White, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(vertical = 13.dp, horizontal = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(symbol, color = if (active) Teal else Muted, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(value, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(label, color = Muted, fontSize = 9.sp, textAlign = TextAlign.Center)
            Box(Modifier.width(25.dp).height(3.dp).clip(CircleShape).background(if (active) Teal else Line))
        }
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean) {
    Surface(color = if (active) Mint else Color(0xFFFFF4E2), shape = CircleShape) {
        Text(text, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp), color = if (active) Teal else Color(0xFF98713A), fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FeatureSummary(title: String, description: String, active: Boolean, action: String, onClick: () -> Unit) {
    Surface(color = White, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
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
    Surface(color = White, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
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
    Surface(color = White, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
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
    Surface(color = White, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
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
        Surface(color = White, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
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
            Surface(color = White, shape = RoundedCornerShape(19.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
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
