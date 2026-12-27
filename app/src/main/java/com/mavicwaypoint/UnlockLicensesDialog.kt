package com.mavicwaypoint

import android.graphics.Color
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import dji.common.error.DJIError
import dji.common.flightcontroller.flyzone.CustomUnlockZone
import dji.common.flightcontroller.flyzone.UnlockedZoneGroup
import dji.common.useraccount.UserAccountState
import dji.common.util.CommonCallbacks
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKManager
import dji.sdk.useraccount.UserAccountManager

internal class UnlockLicensesDialog(private val activity: MainActivity) {
    private enum class Tab { APP, AIRCRAFT }

    private val manager get() = DJISDKManager.getInstance().flyZoneManager
    private var tab = Tab.AIRCRAFT
    private var requestId = 0
    private var busy = false
    private var listedAircraft: Aircraft? = null
    private lateinit var dialog: AlertDialog
    private lateinit var status: TextView
    private lateinit var rows: LinearLayout
    private lateinit var appButton: Button
    private lateinit var aircraftButton: Button
    private lateinit var refreshButton: Button
    private lateinit var loginButton: Button
    private lateinit var syncButton: Button

    fun show() {
        val padding = (16 * activity.resources.displayMetrics.density).toInt()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            setBackgroundColor(Color.parseColor("#171C22"))
        }
        val tabs = LinearLayout(activity)
        appButton = Button(activity).apply { text = "APP" }
        aircraftButton = Button(activity).apply { text = "AIRCRAFT" }
        tabs.addView(appButton, LinearLayout.LayoutParams(0, -2, 1f))
        tabs.addView(aircraftButton, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(tabs)
        content.addView(TextView(activity).apply {
            setTextColor(Color.WHITE)
            text = "Manage DJI account and aircraft licenses. Verify airspace authorization before flight."
        })
        status = TextView(activity).apply { setTextColor(Color.WHITE) }
        content.addView(status)
        rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(ScrollView(activity).apply { addView(rows) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(activity)
        loginButton = Button(activity).apply { text = "DJI SIGN IN" }
        syncButton = Button(activity).apply { text = "SYNC TO AIRCRAFT" }
        refreshButton = Button(activity).apply { text = "REFRESH" }
        controls.addView(loginButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(syncButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(refreshButton, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(controls)

        dialog = AlertDialog.Builder(activity)
            .setTitle("Unlocking licenses")
            .setView(content)
            .setNegativeButton("CLOSE", null)
            .create()
        dialog.setOnDismissListener { requestId++ }
        appButton.setOnClickListener { tab = Tab.APP; refresh() }
        aircraftButton.setOnClickListener { tab = Tab.AIRCRAFT; refresh() }
        refreshButton.setOnClickListener { refresh() }
        loginButton.setOnClickListener { login() }
        syncButton.setOnClickListener { confirmSync() }
        dialog.show()
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.85).toInt(),
            (activity.resources.displayMetrics.heightPixels * 0.85).toInt()
        )
        refresh()
    }

    private fun setBusy(value: Boolean) {
        busy = value
        appButton.isEnabled = !value
        aircraftButton.isEnabled = !value
        refreshButton.isEnabled = !value
        loginButton.isEnabled = !value
        syncButton.isEnabled = !value
        appButton.alpha = if (tab == Tab.APP) 1f else 0.6f
        aircraftButton.alpha = if (tab == Tab.AIRCRAFT) 1f else 0.6f
        loginButton.visibility = if (tab == Tab.APP) View.VISIBLE else View.GONE
        syncButton.visibility = if (tab == Tab.APP) View.VISIBLE else View.GONE
    }

    private fun begin(message: String): Int {
        setBusy(true)
        status.text = message
        rows.removeAllViews()
        return ++requestId
    }

    private fun finish(id: Int, action: () -> Unit) {
        activity.runOnUiThread {
            if (id != requestId || activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
            setBusy(false)
            action()
        }
    }

    private fun connected(): Boolean =
        (DJISDKManager.getInstance().product as? Aircraft)?.isConnected == true

    private fun refresh() {
        if (busy) return
        if (tab == Tab.AIRCRAFT && !connected()) {
            listedAircraft = null
            rows.removeAllViews()
            status.text = "Connect the aircraft to view its licenses."
            setBusy(false)
            return
        }
        val flyZones = manager
        if (flyZones == null) {
            rows.removeAllViews()
            status.text = "DJI Fly Zone Manager is unavailable. Check SDK registration."
            setBusy(false)
            return
        }
        val id = begin(if (tab == Tab.APP) "Refreshing DJI account licenses..." else "Reading aircraft licenses...")
        if (tab == Tab.APP) {
            flyZones.reloadUnlockedZoneGroupsFromServer { error ->
                if (error != null) {
                    finish(id) { status.text = "Account refresh failed: ${error.description}. Sign in to DJI and check internet access." }
                } else {
                    flyZones.getLoadedUnlockedZoneGroups(object : CommonCallbacks.CompletionCallbackWith<List<UnlockedZoneGroup>> {
                        override fun onSuccess(groups: List<UnlockedZoneGroup>?) {
                            finish(id) {
                                if (groups == null) status.text = "DJI returned no account license data."
                                else renderGroups(groups)
                            }
                        }

                        override fun onFailure(error: DJIError) {
                            finish(id) { status.text = "Unable to read account licenses: ${error.description}" }
                        }
                    })
                }
            }
        } else {
            val aircraft = DJISDKManager.getInstance().product as? Aircraft
            listedAircraft = null
            flyZones.getCustomUnlockZonesFromAircraft(object : CommonCallbacks.CompletionCallbackWith<List<CustomUnlockZone>> {
                override fun onSuccess(zones: List<CustomUnlockZone>?) {
                    finish(id) {
                        if (!connected() || DJISDKManager.getInstance().product !== aircraft) {
                            status.text = "Aircraft disconnected; license state is unavailable."
                        } else if (zones == null) {
                            status.text = "DJI returned no aircraft license data."
                        } else {
                            listedAircraft = aircraft
                            renderAircraft(zones)
                        }
                    }
                }

                override fun onFailure(error: DJIError) {
                    finish(id) { status.text = "Unable to read aircraft licenses: ${error.description}" }
                }
            })
        }
    }

    private fun renderGroups(groups: List<UnlockedZoneGroup>) {
        status.text = if (groups.isEmpty()) {
            "No account license groups found. Sign in to the DJI account that owns them."
        } else {
            "DJI account licenses. Sync explicitly to send the matching group to the aircraft."
        }
        groups.forEach { group ->
            addText("Aircraft: ${group.sn}")
            group.customUnlockZones.orEmpty().forEach { zone ->
                addText("${zone.name}\nValid: ${zone.startTime} – ${zone.endTime} (UTC)")
            }
            group.selfUnlockedFlyZones.orEmpty().forEach { zone ->
                addText("${zone.name}\nAuthorization zone ${zone.getFlyZoneID()}")
            }
        }
    }

    private fun renderAircraft(zones: List<CustomUnlockZone>) {
        status.text = if (zones.isEmpty()) {
            "No custom unlocking licenses on the aircraft."
        } else {
            "Aircraft custom licenses. DJI permits only one enabled custom license at a time."
        }
        zones.forEach { zone ->
            val row = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            row.addView(TextView(activity).apply {
                setTextColor(Color.WHITE)
                text = "${zone.name}\nValid: ${zone.startTime} – ${zone.endTime} (UTC)" +
                    "\n${if (zone.isExpired) "Expired" else "Not expired"} · ${if (zone.isEnabled) "Enabled" else "Disabled"}"
            })
            row.addView(Button(activity).apply {
                text = if (zone.isEnabled) "DISABLE" else "ENABLE"
                isEnabled = !zone.isExpired || zone.isEnabled
                setOnClickListener { confirmChange(zone) }
            })
            rows.addView(row)
        }
    }

    private fun addText(text: String) {
        rows.addView(TextView(activity).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setPadding(0, 12, 0, 12)
        })
    }

    private fun login() {
        if (busy) return
        val id = begin("Opening DJI sign-in...")
        UserAccountManager.getInstance().logIntoDJIUserAccount(
            activity,
            object : CommonCallbacks.CompletionCallbackWith<UserAccountState> {
                override fun onSuccess(state: UserAccountState?) {
                    finish(id) {
                        if (state == null) {
                            status.text = "DJI returned no account state."
                        } else {
                            status.text = "DJI account: ${state.name}"
                            refresh()
                        }
                    }
                }

                override fun onFailure(error: DJIError) {
                    finish(id) { status.text = "DJI sign-in failed: ${error.description}" }
                }
            }
        )
    }

    private fun confirmSync() {
        if (!connected()) {
            status.text = "Connect the aircraft before syncing."
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Sync licenses to aircraft?")
            .setMessage("DJI will sync the account group matching the connected aircraft. Check existing aircraft licenses and authorization first.")
            .setPositiveButton("SYNC") { _, _ ->
                val flyZones = manager
                if (flyZones == null || !connected()) {
                    status.text = "Aircraft or DJI Fly Zone Manager is unavailable."
                    return@setPositiveButton
                }
                val id = begin("Syncing licenses to aircraft...")
                flyZones.syncUnlockedZoneGroupToAircraft { error ->
                    finish(id) {
                        if (error != null) {
                            status.text = "License sync failed: ${error.description}"
                        } else {
                            tab = Tab.AIRCRAFT
                            refresh()
                        }
                    }
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun confirmChange(zone: CustomUnlockZone) {
        val disabling = zone.isEnabled
        AlertDialog.Builder(activity)
            .setTitle(if (disabling) "Disable license?" else "Enable license?")
            .setMessage(
                if (disabling) "Disable ${zone.name}? DJI flight restrictions may apply again."
                else "Enable ${zone.name}? This disables any other enabled custom license. Confirm you have authorization for the intended flight."
            )
            .setPositiveButton(if (disabling) "DISABLE" else "ENABLE") { _, _ ->
                val flyZones = manager
                val aircraft = listedAircraft
                if (flyZones == null || !connected() || aircraft == null ||
                    DJISDKManager.getInstance().product !== aircraft) {
                    status.text = "Aircraft changed or disconnected; refresh the license list."
                    return@setPositiveButton
                }
                val id = begin("Updating aircraft license...")
                fun applyChange() {
                    flyZones.enableCustomUnlockZone(if (disabling) null else zone) { error ->
                        finish(id) {
                            if (error != null) {
                                status.text = "License update failed: ${error.description}"
                            } else {
                                refresh()
                            }
                        }
                    }
                }
                if (disabling) {
                    flyZones.getEnabledCustomUnlockZone(
                        object : CommonCallbacks.CompletionCallbackWith<CustomUnlockZone> {
                            override fun onSuccess(enabled: CustomUnlockZone?) {
                                activity.runOnUiThread {
                                    if (id != requestId || activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
                                    if (!connected() || DJISDKManager.getInstance().product !== aircraft ||
                                        !canDisableSelectedLicense(zone.getID(), enabled?.getID())) {
                                        setBusy(false)
                                        status.text = "The enabled license changed; refresh before retrying."
                                    } else {
                                        applyChange()
                                    }
                                }
                            }

                            override fun onFailure(error: DJIError) {
                                finish(id) { status.text = "Unable to verify enabled license: ${error.description}" }
                            }
                        }
                    )
                } else {
                    applyChange()
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }
}
