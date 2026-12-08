package com.stackcore.mimoguardian

import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.stackcore.mimoguardian.mesh.GuardianMeshService
import com.stackcore.mimoguardian.platform.GuardianPermissionPolicy
import com.stackcore.mimoguardian.ui.TrustedContactsDialog
import com.stackcore.mimoguardian.ui.FirstAidAssistantDialog
import kotlinx.coroutines.delay

private val Ink = Color(0xFF17243A)
private val Navy = Color(0xFF101C30)
private val Blue = Color(0xFF315C83)
private val Teal = Color(0xFF2E8C83)
private val Gold = Color(0xFFD6AD68)
private val Canvas = Color(0xFFF3F5F8)
private val Muted = Color(0xFF718096)
private val Line = Color(0xFFE4E9EF)
private val White = Color(0xFFFFFFFF)
private val Danger = Color(0xFFB8424B)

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
    var activeTab by remember { mutableStateOf("الرئيسية") }
    val profileStore = remember { GuardianProfileStore(context) }
    var profileName by remember { mutableStateOf(profileStore.read().displayName) }
    var profileEmail by remember { mutableStateOf(profileStore.read().email) }

    fun adapterEnabled(): Boolean = runCatching {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        bluetoothEnabled = adapterEnabled()
        if (result.resultCode == android.app.Activity.RESULT_OK && bluetoothEnabled) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
            relayEnabled = true
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            if (!adapterEnabled()) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else {
                ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
                relayEnabled = true
            }
        }
    }
    val manualSosLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
            showMedic = true
        }
    }
    val voicePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(pendingVoiceAction))
        else serviceStatus = "لم يتم منح إذن الميكروفون"
    }
    val fallPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL))
            relayEnabled = true
            fallEnabled = true
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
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
            title = { Text("بيانات الطوارئ", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(profileName, { profileName = it }, label = { Text("الاسم الكامل") }, singleLine = true)
                    OutlinedTextField(profileEmail, { profileEmail = it }, label = { Text("البريد الإلكتروني") }, singleLine = true)
                    Text("تُستخدم البيانات في التقرير السحابي عند توفر الإنترنت.", color = Muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { profileStore.save(profileName, profileEmail); showProfile = false }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showProfile = false }) { Text("إلغاء") } }
        )
    }

    if (showDemo) {
        AlertDialog(
            onDismissRequest = { showDemo = false },
            title = { Text("مسار التمرير متعدد القفزات") },
            text = { Text("A ينشئ البلاغ ويحفظه، ثم B يتحقق منه ويعيد تمريره، ثم C يستقبله. هذا شرح توضيحي وليس اختبار اتصال لاسلكي فعلي بين ثلاثة هواتف.") },
            confirmButton = { TextButton(onClick = { showDemo = false }) { Text("إغلاق") } }
        )
    }

    val scheme = lightColorScheme(
        primary = Blue, onPrimary = White, secondary = Teal, onSecondary = White,
        background = Canvas, onBackground = Ink, surface = White, onSurface = Ink,
        error = Danger
    )

    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Scaffold(
                containerColor = Canvas,
                bottomBar = {
                    NavigationBar(containerColor = White, tonalElevation = 8.dp) {
                        listOf("الرئيسية", "الشبكة", "جهات الاتصال", "الإعدادات").forEach { item ->
                            NavigationBarItem(
                                selected = activeTab == item,
                                onClick = {
                                    activeTab = item
                                    if (item == "جهات الاتصال") showContacts = true
                                    if (item == "الإعدادات") showProfile = true
                                },
                                icon = { Text(when (item) { "الرئيسية" -> "⌂"; "الشبكة" -> "⌁"; "جهات الاتصال" -> "◎"; else -> "⚙" }, fontSize = 20.sp) },
                                label = { Text(item, fontSize = 10.sp) }
                            )
                        }
                    }
                }
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("STACK CORE SYSTEMS", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Text("MIMO GUARDIAN", color = Navy, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                            Text("شبكة أمان شخصية تعمل حتى دون إنترنت", color = Muted, fontSize = 12.sp)
                        }
                        Box(Modifier.size(48.dp).background(Navy, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                            Text("M", color = Gold, fontSize = 27.sp, fontWeight = FontWeight.Black)
                        }
                    }

                    Surface(shape = RoundedCornerShape(24.dp), color = Navy, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(8.dp).background(if (relayEnabled) Teal else Gold, CircleShape))
                                Text(if (relayEnabled) "وضع الحماية نشط" else "وضع الاستعداد", color = Color(0xFFDCE6F0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                Text("GUARDIAN CORE", color = Gold, fontSize = 10.sp, letterSpacing = 1.sp)
                            }
                            Text("سلامتك أولويتنا.\nاتصال ذكي وقت الطوارئ.", color = White, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp)
                            Text("استغاثة يدوية • اكتشاف سقوط • تمرير قريب متعدد القفزات", color = Color(0xFFB8C7D8), fontSize = 12.sp)
                            Button(
                                onClick = {
                                    val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                                    val missing = GuardianPermissionPolicy.missing(context, required)
                                    if (missing.isEmpty()) {
                                        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
                                        showMedic = true
                                    } else manualSosLauncher.launch(missing.toTypedArray())
                                },
                                modifier = Modifier.fillMaxWidth().height(58.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Danger)
                            ) {
                                Text("إرسال استغاثة SOS", color = White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("استخدم هذا الزر عند الحاجة الفعلية فقط", color = Color(0xFFB8C7D8), fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                        }
                    }

                    SectionHeading("مركز الحالة", "قراءة حالة مكونات الحماية")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile("BLUETOOTH", if (bluetoothEnabled) "متصل" else "متوقف", bluetoothEnabled, Modifier.weight(1f))
                        MetricTile("MIMO MESH", if (relayEnabled) "نشط" else "متوقف", relayEnabled, Modifier.weight(1f))
                        MetricTile("FALL AI", if (fallEnabled) "مفعّل" else "متوقف", fallEnabled, Modifier.weight(1f))
                    }

                    Surface(color = White, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("MIMO MESH NETWORK", color = Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Text("مشاركة الشبكة القريبة", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ink)
                                }
                                StatusPill(if (relayEnabled) "قيد التشغيل" else "متوقف", relayEnabled)
                            }
                            Text("الأجهزة المتصلة حاليًا: $connectedPeerCount\n$serviceStatus\nيسمح للهاتف باكتشاف أجهزة MIMO القريبة وتمرير البلاغات الموقعة تلقائيًا عبر الاتصالات المتاحة.", color = Muted, fontSize = 12.sp, lineHeight = 19.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        val required = GuardianPermissionPolicy.relayPermissions()
                                        val missing = GuardianPermissionPolicy.missing(context, required)
                                        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
                                        else if (!bluetoothEnabled) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                        else {
                                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_START))
                                            relayEnabled = true
                                        }
                                    },
                                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                                ) { Text(if (relayEnabled) "تحديث الاتصال" else "تشغيل الشبكة", fontSize = 12.sp) }
                                OutlinedButton(
                                    onClick = {
                                        context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_STOP))
                                        relayEnabled = false; fallEnabled = false
                                    },
                                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                                ) { Text("إيقاف الخدمة", fontSize = 12.sp) }
                            }
                            OutlinedButton(
                                onClick = { if (!bluetoothEnabled) enableBluetoothLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                                enabled = !bluetoothEnabled,
                                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                            ) { Text(if (bluetoothEnabled) "البلوتوث يعمل بالفعل" else "تفعيل البلوتوث من إعدادات Android") }
                        }
                    }

                    Surface(color = White, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("SENSOR INTELLIGENCE", color = Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Text("اكتشاف السقوط متعدد المستشعرات", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                                StatusPill(if (fallEnabled) "مفعّل" else "متوقف", fallEnabled)
                            }
                            Text("مسار استغاثة مستقل تمامًا عن الميكروفون وبصمة الصوت. يحلل التسارع والدوران والسقوط الحر والاصطدام والسكون؛ إذا فقد الشخص وعيه أو لم يستطع الكلام، يمكن للهاتف إرسال استغاثة السقوط تلقائيًا بعد مهلة الإلغاء.", color = Muted, fontSize = 12.sp, lineHeight = 19.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct().toTypedArray()
                                        val missing = GuardianPermissionPolicy.missing(context, required)
                                        if (missing.isEmpty()) {
                                            ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL))
                                            relayEnabled = true; fallEnabled = true
                                        } else fallPermissionLauncher.launch(missing.toTypedArray())
                                    },
                                    enabled = !fallEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                                ) { Text("تفعيل", fontSize = 12.sp) }
                                OutlinedButton(
                                    onClick = {
                                        context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_FALL))
                                        fallEnabled = false
                                    },
                                    enabled = fallEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                                ) { Text("إيقاف", fontSize = 12.sp) }
                            }
                        }
                    }

                    Surface(color = White, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("OWNER VOICE GUARD", color = Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Text("استغاثة صوتية ببصمة صاحب الحساب", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                                StatusPill(if (voiceEnabled) "يستمع" else if (voiceEnrolled) "البصمة مسجلة" else "غير مسجل", voiceEnabled || voiceEnrolled)
                            }
                            Text("مسار ثانٍ مستقل: يتعرف محليًا على عبارات النجدة ويتحقق من بصمة صاحب الحساب. شرط البصمة يخص الاستغاثة الصوتية فقط، ولا يعطل استغاثة السقوط أو زر SOS اليدوي. لا يتم رفع الصوت أو البصمة إلى الخادم.", color = Muted, fontSize = 12.sp, lineHeight = 19.sp)
                            Button(onClick = {
                                pendingVoiceAction = GuardianMeshService.ACTION_ENROLL_VOICE
                                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                                    ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENROLL_VOICE))
                                else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                            }, enabled = !voiceEnabled, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                                Text(if (voiceEnrolled) "إعادة تسجيل بصمة الصوت" else "تسجيل صوت صاحب الحساب")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = {
                                    pendingVoiceAction = GuardianMeshService.ACTION_ENABLE_VOICE
                                    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                                        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_VOICE))
                                    else voicePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                }, enabled = voiceEnrolled && !voiceEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("تشغيل المراقبة") }
                                OutlinedButton(onClick = {
                                    context.startService(Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_DISABLE_VOICE)); voiceEnabled = false
                                }, enabled = voiceEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("إيقاف") }
                            }
                            Text("الحماية لها محفزان: السقوط دون كلام، وطلب النجدة بصوت صاحب الحساب. يلزم اختبار دقة النموذج العربي ومعايرة البصمة على الهاتف؛ كما أن البصمة وحدها لا تمنع التسجيلات المعاد تشغيلها أو تقليد الصوت.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
                        }
                    }

                    Surface(color = White, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionHeading("أدوات الأمان", "إدارة الهوية والثقة")
                            ActionRow("جهات الاتصال الموثوقة", "إقران ومراجعة مفاتيح الثقة", "›") { showContacts = true }
                            Divider(color = Line)
                            ActionRow("ملف الطوارئ", "الاسم والبريد المستخدمان في التقرير", "›") { showProfile = true }
                            Divider(color = Line)
                            ActionRow("مساعد MIMO الطبي الصوتي", "محادثة ذكية عند توفر الإنترنت + إرشادات محلية دون إنترنت", "›") { showMedic = true }
                            Divider(color = Line)
                            ActionRow("شرح مسار A → B → C", "محاكاة توضيحية غير لاسلكية", "›") { showDemo = true }
                        }
                    }
                    Text("MIMO GUARDIAN  •  STACK CORE SYSTEMS", color = Muted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Text("نسخة تطويرية غير معتمدة كخدمة إنقاذ. لا تعتمد عليها وحدها في حالات الطوارئ.", color = Muted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun MetricTile(label: String, value: String, active: Boolean, modifier: Modifier = Modifier) {
    Surface(modifier, color = White, shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(vertical = 13.dp, horizontal = 9.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(7.dp).background(if (active) Teal else Gold, CircleShape))
            Text(value, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(label, color = Muted, fontSize = 8.sp, letterSpacing = 0.5.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean) {
    Surface(color = if (active) Color(0xFFE4F3EF) else Color(0xFFF7F0E4), shape = CircleShape) {
        Text(text, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp), color = if (active) Teal else Color(0xFF9A743A), fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, trailing: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Muted, fontSize = 11.sp)
        }
        Text(trailing, color = Blue, fontSize = 24.sp, fontWeight = FontWeight.Light)
    }
}
