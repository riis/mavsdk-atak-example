package com.atakmap.android.plugintemplate

import android.content.Context
import android.content.Intent
import android.widget.TextView
import com.atak.plugins.impl.PluginLayoutInflater
import com.atakmap.android.dropdown.DropDown.OnStateListener
import com.atakmap.android.dropdown.DropDownReceiver
import com.atakmap.android.maps.MapView
import com.atakmap.android.plugintemplate.plugin.R
import com.atakmap.coremap.log.Log
import io.mavsdk.MavsdkEventQueue
import io.mavsdk.System
import io.mavsdk.mavsdkserver.MavsdkServer
import io.reactivex.Flowable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.reactive.asFlow

class PluginTemplateDropDownReceiver(
    mapView: MapView,
    private val pluginContext: Context,
) : DropDownReceiver(mapView),
    OnStateListener {
    private val templateView = PluginLayoutInflater.inflate(pluginContext, R.layout.main_layout, null)
    private val positionTextView: TextView = templateView.findViewById(R.id.positionTextView)
    private var mavSdkServer: MavsdkServer
    private lateinit var drone: System
    private var isMavSdkServerRunning = false
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        val appContext = MapView.getMapView().context
        mavSdkServer = MavsdkServer(appContext)
        positionTextView.text = pluginContext.getString(R.string.position_lat_long, 0f, 0f)
        startMavSdk()
    }

    private fun startMavSdk() {
        if (isMavSdkServerRunning) return
        runMavsdkServer()
    }

    private fun runMavsdkServer() {
        MavsdkEventQueue.executor().execute(
            {
                val mavsdkServerPort: Int = mavSdkServer.run("udp://:14550")
                drone = System(BACKEND_IP_ADDRESS, mavsdkServerPort)
                val telemetry = drone.telemetry
                isMavSdkServerRunning = true

                telemetry.apply {
                    position
                        .asDistinctFlow()
                        .map { pos -> pluginContext.getString(R.string.position_lat_long, pos.latitudeDeg, pos.longitudeDeg) }
                        .subscribe { positionTextView.text = it }
                    armed
                        .asDistinctFlow()
                        .subscribe { armed -> Log.d(TAG, "armed: $armed") }
                    flightMode
                        .asDistinctFlow()
                        .subscribe { flightMode -> Log.d(TAG, "flight mode: $flightMode") }
                }
            },
        )
    }

    override fun onReceive(
        context: Context?,
        intent: Intent?,
    ) {
        if (intent?.action == SHOW_PLUGIN) {
            showDropDown(
                templateView,
                HALF_WIDTH,
                FULL_HEIGHT,
                FULL_WIDTH,
                HALF_HEIGHT,
                false,
                this,
            )
        }
    }

    override fun onDropDownClose() {
        // Optional: Add disconnect logic here if you want to tear down MAVSDK
    }

    override fun disposeImpl() {
        uiScope.cancel()
        if (isMavSdkServerRunning) {
            destroyMavsdkServer()
        }
    }

    private fun destroyMavsdkServer() {
        MavsdkEventQueue.executor().execute {
            drone.dispose()
            mavSdkServer.stop()
            mavSdkServer.destroy()
            isMavSdkServerRunning = false
        }
    }

    override fun onDropDownVisible(v: Boolean) {}

    override fun onDropDownSelectionRemoved() {}

    override fun onDropDownSizeChanged(
        width: Double,
        height: Double,
    ) {}

    private fun <T : Any> Flowable<T>.asDistinctFlow(): Flow<T> = this.asFlow().distinctUntilChanged()

    private fun <T : Any> Flow<T>.subscribe(action: suspend (value: T) -> Unit) = this.onEach { action(it) }.launchIn(uiScope)

    companion object {
        private const val TAG = "PluginTemplateDropDownReceiver"
        const val SHOW_PLUGIN = "com.atakmap.android.plugintemplate.SHOW_PLUGIN"
        private const val BACKEND_IP_ADDRESS = "127.0.0.1"
    }
}
