package com.mavicwaypoint

import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import dji.common.error.DJIError
import dji.common.flightcontroller.flyzone.CustomUnlockZone
import dji.common.flightcontroller.flyzone.FlyZoneInformation
import dji.common.flightcontroller.flyzone.UnlockedZoneGroup
import dji.common.useraccount.UserAccountState
import dji.common.util.CommonCallbacks
import dji.sdk.flightcontroller.FlyZoneManager
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKManager
import dji.sdk.useraccount.UserAccountManager

class UnlockLicenseDialog(private val activity: MainActivity, private val manager: FlyZoneManager) {
    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val padding = (16 * resources.displayMetrics.density).toInt()
        setPadding(padding, 0, padding, 0)
    }
    private val status = TextView(activity)
    private val entries = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val controls = mutableListOf<Button>()
    private val entryControls = mutableListOf<Button>()
    private var aircraftTab = true
    private var busy = false
    private var refreshGeneration = 0
    private lateinit var dialog: AlertDialog

    fun show() {
        content.addView(TextView(activity).apply {
            text = "DJI-issued licenses only. A license does not replace airspace authorization."
        })
        val tabs = LinearLayout(activity)
        addButton(tabs, "Aircraft") { aircraftTab = true; refresh() }
        addButton(tabs, "DJI account") { aircraftTab = false; refresh() }
        content.addView(tabs)
        val actions = LinearLayout(activity)
        addButton(actions, "Sign in") { signIn() }
        addButton(actions, "Refresh") { refresh() }
        addButton(actions, "Sync to aircraft") { confirmSync() }
        content.addView(actions)
        content.addView(status)
        content.addView(ScrollView(activity).apply { addView(entries) })
        dialog = AlertDialog.Builder(activity)
            .setTitle("DJI unlocking licenses")
            .setView(content)
            .setNegativeButton("Close", null)
            .show()
        refresh()
    }

    private fun addButton(parent: LinearLayout, label: String, onClick: () -> Unit) {
        val button = Button(activity).apply {
            text = label
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener { onClick() }
        }
        controls.add(button)
        parent.addView(button)
    }

    private fun setBusy(value: Boolean, message: String) {
        busy = value
        controls.forEach { it.isEnabled = !value }
        status.text = message
    }

    private fun callback(result: (DJIError?) -> Unit) = CommonCallbacks.CompletionCallback<DJIError> { error ->
        activity.runOnUiThread {
            if (dialog.isShowing && !activity.isDestroyed) result(error)
        }
    }

    private fun connectedAircraft(): Aircraft? {
        val aircraft = DJISDKManager.getInstance().product as? Aircraft
        if (aircraft == null || !aircraft.isConnected) {
            status.text = "Connect an aircraft to manage its licenses."
            return null
        }
        return aircraft
    }

    private fun canModifyAircraft(): Boolean {
        val aircraft = connectedAircraft() ?: return false
        val controller = aircraft.flightController
        val state = controller?.state
        if (controller == null || !controller.isConnected || state == null || state.isFlying) {
            status.text = "Aircraft must be connected and on the ground to change licenses."
            return false
        }
        if (!manager.isCustomUnlockZoneSupported) {
            status.text = "License management is not supported by this aircraft or firmware."
            return false
        }
        return true
    }

    private fun signIn() {
        if (busy) return
        setBusy(true, "Opening DJI sign-in...")
        UserAccountManager.getInstance().logIntoDJIUserAccount(activity,
            object : CommonCallbacks.CompletionCallbackWith<UserAccountState> {
                override fun onSuccess(state: UserAccountState) = activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                    setBusy(false, "DJI account: $state")
                }

                override fun onFailure(error: DJIError) = activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                    setBusy(false, "Sign-in failed: ${error.description}")
                }
            })
    }

    private fun refresh() {
        if (busy) return
        refreshGeneration++
        controls.removeAll(entryControls.toSet())
        entryControls.clear()
        entries.removeAllViews()
        if (aircraftTab) refreshAircraft() else refreshAccount()
    }

    private fun refreshAccount() {
        if (UserAccountManager.getInstance().userAccountState != UserAccountState.AUTHORIZED) {
            status.text = "Sign in to your DJI account to load issued licenses."
            return
        }
        if (connectedAircraft() == null) return
        if (!manager.isCustomUnlockZoneSupported) {
            status.text = "License management is not supported by this aircraft or firmware."
            return
        }
        setBusy(true, "Loading DJI account licenses...")
        manager.reloadUnlockedZoneGroupsFromServer(callback { error ->
            if (error != null) {
                setBusy(false, "Account refresh failed: ${error.description}")
            } else {
                manager.getLoadedUnlockedZoneGroups(object : CommonCallbacks.CompletionCallbackWith<List<UnlockedZoneGroup>> {
                    override fun onSuccess(groups: List<UnlockedZoneGroup>) = activity.runOnUiThread {
                        if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                        setBusy(false, if (groups.isEmpty()) "No account licenses found." else "DJI account licenses")
                        groups.forEach { group ->
                            addText("Aircraft: ${group.sn}")
                            group.selfUnlockedFlyZones.forEach { addText(zoneDescription(it)) }
                            group.customUnlockZones.forEach { addText(customDescription(it)) }
                        }
                    }

                    override fun onFailure(error: DJIError) = activity.runOnUiThread {
                        if (dialog.isShowing && !activity.isDestroyed) {
                            setBusy(false, "Account licenses failed: ${error.description}")
                        }
                    }
                })
            }
        })
    }

    private fun refreshAircraft() {
        if (connectedAircraft() == null) return
        if (!manager.isCustomUnlockZoneSupported) {
            status.text = "License management is not supported by this aircraft or firmware."
            return
        }
        setBusy(true, "Loading aircraft licenses...")
        manager.getCustomUnlockZonesFromAircraft(object : CommonCallbacks.CompletionCallbackWith<List<CustomUnlockZone>> {
            override fun onSuccess(zones: List<CustomUnlockZone>) = activity.runOnUiThread {
                if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                zones.forEach { zone ->
                    addToggle(entries, customDescription(zone), zone.isEnabled) { enabled, done ->
                        manager.enableCustomUnlockZone(if (enabled) zone else null, done)
                    }
                }
                loadAircraftFlyZones(zones.size)
            }

            override fun onFailure(error: DJIError) = activity.runOnUiThread {
                if (dialog.isShowing && !activity.isDestroyed) {
                    setBusy(false, "Aircraft licenses failed: ${error.description}")
                }
            }
        })
    }

    private fun loadAircraftFlyZones(customCount: Int) {
        manager.getUnlockedFlyZonesForAircraft(object : CommonCallbacks.CompletionCallbackWith<List<FlyZoneInformation>> {
            override fun onSuccess(zones: List<FlyZoneInformation>) = activity.runOnUiThread {
                if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                val generation = refreshGeneration
                zones.forEach { zone ->
                    val row = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    entries.addView(row)
                    row.addView(TextView(activity).apply { text = "${zoneDescription(zone)}\nChecking enabled state..." })
                    zone.getUnlockingEnabled(object : CommonCallbacks.CompletionCallbackWith<Boolean> {
                        override fun onSuccess(enabled: Boolean) = activity.runOnUiThread {
                            if (!dialog.isShowing || activity.isDestroyed || generation != refreshGeneration) return@runOnUiThread
                            row.removeAllViews()
                            addToggle(row, zoneDescription(zone), enabled) { target, done ->
                                zone.setUnlockingEnabled(target, done)
                            }
                        }

                        override fun onFailure(error: DJIError) = activity.runOnUiThread {
                            if (!dialog.isShowing || activity.isDestroyed || generation != refreshGeneration) return@runOnUiThread
                            row.removeAllViews()
                            row.addView(TextView(activity).apply {
                                text = "${zoneDescription(zone)}\nStatus unavailable: ${error.description}"
                            })
                        }
                    })
                }
                setBusy(false, if (zones.isEmpty() && customCount == 0) "No aircraft licenses found." else "Aircraft licenses")
            }

            override fun onFailure(error: DJIError) = activity.runOnUiThread {
                if (dialog.isShowing && !activity.isDestroyed) {
                    setBusy(false, "Could not load authorization zones: ${error.description}")
                }
            }
        })
    }

    private fun addText(text: String) {
        entries.addView(TextView(activity).apply { this.text = "$text\n" })
    }

    private fun customDescription(zone: CustomUnlockZone): String =
        "${zone.name} | ${zone.unlockZoneType}\n${zone.startTime} – ${zone.endTime}" +
            if (zone.isExpired) " (expired)" else ""

    private fun zoneDescription(zone: FlyZoneInformation): String =
        "${zone.name} | ${zone.category}\n${zone.unlockStartTime} – ${zone.unlockEndTime}"

    private fun addToggle(
        parent: LinearLayout,
        description: String,
        enabled: Boolean,
        change: (Boolean, CommonCallbacks.CompletionCallback<DJIError>) -> Unit
    ) {
        parent.addView(TextView(activity).apply {
            text = "$description\n${if (enabled) "Enabled" else "Disabled"}"
        })
        val button = Button(activity).apply {
            text = if (enabled) "Disable" else "Enable"
            isEnabled = !busy
            setOnClickListener {
                if (!canModifyAircraft()) return@setOnClickListener
                AlertDialog.Builder(activity)
                    .setTitle(if (enabled) "Disable license?" else "Enable license?")
                    .setMessage("$description\n\nEnabling a custom license may disable the previously enabled custom license. Only use a license for an authorized flight.")
                    .setPositiveButton("Confirm") { _, _ ->
                        if (!canModifyAircraft()) return@setPositiveButton
                        setBusy(true, "Updating aircraft license...")
                        change(!enabled, callback { error ->
                            if (error != null) setBusy(false, "License update failed: ${error.description}")
                            else { setBusy(false, "License updated."); refresh() }
                        })
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        controls.add(button)
        entryControls.add(button)
        parent.addView(button)
    }

    private fun confirmSync() {
        if (busy || !canModifyAircraft()) return
        AlertDialog.Builder(activity)
            .setTitle("Sync licenses to aircraft?")
            .setMessage("DJI selects the account licenses matching the connected aircraft. Verify your flight authorization before use.")
            .setPositiveButton("Sync") { _, _ ->
                if (!canModifyAircraft()) return@setPositiveButton
                setBusy(true, "Syncing licenses to aircraft...")
                manager.syncUnlockedZoneGroupToAircraft(callback { error ->
                    if (error != null) setBusy(false, "Sync failed: ${error.description}")
                    else { setBusy(false, "Sync complete."); aircraftTab = true; refresh() }
                })
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
