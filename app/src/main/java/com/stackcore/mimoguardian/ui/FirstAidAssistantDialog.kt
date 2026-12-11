package com.stackcore.mimoguardian.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private data class MedicQuestion(val prompt: String, val key: String, val freeText: Boolean = false)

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
    var activeQuestions by remember { mutableStateOf(MEDIC_QUESTIONS) }
    var currentPrompt by remember { mutableStateOf(MEDIC_QUESTIONS.first().prompt) }
    var speaking by remember { mutableStateOf(false) }
    var firstPromptPending by remember { mutableStateOf(true) }
    var listening by remember { mutableStateOf(false) }
    var lastTranscript by remember { mutableStateOf("") }
    var completed by remember { mutableStateOf(false) }
    var answers by remember { mutableStateOf<Map<String, String>>(linkedMapOf()) }
    val listeningGate = remember { AtomicBoolean(false) }
    var transcriber by remember { mutableStateOf<MicTranscriber?>(null) }
    var assessmentSent by remember { mutableStateOf(false) }
    var noResponseAttempts by remember { mutableIntStateOf(0) }
    var speechActivityNonce by remember { mutableIntStateOf(0) }

    fun buildAssessment(): String = buildString {
        append("MIMO LOCAL PATIENT INTERVIEW (Moonshine Arabic on-device speech recognition). ")
        answers.forEach { (question, answer) -> append("$question: $answer. ") }
    }.take(1800)

    fun speakLocal(text: String, startListeningAfter: Boolean = true) {
        listeningGate.set(false)
        listening = false
        speaking = true
        val engine = tts
        if (engine == null || !ttsReady) {
            speaking = false
            if (!completed && transcriber != null) {
                listeningGate.set(true)
                listening = true
                engineStatus = "الصوت غير متاح؛ الميكروفون يستمع تلقائيًا للإجابة."
            } else {
                engineStatus = "الصوت المحلي لم يجهز بعد؛ سيبدأ الاستماع تلقائيًا عند جاهزية الميكروفون."
            }
            return
        }
        val utteranceId = "mimo-medic-\${System.nanoTime()}"
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            speaking = false
            engineStatus = "تعذر نطق السؤال؛ اقرأه وأجب من الأزرار."
        } else if (startListeningAfter) {
            engineStatus = "ميمو يقرأ السؤال. بعد انتهاء الصوت سيبدأ الاستماع تلقائيًا."
        }
    }



    fun finishAssessment(finalMessage: String) {
        if (completed) return
        completed = true
        listeningGate.set(false)
        listening = false
        speaking = false
        val summary = buildAssessment()
        if (!assessmentSent) {
            assessmentSent = true
            onAssessmentReady(summary)
        }
        engineStatus = "اكتمل التقييم المحلي وحُفظ ملخص الإجابات ضمن بيانات البلاغ."
        speakLocal(finalMessage, startListeningAfter = false)
    }
    fun handleAnswer(raw: String) {
        val text = raw.trim().take(240)
        if (text.isBlank() || completed) return
        noResponseAttempts = 0
        // A manual button answer must cancel any pending microphone capture,
        // otherwise one buffered transcript could answer the next question too.
        listeningGate.set(false)
        listening = false
        val normalized = text.lowercase(Locale.ROOT)
            .replace("أ", "ا").replace("إ", "ا").replace("آ", "ا")
            .replace("ة", "ه")
            .replace(Regex("[\\p{Punct}؟،.!]+"), " ")
            .replace(Regex("\\s+"), " ").trim()

        if (listOf("قل نعم او لا", "السؤال التالي", "انا ميمو مساعدك").any { normalized.contains(it) }) {
            engineStatus = "لم أعتبر صوت السؤال إجابة. أستمع الآن إلى إجابتك."
            return
        }

        lastTranscript = text
        val question = activeQuestions.getOrNull(currentQuestion) ?: return
        val unableToSpeak = normalized.contains("لا استطيع الكلام") ||
            normalized.contains("مش قادر اتكلم") || normalized.contains("لا اقدر الكلام")
        if (unableToSpeak) {
            answers = answers.toMutableMap().also { it[question.key] = "المصاب لا يستطيع الكلام أو الرد" }
            finishAssessment("لا تحاول الكلام. تم تسجيل عدم القدرة على الرد. سيظل طلب الاستغاثة قائمًا. إذا كان هناك شخص قريب فليطلب الإسعاف فورًا.")
            return
        }

        val negativeWords = listOf("لا", "لأ", "مش", "مو", "مفيش", "مافيش", "غير قادر", "مش قادر", "مش طبيعي")
        val positiveWords = listOf("نعم", "ايوه", "اه", "أجل", "تمام", "طبيعي", "اقدر", "قادر", "يوجد")
        val isNegative = negativeWords.any { normalized == it || normalized.startsWith("$it ") || normalized.contains(" $it ") }
        val isPositive = positiveWords.any { normalized == it || normalized.startsWith("$it ") || normalized.contains(" $it ") }

        if (!question.freeText && !isNegative && !isPositive) {
            engineStatus = "لم أفهم إجابة واضحة. لن أنتقل للسؤال التالي؛ أجب بنعم أو لا، أو استخدم الزرين."
            speakLocal("لم أسمع إجابة واضحة. من فضلك قل نعم أو لا.")
            return
        }

        answers = answers.toMutableMap().also { it[question.key] = text }

        // Critical red flags end the interview immediately. Never keep asking
        // routine questions when the patient is unresponsive or not breathing normally.
        if (question.key == "وعي واستجابة" && isNegative) {
            finishAssessment("لم يتم تأكيد الاستجابة. اطلب الإسعاف فورًا ولا تحرك المصاب. إذا كان هناك شخص قريب فليتولى طلب المساعدة ومراقبة التنفس.")
            return
        }
        if (question.key == "التنفس" && isNegative) {
            finishAssessment("هذه حالة طارئة. اطلب الإسعاف فورًا ولا تؤخر طلب المساعدة. إذا توقف التنفس وكان هناك شخص مدرب فليتبع تعليمات الطوارئ.")
            return
        }
        if (question.key == "استمرار النزيف" && isPositive) {
            finishAssessment("النزيف مستمر رغم الضغط. اطلب الإسعاف فورًا واستمر في الضغط المباشر على موضع النزيف بقطعة قماش نظيفة. لا ترفع القماش لفحص الجرح.")
            return
        }
        if ((question.key == "أعراض إصابة الرأس" || question.key == "تنميل أو ضعف") && isPositive) {
            finishAssessment("ظهرت علامة تستدعي تقييمًا طبيًا عاجلًا. اطلب الإسعاف فورًا، ولا تحرك الرأس أو الرقبة أو الظهر إذا كانت الإصابة محتملة.")
            return
        }

        val response = when (question.key) {
            "وعي واستجابة" -> if (isNegative) "إذا كنت لا تستطيع الاستجابة بوضوح، لا تحاول الحركة. طلب الاستغاثة مستمر." else "حسنًا، سأطرح أسئلة قصيرة."
            "التنفس" -> if (isNegative) "هذه حالة طارئة. اطلب الإسعاف فورًا ولا تؤخر طلب المساعدة. إذا توقف التنفس وكان هناك شخص مدرب فليتبع تعليمات الطوارئ." else "حسنًا، نكمل التقييم."
            "نزيف شديد" -> if (isPositive) "اضغط مباشرة وباستمرار على مكان النزيف بقطعة قماش نظيفة." else "حسنًا، نكمل."
            "ألم شديد" -> if (isPositive) "تجنب الحركة، خصوصًا إذا كان الألم في الرأس أو الرقبة أو الظهر." else "حسنًا، نكمل."
            "القدرة على الحركة" -> if (isNegative) "لا تحاول الوقوف أو إجبار الطرف المصاب على الحركة." else "حسنًا."
            else -> "شكرًا، سجلت إجابتك."
        }

        val followUp = when (question.key) {
            "نزيف شديد" -> if (isPositive) MedicQuestion("أين يوجد النزيف؟ صف مكانه بكلمات بسيطة.", "مكان النزيف", true) else null
            "مكان النزيف" -> MedicQuestion("هل النزيف ما زال مستمرًا؟", "استمرار النزيف")
            "ألم شديد" -> if (isPositive) MedicQuestion("أين تشعر بالألم تحديدًا؟", "مكان الألم", true) else null
            "مكان الألم" -> when {
                listOf("راس", "الرأس", "جمجمه", "الجمجمه").any { normalized.contains(it) } ->
                    MedicQuestion("هل حدث قيء أو دوخة شديدة أو تشوش بعد إصابة الرأس؟", "أعراض إصابة الرأس")
                listOf("رقبه", "الرقبه", "ظهر", "الظهر", "عمود فقري").any { normalized.contains(it) } ->
                    MedicQuestion("هل يوجد تنميل أو ضعف في الذراعين أو الساقين؟", "تنميل أو ضعف")
                else -> null
            }
            "القدرة على الحركة" -> if (isNegative) MedicQuestion("أي جزء لا تستطيع تحريكه؟", "موضع ضعف الحركة", true) else null
            "موضع ضعف الحركة" -> MedicQuestion("هل يوجد تنميل أو فقدان إحساس في الجزء المصاب؟", "تنميل أو ضعف")
            "أعراض أخرى" -> if (isPositive) MedicQuestion("صف الإصابة أو الأعراض الأخرى بكلمات بسيطة.", "تفاصيل الأعراض", true) else null
            else -> null
        }

        val nextIndex = currentQuestion + 1
        val updatedQuestions = activeQuestions.toMutableList()
        if (followUp != null) updatedQuestions.add(nextIndex, followUp)
        activeQuestions = updatedQuestions

        if (nextIndex < activeQuestions.size) {
            currentQuestion = nextIndex
            currentPrompt = activeQuestions[nextIndex].prompt
            speakLocal("$response السؤال التالي: $currentPrompt")
        } else {
            finishAssessment("$response انتهى التقييم. تم تسجيل إجاباتك وإضافتها إلى ملخص البلاغ.")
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
            override fun onStart(utteranceId: String?) {
                if (utteranceId?.startsWith("mimo-medic-") == true) mainHandler.post { speaking = true }
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.startsWith("mimo-medic-") == true) {
                    mainHandler.postDelayed({
                        speaking = false
                        if (!completed && transcriber != null) {
                            listeningGate.set(true)
                            listening = true
                            engineStatus = "انتهى السؤال. أستمع الآن — أجب بصوتك."
                        }
                    }, 900L)
                }
            }
            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    speaking = false
                    listeningGate.set(false)
                    listening = transcriber != null && !completed
                    listeningGate.set(transcriber != null && !completed)
                    engineStatus = if (transcriber != null && !completed) {
                        "تعذر تشغيل الصوت؛ الميكروفون يستمع تلقائيًا. اقرأ السؤال الظاهر وأجب بصوتك."
                    } else {
                        "تعذر تشغيل الصوت المحلي."
                    }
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
                            mainHandler.post {
                                lastTranscript = text.take(240)
                                speechActivityNonce++
                                engineStatus = "أسمع إجابتك الآن..."
                            }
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
            engineStatus = "المساعد المحلي جاهز. انتظر حتى ينتهي السؤال ثم أجب."
            if (ttsReady) {
                firstPromptPending = false
                speakLocal(currentPrompt)
            }
        } catch (error: Exception) {
            engineStatus = "تعذر تهيئة Moonshine المحلي: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    LaunchedEffect(ttsReady, transcriber) {
        if (ttsReady && transcriber != null && firstPromptPending && !completed) {
            firstPromptPending = false
            speakLocal(currentPrompt)
        }
    }

    // A patient who cannot reach the screen must never be left waiting for a tap.
    // Give speech recognition time to finalize; repeat the question once on silence,
    // then record that no response was received and finish the interview safely.
    LaunchedEffect(listening, currentQuestion, completed, speechActivityNonce) {
        if (!listening || completed) return@LaunchedEffect
        delay(12_000L)
        if (!listeningGate.get() || completed) return@LaunchedEffect
        if (noResponseAttempts == 0) {
            noResponseAttempts = 1
            speakLocal("لم أسمع ردًا صوتيًا. سأعيد السؤال مرة واحدة. $currentPrompt")
        } else {
            val question = activeQuestions.getOrNull(currentQuestion)
            if (question != null) {
                answers = answers.toMutableMap().also {
                    it[question.key] = "لم يتم تلقي استجابة صوتية بعد إعادة السؤال؛ قد يكون المصاب غير قادر على الكلام أو الاستجابة"
                }
            }
            finishAssessment("لم يصلني رد صوتي. قد يكون المصاب غير قادر على الكلام أو الاستجابة. إذا كان هناك شخص قريب، فليتحقق من وعيه وتنفسه ويطلب الإسعاف فورًا. طلب الاستغاثة لا يزال قائمًا.")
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
                        Text(if (completed) "اكتمل التقييم" else "السؤال ${currentQuestion + 1}", style = MaterialTheme.typography.labelLarge)
                        Text(if (completed) "تم تسجيل حالة المصاب." else currentPrompt, style = MaterialTheme.typography.titleMedium)
                        if (lastTranscript.isNotBlank()) {
                            Text("آخر ما تم فهمه: $lastTranscript", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!micGranted) {
                            Button(onClick = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }) { Text("السماح بالميكروفون") }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    if (completed) "انتهى الاستماع."
                                    else if (listening) "● الميكروفون يستمع تلقائيًا — تكلّم الآن"
                                    else if (speaking) "ميمو يتحدث... سيبدأ الاستماع تلقائيًا بعد انتهاء السؤال."
                                    else "انتظار بدء الاستماع التلقائي...",
                                    color = if (listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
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
                Text("ميمو ينتظر انتهاء نطق كل سؤال قبل الاستماع، ويغيّر أسئلة المتابعة حسب إجابتك. التقييم إرشادي وليس تشخيصًا، وإرسال الاستغاثة لا يتوقف على إجاباتك.", style = MaterialTheme.typography.bodySmall)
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
