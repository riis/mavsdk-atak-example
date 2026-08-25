package com.atakmap.android.plugintemplate.plugin

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView
import com.atak.plugins.impl.PluginContextProvider
import com.atak.plugins.impl.PluginLayoutInflater
import com.atakmap.android.maps.MapView
import com.atakmap.coremap.log.Log
import gov.tak.api.commons.graphics.Bitmap
import gov.tak.api.plugin.IPlugin
import gov.tak.api.plugin.IServiceController
import gov.tak.api.ui.IHostUIService
import gov.tak.api.ui.Pane
import gov.tak.api.ui.PaneBuilder
import gov.tak.api.ui.ToolbarItem
import gov.tak.api.ui.ToolbarItemAdapter
import gov.tak.platform.marshal.MarshalManager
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

class PluginTemplate(
    serviceController: IServiceController,
) : IPlugin {
    private lateinit var pluginContext: Context
    private var mavsdkServer: MavsdkServer
    private var uiService: IHostUIService = serviceController.getService(IHostUIService::class.java)
    private val ctxProvider: PluginContextProvider? = serviceController.getService(PluginContextProvider::class.java)
    private var toolbarItem: ToolbarItem
    private lateinit var templatePane: Pane
    private lateinit var drone: System
    private var isMavsdkServerRunning = false
    private var templateView: View
    private var locationTextView: TextView
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        if (ctxProvider != null) {
            pluginContext = ctxProvider.pluginContext
            pluginContext.setTheme(R.style.ATAKPluginTheme)
        }
        // pluginContext is a createPackageContext()-style resource context -
        // it can read the plugin's own resources but has no filesystem write
        // access to that package's private data dir, since plugin code runs
        // under ATAK's own process/uid, not the plugin package's uid. So the
        // mavsdk-server metadata cache dir must live under a base directory
        // the running process actually owns, e.g. the real host context's
        // own cache dir, not pluginContext.cacheDir.
        val appContext = MapView.getMapView().context
        mavsdkServer = MavsdkServer(appContext)
        templateView = PluginLayoutInflater.inflate(pluginContext, R.layout.main_layout, null)
        locationTextView = templateView.findViewById(R.id.locationTextView)
        locationTextView.text = pluginContext.getString(R.string.position_lat_long, 0.0, 0.0)
        // initialize the toolbar button for the plugin

        // create the button and set the identifier to be well known
        // if you fail to do this, the toolbar configuration will never
        // be able to find it again after the user moves the icon.
        toolbarItem =
            ToolbarItem
                .Builder(
                    pluginContext.getString(R.string.app_name),
                    MarshalManager.marshal(
                        pluginContext.resources.getDrawable(R.drawable.ic_launcher),
                        Drawable::class.java,
                        Bitmap::class.java,
                    ),
                ).setListener(
                    object : ToolbarItemAdapter() {
                        override fun onClick(item: ToolbarItem?) {
                            showPane()
                        }
                    },
                ).setIdentifier(pluginContext.packageName)
                .build()
    }

    override fun onStart() {
        // the plugin is starting, add the button to the toolbar
        if (!isMavsdkServerRunning) runMavsdkServer()
        uiService.addToolbarItem(toolbarItem)
    }

    override fun onStop() {
        // the plugin is stopping, remove the button from the toolbar
        if (isMavsdkServerRunning) stopMavsdkServer()
        uiService.removeToolbarItem(toolbarItem)
    }

    private fun stopMavsdkServer() {
        MavsdkEventQueue.executor().execute {
            uiScope.cancel()
            drone.dispose()
            mavsdkServer.stop()
            mavsdkServer.destroy()
            isMavsdkServerRunning = false
        }
    }

    private fun showPane() {
        // instantiate the plugin view if necessary
        templatePane =
            PaneBuilder(templateView)
                // relative location is set to default; pane will switch location dependent on
                // current orientation of device screen
                .setMetaValue(
                    Pane.RELATIVE_LOCATION,
                    Pane.Location.Default,
                ) // pane will take up 50% of screen width in landscape mode
                .setMetaValue(
                    Pane.PREFERRED_WIDTH_RATIO,
                    0.5,
                ) // pane will take up 50% of screen height in portrait mode
                .setMetaValue(Pane.PREFERRED_HEIGHT_RATIO, 0.5)
                .build()

        // if the plugin pane is not visible, show it!
        if (!uiService.isPaneVisible(templatePane)) {
            uiService.showPane(templatePane, null)
        }
    }

    private fun runMavsdkServer() {
        MavsdkEventQueue.executor().execute(
            {
                val mavsdkServerPort: Int = mavsdkServer.run("udp://:14550")
                drone = System(BACKEND_IP_ADDRESS, mavsdkServerPort)
                val telemetry = drone.telemetry
                isMavsdkServerRunning = true

                telemetry.apply {
                    position
                        .asDistinctFlow()
                        .map { pos -> pluginContext.getString(R.string.position_lat_long, pos.latitudeDeg, pos.longitudeDeg) }
                        .subscribe { locationTextView.text = it }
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

    private fun <T : Any> Flowable<T>.asDistinctFlow(): Flow<T> = this.asFlow().distinctUntilChanged()

    private fun <T : Any> Flow<T>.subscribe(action: suspend (value: T) -> Unit) = this.onEach { action(it) }.launchIn(uiScope)

    companion object {
        private const val TAG = "PluginTemplate"
        private const val BACKEND_IP_ADDRESS = "127.0.0.1"
    }
}
