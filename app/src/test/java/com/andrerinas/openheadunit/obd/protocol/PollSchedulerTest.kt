package com.andrerinas.openheadunit.obd.protocol

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PollSchedulerTest {

    private val scheduler = PollScheduler()

    @Test
    fun pendingDtcUsesUrgentIntervalRegardlessOfIdleCycles() {
        assertThat(scheduler.nextIntervalMs(cycleCount = 0, pendingDtcCount = 1)).isEqualTo(500L)
        assertThat(scheduler.nextIntervalMs(cycleCount = 5, pendingDtcCount = 3)).isEqualTo(500L)
    }

    @Test
    fun noPendingDtcAndNoIdleCyclesUsesBaseInterval() {
        assertThat(scheduler.nextIntervalMs(cycleCount = 0, pendingDtcCount = 0)).isEqualTo(1_000L)
    }

    @Test
    fun idleCyclesDoubleTheInterval() {
        assertThat(scheduler.nextIntervalMs(cycleCount = 1, pendingDtcCount = 0)).isEqualTo(2_000L)
        assertThat(scheduler.nextIntervalMs(cycleCount = 2, pendingDtcCount = 0)).isEqualTo(4_000L)
    }

    @Test
    fun intervalIsCappedAtFiveSeconds() {
        assertThat(scheduler.nextIntervalMs(cycleCount = 3, pendingDtcCount = 0)).isEqualTo(5_000L)
        assertThat(scheduler.nextIntervalMs(cycleCount = 50, pendingDtcCount = 0)).isEqualTo(5_000L)
        assertThat(scheduler.nextIntervalMs(cycleCount = Int.MAX_VALUE, pendingDtcCount = 0)).isEqualTo(5_000L)
    }

    @Test
    fun negativeCycleCountIsTreatedAsZero() {
        assertThat(scheduler.nextIntervalMs(cycleCount = -4, pendingDtcCount = 0)).isEqualTo(1_000L)
    }

    @Test
    fun customBaseIntervalIsTheStartingPoint() {
        val fast = PollScheduler(baseIntervalMs = 250L)
        assertThat(fast.nextIntervalMs(cycleCount = 0, pendingDtcCount = 0)).isEqualTo(250L)
        assertThat(fast.nextIntervalMs(cycleCount = 1, pendingDtcCount = 0)).isEqualTo(500L)
    }

    @Test
    fun baseAboveCapIsClampedToCap() {
        val slow = PollScheduler(baseIntervalMs = 9_000L)
        assertThat(slow.nextIntervalMs(cycleCount = 0, pendingDtcCount = 0)).isEqualTo(5_000L)
    }
}
