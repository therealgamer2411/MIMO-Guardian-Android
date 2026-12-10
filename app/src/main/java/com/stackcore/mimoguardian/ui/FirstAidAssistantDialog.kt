package com.stackcore.mimoguardian.ui

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stackcore.mimoguardian.medical.MedicalPrompt
import com.stackcore.mimoguardian.medical.MedicalSessionStore
import com.stackcore.mimoguardian.medical.MedicalTranscriptEntry
import com.stackcore.mimoguardian.medical.OfflineMedicalDialogueEngine
import com.stackcore.mimoguardian.mesh.GuardianMeshService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val VOICE_POLL_INTERVAL_MS = 450L
private const val VOICE_STABILITY_WINDOW_MS = 1_400L

@Composable
fun FirstAidAssistantDialog(
    onDismiss: () -> Unit,
    sosId: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { MedicalSessionStore(context) }
    val dialogue = remember { OfflineMedicalDialogueEngine() }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var sessionId by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<MedicalTranscriptEntry>>(emptyList()) }
    var prompt by remember { mutableStateOf<MedicalPrompt?>(null) }
    var input by remember { mutableStateOf("") }
    var reportMode by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var storageError by remember { mutableStateOf("") }
    var lastSpokenEntryAt by remember { mutableLongStateOf(0L) }
    var voiceListening by remember { mutableStateOf(false) }
    var pendingVoiceText by remember { mutableStateOf("") }
    var showDeleteConfirmation by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        lateinit var engineTts: TextToSpeech
        engineTts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = engineTts.setLanguage(Locale("ar", "EG"))
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
        tts = engineTts
        onDispose {
            engineTts.stop()
            engineTts.shutdown()
            tts = null
            ttsReady = false
        }
    }

    LaunchedEffect(sosId) {
        try {
            val previous = if (sosId.isNullOrBlank()) null else withContext(Dispatchers.IO) {
                store.latestForSos(sosId)
            }
            if (previous != null) {
                sessionId = previous.id
                entries = previous.entries
                prompt = null
                reportMode = true
            } else {
                val session = withContext(Dispatchers.IO) { store.start(sosId) }
                sessionId = session.id
                val first = dialogue.start()
                val saved = withContext(Dispatchers.IO) {
                    store.append(session.id, "ASSISTANT", first.text, "SESSION_OPENED")
                }
                entries = listOf(saved)
                prompt = first
            }
            if (!sosId.isNullOrBlank()) {
                context.getSharedPreferences("mimo_medical_assistant", android.content.Context.MODE_PRIVATE)
                    .edit().putString("last_prompted_sos_id", sosId).apply()
            }
        } catch (error: Exception) {
            storageError = error.localizedMessage ?: "تعذر فتح السجل الطبي المحلي"
        }
    }

    LaunchedEffect(ttsReady, entries.lastOrNull()?.timestampEpochMs, reportMode) {
        val latest = entries.lastOrNull()
        if (ttsReady && !reportMode && latest?.speaker == "ASSISTANT" &&
            latest.timestampEpochMs > lastSpokenEntryAt
        ) {
            tts?.speak(latest.text, TextToSpeech.QUEUE_FLUSH, null, "mimo-medical-${latest.timestampEpochMs}")
            lastSpokenEntryAt = latest.timestampEpochMs
        }
    }

    // Reuse the existing shared Moonshine microphone pipeline. Never open a second
    // AudioRecord session from the medical assistant.
    LaunchedEffect(sessionId) {
        val id = sessionId ?: return@LaunchedEffect
        val runtime = context.getSharedPreferences(
            GuardianMeshService.RUNTIME_PREFS,
            android.content.Context.MODE_PRIVATE
        )
        var lastActivityAt = runtime.getLong(GuardianMeshService.KEY_VOICE_LAST_ACTIVITY, 0L)
        while (true) {
            voiceListening = runtime.getBoolean(GuardianMeshService.KEY_VOICE_LISTENING, false)
            val activityAt = runtime.getLong(GuardianMeshService.KEY_VOICE_LAST_ACTIVITY, 0L)
            val recognized = runtime.getString(GuardianMeshService.KEY_VOICE_PARTIAL, "").orEmpty().trim()
            if (
                voiceListening &&
                activityAt > lastActivityAt &&
                recognized.isNotBlank() &&
                System.currentTimeMillis() - activityAt >= VOICE_STABILITY_WINDOW_MS
            ) {
                lastActivityAt = activityAt
                runCatching {
                    val entry = withContext(Dispatchers.IO) {
                        store.append(id, "NEARBY_VOICE", recognized, "UNVERIFIED_SPEECH_TO_TEXT")
                    }
                    entries = entries + entry
                    pendingVoiceText = recognized
                }.onFailure { error ->
                    storageError = error.localizedMessage ?: "تعذر حفظ النص المتعرف عليه"
                }
            } else if (activityAt > lastActivityAt && recognized.isNotBlank()) {
                // Keep waiting while speech is still changing; only commit a stable phrase.
            }
            delay(VOICE_POLL_INTERVAL_MS)
        }
    }

    fun deleteCurrentSession() {
        val id = sessionId ?: return
        scope.launch {
            saving = true
            storageError = ""
            try {
                val deleted = withContext(Dispatchers.IO) { store.delete(id) }
                check(deleted) { "تعذر حذف السجل الطبي المحلي" }
                entries = emptyList()
                prompt = null
                sessionId = null
                showDeleteConfirmation = false
                onDismiss()
            } catch (error: Exception) {
                storageError = error.localizedMessage ?: "تعذر حذف السجل الطبي المحلي"
            } finally {
                saving = false
            }
        }
    }

    fun closeSession() {
        val id = sessionId
        if (id == null) {
            onDismiss()
        } else {
            scope.launch {
                saving = true
                try {
                    withContext(Dispatchers.IO) { store.finish(id) }
                    onDismiss()
                } catch (error: Exception) {
                    storageError = error.localizedMessage ?: "تعذر إنهاء السجل المحلي"
                } finally {
                    saving = false
                }
            }
        }
    }

    fun sendMessage(message: String) {
        val clean = message.trim()
        val id = sessionId ?: return
        if (clean.isBlank() || saving) return
        input = ""
        scope.launch {
            saving = true
            storageError = ""
            try {
                val userEntry = withContext(Dispatchers.IO) {
                    store.append(id, "PATIENT", clean, "PATIENT_RESPONSE")
                }
                entries = entries + userEntry
                val next = dialogue.answer(clean)
                val assistantEntry = withContext(Dispatchers.IO) {
                    store.append(
                        id,
                        "ASSISTANT",
                        next.text,
                        if (next.urgent) "URGENT_GUIDANCE" else "GUIDANCE"
                    )
                }
                entries = entries + assistantEntry
                prompt = next
            } catch (error: Exception) {
                storageError = error.localizedMessage ?: "تعذر حفظ الإجابة في سجل الطوارئ"
            } finally {
                saving = false
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!saving) showDeleteConfirmation = false },
            title = { Text("حذف السجل الطبي؟") },
            text = {
                Text(
                    "سيُحذف سجل هذه الجلسة ومفتاح تشفيرها من هذا الهاتف. لن يُرسل السجل إلى الطبيب أو لوحة التحكم، ولن يؤدي ذلك إلى إلغاء بلاغ الاستغاثة."
                )
            },
            confirmButton = {
                TextButton(onClick = { deleteCurrentSession() }, enabled = !saving) {
                    Text(if (saving) "جارٍ الحذف..." else "حذف السجل")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }, enabled = !saving) {
                    Text("إلغاء")
                }
            }
        )
    }

    Dialog(
        onDismissRequest = { closeSession() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "MIMO Emergency Companion",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "مساعد الطوارئ المحلي",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    TextButton(onClick = { reportMode = !reportMode }) {
                        Text(if (reportMode) "المحادثة" else "تقرير الطبيب")
                    }
                    if (reportMode) {
                        TextButton(
                            onClick = { showDeleteConfirmation = true },
                            enabled = !saving && sessionId != null
                        ) { Text("حذف السجل") }
                    }
                    TextButton(onClick = { closeSession() }, enabled = !saving) { Text("إنهاء") }
                }

                if (storageError.isNotBlank()) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                        Text(storageError, modifier = Modifier.fillMaxWidth().padding(10.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    }
                }

                Text(
                    if (voiceListening) {
                        "الاستماع المحلي نشط — يستخدم MIMO محرك الصوت الموجود دون فتح ميكروفون إضافي."
                    } else {
                        "يمكنك الكتابة أو استخدام الاختيارات. استقبال الكلام يحتاج تشغيل المراقبة الصوتية من لوحة الحماية."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        "يُحفظ نص المحادثة مشفرًا على هذا الهاتف لمساعدة فريق الطوارئ عند وصوله. لا تُرسل هذه المحادثة إلى Make ولا تغيّر رسالة الاستغاثة.",
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (reportMode) {
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        Text(
                            if (entries.isEmpty()) "لا توجد رسائل محفوظة بعد" else "السجل الطبي المحلي",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "هذا سجل لما قاله المصاب وما قدمه المساعد، وليس تشخيصًا طبيًا.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(entries) { entry ->
                                val time = remember(entry.timestampEpochMs) {
                                    SimpleDateFormat("HH:mm:ss", Locale("ar"))
                                        .format(Date(entry.timestampEpochMs))
                                }
                                ElevatedCard {
                                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                        Text(
                                            when (entry.speaker) {
                                                "PATIENT" -> "المصاب • $time"
                                                "ASSISTANT" -> "MIMO • $time"
                                                else -> "النظام • $time"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(entry.text, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        items(entries) { entry ->
                            val patient = entry.speaker == "PATIENT"
                            val nearbyVoice = entry.speaker == "NEARBY_VOICE"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (patient) Arrangement.End else Arrangement.Start
                            ) {
                                Surface(
                                    color = when {
                                        patient -> MaterialTheme.colorScheme.primaryContainer
                                        nearbyVoice -> MaterialTheme.colorScheme.tertiaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth(0.90f)
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(
                                            when {
                                                patient -> "أنت"
                                                nearbyVoice -> "صوت قريب — غير متحقق"
                                                else -> "MIMO"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(entry.text, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }

                    if (pendingVoiceText.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "تم التعرف على كلام قريب، لكن لم يتم التحقق أنه صوت المصاب. هل هذه إجابتك؟",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(pendingVoiceText, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            val confirmed = pendingVoiceText
                                            pendingVoiceText = ""
                                            sendMessage(confirmed)
                                        },
                                        modifier = Modifier.weight(1f),
                                        enabled = !saving
                                    ) { Text("نعم، إجابتي") }
                                    OutlinedButton(
                                        onClick = { pendingVoiceText = "" },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("ليست إجابتي") }
                                }
                            }
                        }
                    }

                    prompt?.let { current ->
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            current.options.chunked(2).forEach { group ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    group.forEach { option ->
                                        OutlinedButton(
                                            onClick = { sendMessage(option) },
                                            enabled = !saving && sessionId != null,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(option, textAlign = TextAlign.Center)
                                        }
                                    }
                                    if (group.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it.take(500) },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("اكتب ما تشعر به...") },
                            enabled = !saving && sessionId != null,
                            maxLines = 3,
                            shape = RoundedCornerShape(16.dp)
                        )
                        Button(
                            onClick = { sendMessage(input) },
                            enabled = input.isNotBlank() && !saving && sessionId != null,
                            modifier = Modifier.height(54.dp)
                        ) { Text(if (saving) "..." else "إرسال") }
                    }
                }

                Text(
                    "إرشاد أولي محافظ وليس تشخيصًا. لا تنتظر المساعد عند وجود خطر عاجل؛ استمر في مسار الاستغاثة واطلب الطوارئ.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

}
