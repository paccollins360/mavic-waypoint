package com.mavicwaypoint

import com.mavicwaypoint.mission.MavicMissionPresetV2
import com.mavicwaypoint.mission.WaypointPreset
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Test

class MissionJsonTest {
    @Test
    fun missionJsonRoundTripsWaypoints() {
        val preset = MavicMissionPresetV2(
            id = "test-mission",
            name = "Test Mission",
            waypoints = listOf(
                WaypointPreset(
                    index = 0,
                    lat = 34.0007,
                    lng = -81.0348,
                    altitudeFeet = 98.425,
                    speedMph = 11.184
                ),
                WaypointPreset(
                    index = 1,
                    lat = 34.0010,
                    lng = -81.0351,
                    altitudeFeet = 120.0,
                    speedMph = 8.0
                )
            )
        )

        val json = MavicMissionPresetV2.jsonParser.encodeToString(preset)
        val decoded = MavicMissionPresetV2.decode(json)

        assertEquals("test-mission", decoded.id)
        assertEquals("Test Mission", decoded.name)
        assertEquals(2, decoded.waypoints.size)
        assertEquals(34.0007, decoded.waypoints[0].lat, 0.0000001)
        assertEquals(-81.0351, decoded.waypoints[1].lng, 0.0000001)
    }

    @Test
    fun missionJsonDefaultsRemainValid() {
        val preset = MavicMissionPresetV2(
            id = "defaults",
            name = "Defaults",
            waypoints = emptyList()
        )

        val decoded = MavicMissionPresetV2.decode(
            MavicMissionPresetV2.jsonParser.encodeToString(preset)
        )

        assertEquals(2, decoded.schemaVersion)
        assertEquals("ft", decoded.units.distance)
        assertEquals(150.0, decoded.defaults.altitudeFeet, 0.0001)
    }
}
