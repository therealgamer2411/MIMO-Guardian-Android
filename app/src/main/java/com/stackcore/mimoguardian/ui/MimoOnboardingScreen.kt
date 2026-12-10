package com.stackcore.mimoguardian.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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

private val Bg = Color(0xFF050B18)
private val PanelBg = Color(0xFF0B172B)
private val PanelRaised = Color(0xFF10213B)
private val Accent = Color(0xFF45C8F5)
private val AccentBlue = Color(0xFF3478F6)
private val MainText = Color(0xFFF2F7FF)
private val MutedText = Color(0xFF91A4BF)
private val Good = Color(0xFF4ED6A0)
private val Warn = Color(0xFFFFC66D)
private val Hairline = Color(0xFF1D3452)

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
    val pulse = rememberInfiniteTransition(label = "guardian-glow").animateFloat(
        .18f, .42f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "glow"
    ).value

    LaunchedEffect(Unit) { delay(350); stage = initialStage.coerceIn(0, 3) }
    LaunchedEffect(stage, permissionsReady, bluetoothReady, locationReady, voiceEnrolled) {
        if (stage == 1 && permissionsReady && bluetoothReady && locationReady) stage = if (voiceEnrolled) 3 else 2
        if (stage == 2 && voiceEnrolled) stage = 3
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Box(
            Modifier.size(320.dp).offset(x = 110.dp, y = (-130).dp).alpha(pulse)
                .clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFF155A91), Color.Transparent)))
        )
        Box(
            Modifier.size(260.dp).align(Alignment.BottomStart).offset(x = (-130).dp, y = 80.dp)
                .alpha(pulse * .7f).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFF123E7B), Color.Transparent)))
        )

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BrandMark()
            Spacer(Modifier.height(15.dp))
            Text("MIMO GUARDIAN", color = MainText, fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            Text("حماية ذكية. استجابة أسرع.", color = MutedText, fontSize = 12.sp, letterSpacing = .2.sp)
            Spacer(Modifier.height(27.dp))
            SetupProgress(stage)
            Spacer(Modifier.height(17.dp))

            AnimatedContent(stage, label = "setup-stage") { current ->
                when (current) {
                    -1 -> SetupPanel("تهيئة الحماية", "نجهّز بيئة الأمان على هاتفك.") {
                        CircularProgressIndicator(color = Accent, modifier = Modifier.size(30.dp), strokeWidth = 2.dp)
                    }
                    0 -> SetupPanel("أهلًا بك", "أنشئ ملف الطوارئ الذي سيُرفق ببلاغات الاستغاثة.") {
                        DarkField(name, { name = it; error = "" }, "الاسم الكامل")
                        DarkField(email, { email = it; error = "" }, "البريد الإلكتروني")
                        if (error.isNotBlank()) Text(error, color = Color(0xFFFF7889), fontSize = 11.sp)
                        PrimaryAction("حفظ ومتابعة", onClick = {
                            if (name.trim().length < 2 || !android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()) {
                                error = "أدخل اسمًا وبريدًا إلكترونيًا صحيحًا."
                            } else {
                                onSaveProfile(name.trim(), email.trim())
                                stage = 1
                            }
                        })
                        TextButton(onClick = { stage = 1 }) { Text("المتابعة لاحقًا", color = MutedText) }
                        Text("تُحفظ بياناتك على الهاتف بصورة مشفّرة.", color = MutedText, fontSize = 10.sp)
                    }
                    1 -> SetupPanel("تجهيز الهاتف", "تحتاج بعض وظائف الحماية إلى الاتصال بالأجهزة القريبة وخدمات الموقع.") {
                        ReadyRow("صلاحيات الأجهزة القريبة", permissionsReady)
                        ReadyRow("Bluetooth", bluetoothReady)
                        ReadyRow("خدمات الموقع وGPS", locationReady)
                        PrimaryAction(if (permissionsReady && bluetoothReady && locationReady) "تم التجهيز" else "تجهيز الاتصال والموقع", onPrepareDevices)
                        TextButton(onClick = { stage = 2 }) { Text("المتابعة دون بعض الصلاحيات", color = MutedText) }
                        Text("سيطلب Android موافقتك قبل استخدام أي صلاحية. يمكنك ضبطها لاحقًا من إعدادات الهاتف.", color = MutedText, fontSize = 10.sp, textAlign = TextAlign.Center, lineHeight = 17.sp)
                    }
                    2 -> SetupPanel("تسجيل بصمة الصوت", "سجّل صوتك بحرية مثل مسجل الهاتف، ثم اضغط إيقاف التسجيل. بعد حفظ المقطع كاملًا سنحلله لاستخراج بصمتك.") {
                        VoiceRecorderVisual(listening = voiceListening, processing = started && !voiceListening && !voiceEnrolled && !voiceStatus.contains("تعذر") && !voiceStatus.contains("فشل"))
                        Text(
                            when {
                                voiceEnrolled -> "تم حفظ بصمتك بنجاح."
                                voiceListening -> "التسجيل جارٍ — تحدث بحرية، وعندما تنتهي اضغط إيقاف التسجيل."
                                started && voiceStatus.contains("جارٍ تحليل") -> "انتهى التسجيل — تحليل البصمة في الخلفية."
                                started -> "اضغط بدء التسجيل، تحدث بحرية، ثم اضغط إيقاف التسجيل وتحليل البصمة."
                                else -> "لن يبدأ الميكروفون إلا بعد ضغطك على زر التسجيل."
                            },
                            color = MainText, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                        )
                        StatusPanel(voiceStatus.ifBlank { "سيُحفظ قالب البصمة مشفرًا على هذا الهاتف." }, voiceListening)
                        val canRetry = listOf("تعذر", "فشل", "خطأ", "لم يتمكن", "لم تكن").any { voiceStatus.contains(it, ignoreCase = true) }
                        val processing = started && !voiceListening && !canRetry && !voiceEnrolled
                        PrimaryAction(
                            when {
                                voiceEnrolled -> "تم تسجيل البصمة"
                                voiceListening -> "إيقاف التسجيل وتحليل البصمة"
                                processing -> "جارٍ تجهيز التسجيل أو تحليله…"
                                canRetry -> "إعادة التسجيل"
                                else -> "بدء التسجيل"
                            },
                            onClick = {
                                if (!voiceListening) started = true
                                onStartVoiceEnrollment()
                            },
                            enabled = voiceListening || (!processing && !voiceEnrolled)
                        )
                        TextButton(onClick = { onSkipVoice(); stage = 3 }) { Text("المتابعة دون بصمة صوتية", color = MutedText) }
                        Text("كشف السقوط وSOS اليدوي مستقلان عن بصمة الصوت.", color = Warn, fontSize = 10.sp, textAlign = TextAlign.Center)
                    }
                    else -> SetupPanel("أنت جاهز", "تم إعداد ملفك الشخصي. يمكنك الآن فتح مركز الحماية.") {
                        Box(Modifier.size(62.dp).clip(CircleShape).background(Color(0xFF123D3A)), contentAlignment = Alignment.Center) {
                            Text("✓", color = Good, fontSize = 34.sp, fontWeight = FontWeight.Black)
                        }
                        Text("اكتمل الإعداد الأساسي", color = MainText, fontWeight = FontWeight.Bold)
                        PrimaryAction("الدخول إلى مركز الحماية", onFinish)
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("MIMO GUARDIAN  •  PERSONAL SAFETY", color = Color(0xFF526984), fontSize = 9.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun BrandMark() {
    Box(
        Modifier.size(74.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF153A66), Color(0xFF0A1A31))))
            .border(1.dp, Color(0xFF2A5B85), RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text("M", color = Accent, fontSize = 39.sp, fontWeight = FontWeight.Black, letterSpacing = (-3).sp)
        Box(Modifier.align(Alignment.BottomEnd).padding(13.dp).size(7.dp).clip(CircleShape).background(Good))
    }
}

@Composable
private fun SetupProgress(stage: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(4) { index ->
                Box(
                    Modifier.width(if (index == stage) 34.dp else 20.dp).height(4.dp)
                        .clip(CircleShape).background(if (index <= stage) Accent else Color(0xFF1B2B43))
                )
            }
        }
        Text(if (stage < 0) "جارٍ التحضير" else if (stage == 3) "اكتمل الإعداد" else "الخطوة ${stage + 1} من 4", color = MutedText, fontSize = 10.sp)
    }
}

@Composable
private fun SetupPanel(title: String, subtitle: String, body: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF10223C), PanelBg)))
            .border(1.dp, Hairline, RoundedCornerShape(28.dp)).padding(21.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(title, color = MainText, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        Text(subtitle, color = MutedText, fontSize = 11.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
        body()
    }
}

@Composable
private fun VoiceRecorderVisual(listening: Boolean, processing: Boolean) {
    val transition = rememberInfiniteTransition(label = "voice-wave")
    val scale = transition.animateFloat(.88f, 1.08f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "wave").value
    Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(112.dp).alpha(if (listening) .18f * scale else .08f).clip(CircleShape).background(Accent))
        Box(Modifier.size(86.dp).clip(CircleShape).background(Color(0xFF142D4B)).border(1.dp, if (listening) Accent else Hairline, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (processing) "···" else "♫", color = if (listening) Accent else MutedText, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        }
    }
    if (processing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = Accent, trackColor = Color(0xFF1B2B43))
}

@Composable
private fun StatusPanel(message: String, listening: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(PanelRaised).border(1.dp, Hairline, RoundedCornerShape(15.dp)).padding(13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (listening) Good else AccentBlue))
        Text(message, color = MutedText, fontSize = 10.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
    }
}

@Composable
private fun DarkField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = MainText, unfocusedTextColor = MainText,
            focusedContainerColor = Color(0xFF0A1629), unfocusedContainerColor = Color(0xFF0A1629),
            focusedBorderColor = Accent, unfocusedBorderColor = Hairline,
            cursorColor = Accent, focusedLabelColor = Accent, unfocusedLabelColor = MutedText
        )
    )
}

@Composable
private fun ReadyRow(label: String, ready: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(PanelRaised)
            .border(1.dp, Hairline, RoundedCornerShape(13.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = MainText, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(if (ready) "جاهز ✓" else "يحتاج إعداد", color = if (ready) Good else Warn, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PrimaryAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AccentBlue, contentColor = Color.White,
            disabledContainerColor = Color(0xFF1C304B), disabledContentColor = MutedText
        )
    ) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
}
