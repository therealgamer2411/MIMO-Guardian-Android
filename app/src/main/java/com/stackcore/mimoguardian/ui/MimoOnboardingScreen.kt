package com.stackcore.mimoguardian.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val Bg = Color(0xFFF3F7F4)
private val Card = Color(0xFFFFFFFF)
private val Glow = Color(0xFF168477)
private val WhiteText = Color(0xFF173B35)
private val MutedText = Color(0xFF71837D)
private val Good = Color(0xFF168477)
private val Warn = Color(0xFFB7791F)

@Composable
fun MimoOnboardingScreen(
    initialStage: Int, savedName: String, savedEmail: String,
    permissionsReady: Boolean, bluetoothReady: Boolean, locationReady: Boolean,
    voiceEnrolled: Boolean, voiceListening: Boolean, voiceStatus: String,
    onSaveProfile: (String, String) -> Unit, onPrepareDevices: () -> Unit,
    onStartVoiceEnrollment: () -> Unit, onSkipVoice: () -> Unit, onFinish: () -> Unit
) {
    var stage by remember { mutableIntStateOf(-1) }
    var name by remember { mutableStateOf(savedName) }
    var email by remember { mutableStateOf(savedEmail) }
    var error by remember { mutableStateOf("") }
    var started by remember { mutableStateOf(false) }
    val pulse = rememberInfiniteTransition(label = "brand").animateFloat(
        .25f, .8f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "pulse"
    ).value
    LaunchedEffect(Unit) { delay(1100); stage = initialStage.coerceIn(0, 3) }
    LaunchedEffect(stage, permissionsReady, bluetoothReady, locationReady, voiceEnrolled) {
        if (stage == 1 && permissionsReady && bluetoothReady && locationReady) stage = if (voiceEnrolled) 3 else 2
        if (stage == 2 && voiceEnrolled) stage = 3
    }
    Box(Modifier.fillMaxSize().background(Bg)) {
        Box(Modifier.size(300.dp).offset(x = 90.dp, y = (-100).dp).alpha(pulse * .18f).clip(CircleShape).background(Brush.radialGradient(listOf(Glow, Color.Transparent))))
        Box(Modifier.size(230.dp).align(Alignment.BottomStart).offset(x = (-80).dp, y = 70.dp).alpha(pulse * .12f).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFF2563EB), Color.Transparent))))
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(82.dp).clip(RoundedCornerShape(25.dp)).background(Brush.linearGradient(listOf(Color(0xFF153746), Card))), contentAlignment = Alignment.Center) {
                Text("M", color = Color.White, fontSize = 39.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.height(9.dp))
            Text("MIMO GUARDIAN", color = WhiteText, fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp)
            Text("الحماية الشخصية الذكية", color = MutedText, fontSize = 11.sp, letterSpacing = .5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(27.dp))
            AnimatedContent(stage, label = "setup") { s ->
                when (s) {
                    -1 -> Panel("حمايتك تبدأ من هنا", "تهيئة بيئة الأمان الشخصية…") {
                        CircularProgressIndicator(color = Glow, modifier = Modifier.size(26.dp), strokeWidth = 2.dp)
                    }
                    0 -> Panel("أهلًا بك في MIMO Guardian", "لنجهّز ملفك الشخصي لاستخدامه في بلاغات الاستغاثة.") {
                        Field(name, { name = it; error = "" }, "الاسم الكامل")
                        Field(email, { email = it; error = "" }, "البريد الإلكتروني")
                        if (error.isNotBlank()) Text(error, color = Color(0xFFFF8B91), fontSize = 11.sp)
                        ActionButton("حفظ ومتابعة", onClick = {
                            if (name.trim().length < 2 || !android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()) error = "أدخل اسمك وبريدًا إلكترونيًا صحيحًا."
                            else { onSaveProfile(name.trim(), email.trim()); stage = 1 }
                        })
                        TextButton(onClick = { stage = 1 }) { Text("إكمال الملف الشخصي لاحقًا", color = MutedText) }
                        Text("تُحفظ بياناتك على الهاتف بصورة مشفّرة.", color = MutedText, fontSize = 10.sp)
                    }
                    1 -> Panel("تجهيز الاتصال والموقع", "يحتاج التطبيق إلى اكتشاف الأجهزة القريبة وتحديد موقع البلاغ.") {
                        ReadyRow("صلاحيات الأجهزة القريبة", permissionsReady)
                        ReadyRow("Bluetooth", bluetoothReady)
                        ReadyRow("خدمات الموقع / GPS", locationReady)
                        ActionButton(if (permissionsReady && bluetoothReady && locationReady) "تم التجهيز" else "منح الصلاحيات وتفعيل الخدمات", onPrepareDevices)
                        TextButton(onClick = { stage = 2 }) { Text("المتابعة دون بعض الصلاحيات", color = MutedText) }
                        Text("سيطلب Android موافقتك قبل منح الصلاحيات أو تشغيل البلوتوث. يمكنك المتابعة، لكن ميزات الاتصال أو تحديد الموقع قد لا تعمل.", color = MutedText, fontSize = 10.sp, textAlign = TextAlign.Center)
                    }
                    2 -> Panel("تسجيل بصمة صوتك", "نحتاج أربع عينات لصوت صاحب الحساب. تحدث بشكل طبيعي بجمل متتابعة؛ التطبيق يجمع المقاطع القصيرة تلقائيًا ولا يشترط أن تكون كل جملة طويلة.") {
                        Text("♫", color = Glow, fontSize = 48.sp)
                        Text(if (started) "تحدث بصوتك الطبيعي — نجمع المقاطع تلقائيًا" else "اضغط بدء التسجيل وتحدث بشكل طبيعي. قل عدة جمل متتابعة وسنخبرك عند قبول كل عينة.", color = WhiteText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(voiceStatus.ifBlank { "سيتم حفظ قالب البصمة مشفرًا على هذا الهاتف." }, color = Glow, fontSize = 11.sp, textAlign = TextAlign.Center)
                        if (voiceListening) {
                            Surface(
                                color = Color(0xFFE2F2EC),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(Good))
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("الميكروفون يستمع الآن", color = Color(0xFF146B49), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                        Text("تحدث الآن — تتم معالجة الصوت محليًا على الهاتف", color = Color(0xFF4F7865), fontSize = 10.sp)
                                    }
                                }
                            }
                        } else if (started && !voiceEnrolled) {
                            Text("بانتظار بدء التقاط الصوت… تأكد من السماح باستخدام الميكروفون.", color = Warn, fontSize = 10.sp, textAlign = TextAlign.Center)
                        }
                        if (started) {
                            if (voiceStatus.contains("جارٍ تحليل")) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                    color = Glow,
                                    trackColor = Color(0xFFDCE8E2)
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = {
                                        val accepted = Regex("(\\d)/4").find(voiceStatus)
                                            ?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                                        val capture = Regex("تجميع العينة (\\d{1,3})٪").find(voiceStatus)
                                            ?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                                        ((accepted + capture.coerceIn(0f, 100f) / 100f) / 4f)
                                            .coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                    color = Glow,
                                    trackColor = Color(0xFFDCE8E2)
                                )
                            }
                        }
                        val canRetry = listOf(
                            "تعذر", "فشل", "تعطلت", "لم يتم منح",
                            "توقفت المراقبة الصوتية", "خطأ", "لم يتمكن"
                        ).any { voiceStatus.contains(it, ignoreCase = true) }
                        val enrollmentActive = started && !canRetry && !voiceEnrolled
                        ActionButton(
                            if (enrollmentActive) "التسجيل جارٍ…" else if (canRetry) "إعادة محاولة التسجيل" else "بدء تسجيل البصمة",
                            { started = true; onStartVoiceEnrollment() },
                            enabled = !enrollmentActive
                        )
                        TextButton(onClick = { onSkipVoice(); stage = 3 }) { Text("المتابعة دون بصمة صوتية", color = MutedText) }
                        Text("السقوط وSOS اليدوي يعملان بصورة مستقلة عن البصمة.", color = Warn, fontSize = 10.sp, textAlign = TextAlign.Center)
                    }
                    else -> Panel("أنت جاهز", "تم تجهيز ملفك الشخصي. يمكنك الآن الدخول إلى لوحة الحماية.") {
                        Text("✓", color = Good, fontSize = 48.sp, fontWeight = FontWeight.Black)
                        Text("إعداد MIMO Guardian اكتمل", color = WhiteText, fontWeight = FontWeight.Bold)
                        ActionButton("الدخول إلى MIMO Guardian", onFinish)
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            if (stage >= 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    repeat(4) { i -> Box(Modifier.width(if (i == stage) 25.dp else 7.dp).height(5.dp).clip(CircleShape).background(if (i <= stage) Glow else Color(0xFFDCE8E2))) }
                }
                Spacer(Modifier.height(8.dp))
                Text(if (stage == 3) "اكتمل الإعداد" else "الخطوة ${stage + 1} من 4", color = MutedText, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun Panel(title: String, subtitle: String, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF8FBF9)))).padding(21.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, color = WhiteText, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        Text(subtitle, color = MutedText, fontSize = 11.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
        body()
    }
}
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = OutlinedTextFieldDefaults.colors(focusedTextColor = WhiteText, unfocusedTextColor = WhiteText, focusedBorderColor = Glow, unfocusedBorderColor = Color(0xFFD5E2DC), cursorColor = Glow, focusedLabelColor = Glow, unfocusedLabelColor = MutedText))
}
@Composable
private fun ReadyRow(label: String, ready: Boolean) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFF3F7F4)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = WhiteText, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(if (ready) "جاهز ✓" else "يحتاج إعداد", color = if (ready) Good else Warn, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
@Composable
private fun ActionButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(51.dp), shape = RoundedCornerShape(15.dp), colors = ButtonDefaults.buttonColors(containerColor = Glow, contentColor = Bg, disabledContainerColor = Color(0xFF263746), disabledContentColor = MutedText)) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    }
}
