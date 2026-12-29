package com.mavicwaypoint.mission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedMissionTest {
    @Test
    fun persistsHomeModesAndLoadsOlderMissions() {
        val legacy = """{"altitude":30.0,"speed":5.0,"finishAction":0,"waypoints":[]}"""
        val mission = SavedMission.decode(legacy)
        assertEquals(SavedMissionHome(), mission.home)
        val fixed = mission.copy(home = SavedMissionHome(MissionHomeMode.FIXED, 34.0, -81.0))
        assertEquals(fixed, SavedMission.decode(fixed.encode()))
        val dynamic = mission.copy(home = SavedMissionHome(MissionHomeMode.CONTROLLER))
        assertEquals(dynamic, SavedMission.decode(dynamic.encode()))
        assertThrows(IllegalArgumentException::class.java) {
            mission.copy(home = SavedMissionHome(MissionHomeMode.FIXED, 34.0, null)).encode()
        }
    }

    @Test
    fun roundTripPreservesMissionSettingsAndWaypointActions() {
        val mission = SavedMission(
            altitude = 30f,
            speed = 5f,
            finishAction = 2,
            waypoints = listOf(
                SavedWaypoint(34.1, -81.2, 50f, 4f, listOf(
                    SavedAction("STAY", 3000),
                    SavedAction("START_TAKE_PHOTO", 0)
                ), LightState.ON),
                SavedWaypoint(34.2, -81.3)
            )
        )
        assertEquals(mission, SavedMission.decode(mission.encode()))
    }

    @Test
    fun rejectsInvalidSavedDataBeforeLoading() {
        val valid = SavedMission(altitude = 30f, speed = 5f, finishAction = 0, waypoints = emptyList())
        val invalid = listOf(
            valid.copy(version = 2),
            valid.copy(speed = 16f),
            valid.copy(finishAction = 3),
            valid.copy(waypoints = listOf(SavedWaypoint(91.0, 0.0))),
            valid.copy(waypoints = listOf(SavedWaypoint(34.0, -81.0, actions = listOf(SavedAction("STAY", 500))))),
            valid.copy(waypoints = listOf(SavedWaypoint(34.0, -81.0, actions = listOf(SavedAction("UNKNOWN", 0)))))
        )
        invalid.forEach { mission ->
            assertThrows(IllegalArgumentException::class.java) { mission.encode() }
        }
        assertThrows(IllegalArgumentException::class.java) { SavedMission.decode("{invalid") }
    }
}
