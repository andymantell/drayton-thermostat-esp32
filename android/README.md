# Android app

Controls the heating on both floors. **It runs on made-up data for now.** Two simulated
thermostats live inside the app, so it can be tried in full, but it isn't connected to AWS or to
any heating.

Written in Kotlin with Jetpack Compose. It needs Android 8 or later.

## What works

- **Home:** a drawing of the house, with each floor's temperature, humidity and target, and buttons to
  turn it up or down. A floor's radiator glows red while its thermostat is asking for heat.
- **Now:** the last 48 hours and the next 48 hours on one graph, under a strip of night and
  day. Drag the plan to change it, for one day or for every week.
- **Week:** the weekly schedule for each floor, day by day.
- **Away:** one temperature on both floors until a chosen date and time.
- **Heating off:** one switch for the whole house. The app then only monitors.
- **Notifications:** temporary changes, with a button to go back to the schedule, as well as cold
  warnings and faults.

Under Settings, the **Demo** page skips the clock forward and sets up situations such as an
offline thermostat or a power cut. Demo notifications only appear while Android keeps the app
running.

The rules and data formats are those in [`docs/aws-link-design.md`](../docs/aws-link-design.md).

## Not built yet

- Signing in, and reading and writing the real settings in AWS.
- Push messages from Firebase, which are what will reach the phone when the app is closed.

Both go behind `HeatingBackend`. The values that they need are listed in
[`infra/README.md`](../infra/README.md). This repository is public, so keep those values and
`google-services.json` out of it.

## Building

You need JDK 21 and the Android SDK, or just Android Studio.

```sh
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests '*ScreensTest' -Pscreenshots=/tmp/screens   # saves pictures
```

The release build is signed with the debug key of the computer that built it. To install a build
from a different computer, uninstall the app first.

## Where things are

| Folder | Contents |
|---|---|
| `model/` | Settings, status and history, and their JSON formats |
| `logic/` | What the schedule does at any moment, and changes made on the graph |
| `data/` | `HeatingBackend`, the simulated house, and the repository between them and the screens |
| `notify/` | Notifications |
| `ui/` | The screens |

The typeface is [Figtree](https://github.com/erikdkennedy/figtree), under the
[SIL Open Font License](licenses/Figtree-OFL.txt).
