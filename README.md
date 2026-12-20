# Glyphcharge

Battery charge indicator for the **Nothing Phone (2a)** Glyph Interface. While charging, it shows
the battery level as a bar on the 24-segment **C arc** (C_1 bottom-left → C_24 top). The A and B
strips are never used, so they stay free for Nothing OS.

Built on Nothing's Glyph Developer Kit (`app/libs/glyph-matrix-sdk-2.0.aar`, registered as
`DEVICE_23111`).

## Features

- **On plug-in:** the bar fills up to the current level, holds, then retracts at the same speed
  and turns off. While charging the tip breathes, faster with fast charging.
- **Nudge:** while charging face down with the screen off, move the phone slightly on the table to
  see the level. The nudge stays off for 4 s after the phone is laid down, so it never overlaps
  Nothing's own Flip to Glyph animation.
- **Notify on complete** (optional): shows once on reaching 100 % or the charge limit, with the
  whole bar breathing.
- **Night mode** (optional): switches to a lower brightness during a schedule (23:00–07:00 by
  default) or in a dark room. The light reading taken before the flip is kept, because face down
  the front sensor reads ~0 lux.
- A live on-screen preview with a test button, a Quick Settings tile, and notification actions
  (*Mostrar* / *Desactivar*).
- Restarts by itself after a reboot or an app update.

The settings screen has one main switch (*Indicador de carga*) and three cards:

| Card | Settings |
| --- | --- |
| *Activación* | Nudge sensitivity (*Baja* / *Media* / *Alta*), *Avisar al completar* |
| *LEDs* | *Brillo normal*, *Duración* (2–10 s) |
| *Modo noche* | On/off; when on, *Brillo nocturno* and the *Horario* range bar (noon to noon, so a night across midnight is one range) |

A warning card appears only when something needs attention: a service start or Glyph SDK error,
missing notification permission, or battery restrictions.

## Why a foreground service and a wake lock

- Since Android 8, `ACTION_POWER_CONNECTED` is no longer delivered to receivers declared in the
  manifest. To react to the charger with the app closed, `GlyphChargeService` runs as a foreground
  service (`specialUse`) while the indicator is enabled, and detects plug/unplug from
  `ACTION_BATTERY_CHANGED` with a receiver registered at runtime. When not charging, its only cost
  is the ongoing notification.
- Accelerometer events are not delivered while the CPU is suspended. The nudge therefore uses the
  accelerometer (`SENSOR_DELAY_UI`, ~16 Hz) and a partial wake lock **only while charging with the
  screen off**; both are released when unplugged or when the screen turns on.
- Each LED animation also holds a short, time-limited wake lock, so the LEDs never freeze on.

## Requirements

- Nothing Phone (2a) with Android 14 or newer (`minSdk` 34).
- **Battery set to "Unrestricted"** (recommended), so the system does not stop the service. The
  app shows a warning with a button for this while restrictions are active.
- **Glyph SDK key.** The project uses Nothing's public test key `test` by default:
  - On the Phone (2a) this was tested on (Android 17), `test` registers and lights the LEDs
    without Glyph debug mode.
  - If registration fails (for example on older Nothing OS versions), enable Glyph debug mode.
    It turns itself off after 48 h. When registration fails, the app's warning includes this
    command:
    ```
    adb shell settings put global nt_glyph_interface_debug_enable 1
    ```
  - To use your own key from Nothing, add it to `local.properties`, which is git-ignored and never
    committed. The build puts it into the `NothingKey` manifest entry:
    ```
    nothing.key=YOUR_KEY
    ```

## Build

Requirements: Android SDK with API 37. Gradle runs on JDK 25, which it downloads automatically
(`gradle/gradle-daemon-jvm.properties`). Android Studio sets up both.

```
./gradlew assembleDebug        # build app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug         # install on a connected phone
./gradlew testDebugUnitTest    # unit tests
```

On Windows, use `gradlew.bat`. After installing, open the app once and turn on
*Indicador de carga*; from then on it works with the app closed.
