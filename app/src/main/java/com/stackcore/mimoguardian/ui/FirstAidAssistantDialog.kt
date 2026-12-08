package com.stackcore.mimoguardian.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

private const val MEDIC_AGENT_ID = "agent_5601kfrvwrrxfxgafkezx421fe01"

@Composable
fun FirstAidAssistantDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var online by remember { mutableStateOf(hasInternet(context)) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }

    DisposableEffect(context) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) engineLocaleSafe(tts, Locale("ar"))
        }
        tts = engine
        onDispose { engine.stop(); engine.shutdown(); tts = null }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.94f), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("MIMO AI Medic", style = MaterialTheme.typography.titleLarge)
                        Text(if (online) "المساعد الصوتي السحابي متاح عند الاتصال" else "وضع الإسعافات الأولية دون إنترنت", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("إغلاق") }
                }
                Spacer(Modifier.height(8.dp))
                if (online) {
                    if (!micGranted) {
                        Text("للتحدث مع المساعد الصوتي، اسمح باستخدام الميكروفون. يمكنك الاستمرار في قراءة الإرشادات دون ذلك.")
                        Button(onClick = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }, modifier = Modifier.fillMaxWidth()) { Text("السماح بالميكروفون") }
                    }
                    AndroidView(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                webViewClient = WebViewClient()
                                webChromeClient = object : WebChromeClient() {
                                    override fun onPermissionRequest(request: PermissionRequest) {
                                        val audioOnly = request.resources.all { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                                        if (audioOnly && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) request.grant(request.resources)
                                        else request.deny()
                                    }
                                }
                                val html = """
                                    <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
                                    <style>body{font-family:Arial;background:#f3f5f8;color:#17243a;margin:0;padding:8px} elevenlabs-convai{display:block;width:100%;min-height:520px}</style>
                                    <script src="https://unpkg.com/@elevenlabs/convai-widget-embed" async type="text/javascript"></script></head>
                                    <body><h3>المساعد الطبي الصوتي</h3>
                                    <p>اضغط على زر المحادثة واذكر ما حدث. لا تؤخر إرسال الاستغاثة من أجل المحادثة.</p>
                                    <elevenlabs-convai agent-id="$MEDIC_AGENT_ID"></elevenlabs-convai>
                                    </body></html>
                                """.trimIndent()
                                loadDataWithBaseURL("https://mimo-guardian.vercel.app/", html, "text/html", "UTF-8", null)
                            }
                        },
                        update = { }
                    )
                } else {
                    OfflineFirstAid(tts)
                }
                Text("إرشادات عامة وليست تشخيصًا طبيًا. أرسل SOS واطلب الإسعاف المحلي فورًا؛ لا تنتظر رد المساعد.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun OfflineFirstAid(tts: TextToSpeech?) {
    val steps = listOf(
        "تأكد أولًا من أن المكان آمن لك وللمصاب، ولا تعرض نفسك للخطر.",
        "إذا كان المصاب لا يستجيب أو لا يتنفس بصورة طبيعية، اطلب الإسعاف فورًا وابدأ الإنعاش القلبي الرئوي إذا كنت مدربًا أو اتبع تعليمات موظف الطوارئ.",
        "في حالة النزيف الشديد، اضغط مباشرة وباستمرار على موضع النزيف بقطعة قماش نظيفة. لا تنزع جسمًا مغروسًا في الجرح.",
        "لا تحرك المصاب عند الاشتباه بإصابة في الرأس أو الرقبة أو الظهر، إلا إذا كان المكان غير آمن.",
        "إذا كان المصاب يتنفس لكنه فاقد الوعي، راقب التنفس باستمرار ولا تعطِه طعامًا أو شرابًا.",
        "ابقَ مع المصاب، وشارك موقعك مع خدمات الطوارئ وشخص موثوق."
    )
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("إرشادات محلية تعمل دون إنترنت", style = MaterialTheme.typography.titleMedium)
        steps.forEachIndexed { index, step ->
            ElevatedCard {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("الخطوة ${index + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(step)
                    TextButton(onClick = { tts?.speak(step, TextToSpeech.QUEUE_FLUSH, null, "aid-$index") }) { Text("استمع للإرشاد") }
                }
            }
        }
    }
}

private fun hasInternet(context: Context): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
    val network = manager.activeNetwork ?: return false
    val caps = manager.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private fun engineLocaleSafe(engine: TextToSpeech?, locale: Locale) {
    engine?.language = locale
}
