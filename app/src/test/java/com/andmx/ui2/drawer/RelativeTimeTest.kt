package com.andmx.ui2.drawer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.concurrent.TimeUnit

class RelativeTimeTest {

    private fun ago(ms: Long): Long = System.currentTimeMillis() - ms

    @Test
    fun relativeTaskTimeBuckets() {
        assertEquals("刚刚", relativeTaskTime(ago(30_000L)))
        assertEquals("刚刚", relativeTaskTime(System.currentTimeMillis() + 60_000L))
        assertEquals("5分", relativeTaskTime(ago(TimeUnit.MINUTES.toMillis(5))))
        assertEquals("59分", relativeTaskTime(ago(TimeUnit.MINUTES.toMillis(59))))
        assertEquals("3小时", relativeTaskTime(ago(TimeUnit.HOURS.toMillis(3))))
        assertEquals("23小时", relativeTaskTime(ago(TimeUnit.HOURS.toMillis(23))))
        assertEquals("2天", relativeTaskTime(ago(TimeUnit.DAYS.toMillis(2))))
        assertEquals("30天", relativeTaskTime(ago(TimeUnit.DAYS.toMillis(30))))
        assertEquals("", relativeTaskTime(0L))
    }

    @Test
    fun historySentLabelUsesClockAndDay() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 15)
            set(Calendar.MINUTE, 4)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        assertEquals("15:04", historySentLabel(now, now))
        val yesterday = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        assertEquals("昨天 15:04", historySentLabel(yesterday, now))
    }

    @Test
    fun missingUpdatedAtFallsBackToCreatedAt() {
        val created = ago(TimeUnit.HOURS.toMillis(20))
        assertEquals(created, activityTimestamp(created, updatedAt = 0L, preferCreated = false))
        assertEquals("20小时", relativeTaskTime(activityTimestamp(created, 0L, preferCreated = false)))
    }

    @Test
    fun legacyViewUsesProjectsAndPreservesExistingModes() {
        assertEquals(ViewMode.BY_PROJECT, ViewMode.fromPreference("TIMELINE"))
        assertEquals(ViewMode.BY_PROJECT, ViewMode.fromPreference(null))
        ViewMode.entries.forEach { assertEquals(it, ViewMode.fromPreference(it.name)) }
    }

    @Test
    fun creationAndUpdateSortKeepSeparateTimestamps() {
        assertEquals(10L, activityTimestamp(10L, 30L, preferCreated = true))
        assertEquals(30L, activityTimestamp(10L, 30L, preferCreated = false))
    }
}
