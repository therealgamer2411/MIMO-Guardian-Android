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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val Page = Color(0xFFF4F8F4)
private val Forest = Color(0xFF174638)
private val Green = Color(0xFF24836A)
private val Mint = Color(0xFFE4F2EA)
private val TextMain = Color(0xFF193B31)
private val TextSoft = Color(0xFF74857C)
private val Gold = Color(0xFFD9B36C)
private val Good = Color(0xFF248B68)
private val Warn = Color(0xFFB77B36)

@Composable
fun MimoOnboardingScreen(
    initialStage: Int, savedName: String, savedEmail: String,
    permissionsReady: Boolean, bluetoothReady: Boolean, locationReady: Boolean,
    voiceEnrolled: Boolean, voiceStatus: String,
    onSaveProfile: (String, String) -> Unit, onPrepareDevices: () -> Unit,
    onStartVoiceEnrollment: () -> Unit, onSkipVoice: () -> Unit, onFinish: () -> Unit
) {
    var stage by remember { mutableIntStateOf(-1) }
    var name by remember { mutableStateOf(savedName) }
    var email by remember { mutableStateOf(savedEmail) }
    var error by remember { mutableStateOf("") }
    val pulse = rememberInfiniteTransition(label = "mimo-brand").animateFloat(
        .96f, 1.04f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse"
    ).value
    LaunchedEffect(Unit) { delay(500); stage = initialStage.coerceIn(0, 3) }
    LaunchedEffect(stage, permissionsReady, bluetoothReady, locationReady, voiceEnrolled) {
        if (stage == 1 && permissionsReady && bluetoothReady && locationReady) stage = 2
        if (stage == 2 && voiceEnrolled) stage = 3
    }
    Box(Modifier.fillMaxSize().background(Page)) {
        Box(Modifier.size(280.dp).offset(x = 170.dp, y = (-125).dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFFDCEDE2), Color.Transparent))))
        Box(Modifier.size(220.dp).align(Alignment.BottomStart).offset(x = (-105).dp, y = 90.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFFE9E4D4), Color.Transparent))))
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 23.dp, vertical = 25.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size((88 * pulse).dp).clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF1A5B47), Color(0xFF2D9073)))),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(66.dp).clip(RoundedCornerShape(22.dp)).background(Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) {
                    Text("M", color = Color(0xFFF4D99F), fontSize = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-3).sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("mimo", color = Forest, fontSize = 31.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp)
            Text("حماية شخصية أكثر ذكاءً", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp)
            Spacer(Modifier.height(26.dp))
            AnimatedContent(targetState = stage, label = "setup-content") { s ->
                when (s) {
                    -1 -> SetupPanel("نجهّز عالمك الآمن", "لحظات ونكون جاهزين للبدء.") {
                        CircularProgressIndicator(color = Green, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    }
                    0 -> SetupPanel("أهلًا بك", "أنشئ ملفك الشخصي ليتم إرفاق بياناتك الأساسية ببلاغات الطوارئ.") {
                        SetupField(name, { name = it; error = "" }, "الاسم الكامل")
                        SetupField(email, { email = it; error = "" }, "البريد الإلكتروني")
                        if (error.isNotBlank()) Text(error, color = Color(0xFFB94E4E), fontSize = 11.sp)
                        PrimaryAction("حفظ ومتابعة", onClick = {
                            if (name.trim().length < 2 || !android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()) error = "أدخل اسمًا وبريدًا إلكترونيًا صحيحًا."
                            else { onSaveProfile(name.trim(), email.trim()); stage = 1 }
                        })
                        TextButton(onClick = { stage = 1 }) { Text("إكمال الملف لاحقًا", color = TextSoft) }
                        Text("تُحفظ بياناتك على الهاتف.", color = TextSoft, fontSize = 10.sp)
                    }
                    1 -> SetupPanel("تجهيز الهاتف", "نحتاج إلى بعض إعدادات الجهاز لتعمل الحماية والاتصالات القريبة بصورة صحيحة.") {
                        SetupReadyRow("صلاحيات الأجهزة القريبة", permissionsReady)
                        SetupReadyRow("البلوتوث", bluetoothReady)
                        SetupReadyRow("خدمات الموقع", locationReady)
                        PrimaryAction(if (permissionsReady && bluetoothReady && locationReady) "تم تجهيز الهاتف" else "تجهيز الإعدادات", onPrepareDevices)
                        TextButton(onClick = { stage = 2 }) { Text("المتابعة الآن وإكمالها لاحقًا", color = TextSoft) }
                        Text("يمكنك تغيير الصلاحيات لاحقًا من إعدادات الهاتف. قد تتأثر بعض وظائف الاتصال والموقع عند عدم تفعيلها.", color = TextSoft, fontSize = 10.sp, textAlign = TextAlign.Center, lineHeight = 16.sp)
                    }
                    2 -> SetupPanel("الاستغاثة الصوتية", "يستخدم mimo محرك Moonshine لفهم عبارات الاستغاثة العربية محليًا على الهاتف.") {
                        Box(Modifier.size(66.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) {
                            Text("♫", color = Green, fontSize = 33.sp, fontWeight = FontWeight.Bold)
                        }
                        Text("يمكنك تفعيل الاستماع من لوحة الحماية بعد منح إذن الميكروفون.", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 19.sp)
                        Text("الاستغاثة اليدوية واكتشاف السقوط يعملان بصورة مستقلة.", color = Warn, fontSize = 10.sp, textAlign = TextAlign.Center)
                        PrimaryAction("متابعة", { stage = 3 })
                    }
                    else -> SetupPanel("أنت جاهز", "اكتمل الإعداد الأساسي. يمكنك الآن الدخول إلى لوحة الحماية.") {
                        Box(Modifier.size(66.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) {
                            Text("✓", color = Good, fontSize = 37.sp, fontWeight = FontWeight.Black)
                        }
                        Text("كل شيء أصبح جاهزًا للبدء", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        PrimaryAction("الدخول إلى mimo", onFinish)
                    }
                }
            }
            Spacer(Modifier.height(21.dp))
            if (stage >= 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    repeat(4) { i ->
                        Box(Modifier.width(if (i == stage) 25.dp else 7.dp).height(5.dp).clip(CircleShape).background(if (i <= stage) Green else Color(0xFFDCE6DE)))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(if (stage == 3) "اكتمل الإعداد" else "الخطوة ${stage + 1} من 4", color = TextSoft, fontSize = 10.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text("أمانك أولويتنا", color = Color(0xFF9BA9A0), fontSize = 10.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun SetupPanel(title: String, subtitle: String, body: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(27.dp))
            .background(Color.White).padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Text(title, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
        Text(subtitle, color = TextSoft, fontSize = 11.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(1.dp))
        body()
    }
}

@Composable
private fun SetupField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = true, shape = RoundedCornerShape(15.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = TextMain, unfocusedTextColor = TextMain,
            focusedBorderColor = Green, unfocusedBorderColor = Color(0xFFDCE6DF),
            cursorColor = Green, focusedLabelColor = Green, unfocusedLabelColor = TextSoft
        )
    )
}

@Composable
private fun SetupReadyRow(label: String, ready: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
            .background(Color(0xFFF5F8F5)).padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = TextMain, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(if (ready) "جاهز ✓" else "يحتاج إعداد", color = if (ready) Good else Warn, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PrimaryAction(label: String, onClick: () -> Unit) {
    Button(
        onClick, modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Forest, contentColor = Color.White)
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    }
}
