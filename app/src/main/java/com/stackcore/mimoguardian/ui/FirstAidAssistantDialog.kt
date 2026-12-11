package com.stackcore.mimoguardian.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.UtteranceProgressListener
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import ai.moonshine.voice.JNI
import ai.moonshine.voice.MicTranscriber
import ai.moonshine.voice.TranscriptLine
import com.stackcore.mimoguardian.mesh.GuardianMeshService
import com.stackcore.mimoguardian.voice.VoiceModelInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private data class MedicQuestion(val prompt: String, val key: String)

private val MEDIC_QUESTIONS = listOf(
    MedicQuestion("أنا ميمو، مساعدك الإسعافي المحلي. هل تسمعني وهل أنت واعٍ؟ قل نعم أو لا.", "وعي واستجابة"),
    MedicQuestion("هل تتنفس بشكل طبيعي الآن؟ قل نعم أو لا.", "التنفس"),
    MedicQuestion("هل يوجد نزيف شديد أو دم لا يتوقف؟ قل نعم أو لا.", "نزيف شديد"),
    MedicQuestion("هل تشعر بألم شديد في الصدر أو الرأس أو الرقبة أو الظهر؟", "ألم شديد"),
    MedicQuestion("هل تستطيع تحريك يديك وقدميك بشكل طبيعي؟", "القدرة على الحركة"),
    MedicQuestion("هل توجد إصابة أو مشكلة أخرى تريد إخباري بها؟ يمكنك وصفها بكلمات بسيطة.", "أعراض أخرى")
)

@Composable
fun FirstAidAssistantDialog(
    onDismiss: () -> Unit,
    onAssessmentReady: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var engineStatus by remember { mutableStateOf("تهيئة المساعد الإسعافي المحلي...") }
    var currentQuestion by remember { mutableIntStateOf(0) }
    var currentPrompt by remember { mutableStateOf(MEDIC_QUESTIONS.first().prompt) }
    var listening by remember { mutableStateOf(false) }
    var lastTranscript by remember { mutableStateOf("") }
    var completed by remember { mutableStateOf(false) }
    var answers by remember { mutableStateOf<Map<String, String>>(linkedMapOf()) }
    val listeningGate = remember { AtomicBoolean(false) }
    var transcriber by remember { mutableStateOf<MicTranscriber?>(null) }
    var assessmentSent by remember { mutableStateOf(false) }

    fun buildAssessment(): String = buildString {
        append("MIMO LOCAL PATIENT INTERVIEW (Moonshine Arabic on-device speech recognition). ")
        answers.forEach { (question, answer) -> append("$question: $answer. ") }
    }.take(1800)

    fun speakLocal(text: String, startListeningAfter: Boolean = true) {
        listeningGate.set(false)
        listening = false
        val engine = tts
        if (engine == null || !ttsReady) {
            engineStatus = "الصوت المحلي غير جاهز؛ اقرأ السؤال واضغط زر الاستماع."
            return
        }
        val utteranceId = "mimo-medic-${System.nanoTime()}"
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (startListeningAfter) engineStatus = "جارٍ نطق السؤال بصوت محلي...";
    }

    fun handleAnswer(raw: String) {
        val text = raw.trim().take(240)
        if (text.isBlank() || completed) return
        lastTranscript = text
        val question = MEDIC_QUESTIONS.getOrNull(currentQuestion) ?: return
        answers = answers.toMutableMap().also { it[question.key] = text }
        val normalized = text.lowercase(Locale.ROOT)
            .replace("أ", "ا").replace("إ", "ا").replace("آ", "ا")
            .replace(Regex("[\\p{Punct}؟،.!]+"), " ")
        val negative = listOf("لا", "لأ", "مش", "مو", "مفيش", "مافيش", "غير قادر", "مش قادر", "مش طبيعي")
            .any { normalized.contains(it) }
        val positive = listOf("نعم", "ايوه", "أيوه", "اه", "تمام", "طبيعي", "اقدر", "قادر")
            .any { normalized.contains(it) }
        val response = when (question.key) {
            "التنفس" -> if (negative) "إذا كان التنفس غير طبيعي أو متوقف، اطلب الإسعاف فورًا. إذا كنت بجانب المصاب، ابدأ الإنعاش إذا كنت مدربًا واتبع تعليمات الطوارئ." else "حافظ على هدوئك وابقَ في وضع مريح، وسنستكمل التقييم."
            "نزيف شديد" -> if (positive && !negative) "اضغط بقوة وباستمرار على مكان النزيف بقطعة قماش نظيفة. لا ترفع الضغط كل لحظة ولا تنزع أي جسم مغروس." else "راقب أي نزيف جديد ولا تحرك المصاب دون ضرورة."
            "ألم شديد" -> if (positive && !negative) "لا تحاول الحركة أو الوقوف. خصوصًا مع ألم الرأس أو الرقبة أو الظهر، انتظر المساعدة." else "حسنًا، سنكمل التقييم."
            "القدرة على الحركة" -> if (negative) "لا تحاول الوقوف أو إجبار الأطراف على الحركة. أخبر المسعفين بمكان الضعف أو الألم." else "حسنًا، ابقَ في مكان آمن."
            "وعي واستجابة" -> if (negative) "إذا لم تكن قادرًا على الرد، لا تحاول الكلام. البلاغ مستمر. إذا كان هناك شخص بجوارك فليطلب الإسعاف فورًا." else "أنا معك. سأطرح عليك أسئلة قصيرة لأفهم حالتك."
            else -> "شكرًا، سجلت إجابتك."
        }
        val next = currentQuestion + 1
        if (next < MEDIC_QUESTIONS.size) {
            currentQuestion = next
            currentPrompt = MEDIC_QUESTIONS[next].prompt
            speakLocal("$response السؤال التالي: ${currentPrompt}")
        } else {
            completed = true
            listeningGate.set(false)
            listening = false
            val summary = buildAssessment()
            if (!assessmentSent) {
                assessmentSent = true
                onAssessmentReady(summary)
            }
            engineStatus = "اكتمل التقييم المحلي وحُفظ ملخص الإجابات ضمن بيانات البلاغ."
            speakLocal("$response انتهت الأسئلة. تم تسجيل إجاباتك وإضافتها إلى ملخص البلاغ.", startListeningAfter = false)
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        if (!granted) engineStatus = "لم تسمح باستخدام الميكروفون؛ يمكنك قراءة الإرشادات والإجابة يدويًا."
    }

    DisposableEffect(context) {
        // Pause background distress listening while the medic owns the microphone.
        ContextCompat.startForegroundService(
            context,
            Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_PAUSE_VOICE_FOR_MEDIC)
        )
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = engine.setLanguage(Locale("ar", "EG"))
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.startsWith("mimo-medic-") == true) {
                    mainHandler.postDelayed({
                        if (!completed && transcriber != null) {
                            listeningGate.set(true)
                            listening = true
                            engineStatus = "أستمع لإجابتك... تحدث الآن."
                        }
                    }, 350L)
                }
            }
            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    engineStatus = "تعذر تشغيل الصوت المحلي؛ يمكنك قراءة السؤال والضغط على زر الاستماع."
                }
            }
        })
        tts = engine
        onDispose {
            listeningGate.set(false)
            runCatching { transcriber?.stop(); transcriber?.close() }
            transcriber = null
            engine.stop()
            engine.shutdown()
            tts = null
            ContextCompat.startForegroundService(
                context,
                Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_RESUME_VOICE_AFTER_MEDIC)
            )
        }
    }

    LaunchedEffect(micGranted) {
        if (!micGranted || transcriber != null) return@LaunchedEffect
        engineStatus = "أجهز نموذج Moonshine العربي الموجود داخل التطبيق..."
        try {
            val models = VoiceModelInstaller(context).ensureInstalled { message ->
                mainHandler.post { engineStatus = message }
            }
            val speech = withContext(Dispatchers.IO) {
                MicTranscriber(context)
                    .language("ar")
                    .modelArch(JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING)
                    .modelsFrom(java.io.File(models.moonshineModelRootPath))
                    .onText { text ->
                        if (listeningGate.get() && !text.isNullOrBlank()) {
                            mainHandler.post { lastTranscript = text.take(240) }
                        }
                    }
                    .onLine { line: TranscriptLine ->
                        if (listeningGate.compareAndSet(true, false)) {
                            mainHandler.post {
                                listening = false
                                handleAnswer(line.text ?: "")
                            }
                        }
                    }
                    .onError { error ->
                        mainHandler.post {
                            listeningGate.set(false)
                            listening = false
                            engineStatus = "تعذر الاستماع محليًا: ${error.message ?: "خطأ غير معروف"}"
                        }
                    }
                    .also { it.load() }
            }
            transcriber = speech
            speech.start()
            engineStatus = "المساعد المحلي جاهز. سأطرح عليك أسئلة قصيرة عن حالتك."
            speakLocal(currentPrompt)
        } catch (error: Exception) {
            engineStatus = "تعذر تهيئة Moonshine المحلي: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("MIMO AI Medic", style = MaterialTheme.typography.titleLarge)
                        Text("المسعف المحلي — يعمل على الهاتف دون إنترنت", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("إغلاق") }
                }
                Spacer(Modifier.height(8.dp))
                Text(engineStatus, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (completed) "اكتمل التقييم" else "سؤال ${(currentQuestion + 1).coerceAtMost(MEDIC_QUESTIONS.size)} من ${MEDIC_QUESTIONS.size}", style = MaterialTheme.typography.labelLarge)
                        Text(if (completed) "تم تسجيل حالة المصاب." else currentPrompt, style = MaterialTheme.typography.titleMedium)
                        if (lastTranscript.isNotBlank()) {
                            Text("آخر ما تم فهمه: $lastTranscript", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!micGranted) {
                            Button(onClick = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }) { Text("السماح بالميكروفون") }
                        } else {
                            Button(
                                enabled = !completed && transcriber != null,
                                onClick = {
                                    listeningGate.set(true)
                                    listening = true
                                    engineStatus = "أستمع الآن... أجب بصوت واضح."
                                }
                            ) { Text(if (listening) "جارٍ الاستماع..." else "أجب صوتيًا") }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !completed,
                                modifier = Modifier.weight(1f),
                                onClick = { handleAnswer("نعم") }
                            ) { Text("نعم") }
                            OutlinedButton(
                                enabled = !completed,
                                modifier = Modifier.weight(1f),
                                onClick = { handleAnswer("لا") }
                            ) { Text("لا") }
                        }
                        TextButton(
                            enabled = !completed,
                            onClick = { handleAnswer("لا أستطيع الكلام أو الرد") }
                        ) { Text("لا أستطيع الكلام أو الرد") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("إرشادات إسعاف أولي محلية", style = MaterialTheme.typography.titleMedium)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OfflineFirstAidCard("إذا كان التنفس غير طبيعي أو متوقفًا، اطلب الإسعاف فورًا. لا تؤخر طلب المساعدة لإكمال الأسئلة.")
                    OfflineFirstAidCard("في النزيف الشديد، اضغط مباشرة وباستمرار على موضع النزيف بقطعة قماش نظيفة.")
                    OfflineFirstAidCard("عند ألم الرأس أو الرقبة أو الظهر أو الاشتباه بإصابة العمود الفقري، لا تحرك المصاب إلا إذا كان المكان خطرًا.")
                    OfflineFirstAidCard("إذا كان المصاب فاقد الوعي لكنه يتنفس، راقب التنفس ولا تعطِه طعامًا أو شرابًا.")
                    OfflineFirstAidCard("لا تقدم طعامًا أو شرابًا لشخص فاقد الوعي أو يعاني صعوبة في البلع.")
                }
                Text("التقييم إرشادي وليس تشخيصًا. إرسال الاستغاثة لا يتوقف على إجاباتك.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun OfflineFirstAidCard(text: String) {
    ElevatedCard {
        Text(text, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
