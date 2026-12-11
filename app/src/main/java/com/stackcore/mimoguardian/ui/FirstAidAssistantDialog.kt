package com.stackcore.mimoguardian.ui

import android.Manifest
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import java.util.Locale

private const val MIMO_MEDIC_AGENT_ID = "agent_5601kfrvwrrxfxgafkezx421fe01"

@Composable
fun FirstAidAssistantDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var webError by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
    }

    DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val languageResult = engine.setLanguage(Locale("ar", "EG"))
                ttsReady = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                    languageResult != TextToSpeech.LANG_NOT_SUPPORTED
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
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("MIMO AI Medic", style = MaterialTheme.typography.titleLarge)
                        Text("المسعف الذكي — محادثة صوتية وإرشاد إسعافي", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("إغلاق") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "ابدأ التحدث مع المسعف الآلي. يحتاج الاتصال بالإنترنت لتشغيل المحادثة الذكية؛ الإرشادات المحلية تظل متاحة عند انقطاعه.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (micGranted) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(330.dp),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.allowContentAccess = false
                                settings.allowFileAccess = false
                                webViewClient = object : WebViewClient() {
                                    override fun onReceivedError(
                                        view: WebView,
                                        request: android.webkit.WebResourceRequest,
                                        error: android.webkit.WebResourceError
                                    ) {
                                        if (request.isForMainFrame) webError = true
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onPermissionRequest(request: PermissionRequest) {
                                        val allowed = request.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }.toTypedArray()
                                        if (allowed.isNotEmpty() && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                            post { request.grant(allowed) }
                                        } else {
                                            post { request.deny() }
                                        }
                                    }
                                }
                                val html = """
                                    <!doctype html><html lang="ar" dir="rtl"><head>
                                    <meta name="viewport" content="width=device-width,initial-scale=1">
                                    <script src="https://unpkg.com/@elevenlabs/convai-widget-embed" async type="text/javascript"></script>
                                    <style>
                                      html,body{margin:0;padding:0;background:#f7faf8;color:#173b35;font-family:Arial,sans-serif}
                                      .wrap{padding:8px;border-radius:16px;background:#eef6f1;min-height:290px}
                                      elevenlabs-convai{display:block;width:100%;min-height:280px}
                                      .hint{font-size:13px;line-height:1.7;margin:8px 4px;color:#45645a}
                                    </style></head><body><div class="wrap">
                                    <div class="hint">اضغط زر المحادثة واسمح باستخدام الميكروفون، ثم تحدث بوضوح مع المسعف الذكي.</div>
                                    <elevenlabs-convai agent-id="$MIMO_MEDIC_AGENT_ID"></elevenlabs-convai>
                                    </div></body></html>
                                """.trimIndent()
                                loadDataWithBaseURL("https://mimo-guardian.local/", html, "text/html", "UTF-8", null)
                            }
                        },
                        update = { }
                    )
                } else {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("للتحدث مع المسعف الذكي، اسمح باستخدام الميكروفون.")
                            Button(onClick = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }) {
                                Text("السماح بالميكروفون")
                            }
                        }
                    }
                }
                if (webError) {
                    Text("تعذر تحميل المحادثة الآن. يمكنك استخدام الإرشادات المحلية أدناه.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                OfflineFirstAid(tts = tts, ttsReady = ttsReady)
                Spacer(Modifier.height(6.dp))
                Text(
                    "إرشادات عامة وليست تشخيصًا طبيًا. لا تنتظر رد المساعد عند وجود خطر فوري؛ اطلب الإسعاف المحلي.",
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
        "إذا كان يتنفس لكنه فاقد الوعي، راقب التنفس باستمرار ولا تعطِه طعامًا أو شرابًا.",
        "ابقَ مع المصاب، وشارك موقعك مع خدمات الطوارئ وشخص موثوق."
    )
    Column(
        Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("إرشادات إسعاف أولي دون إنترنت", style = MaterialTheme.typography.titleMedium)
        steps.forEachIndexed { index, step ->
            ElevatedCard {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
