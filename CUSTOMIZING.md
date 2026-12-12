# Customizing your build

Like building a ROM: pick your options, run one command, get the headunit app
you want. Everything below is a Gradle property or flavor — no source edits
needed for the common cases.

## Flavor dimensions

| Dimension | Choices | Meaning |
|-----------|---------|---------|
| `distribution` | `playstore`, `github` | Store metadata / signing / Conscrypt version |
| `features` | `full`, `core` | `full` = every optional module; `core` = minimal headunit |

Variant name = `<distribution><Features><BuildType>`, e.g. `githubFullDebug`,
`githubCoreDebug`, `playstoreFullRelease`.

## Feature toggles

Override a flavor default with `-P<name>.enabled=true|false`.

| Flag | `full` default | `core` default | Gates |
|------|:---:|:---:|-------|
| `obd.enabled` | true | false | OBD smart-car service, gauge activity, alert channel |
| `recording.enabled` | true | false | AAP session-recording tooling + channel |
| `carplay.enabled` | true | false | _reserved_ — flag wired, native-CarPlay module gating pending |
| `esp32.enabled` | true | false | _reserved_ — flag wired, ESP32-relay module gating pending |

`obd` and `recording` are fully gated today: `core` strips the OBD components
from the manifest (`app/src/core/AndroidManifest.xml`) and both channels are
created only when their flag is true (`App.kt`). `carplay`/`esp32` flags exist
but their UI/module gating is not yet wired — treat them as reserved.

## Identity and target knobs

| Property | Example | Effect |
|----------|---------|--------|
| `versionSuffix` | `-PversionSuffix=-custom.1` | Appends to `versionName` (ROM-nightly style) |
| `buildTag` | `-PbuildTag="fleet-2026"` | `BuildConfig.BUILD_TAG`, shown in About (About surface pending) |
| `minSdkOverride` | `-PminSdkOverride=21` | Raises the SDK floor (default 16 for legacy headunits) |

## Examples

```bash
# Full-featured github build (the default experience)
./gradlew assembleGithubFullDebug

# Minimal core build — no OBD, no recording tooling
./gradlew assembleGithubCoreDebug

# Modern-only fleet build with a custom tag and version suffix
./gradlew assembleGithubFullDebug -PminSdkOverride=21 -PbuildTag="fleet-2026" -PversionSuffix=-custom.1

# Force a module off even in a full build
./gradlew assembleGithubFullDebug -Pobd.enabled=false

# Play Store core release
./gradlew assemblePlaystoreCoreRelease
```

## Notes

- APK output names now include the flavor: `<app>_<version>_<flavor>_debug.apk`.
- `minSdkOverride` raises `defaultConfig.minSdk`; the `playstore` flavor still
  pins 21 regardless.
- CI builds `githubFullDebug` (tests, lint, dex-API, smoke) and assembles
  `githubCoreDebug` to keep the minimal variant honest.