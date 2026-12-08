package com.stackcore.mimoguardian

import android.bluetooth.BluetoothManager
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Shield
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
    var voiceEnrolled by remember { mutableStateOf(com.stackcore.mimoguardian.voice.VoiceBiometricStore(context).hasProfile()) }
    var pendingVoiceAction by remember { mutableStateOf(GuardianMeshService.ACTION_ENROLL_VOICE) }
    var activeTab by remember { mutableIntStateOf(0) }
    var recentHistory by remember { mutableStateOf<List<EmergencyEntity>>(emptyList()) }
    var hasActiveLocalIncident by remember { mutableStateOf(false) }
    val profileStore = remember { GuardianProfileStore(context) }
    var profileName by remember { mutableStateOf(profileStore.read().displayName) }
    var profileEmail by remember { mutableStateOf(profileStore.read().email) }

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
            val runtime = context.getSharedPreferences(GuardianMeshService.RUNTIME_PREFS, android.content.Context.MODE_PRIVATE)
            relayEnabled = runtime.getBoolean(GuardianMeshService.KEY_MESH_ENABLED, false)
            fallEnabled = runtime.getBoolean(GuardianMeshService.KEY_FALL_ENABLED, false)
            voiceEnabled = runtime.getBoolean(GuardianMeshService.KEY_VOICE_ENABLED, false)
            voiceEnrolled = com.stackcore.mimoguardian.voice.VoiceBiometricStore(context).hasProfile()
            connectedPeerCount = runtime.getInt(GuardianMeshService.KEY_PEER_COUNT, 0)
            serviceStatus = runtime.getString(GuardianMeshService.KEY_LAST_STATUS, "لم تبدأ الخدمة") ?: "لم تبدأ الخدمة"
            delay(1500)
        }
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
            Scaffold(
                containerColor = Canvas,
                bottomBar = {
                    NavigationBar(containerColor = White, tonalElevation = 10.dp) {
                        val tabs = listOf("الرئيسية", "الشبكة", "الحماية", "السجل", "حسابي")
                        val icons = listOf(Icons.Filled.Home, Icons.Filled.Bluetooth, Icons.Filled.Shield, Icons.Filled.History, Icons.Filled.AccountCircle)
                        tabs.forEachIndexed { index, label ->
                            NavigationBarItem(
                                selected = activeTab == index,
                                onClick = { activeTab = index },
                                icon = { Icon(imageVector = icons[index], contentDescription = label, modifier = Modifier.size(22.dp)) },
                                label = { Text(label, fontSize = 10.sp, fontWeight = if (activeTab == index) FontWeight.Bold else FontWeight.Normal) },
                                colors = NavigationBarItemDefaults.colors(selectedIconColor = Teal, selectedTextColor = Teal, indicatorColor = Mint)
                            )
                        }
                    }
                }
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(17.dp)
                ) {
                    Spacer(Modifier.height(5.dp))
                    HeaderBlock(
                        subtitle = when (activeTab) { 1 -> "اتصال قريب وتمرير البلاغات"; 2 -> "إعدادات الحماية الشخصية"; 3 -> "البلاغات المحفوظة على هذا الهاتف"; 4 -> "بياناتك وجهات ثقتك"; else -> "شبكة أمان شخصية وقت الحاجة" }
                    )

                    when (activeTab) {
                        0 -> {
                            HeroEmergencyCard(
                                protected = relayEnabled || fallEnabled || voiceEnabled,
                                onSos = {
                                    val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                                    val missing = GuardianPermissionPolicy.missing(context, required)
                                    if (missing.isEmpty()) {
                                        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
                                        showMedic = true
                                    } else manualSosLauncher.launch(missing.toTypedArray())
                                }
                            )
                            SectionHeading("نظرة عامة", "حالة المكونات على هذا الهاتف")
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                MetricCard("البلوتوث", if (bluetoothEnabled) "جاهز" else "متوقف", bluetoothEnabled, Modifier.weight(1f), "ᛒ")
                                MetricCard("الشبكة", if (relayEnabled) "نشطة" else "متوقفة", relayEnabled, Modifier.weight(1f), "⌁")
                                MetricCard("السقوط", if (fallEnabled) "مفعّل" else "متوقف", fallEnabled, Modifier.weight(1f), "◇")
                            }
                            Surface(color = White, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("حالة النظام", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                                        StatusPill(if (relayEnabled) "يعمل" else "في وضع الاستعداد", relayEnabled)
                                    }
                                    Text(serviceStatus, color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                                    Text("الأجهزة القريبة: $connectedPeerCount", color = Blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (hasActiveLocalIncident) {
                                FeatureCard("بلاغ طوارئ نشط", "يوجد بلاغ صادر من هذا الهاتف ما زال نشطًا. أنهِ البلاغ بعد التأكد من انتهاء حالة الطوارئ.", "إنهاء الاستغاثة", true) {
                                    ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_RESOLVE_INCIDENT))
                                }
                            }
                            SectionHeading("مزايا الحماية", "كل مسار يعمل بصورة مستقلة")
                            FeatureSummary("اكتشاف السقوط", "يعمل دون الحاجة إلى الكلام أو استخدام الميكروفون", fallEnabled, "إدارة الحماية") { activeTab = 2 }
                            FeatureSummary("الاستغاثة الصوتية", if (voiceEnrolled) "بصمة صوت مسجلة على هذا الهاتف" else "سجّل بصمة صاحب الحساب أولًا", voiceEnabled, "إدارة الصوت") { activeTab = 2 }
                            FeatureSummary("شبكة الاستغاثة", "تمرير البلاغات الموقعة عبر الأجهزة القريبة", relayEnabled, "إدارة الشبكة") { activeTab = 1 }
                            Text("MIMO GUARDIAN", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                            Text("هذا التطبيق أداة مساعدة ولا يحل محل خدمات الطوارئ الرسمية.", color = Muted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                        }
                        1 -> {
                            SectionHeading("شبكة MIMO القريبة", "اتصال مباشر بين الأجهزة لتمرير البلاغات")
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Brush.verticalGradient(listOf(Navy, NavySoft)))) {
                                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("حالة الشبكة", color = Color(0xFFB7C8D8), fontSize = 12.sp)
                                            Text(if (relayEnabled) "الشبكة قيد التشغيل" else "الشبكة غير مفعّلة", color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0x3329B6A4)), contentAlignment = Alignment.Center) {
                                            Text("⌁", color = Color(0xFF8DE0D1), fontSize = 28.sp)
                                        }
                                    }
                                    Text("$connectedPeerCount جهاز قريب متصل", color = Color(0xFFD4E1EA), fontSize = 13.sp)
                                    Text(serviceStatus, color = Color(0xFFB7C8D8), fontSize = 11.sp, lineHeight = 17.sp)
                                }
                            }
                            FeatureCard("تشغيل الشبكة", "اسمح للهاتف باكتشاف الأجهزة القريبة وتمرير البلاغات الموثقة تلقائيًا.", "تشغيل الاتصال", relayEnabled) {
                                val required = GuardianPermissionPolicy.relayPermissions()
                                val missing = GuardianPermissionPolicy.missing(context, required)
                                if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
                                else if (!bluetoothEnabled) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                else {
                                    ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
                                    relayEnabled = true
                                }
                            }
                            FeatureCard("إيقاف خدمة الشبكة", "يوقف خدمة الاتصال والمراقبة المرتبطة بها على هذا الهاتف.", "إيقاف الخدمة", false) {
                                context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_STOP))
                                relayEnabled = false; fallEnabled = false; voiceEnabled = false
                            }
                            FeatureCard("البلوتوث", "الاتصال القريب يعتمد على Bluetooth. لا يلزم تشغيل Wi-Fi يدويًا؛ يتولى Android وNearby اختيار وسيلة النقل المتاحة.", if (bluetoothEnabled) "مفعّل" else "تفعيل البلوتوث", bluetoothEnabled) {
                                if (!bluetoothEnabled) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                            }
                            FeatureCard("إعادة اكتشاف الأجهزة", "أعد تشغيل الإعلان والبحث عن الأجهزة القريبة إذا لم يظهر هاتف آخر بعد تفعيل البلوتوث.", "إعادة المحاولة", relayEnabled) {
                                ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
                                serviceStatus = "جارٍ إعادة تشغيل اكتشاف الأجهزة القريبة..."
                            }
                            Surface(color = White, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("تشخيص الاتصال", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text(if (!bluetoothEnabled) "البلوتوث متوقف. فعّله أولًا، وسيعيد التطبيق المحاولة تلقائيًا." else if (connectedPeerCount > 0) "تم الاتصال بـ $connectedPeerCount جهاز قريب." else "البلوتوث يعمل، لكن لا يوجد جهاز قريب متصل حاليًا. تأكد من تشغيل التطبيق على الهاتف الآخر ومنح الصلاحيات.", color = Muted, fontSize = 11.sp, lineHeight = 18.sp)
                                    Text(serviceStatus, color = Blue, fontSize = 10.sp, lineHeight = 16.sp)
                                }
                            }
                            ActionTile("شرح التمرير متعدد القفزات", "كيف ينتقل البلاغ بين الأجهزة؟", "↗") { showDemo = true }
                        }
                        2 -> {
                            SectionHeading("مركز الحماية", "فعّل المسارات التي تناسب احتياجك")
                            FeatureCard("اكتشاف السقوط", "مسار مستقل عن الميكروفون. يحلل التسارع والدوران والسقوط الحر والاصطدام والسكون، ويمنح مهلة للإلغاء قبل إرسال البلاغ.", if (fallEnabled) "إيقاف اكتشاف السقوط" else "تفعيل اكتشاف السقوط", fallEnabled) {
                                if (!fallEnabled) {
                                    val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                                    val missing = GuardianPermissionPolicy.missing(context, required)
                                    if (missing.isEmpty()) {
                                        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL))
                                        relayEnabled = true; fallEnabled = true
                                    } else fallPermissionLauncher.launch(missing.toTypedArray())
                                } else {
                                    context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_FALL))
                                    fallEnabled = false
                                }
                            }
                            VoiceControlPanel(
                                enrolled = voiceEnrolled,
                                monitoring = voiceEnabled,
                                serviceStatus = serviceStatus,
                                onEnroll = {
                                    pendingVoiceAction = GuardianMeshService.ACTION_ENROLL_VOICE
                                    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                                        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENROLL_VOICE))
                                    else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                },
                                onToggleMonitoring = {
                                    if (!voiceEnabled && voiceEnrolled) {
                                        pendingVoiceAction = GuardianMeshService.ACTION_ENABLE_VOICE
                                        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_VOICE))
                                        else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                    } else if (voiceEnabled) {
                                        context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_VOICE))
                                        voiceEnabled = false
                                    }
                                }
                            )
                            Surface(color = Color(0xFFFFF8EC), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                                Text("مهم: اكتشاف السقوط وبصمة الصوت خوارزميات مساعدة تحتاج إلى معايرة واختبار على الهاتف. عند تعذّر الكلام، يظل مسار السقوط وزر SOS اليدوي مستقلين عن بصمة الصوت.", color = Color(0xFF80643C), fontSize = 11.sp, lineHeight = 18.sp, modifier = Modifier.padding(15.dp))
                            }
                        }
                        3 -> {
                            SectionHeading("سجل البلاغات", "آخر البلاغات التي استقبلها أو أنشأها هذا الهاتف")
                            EmergencyHistoryList(recentHistory)
                            Text("تُحفظ بيانات البلاغات محليًا وفق سياسة الاحتفاظ داخل التطبيق.", color = Muted, fontSize = 10.sp, lineHeight = 16.sp)
                        }
                        else -> {
                            SectionHeading("حسابك وجهات الثقة", "إدارة البيانات المستخدمة في حالات الطوارئ")
                            ProfilePanel(profileName, profileEmail) { showProfile = true }
                            ActionTile("جهات الاتصال الموثوقة", "إقران ومراجعة مفاتيح الثقة وإلغاء الثقة", "›") { showContacts = true }
                            ActionTile("ملف الطوارئ", "الاسم والبريد الإلكتروني المرتبطان بالبلاغ", "›") { showProfile = true }
                            ActionTile("مساعد الإسعافات الأولية", "إرشادات محلية ومساعد صوتي عند توفر الإنترنت", "›") { showMedic = true }
                            Surface(color = White, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("الخصوصية", color = Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("تُحفظ بصمة الصوت محليًا على الجهاز. لا تُرسل التسجيلات الصوتية الخام أو قالب البصمة إلى الخادم وفق مسار التنفيذ الحالي.", color = Muted, fontSize = 11.sp, lineHeight = 18.sp)
                                }
                            }
                            Text("MIMO GUARDIAN", color = Muted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun VoiceControlPanel(
    enrolled: Boolean,
    monitoring: Boolean,
    serviceStatus: String,
    onEnroll: () -> Unit,
    onToggleMonitoring: () -> Unit
) {
    val sampleMatch = Regex("(\\d+)/4").find(serviceStatus)
    val sampleCount = sampleMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    val isDownloading = serviceStatus.contains("تنزيل نموذج الصوت") || serviceStatus.contains("تحميل نماذج الصوت")
    val isCapturing = serviceStatus.contains("العينة") || serviceStatus.contains("تحدث الآن") || serviceStatus.contains("تحدث بوضوح") || serviceStatus.contains("سماع الكلام")
    val progress = (sampleCount / 4f).coerceIn(0f, 1f)

    Surface(
        color = White,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(15.dp))
                        .background(Brush.linearGradient(listOf(Navy, Teal))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("♫", color = White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("هوية الصوت", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        when {
                            monitoring -> "المراقبة المحلية تعمل"
                            enrolled -> "بصمة صاحب الحساب محفوظة"
                            else -> "لم يتم تسجيل بصمة لهذا الهاتف"
                        },
                        color = if (monitoring || enrolled) Teal else Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                StatusPill(when { monitoring -> "مراقب"; enrolled -> "مسجل"; else -> "غير مسجل" }, monitoring || enrolled)
            }

            Text(
                "سجّل صوت صاحب الحساب بأربع عينات منفصلة. التسجيل يعمل على الهاتف، ولا تُرفع التسجيلات الصوتية إلى الخادم.",
                color = Muted, fontSize = 11.sp, lineHeight = 18.sp
            )

            if (isDownloading || isCapturing) {
                Surface(color = Canvas, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(9.dp))
                            Text(
                                if (isDownloading) "تجهيز نماذج الصوت على الهاتف" else "جاري تسجيل عينات بصمة الصوت",
                                color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold
                            )
                        }
                        if (sampleMatch != null) {
                            LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth())
                            Text("العينات المسجلة: $sampleCount من 4", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(serviceStatus, color = Muted, fontSize = 10.sp, lineHeight = 16.sp)
                    }
                }
            } else {
                Text(
                    if (enrolled) "يمكنك إعادة التسجيل لتحسين العينة الصوتية، أو تشغيل المراقبة عند الحاجة."
                    else "اضغط تسجيل، ثم تحدث بجمل قصيرة مختلفة وبصوت طبيعي، وانتظر تأكيد اكتمال العينات.",
                    color = Muted, fontSize = 10.sp, lineHeight = 17.sp
                )
            }
            if (serviceStatus != "لم تبدأ الخدمة" && !isDownloading && !isCapturing) {
                Text(serviceStatus, color = if (serviceStatus.contains("تعذر") || serviceStatus.contains("فشل")) Danger else Muted, fontSize = 10.sp, lineHeight = 16.sp)
            }

            Button(
                onClick = onEnroll,
                modifier = Modifier.fillMaxWidth().height(49.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Blue)
            ) {
                Text(if (enrolled) "إعادة تسجيل بصمة الصوت" else "تسجيل بصمة صاحب الحساب", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onToggleMonitoring,
                enabled = enrolled || monitoring,
                modifier = Modifier.fillMaxWidth().height(47.dp),
                shape = RoundedCornerShape(15.dp)
            ) {
                Text(if (monitoring) "إيقاف المراقبة الصوتية" else "تشغيل المراقبة الصوتية", fontWeight = FontWeight.Bold)
            }
            Text(
                "الاستغاثة اليدوية واكتشاف السقوط لا يعتمدان على تسجيل الصوت.",
                color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun HeaderBlock(subtitle: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("MIMO", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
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
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(142.dp).clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color(0xFFFFA2A2), Danger, Color(0xFF8F2634))))
                        .clickable(onClick = onSos),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("SOS", color = White, fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        Text("طلب المساعدة", color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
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
