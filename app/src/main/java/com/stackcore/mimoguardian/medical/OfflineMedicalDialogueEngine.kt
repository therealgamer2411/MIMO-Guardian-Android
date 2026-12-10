package com.stackcore.mimoguardian.medical

import java.util.Locale

enum class MedicalQuestion {
    SAFE_LOCATION,
    BREATHING,
    SEVERE_BLEEDING,
    HEAD_NECK_BACK,
    OTHER_DANGER_SIGNS,
    CHECK_IN
}

data class MedicalPrompt(
    val text: String,
    val question: MedicalQuestion,
    val options: List<String>,
    val urgent: Boolean = false
)

/**
 * Deterministic offline first-aid dialogue. It is a conservative protocol guide,
 * not a diagnostic system and not a substitute for emergency dispatchers or clinicians.
 * Keep all clinical instructions reviewed by a qualified first-aid professional.
 */
class OfflineMedicalDialogueEngine {
    private var question = MedicalQuestion.SAFE_LOCATION

    @Synchronized
    fun start(): MedicalPrompt {
        question = MedicalQuestion.SAFE_LOCATION
        return MedicalPrompt(
            text = "أنا معك. لا تحاول الوقوف الآن. مسار استغاثة MIMO يعمل بصورة مستقلة عن هذه المحادثة. سأحفظ إجاباتك على هذا الهاتف فقط، لتساعد فريق الطوارئ على فهم ما حدث عند وصوله؛ هذه المحادثة لا تُضاف إلى رسالة Make. هل أنت في مكان آمن؟",
            question = question,
            options = listOf("نعم", "لا", "مش متأكد")
        )
    }

    @Synchronized
    fun answer(rawAnswer: String): MedicalPrompt {
        val answer = rawAnswer.trim().lowercase(Locale("ar", "EG"))
        if (answer.isBlank()) return currentPrompt("اكتب إجابة قصيرة أو اختر أحد الاختيارات حتى أستطيع متابعة مساعدتك.")

        val urgentSignal = findUrgentSignal(answer)
        if (urgentSignal != null) {
            question = MedicalQuestion.CHECK_IN
            return MedicalPrompt(
                text = urgentSignal + " لا تنتظر المحادثة. استخدم وسيلة الاستغاثة واطلب من شخص قريب البقاء معك وطلب الطوارئ فورًا.",
                question = question,
                options = listOf("تم طلب المساعدة", "الأعراض تزداد", "أريد إضافة تفاصيل"),
                urgent = true
            )
        }

        val unsure = containsAny(answer, "مش متأكد", "مش عارف", "لا أعرف", "غير متأكد")
        val yes = isYes(answer)
        val no = !unsure && isNo(answer)

        return when (question) {
            MedicalQuestion.SAFE_LOCATION -> {
                question = MedicalQuestion.BREATHING
                val note = when {
                    no -> "إذا كان المكان يمثل خطرًا مباشرًا، ابتعد فقط بالقدر اللازم لتجنب الخطر. لا تحرك نفسك أكثر من اللازم. "
                    unsure -> "لا تخاطر بالحركة إذا لم تكن متأكدًا من أمان المكان؛ اطلب من شخص قريب تقييم الخطر. "
                    else -> ""
                }
                next(note + "هل تستطيع التنفس بصورة طبيعية؟")
            }

            MedicalQuestion.BREATHING -> {
                question = MedicalQuestion.SEVERE_BLEEDING
                val note = when {
                    no -> "صعوبة التنفس أو عدم التنفس بصورة طبيعية علامة طارئة. لا تنتظر؛ اطلب من شخص قريب الاتصال بالطوارئ واتباع تعليمات موظف الطوارئ. "
                    unsure -> "إذا لم تكن متأكدًا من أن تنفسك طبيعي، تعامل مع الأمر كحالة طارئة واطلب المساعدة فورًا. "
                    else -> ""
                }
                next(note + "هل يوجد نزيف شديد؟", urgent = no || unsure)
            }

            MedicalQuestion.SEVERE_BLEEDING -> {
                question = MedicalQuestion.HEAD_NECK_BACK
                val note = when {
                    yes -> "إذا كان النزيف خارجيًا شديدًا، اضغط مباشرة وباستمرار على موضعه بضمادة أو قطعة قماش نظيفة إن استطعت. لا ترفع الضغط لتفقد الجرح، ولا تنزع جسمًا مغروسًا. اطلب تدخل الطوارئ. "
                    unsure -> "إذا كنت تشك في وجود نزيف شديد، اطلب مساعدة طارئة ولا تحاول فحص جرح عميق بنفسك. "
                    else -> ""
                }
                next(note + "هل تشعر بألم في الرأس أو الرقبة أو الظهر؟", urgent = yes || unsure)
            }

            MedicalQuestion.HEAD_NECK_BACK -> {
                question = MedicalQuestion.OTHER_DANGER_SIGNS
                val note = when {
                    yes -> "لا تحاول النهوض أو تحريك رقبتك أو ظهرك. ابقَ في وضعك إذا كان المكان آمنًا، واطلب من الشخص القادم ألا يحركك إلا إذا وُجد خطر مباشر. "
                    unsure -> "إذا كنت تشك في إصابة بالرأس أو الرقبة أو الظهر، لا تحاول الوقوف أو الحركة وانتظر المساعدة. "
                    else -> ""
                }
                next(note + "هل لديك ألم شديد بالصدر أو دوخة شديدة أو تشوش؟", urgent = yes || unsure)
            }

            MedicalQuestion.OTHER_DANGER_SIGNS -> {
                question = MedicalQuestion.CHECK_IN
                val note = when {
                    yes -> "الألم الشديد بالصدر أو الدوخة الشديدة أو التشوش يستدعي تدخلًا طبيًا عاجلًا. ابقَ في وضع آمن واطلب من شخص قريب البقاء معك. "
                    unsure -> "إذا لم تكن متأكدًا من شدة الأعراض أو شعرت أنها تتدهور، اطلب المساعدة الطبية فورًا. "
                    else -> ""
                }
                next(note + "هل حالتك مستقرة الآن أم تزداد سوءًا؟", urgent = yes || unsure)
            }

            MedicalQuestion.CHECK_IN -> {
                val worsening = containsAny(answer, "تزداد", "اسوأ", "أسوأ", "بتسوء", "مش قادر", "ألم شديد", "دوخة")
                MedicalPrompt(
                    text = if (worsening) {
                        "سجلت أن حالتك تزداد سوءًا. تمسّك بالوضع الآمن ولا تحاول الوقوف. نَبّه أقرب مستجيب واطلب الطوارئ فورًا. سأحتفظ بما قلته في سجل هذه الجلسة."
                    } else {
                        "سجلت إجابتك. ابقَ في مكان آمن، ولا تنهض لمجرد أن المحادثة انتهت. أخبر الشخص الذي يصل إليك بما تشعر به، وسأحتفظ بكل ما دار بيننا في التقرير المحلي."
                    },
                    question = question,
                    options = listOf("الأعراض تزداد سوءًا", "مستقرة", "أريد إضافة تفاصيل"),
                    urgent = worsening
                )
            }
        }
    }

    private fun next(text: String, urgent: Boolean = false) = MedicalPrompt(
        text = text,
        question = question,
        options = listOf("نعم", "لا", "مش متأكد"),
        urgent = urgent
    )

    private fun currentPrompt(text: String) = MedicalPrompt(
        text = text,
        question = question,
        options = optionsFor(question)
    )

    private fun optionsFor(question: MedicalQuestion): List<String> = when (question) {
        MedicalQuestion.SAFE_LOCATION,
        MedicalQuestion.BREATHING,
        MedicalQuestion.SEVERE_BLEEDING,
        MedicalQuestion.HEAD_NECK_BACK,
        MedicalQuestion.OTHER_DANGER_SIGNS -> listOf("نعم", "لا", "مش متأكد")
        MedicalQuestion.CHECK_IN -> listOf("الأعراض تزداد سوءًا", "مستقرة", "أريد إضافة تفاصيل")
    }

    private fun isYes(value: String) = containsAny(value, "نعم", "أيوه", "ايوه", "اه", "أه", "تمام", "موجود")
    private fun isNo(value: String) = containsAny(value, "لا", "لأ", "مفيش", "غير موجود", "مش قادر")

    private fun findUrgentSignal(value: String): String? = when {
        containsAny(value, "مش قادر اتنفس", "مش قادر أتنفس", "ضيق نفس", "صعوبة التنفس", "اختناق") ->
            "ذكرت صعوبة في التنفس."
        containsAny(value, "نزيف شديد", "دم كتير", "بينزف بشدة", "نزف شديد") ->
            "ذكرت وجود نزيف شديد."
        containsAny(value, "ألم في الصدر", "وجع في الصدر", "ألم شديد بالصدر") ->
            "ذكرت ألمًا بالصدر."
        containsAny(value, "فقدت الوعي", "أغمى علي", "اغمى علي", "مشوش", "مش واعي") ->
            "ذكرت تغيرًا في الوعي."
        else -> null
    }

    private fun containsAny(value: String, vararg phrases: String): Boolean =
        phrases.any { value.contains(it) }
}
