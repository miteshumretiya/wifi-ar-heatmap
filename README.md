# WiFi AR Heatmap (Android)

See your WiFi signal through the camera. Walk around, and coloured dots stay
floating in the room exactly where you measured:

- **Green**: strong signal (around -30 to -50 dBm)
- **Yellow**: OK (around -60 dBm)
- **Red**: weak (-80 dBm and below)

## What you need

- An Android phone that supports ARCore (most phones from 2019 onwards; list:
  https://developers.google.com/ar/devices)
- A computer with **Android Studio** installed (free): https://developer.android.com/studio
- A USB cable

## Run it on your phone (about 15 minutes the first time)

1. **Unzip** this folder.
2. **Open Android Studio** → *Open* → select the `WifiArHeatmap` folder.
   Wait for "Gradle sync" to finish (bottom status bar). The first time, it downloads
   a few hundred MB.
3. **Turn on Developer mode on your phone:** Settings → About phone → tap
   *Build number* 7 times.
4. **Turn on USB debugging:** Settings → System → Developer options → *USB debugging*.
5. Plug in the phone, tap **Allow** on the phone's popup.
6. In Android Studio, pick your phone in the device dropdown at the top and press the
   green **Run ▶** button.
7. On first launch, allow **Camera** and **Location** access. (Location is only used
   because Android hides the WiFi network *name* without it. Signal strength works
   either way.) If asked, install *Google Play Services for AR*.

## How to use it

1. Make sure the phone is connected to the WiFi network you want to map.
2. Point the camera at the room and move slowly until the tracking message disappears.
3. Walk around **slowly**. A dot appears about 30 cm in front of the phone every 10 cm
   you move.
4. Turn around to see the trail of dots you've left behind.
5. **Pause** stops adding dots, **Clear** removes them, and **Export** shares a CSV file
   (time, x/y/z in metres, signal in dBm) that you can open in Excel or Google Sheets.

### Tips

- Android only updates the signal value every 1–3 seconds, so walk slowly for a
  smooth map.
- Your body absorbs WiFi. Holding the phone between you and the router gives a
  stronger reading than having your back to it. That's real physics, not a bug.
- Tracking works best in a well-lit room with some texture (furniture, posters), not
  blank white walls.
- Dots are lost when you close the app (ARCore's coordinates reset each session).

## How it works

| File | What it does |
|---|---|
| `MainActivity.kt` | Permissions, starts ARCore, buttons, CSV export |
| `WifiSampler.kt` | Reads WiFi signal strength (RSSI) twice a second |
| `ArRenderer.kt` | Every frame: draws camera, places new dots, draws dots |
| `BackgroundRenderer.kt` | OpenGL code that shows the camera image |
| `PointRenderer.kt` | OpenGL code that draws round coloured dots in 3D |
| `RssiColors.kt` | Signal strength → colour (red → yellow → green) |
| `SampleStore.kt` | Stores every measurement (position + signal) |

ARCore tracks the phone's position in the room using the camera and motion sensors.
Each time you move 10 cm, the app saves *(position, signal strength)* and draws a dot
there. Because the dot is stored in room coordinates, it stays put as you walk around.

## Ideas for next steps

- Show the dot's exact dBm value when you tap it
- Save and reload maps using ARCore Cloud Anchors
- Map a specific router (BSSID) or all nearby networks using WiFi scans
- Fill the floor with a smooth coloured heatmap instead of dots
