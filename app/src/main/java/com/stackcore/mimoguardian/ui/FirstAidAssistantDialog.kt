package com.stackcore.mimoguardian.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

@Composable
fun FirstAidAssistantDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = engineLanguage(engine = tts)
                ttsReady = result
            }
        }
        tts = engine
        onDispose {
            engine.stop()
            engine.shutdown()
            tts = null
            ttsReady = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(Modifier.fillMaxSize().padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("MIMO AI Medic", style = MaterialTheme.typography.titleLarge)
                        Text("مساعد إسعافات أولية محلي — يعمل دون إنترنت", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("إغلاق") }
                }
                Spacer(Modifier.height(12.dp))
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
                    Text(
                        "تم إلغاء المتحدث السحابي والميكروفون. لا يحتاج هذا المساعد إلى اتصال إنترنت أو صلاحية تسجيل الصوت.",
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.height(12.dp))
                OfflineFirstAid(tts = tts, ttsReady = ttsReady)
                Spacer(Modifier.height(8.dp))
                Text(
                    "إرشادات عامة وليست تشخيصًا طبيًا. أرسل SOS واطلب الإسعاف المحلي فورًا؛ لا تنتظر رد المساعد.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun OfflineFirstAid(tts: TextToSpeech?, ttsReady: Boolean) {
    val steps = listOf(
        "تأكد أولًا من أن المكان آمن لك وللمصاب، ولا تعرض نفسك للخطر.",
        "إذا كان المصاب لا يستجيب أو لا يتنفس بصورة طبيعية، اطلب الإسعاف فورًا وابدأ الإنعاش القلبي الرئوي إذا كنت مدربًا أو اتبع تعليمات موظف الطوارئ.",
        "في حالة النزيف الشديد، اضغط مباشرة وباستمرار على موضع النزيف بقطعة قماش نظيفة. لا تنزع جسمًا مغروسًا في الجرح.",
        "لا تحرك المصاب عند الاشتباه بإصابة في الرأس أو الرقبة أو الظهر، إلا إذا كان المكان غير آمن.",
        "إذا كان المصاب يتنفس لكنه فاقد الوعي، راقب التنفس باستمرار ولا تعطِه طعامًا أو شرابًا.",
        "ابقَ مع المصاب، وشارك موقعك مع خدمات الطوارئ وشخص موثوق."
    )
    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("إرشادات محلية تعمل دون إنترنت", style = MaterialTheme.typography.titleMedium)
        steps.forEachIndexed { index, step ->
            ElevatedCard {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("الخطوة ${index + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(step)
                    TextButton(
                        enabled = ttsReady && tts != null,
                        onClick = { tts?.speak(step, TextToSpeech.QUEUE_FLUSH, null, "aid-$index") }
                    ) { Text(if (ttsReady) "استمع للإرشاد" else "تهيئة الصوت المحلي…") }
                }
            }
        }
    }
}

private fun engineLanguage(engine: TextToSpeech?): Boolean {
    if (engine == null) return false
    val result = engine.setLanguage(Locale("ar", "EG"))
    return result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
}
