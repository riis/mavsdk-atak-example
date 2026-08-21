MavSDK ATAK Plugin Example


_________________________________________________________________
PURPOSE AND CAPABILITIES

This plugin showcases a modern (5.8) ATAK plugin using the new recommended formatting provided by TAK


_________________________________________________________________
STATUS

Demo Project

_________________________________________________________________
POINT OF CONTACTS

- Godfrey Nolan
- Zain Raza

_________________________________________________________________
PORTS REQUIRED

udp://:14550

_________________________________________________________________
EQUIPMENT REQUIRED

- Docker

_________________________________________________________________
EQUIPMENT SUPPORTED

_________________________________________________________________
COMPILATION

## Compilation Instructions

1. Download the 5.8 Release from tak.gov
2. Unzip the 5.8 Release to a directory of your choice
3. `cd` into the 5.8 Release directory
4. make a directory called `plugins` if it doesn't already exist
5. `git clone` this repository into the `plugins` directory
6. Open it in Android Studio
7. Make sure your Gradle version is 8+ and Java version is 17/21
8. Project should build successfully, make sure to use a physical device and run the plugin

## Using MavSDK

1. Take note of your Android device's and computer's IP Address
2. `docker run --rm -it -p 8554:8554 jonasvautherin/px4-gazebo-headless:1.13.2 -v typhoon_h480 <PHONE_IP> <COMPUTER_IP>`
3. For me this looks like `docker run --rm -it -p 8554:8554 jonasvautherin/px4-gazebo-headless:1.13.2 -v typhoon_h480 192.168.2.15 192.168.2.182`
4. Run the app after setting it up from steps above
5. Open side bar and navigate to this plugin -> check side bar

_________________________________________________________________
UPGRADING THE MAVSDK DEPENDENCY TO 3.16.0

This project was migrated from `io.mavsdk:mavsdk:1.3.1` to `3.16.0`. If you're upgrading an older plugin, or basing a new one off an older MavSDK example, the following changes are required.

## 1. Bump the dependency versions

`app/build.gradle`:

```gradle
implementation 'io.mavsdk:mavsdk:3.16.0'
implementation 'io.mavsdk:mavsdk-server:3.16.0'
```

This project also moved these coordinates into `gradle/libs.versions.toml`:                                                                                                                   
                                                                                                                                                                                              
```toml                                                                                                                                                                                       
[versions]                                                                                                                                                                                    
mavsdk = "3.16.0"                                                                                                                                                                             
                                                                                                                                                                                              
[libraries]                                                                                                                                                                                   
mavsdk = { group = "io.mavsdk", name = "mavsdk", version.ref = "mavsdk" }                                                                                                                     
mavsdk-server = { group = "io.mavsdk", name = "mavsdk-server", version.ref = "mavsdk" }
```

## 2. `MavsdkServer` now requires a `Context`

3.16.0's `MavsdkServer` constructor takes an Android `Context` (it needs a writable cache directory for gRPC metadata). The plugin's own `pluginContext` (from `PluginContextProvider`) can't be used for this: it's a `createPackageContext()`-style resource context that can read the plugin's resources but has no filesystem write access to the plugin package's private data dir, since plugin code actually runs under ATAK's process/uid, not the plugin's own uid. Use the host app's context instead:

```kotlin
val appContext = MapView.getMapView().context
mavsdkServer = MavsdkServer(appContext)
```

## 3. `Telemetry` streams are exposed as RxJava `Flowable`, not manually-disposed `Observable`s

The old pattern of collecting a `MutableList<Disposable>` and disposing each one by hand in a `destroyMavsdkServer()` method still compiles against 3.16.0, but this example instead bridges each `Flowable` to a coroutine `Flow` with `kotlinx-coroutines-rx3` and collects it in a `CoroutineScope`, which is simpler to tear down (just cancel the scope):

```gradle
implementation 'org.jetbrains.kotlinx:kotlinx-coroutines-rx3:1.11.0'
```

```kotlin
private fun <T : Any> Flowable<T>.asDistinctFlow(): Flow<T> =
    this.asFlow().distinctUntilChanged()

private fun <T : Any> Flow<T>.subscribe(action: suspend (value: T) -> Unit) =
    this.onEach { action(it) }.launchIn(uiScope)

// usage
drone.telemetry.position.asDistinctFlow()
    .map { pos -> "Position: ${pos.latitudeDeg}, ${pos.longitudeDeg}" }
    .subscribe { locationTextView.text = it }
```

Tear-down on `onStop()` becomes `uiScope.cancel()` followed by `drone.dispose()`, `mavsdkServer.stop()`, and `mavsdkServer.destroy()` — no disposable-list bookkeeping needed.

## 4. `mavsdk-server`'s native library has to be packaged by hand

The prebuilt `libmavsdk_server.so` shipped inside the 3.16.0 `mavsdk-server` AAR is dynamically linked against `libc++_shared.so`, but the AAR does not bundle that dependency. Because this plugin has no native (NDK) build step of its own, AGP never has a reason to package `libc++_shared.so` automatically, so it has to be copied out of the configured NDK for each ABI before the build runs:

```gradle
def ndkAbiToTriple = [
        'armeabi-v7a': 'arm-linux-androideabi',
        'arm64-v8a'  : 'aarch64-linux-android',
        'x86'        : 'i686-linux-android',
        'x86_64'     : 'x86_64-linux-android'
]

tasks.register('copyLibcppShared') {
    doLast {
        // copies toolchains/llvm/prebuilt/<host-tag>/sysroot/usr/lib/<triple>/libc++_shared.so
        // out of android.ndkDirectory into src/main/jniLibs/<abi> for every supported ABI
    }
}

preBuild.dependsOn copyLibcppShared
```

This requires `android.ndkVersion` to be set (this project pins `30.0.15729638`) and that NDK version to be installed via the SDK manager — otherwise the task prints a warning and skips the missing ABI.

## 5. Bumped minSdkVersion to 24

Also bumped alongside the MavSDK update: `minSdkVersion` 21 → 24 since this is the minimum declared in `mavsdk-server` in `3.16.0`

_________________________________________________________________
DEVELOPER NOTES

## How is this structure from the old one?

As you'll notice, the key difference is the lack of a `MapComponent` and `DropDownReceiver` classes. Previously we would treat the `MapComponent` as the entrypoint for the plugin and use it to control the map. Now we just have the default `PluginTemplate` class which we can rename to our own plugin name. The `PluginTemplate` class is the entrypoint for the plugin and is where we can initialize our plugin and set up any necessary components.

We can now use the `PluginTemplate` and the `IHostUIService` to implement our designs in the ATAK UI. We can inspect the following snippet to understand the kind of control we now have over the ATAK UI:

```kotlin
// obtain the UI service
uiService = serviceController.getService<IHostUIService?>(IHostUIService::class.java)

// initialize the toolbar button for the plugin

// create the button
toolbarItem = ToolbarItem.Builder(
    pluginContext!!.getString(R.string.app_name),
    MarshalManager.marshal<Bitmap?, Drawable?>(
        pluginContext!!.getResources().getDrawable(R.drawable.ic_launcher),
            Drawable::class.java,
            Bitmap::class.java
        )
    )
    .setListener(object : ToolbarItemAdapter() {
        override fun onClick(item: ToolbarItem?) {
            showPane()
        }
    })
    .build()
```

This snippet means that when the user clicks on the toolbar button, the `showPane()` method will be called. This is where we can implement our custom UI logic if we so choose.

We can also declare our own UI classes and views (similar to previous `DropDownReceivers`) so we can display them:

```kotlin
val view = PluginLayoutInflater.inflate(
                pluginContext,
                R.layout.main_layout,
                null
            )
            positionTextView = view.findViewById(R.id.positionTextView)

            templatePane = PaneBuilder(view) // relative location is set to default; pane will switch location dependent on
                // current orientation of device screen
                .setMetaValue(
                    Pane.RELATIVE_LOCATION,
                    Pane.Location.Default
                ) // pane will take up 50% of screen width in landscape mode
                .setMetaValue(
                    Pane.PREFERRED_WIDTH_RATIO,
                    0.5
                ) // pane will take up 50% of screen height in portrait mode
                .setMetaValue(Pane.PREFERRED_HEIGHT_RATIO, 0.5)
                .build()
```

Here we are inflating a layout from the resources and setting it up as a pane. The `PaneBuilder` allows us to specify how the pane should be displayed, including its size and position on the screen. We could've expanded our view into it's own class, but for simplicity we are just using the `PluginLayoutInflater` to inflate the layout directly in the `PluginTemplate` class. We can then just use the default `showPane()` function to show our custom view.

If I wanted to create another view in the same way, I could create another XML layout file and switch between them in the `showPane()` method. This allows us to have multiple views and switch between them as needed. At that point I would likely be creating a new class for each view to keep things organized, but for simplicity's sake I've left it in `PluginTemplate`.