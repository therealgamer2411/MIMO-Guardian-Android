package com.stackcore.mimoguardian

import android.bluetooth.BluetoothManager
import android.location.LocationManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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

private val Ink = Color(0xFF14243A)
private val Navy = Color(0xFF10243B)
private val NavySoft = Color(0xFF1B3855)
private val Blue = Color(0xFF326B91)
private val Teal = Color(0xFF16877D)
private val Mint = Color(0xFFE5F4F0)
private val Gold = Color(0xFFE5BD78)
private val Canvas = Color(0xFFF4F7FA)
private val Muted = Color(0xFF718096)
private val Line = Color(0xFFE6ECF1)
private val White = Color(0xFFFFFFFF)
private val Danger = Color(0xFFCE4B55)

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
    var serviceStatus by remember { mutableStateOf("لم تبدأ الخدمة") }
    var showContacts by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var showDemo by remember { mutableStateOf(false) }
    var showMedic by remember { mutableStateOf(false) }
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
            voiceEnrolled = com.stackcore.mimoguardian.voice.VoiceBiometricStore(context).hasProfile()
            connectedPeerCount = runtime.getInt(GuardianMeshService.KEY_PEER_COUNT, 0)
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
    if (showMedic) FirstAidAssistantDialog(onDismiss = { showMedic = false })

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
                        pendingVoiceAction = GuardianMeshService.ACTION_ENROLL_VOICE
                        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENROLL_VOICE))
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
                    onNetworkHelp = { showDemo = true }
                )
            }
        }
    }
}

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
    onNetworkHelp: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Canvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        HeaderBlock("كل وظائف الحماية في شاشة واحدة")
        HeroEmergencyCard(
            protected = relayEnabled || fallEnabled || voiceEnabled,
            onSos = onManualSos
        )

        SectionHeading("حالة الحماية الآن", "المؤشرات التالية تعكس حالة الخدمات الفعلية على الهاتف")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCard(
                "الميكروفون",
                when {
                    voiceListening -> "يسمع الآن"
                    voiceEnabled -> "يحتاج فحصًا"
                    else -> "متوقف"
                },
                voiceListening,
                Modifier.weight(1f),
                "🎙"
            )
            MetricCard(
                "السقوط",
                if (fallEnabled) "مفعّل" else "متوقف",
                fallEnabled,
                Modifier.weight(1f),
                "◇"
            )
            MetricCard(
                "الشبكة",
                if (relayEnabled) "نشطة" else "متوقفة",
                relayEnabled,
                Modifier.weight(1f),
                "⌁"
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCard(
                "البلوتوث",
                if (bluetoothEnabled) "جاهز" else "متوقف",
                bluetoothEnabled,
                Modifier.weight(1f),
                "ᛒ"
            )
            MetricCard(
                "الموقع",
                if (locationEnabled) "جاهز" else "غير جاهز",
                locationEnabled,
                Modifier.weight(1f),
                "◎"
            )
            MetricCard(
                "الأجهزة القريبة",
                connectedPeerCount.toString(),
                connectedPeerCount > 0,
                Modifier.weight(1f),
                "⌘"
            )
        }

        Surface(
            color = White,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "الاستغاثة الصوتية",
                        color = Ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        when {
                            voiceListening -> "الميكروفون يستمع"
                            voiceEnabled -> "الخدمة غير مؤكدة"
                            voiceEnrolled -> "البصمة مسجلة"
                            else -> "لم تُسجل البصمة"
                        },
                        voiceListening
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(if (voiceListening) Teal else if (voiceEnabled) Gold else Line)
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        when {
                            voiceListening -> "الهاتف يسمع عبارات الاستغاثة الآن"
                            voiceEnabled -> "الخدمة مفعلة لكن لم يصل تأكيد أن الميكروفون يستمع"
                            voiceEnrolled -> "بصمتك محفوظة. شغّل المراقبة لبدء الاستماع."
                            else -> "سجّل بصمة صوتك أولًا حتى يتعرف الهاتف على صاحب الحساب."
                        },
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 17.sp
                    )
                }
                if (voicePartial.isNotBlank()) {
                    Surface(
                        color = Mint,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "ما التقطه الميكروفون: " + voicePartial,
                            color = Teal,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(11.dp)
                        )
                    }
                } else {
                    Text(
                        "عند الكلام سيظهر هنا النص الذي التقطه محرك التعرف الصوتي.",
                        color = Muted,
                        fontSize = 10.sp
                    )
                }
                Button(
                    onClick = onToggleVoice,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (voiceEnabled) NavySoft else Blue
                    )
                ) {
                    Text(
                        when {
                            voiceEnabled -> "إيقاف الاستماع الصوتي"
                            voiceEnrolled -> "تشغيل الاستغاثة الصوتية"
                            else -> "تسجيل بصمة صوت صاحب الهاتف"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Surface(
            color = White,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "اكتشاف السقوط",
                        color = Ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(if (fallEnabled) "الحماية مفعلة" else "متوقف", fallEnabled)
                }
                Text(
                    "لا يعتمد هذا المسار على الميكروفون أو بصمة الصوت. يحلل تسلسل الحركة والاصطدام والدوران والسكون، ثم ينبهك قبل إنشاء البلاغ.",
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 18.sp
                )
                if (fallPending) {
                    Surface(
                        color = Color(0xFFFFF2E8),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                "إنذار سقوط محتمل — هل أنت بخير؟",
                                color = Danger,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                "سيتم إرسال الاستغاثة بعد " + fallSecondsRemaining + " ثانية إذا لم تُلغِ. يصدر الهاتف إنذارًا صوتيًا واهتزازًا أثناء هذه المهلة.",
                                color = Ink,
                                fontSize = 11.sp,
                                lineHeight = 17.sp
                            )
                            Button(
                                onClick = onCancelFall,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Danger)
                            ) {
                                Text("أنا بخير — إلغاء الاستغاثة", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    Button(
                        onClick = onToggleFall,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (fallEnabled) NavySoft else Blue
                        )
                    ) {
                        Text(
                            if (fallEnabled) "إيقاف اكتشاف السقوط" else "تفعيل اكتشاف السقوط",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Surface(
            color = White,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "شبكة تمرير الاستغاثات",
                        color = Ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(if (relayEnabled) "الخدمة نشطة" else "غير نشطة", relayEnabled)
                }
                Text(
                    "ترسل البلاغات إلى الأجهزة القريبة المتوافقة لتمريرها عبر الشبكة. ظهور الشبكة نشطة لا يعني أن جهازًا قريبًا متصل؛ عدد الأجهزة المتصلة: " + connectedPeerCount,
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = onToggleNetwork,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (relayEnabled) NavySoft else Blue
                    )
                ) {
                    Text(
                        if (relayEnabled) "إيقاف الخدمة وجميع المراقبات" else "تشغيل شبكة الاستغاثة",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    "تنبيه: إيقاف الخدمة يوقف معها مراقبة السقوط والصوت.",
                    color = Muted,
                    fontSize = 10.sp
                )
                ActionTile(
                    "كيف تنتقل الاستغاثة؟",
                    "شرح مبسط لتمرير البلاغ بين الأجهزة القريبة",
                    "›",
                    onNetworkHelp
                )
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
            color = White,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    "حالة النظام",
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(serviceStatus, color = Muted, fontSize = 11.sp, lineHeight = 18.sp)
                Text(
                    "الحساب: " + profileName.ifBlank { "لم يُسجل الاسم بعد" },
                    color = Blue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        SectionHeading("آخر البلاغات", "ملخص آخر البلاغات دون مغادرة الشاشة الرئيسية")
        EmergencyHistoryList(recentHistory)

        SectionHeading("حسابك والمساعدة", "إدارة هذه العناصر من نفس الصفحة")
        ProfilePanel(profileName, profileEmail, onProfile)
        ActionTile(
            "جهات الاتصال الموثوقة",
            "إضافة ومراجعة الأشخاص الذين يمكنهم تلقي البلاغات",
            "›",
            onContacts
        )
        ActionTile(
            "مساعد الإسعافات الأولية",
            "إرشادات أولية عند وقوع حالة طارئة",
            "›",
            onMedic
        )
        Surface(
            color = Color(0xFFFFF8EC),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                "مهم: MIMO Guardian أداة مساعدة قيد الاختبار وليست بديلًا عن خدمات الطوارئ الرسمية. دقة التعرف على اللهجة المصرية وتمييز سقوط الشخص من سقوط الهاتف تحتاج إلى اختبار واقعي على الهاتف.",
                color = Color(0xFF80643C),
                fontSize = 11.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(14.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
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
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(Navy, NavySoft)))) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (protected) Color(0xFF5ED0B2) else Gold, CircleShape))
                Text(if (protected) "بعض مسارات الحماية مفعّلة" else "جاهز للإعداد", color = Color(0xFFD6E3EC), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("PERSONAL SAFETY", color = Gold, fontSize = 9.sp, letterSpacing = 1.sp)
            }
            Text("لست وحدك\nوقت الطوارئ.", color = White, fontSize = 27.sp, lineHeight = 35.sp, fontWeight = FontWeight.ExtraBold)
            Text("أرسل استغاثة يدوية، أو فعّل الحماية التلقائية بالسقوط والصوت.", color = Color(0xFFC1D0DC), fontSize = 12.sp, lineHeight = 19.sp)
            Button(onClick = onSos, modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(17.dp), colors = ButtonDefaults.buttonColors(containerColor = Danger)) {
                Text("طلب المساعدة الآن  •  SOS", color = White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text("استخدم زر الاستغاثة عند الحاجة الفعلية فقط", color = Color(0xFFB9C9D6), fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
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
