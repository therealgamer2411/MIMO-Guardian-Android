package com.stackcore.mimoguardian.intelligence

import org.junit.Assert.*
import org.junit.Test

class GuardianIntelligenceEngineTest {
    @Test fun filtersAreBoundedAndStable() {
        val average=MovingAverage(3)
        assertEquals(2.0,average.add(2.0),0.001)
        average.add(4.0); average.add(6.0)
        assertEquals(4.0,average.add(8.0),0.001)
        val median=MedianFilter(3)
        median.add(100.0); median.add(2.0)
        assertEquals(100.0,median.add(3.0),0.001)
    }
    @Test fun ordinaryMotionDoesNotConfirmEmergency() {
        val engine=GuardianIntelligenceEngine()
        var snapshot: IntelligenceSnapshot?=null
        for(i in 0..20) snapshot=engine.ingest(SensorFrame(i*100L,0.0,0.0,9.80665))
        assertNotEquals(GuardianState.CONFIRMED_EMERGENCY,snapshot?.state)
        assertTrue((snapshot?.confidence ?: 1.0) < 0.86)
    }
    @Test fun timelineIsBounded() {
        val engine=GuardianIntelligenceEngine()
        repeat(300) { engine.ingest(SensorFrame(it*100L,0.0,0.0,9.80665)) }
        assertEquals(240,engine.recentTimeline().size)
    }
    @Test fun staleSensorGapResetsPartialSignalHistory() {
        val engine=GuardianIntelligenceEngine()
        engine.ingest(SensorFrame(100,0.0,0.0,25.0))
        val next=engine.ingest(SensorFrame(5_000,0.0,0.0,9.80665))
        assertEquals(GuardianState.MONITORING,next.state)
    }
}
