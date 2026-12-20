package com.example.glyphcharge

import android.os.BatteryManager
import com.example.glyphcharge.battery.BatterySnapshot
import com.example.glyphcharge.battery.ChargeCompleteTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryLogicTest {

    private fun snap(pct: Int, status: Int = BatteryManager.BATTERY_STATUS_CHARGING) =
        BatterySnapshot(pct = pct, plugged = 1, status = status)

    @Test
    fun detectsChargeLimitAndCompleteWithoutFlapping() {
        val tracker = ChargeCompleteTracker()
        tracker.seed(snap(78))

        val limitHit = snap(80, BatteryManager.BATTERY_STATUS_NOT_CHARGING)
        assertTrue(limitHit.isFullOrLimit)
        assertTrue(tracker.onUpdate(limitHit))
        assertFalse(tracker.onUpdate(limitHit))
    }

    @Test
    fun completeRearmsOnlyAfterDroppingBelow() {
        val tracker = ChargeCompleteTracker()
        tracker.seed(snap(100, BatteryManager.BATTERY_STATUS_FULL)) // plugged in already full
        assertFalse(tracker.onUpdate(snap(100, BatteryManager.BATTERY_STATUS_FULL)))
        assertFalse(tracker.onUpdate(snap(99)))
        assertTrue(tracker.onUpdate(snap(100, BatteryManager.BATTERY_STATUS_FULL)))
    }

    @Test
    fun lowPctNotChargingIsNotTreatedAsChargeLimit() {
        val snap = snap(20, BatteryManager.BATTERY_STATUS_NOT_CHARGING)
        assertFalse(snap.isFullOrLimit)
        assertFalse(snap.isComplete)
    }

    @Test
    fun detectsFastChargeByCurrentThreshold() {
        val fast = BatterySnapshot(pct = 40, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING, currentUa = -2_500_000)
        val slow = BatterySnapshot(pct = 40, plugged = 2, status = BatteryManager.BATTERY_STATUS_CHARGING, currentUa = 500_000)
        assertTrue(fast.isFastCharging)
        assertFalse(slow.isFastCharging)
    }
}
