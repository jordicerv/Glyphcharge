package com.example.glyphcharge

import android.os.BatteryManager
import com.example.glyphcharge.battery.BatteryEventTracker
import com.example.glyphcharge.battery.BatterySnapshot
import com.example.glyphcharge.battery.BatteryTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryLogicTest {

    @Test
    fun detectsChargeLimitAndCompleteWithoutFlapping() {
        val tracker = BatteryEventTracker()
        val start = BatterySnapshot(pct = 78, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING)
        tracker.seed(start, milestoneStep = 10)

        val limitHit = BatterySnapshot(pct = 80, plugged = 1, status = BatteryManager.BATTERY_STATUS_NOT_CHARGING)
        assertTrue(limitHit.isFullOrLimit)
        assertEquals(BatteryTrigger.COMPLETE, tracker.onUpdate(limitHit, 10))
        assertEquals(BatteryTrigger.NONE, tracker.onUpdate(limitHit, 10))
    }

    @Test
    fun lowPctNotChargingIsNotTreatedAsChargeLimit() {
        val snap = BatterySnapshot(pct = 20, plugged = 1, status = BatteryManager.BATTERY_STATUS_NOT_CHARGING)
        assertFalse(snap.isFullOrLimit)
    }

    @Test
    fun milestonesTriggerOnlyUpward() {
        val tracker = BatteryEventTracker()
        tracker.seed(BatterySnapshot(pct = 48, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING), 10)

        assertEquals(
            BatteryTrigger.NONE,
            tracker.onUpdate(BatterySnapshot(pct = 49, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING), 10),
        )
        assertEquals(
            BatteryTrigger.MILESTONE,
            tracker.onUpdate(BatterySnapshot(pct = 50, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING), 10),
        )
        assertEquals(
            BatteryTrigger.NONE,
            tracker.onUpdate(BatterySnapshot(pct = 49, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING), 10),
        )
        assertEquals(
            BatteryTrigger.NONE,
            tracker.onUpdate(BatterySnapshot(pct = 50, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING), 10),
        )
    }

    @Test
    fun detectsFastChargeByCurrentThreshold() {
        val fast = BatterySnapshot(pct = 40, plugged = 1, status = BatteryManager.BATTERY_STATUS_CHARGING, currentUa = -2_500_000)
        val slow = BatterySnapshot(pct = 40, plugged = 2, status = BatteryManager.BATTERY_STATUS_CHARGING, currentUa = 500_000)
        assertTrue(fast.isFastCharging)
        assertFalse(slow.isFastCharging)
    }
}
