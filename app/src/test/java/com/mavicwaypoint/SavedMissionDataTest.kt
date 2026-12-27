package com.mavicwaypoint

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedMissionDataTest {
    private val mission = SavedMissionData(
        name = "Route",
        defaultAltitude = "30",
        defaultSpeed = "5",
        finishAction = 0,
        waypoints = listOf(
            SavedWaypointData(
                lat = 34.0,
                lng = -81.0,
                altitude = 40f,
                speed = 4f,
                frontLight = "ON",
                actions = listOf(SavedActionData("STAY", 2000, "Stay 2 s"))
            ),
            SavedWaypointData(lat = 34.1, lng = -81.1, actions = emptyList())
        )
    )

    @Test
    fun preservesWaypointSettingsAndActions() {
        assertEquals(mission, decodeSavedMission(Json.encodeToString(mission)))
    }

    @Test
    fun rejectsInvalidCoordinatesAndUnknownActions() {
        val invalidLocation = mission.copy(
            waypoints = listOf(mission.waypoints[0].copy(lat = 91.0), mission.waypoints[1])
        )
        val invalidAction = mission.copy(
            waypoints = listOf(
                mission.waypoints[0].copy(actions = listOf(SavedActionData("UNKNOWN", 0, "Unknown"))),
                mission.waypoints[1]
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            decodeSavedMission(Json.encodeToString(invalidLocation))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeSavedMission(Json.encodeToString(invalidAction))
        }
    }

    @Test
    fun rejectsIncompleteAndCorruptMissions() {
        assertThrows(IllegalArgumentException::class.java) {
            decodeSavedMission(Json.encodeToString(mission.copy(waypoints = mission.waypoints.take(1))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeSavedMission("""{"waypoints":[]}""")
        }
    }
}
