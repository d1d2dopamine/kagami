package dev.kagami.telemetry.ui.components

import dev.kagami.telemetry.ui.home.ChronologyKind
import dev.kagami.telemetry.ui.home.DayChronologyItem
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineEventsTest {
    private val events =
        listOf(
            DayChronologyItem("music", 100, 150, ChronologyKind.MUSIC, "Music"),
            DayChronologyItem("app", 400, 450, ChronologyKind.APP_FOCUS, "App"),
            DayChronologyItem(
                "place",
                200,
                300,
                ChronologyKind.PLACE,
                "Home",
                isPrivatePlace = true,
            ),
            DayChronologyItem("trip", 300, 400, ChronologyKind.TRIP, "Trip"),
        )

    @Test
    fun newestFirstWithoutChangingSource() {
        assertEquals(
            listOf("app", "trip", "place", "music"),
            timelineEvents(events, true, true, false).map { it.id },
        )
        assertEquals("music", events.first().id)
    }

    @Test
    fun recordingAndDisabledSourcesDoNotExposePlaces() {
        val expected = listOf("app", "music")
        assertEquals(expected, timelineEvents(events, true, true, true).map { it.id })
        assertEquals(expected, timelineEvents(events, false, true, false).map { it.id })
        assertEquals(listOf("app"), timelineEvents(events, false, false, false).map { it.id })
    }
}
