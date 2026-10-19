# Playwright Android UI acceptance

This folder is the black-box QA harness for the native Android app. It uses
Playwright's experimental `_android` API over ADB. It does not use a browser and
does not replace lower-level Compose UI tests.

## App contract

The debug/QA build must expose Compose `testTag` values as Android resource IDs
by enabling `testTagsAsResourceId` on the relevant semantics subtree. The
defaults are documented in `.env.example`; each tag can be overridden through
an environment variable.

The app must be installed before the suite starts. Use a staging backend and
dedicated QA accounts. Never point mutating tests at production. The suite
does not clear app data by default and must not be run against a personal
account. A pre-existing signed-in account can make the login smoke fail;
use a fresh disposable AVD for repeatable acceptance instead of resetting
someone's phone.

## One-time setup

Requirements: Node 20+, npm, Android SDK platform-tools (`adb`), one online
emulator/device, and a debug/QA APK installed on that device. The default app
package is `com.runformcoach.runformcoachai`.

From this directory:

```bash
npm install
adb devices
npm run test:harness
```

Set environment variables in the invoking shell. `.env.example` is a reference;
the harness intentionally does not automatically load secrets from a file.

PowerShell example:

```powershell
$env:APP_PACKAGE = "com.runformcoach.runformcoachai"
$env:ANDROID_SERIAL = "emulator-5554"
$env:QA_EMAIL = "android.qa@example.test"
$env:QA_PASSWORD = "<secret>"
npm run preflight
npm run test:smoke
npm run test:acceptance
```

Bash example:

```bash
export APP_PACKAGE=com.runformcoach.runformcoachai
export ANDROID_SERIAL=emulator-5554
export QA_EMAIL=android.qa@example.test
export QA_PASSWORD='<secret>'
npm run preflight
npm run test:smoke
npm run test:acceptance
```

Use `APP_ACTIVITY` when Android cannot resolve a single launcher activity.
When multiple devices are online, `ANDROID_SERIAL` is mandatory.

To opt into clearing app data between tests, first create a **new, disposable**
AVD named `runform-qa-disposable-<unique-suffix>` in an isolated test location.
Verify its serial and actual AVD name with `adb devices -l` and
`adb -s <serial> emu avd name`. Set `ANDROID_SERIAL` to that emulator serial,
`QA_DISPOSABLE_AVD_NAME` to its exact name, and `QA_CLEAR_APP_DATA=1`.
The harness also checks emulator properties before executing `pm clear` and
fails closed if the identity cannot be verified. Never use this option on a
physical phone or an existing personal AVD. Do not point the test build at
production. Without this explicit opt-in, launches only force-stop and restart
the app; they preserve app-local data.

## Evidence and triage

HTML and JUnit reports are written to `playwright-report/` and `test-results/`.
On a product failure, also capture:

```bash
adb -s "$ANDROID_SERIAL" logcat -d > android-logcat.txt
adb -s "$ANDROID_SERIAL" exec-out screencap -p > failure.png
```

The suite is deliberately serial because it controls one shared device.
See `ACCEPTANCE.md` for coverage and
`DEFECT_LOOP.md` for the acceptance workflow.
