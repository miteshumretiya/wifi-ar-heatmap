# WiFi AR Heatmap (Android)

See invisible signals through your camera. Walk around and coloured dots, plus a heatmap
painted on the floor, stay fixed in the room where you measured.

**Download:** open the [Releases page](../../releases) on your Android phone and tap
`WifiArHeatmap.apk`. Every push to `main` builds a new APK automatically.

## Modes (chips at the top)

| Mode | What it maps | Colours |
|---|---|---|
| **WiFi** | Signal strength of your WiFi network (dBm) | red weak → green strong |
| **Speed** | Real internet speed: a 2-second test every 75 cm | red slow → green fast |
| **Mobile** | 4G / 5G signal (Android 10+) | red weak → green strong |
| **Bluetooth** | Signal of one nearby Bluetooth device | red far → green close |
| **Magnetic** | Magnetic field: finds wiring, steel and magnets in walls | blue normal → red strong |

## Features

- **Floor heatmap:** the floor is painted with a smooth colour map that fills the gaps between dots.
- **Router finder:** after you've walked 2–3 m in different directions, a pulsing white marker
  and an on-screen arrow show where the router (or Bluetooth device) most likely is.
- **Extender tip (WiFi):** a blue marker shows the best spot for a mesh node or extender.
- **Minimap:** tap **Map** for a top-down floor plan with dead zones outlined in red. Tap the map to enlarge it.
- **Tap a dot** to see its exact value, network, band and channel, and when it was recorded.
- **Sound (Geiger mode):** clicks and buzzes faster as the signal gets stronger.
- **More menu:**
  - *Nearby WiFi & channels*: all networks around you plus the least crowded channel
  - *Choose Bluetooth device*: pick which device to map
  - *Run speed test here*
  - *Set reference points / Save map / Load saved map*: tap two fixed spots on the floor
    (e.g. door corners) before saving; tap the same spots next time and the map lines up
  - *Record video*: saves the AR view to your Gallery (Movies/WiFi AR Heatmap)
  - *PDF report*: maps, stats and recommendations for every mode
  - *Export CSV*: all raw measurements
  - *Settings*: dot size, spacing, heatmap tile size and opacity, colour ranges, toggles

## Tips

- Walk slowly: Android only updates WiFi signal every 1–3 seconds.
- Your body blocks WiFi, so readings change depending on which way you face. That's real physics.
- Nearby network scans need Location turned on, and Android allows only ~4 scans per 2 minutes.
- Speed mode uses data on your WiFi (up to ~25 MB per test on very fast connections).
- Tracking works best in good light, pointing at things with texture (not blank walls).

## Building yourself

Open the folder in Android Studio and press Run, or push to GitHub and the workflow in
`.github/workflows/build-apk.yml` builds and publishes the APK. `app/debug.keystore` is a
public debug key committed on purpose so new builds install over old ones.

## Code map

| File | What it does |
|---|---|
| `MainActivity.kt` | UI, modes, buttons, menus, permissions, ARCore session |
| `ArRenderer.kt` | Per-frame: camera, heatmap, dots, markers, sampling, taps, video |
| `Sources.kt`, `*Sampler.kt`, `SpeedTester.kt` | WiFi, mobile, Bluetooth, magnetometer, speed test |
| `Analysis.kt` | Heat grid (IDW), router position (path-loss fit), extender tip, stats |
| `ChannelAnalyzer.kt` | Nearby networks and channel congestion |
| `HeatmapRenderer.kt`, `PointRenderer.kt`, `BackgroundRenderer.kt` | OpenGL drawing |
| `MapDrawer.kt`, `MapView.kt`, `FinderArrowView.kt` | Minimap and finder arrow |
| `MapStorage.kt` | Save and load maps using reference points |
| `ReportGenerator.kt`, `FileExports.kt` | PDF report, CSV, video to gallery |
| `VideoRecorder.kt`, `RecordableConfigChooser.kt` | Video recording of the AR view |
| `GeigerCounter.kt`, `Settings.kt`, `SettingsDialog.kt` | Sound mode and settings |
