package com.stackcore.mimoguardian.medical

import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMedicalDialogueEngineTest {
    @Test
    fun breathingDifficultyIsEscalatedImmediately() {
        val engine = OfflineMedicalDialogueEngine()
        engine.start()
        engine.answer("نعم")
        val response = engine.answer("لا")
        assertTrue(response.urgent)
        assertTrue(response.text.contains("صعوبة التنفس"))
        assertTrue(response.text.contains("الطوارئ"))
    }

    @Test
    fun severeBleedingReturnsDirectPressureGuidance() {
        val engine = OfflineMedicalDialogueEngine()
        engine.start()
        engine.answer("نعم")
        engine.answer("نعم")
        val response = engine.answer("نعم")
        assertTrue(response.urgent)
        assertTrue(response.text.contains("اضغط مباشرة"))
        assertTrue(response.text.contains("جسم مغروس"))
    }

    @Test
    fun possibleSpineInjuryWarnsAgainstMovement() {
        val engine = OfflineMedicalDialogueEngine()
        engine.start()
        engine.answer("نعم")
        engine.answer("نعم")
        engine.answer("لا")
        val response = engine.answer("نعم")
        assertTrue(response.urgent)
        assertTrue(response.text.contains("لا تحاول النهوض"))
    }

    @Test
    fun uncertainSafetyAnswerDoesNotTellPatientToMove() {
        val engine = OfflineMedicalDialogueEngine()
        engine.start()
        val response = engine.answer("مش متأكد")
        assertTrue(response.text.contains("لا تخاطر بالحركة"))
    }

    @Test
    fun freeTextBreathingSignalIsRecognized() {
        val engine = OfflineMedicalDialogueEngine()
        engine.start()
        val response = engine.answer("مش قادر اتنفس")
        assertTrue(response.urgent)
        assertTrue(response.text.contains("ذكرت صعوبة في التنفس"))
    }
}
