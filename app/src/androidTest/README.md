# Android instrumented tests

The suite drives the debug app (`com.kimjisub.launchpad.dev`), its real Compose screens,
and native pad/chain views. Store tests supply a controlled catalogue to the real
`FBStoreActivity`; they do not need Firebase, network access, or production downloads.

`StoreDownloadAccountingDeviceTest` checks the real store download callback, the completion retry
file and JSON requests, including a broken transfer that resumes or restarts and counts only once
after saving. It uses a local HTTP fixture by default. Pass the instrumentation argument
`downloadAccountingBackend=demo-unipad` to use the Firebase emulators at `10.0.2.2:5051` (functions)
and `10.0.2.2:9051` (database), with project `demo-unipad`; it seeds and removes its own pack rows.
On a physical phone, reverse ports 5051 and 9051 with `adb -s <serial> reverse tcp:<port> tcp:<port>`
and also pass `downloadAccountingHost=127.0.0.1`. Both accepted hosts reach only local test servers.
On Android 17 and later the tests first grant the debug build `ACCESS_LOCAL_NETWORK`, without which
the system blocks the app from 10.0.2.2 (`DemoAccountingServer`).
That mode also checks response loss, replay from a fresh engine and atomic retry file, separate
receipts, missing and non-numeric counts, disabled issuance, clock changes, expiry and queue limits.
`DownloadAccountingProcessDeviceTest` has two ordered methods: Orchestrator ends the target process
after a committed request loses its response, then the next process resends the stored receipt.
It checks distinct process IDs and a single increment. Without the emulator argument, its remote
deduplication fixture uses app preferences; with it, it uses the demo server's actual receipts.
For manual debug-app checks, build with `-PdownloadAccountingEmulator` to select those same local
functions. Other debug builds omit accounting requests. Release builds require a Google Play
installer and a physical device before selecting the production accounting endpoint.

`PackStorageObservationDeviceTest` checks thirteen archive-name cases on both internal and default
external storage, plus cross-storage moves, ZIP backup roundtrips, deletion and reimport. It also moves a pack
written on internal storage with names that differ only in case or composition (as installs before name
allocation kept them) to the default external storage and back, and checks that a pack without such names
keeps its exact names. Reports are saved under
`pack-storage/internal` and `pack-storage/external`; include both when merging conformance results.
The default external observation takes precedence over internal or host passes. No speaker stream
is opened by this observation; native decoding and the selected original ZIP bytes are checked.

`PlayNoticeDeviceTest` presses Restore while the real restore-success notice is still
visible, without waiting for its timeout. It also checks that the notice sits beside the
menu, or, with no room beside it, that the menu's lowest row moves up clear of it, plus
complete text and the polite accessibility live region at 640 × 360 dp, with German at
200% text, in a narrow 360 × 320 dp window, at tablet width and with a right-to-left menu.
The resize case uses Android's accessibility timeout to keep the same notice alive
while closing/reopening the menu and narrowing/growing the display; it also scrolls
and presses the final menu row above the notice. The restore-tap case keeps the
normal timeout. Language, font size, display overrides and timeout are restored.
Captures start with `play_notice_`.

`ThemePreviewLayoutTest` checks narrow (180 × 260 dp), wide (320 × 120 dp), and square
(220 × 220 dp) preview areas. It requires the full pad grid and all eight chain buttons to fit,
with no artwork covering the logo. A logo-free case checks pads and chains without requiring
a logo. The real-screen check temporarily selects the default theme, saves a screenshot and
restores the saved selection. A separate case starts with the logo-free S Skin saved to check
that the real-screen check is independent of saved preferences and restores them. To check a
Pixel Fold emulator's physical displays, select `realThemePreviewShowsEveryPart` and pass
`-Pandroid.testInstrumentationRunnerArguments.themePreviewPose=open` or `closed`, plus
`-Pandroid.testInstrumentationRunnerArguments.themePreviewRotation=0` or `1`. These use the
Pixel Fold profile's device states (2 for open, 0 for closed) and restore the device-state
override and rotation settings afterwards.

The debug app sends no Firebase analytics, performance data or crash reports from its first
launch (`app/src/debug/AndroidManifest.xml`, `BuildConfig.CRASH_REPORTS`); it keeps network access, which
`StoreCancellationDeviceTest` needs for its local download server. `scripts/check_debug_telemetry_manifest.py` checks a merged manifest or the output of
`apkanalyzer manifest print` for an APK; pull requests run it on both build types.

System exit diagnostics are tagged `harness_test=true` in debug builds and remain local by default.
After reproducing one real system exit, relaunch to record it, close and relaunch once more to finish
the report session, then run `SystemExitServerCheckTest` with the instrumentation argument
`systemExitServerCheck=true` to upload pending reports once. Use a fresh debug install for this check
so no other test reports are queued. The test's default path checks that automatic collection stays off.

The real Store list and one real download are checked on the release candidate instead, by
`scripts/release_store_check.py`.

`scripts/ci-connected-tests.sh` saves `accelerometer_rotation` and `user_rotation` as found.
Auto-rotate, or a lock to the natural rotation, is kept for the run. A lock to any other rotation
(a phone left in reverse landscape, `user_rotation` 3 with auto-rotate off) is moved to the natural
rotation before the tests start (`rotation_prepared` in `device-settings.json` and the summary
line): below Android 13 a display size or density change re-locks it there, so the display tests
refuse it, and from it the landscape side-bar checks could not turn the display. A lock that does
not read back as natural stops the run. Its exit handler restores both after instrumentation has stopped,
including when a test fails; absent settings are deleted again. When a time limit or a signal
stops the run, Gradle ends but the instrumentation it started keeps running on the device and
could write the rotation again later, so the handler first force-stops Orchestrator, the app and
both test packages and waits until neither their processes nor the `am instrument` that started
them are left (`test_apps=stopped` in `ui-status.txt`). A package that cannot be stopped, or a test
process still running 10 seconds later, fails the run (`test_apps=failed`); the settings are then
still restored. When preparation stopped before reading the rotation, nothing is restored and the
summary says `rotation_restore=not_saved`. `device-settings.json` records
the initial values, the values before restoration and the read-back. A failed write or a read-back
that differs fails the run. This final guard also covers rotation written by instrumentation's
own disconnect after JUnit cleanup. `MidiSelectScreenTest` additionally restores the two
preferences after each screen fixture, outside Activity and locale cleanup.

`AudioOutputInterruptionTest` delivers `ACTION_AUDIO_BECOMING_NOISY` directly to the play
screen's receiver on the main thread; Android protects this system broadcast from app/shell
senders, and the test fails if the play screen no longer has that receiver. With a one-shot, a
repeating and an endlessly looping sound playing, it checks that the notice sends at least one
stop-all request and leaves no endless loop sounding; it does not check each sound type
separately. It also checks autoplay suspension and progress, no restart when the output is
closed and reopened (standing in for the engine moving to reconnected headphones) or audio
focus returns, new hand input, explicit resume on the speaker, unrelated actions, duplicate
delivery, denied audio focus and delivery after `onStop`. It also injects a failed output
reopen overlapping the interruption: returning audio focus cannot revive the song, and a fresh
request rejected by the failed engine is not counted as a sounding voice.
Its recording engine observes requests, not actual audio routing, physical headphones, Bluetooth,
USB audio, audible silence or the delay before sound stops. Device-to-device route changes are
left to Android's speaker-fallback notification rather than inferred from available devices.

For the deterministic release subset, coverage inventory, and signed-candidate limitations,
see [Base features](java/com/kimjisub/launchpad/basefeatures/README.md).

For shared-corpus observations, see [UniPack conformance](../test/resources/unipack-conformance/README.md).
The device checks include ten screen recorders (eight scenarios, two of them again with the press light) and thirteen file parser checks on internal storage.
A completed screen recorder remains an unverified corpus case; it is not a conformance pass.

`basefeatures.AutoPlayModeRestartTest` stops and immediately restarts autoplay, timed guidance,
and step practice three times per mode on the real play screen. Both mode changes share one main-thread
task, keeping the old completion behind the new selection. It checks the active runner, mode and
practice pad guides and captures each mode after its first restart. It checks neither sound requests
nor speaker output.

`basefeatures.AutoPlayWormholeTimingTest` checks the parsed 100 ms song-time move through
the real play screen and runners: the voice queue before a move, silence on an unmapped pad,
the destination page's light, step-practice hints, pause/resume, normal end, stop and closing
the screen. Step practice also presses the moving pad first, waits longer than the hand-input
move, follows the guide back, and checks that only the unplayed pad remains before advancing
to the next group. It records decoded sound requests using silent fixture files; it does not capture
speaker output. Exact 99/100 ms boundaries are checked with the parser's unit tests rather
than inferred from the time Android takes to deliver a physical tap.

`SafMigrationDeletionDeviceTest` runs the three file-source move routes on internal and app-specific external storage, including moves from internal to external storage. It checks source removal, copied pack contents, and preservation of a linked sibling pack where the filesystem supports symbolic links. It also moves packs from a backup folder into the app's storage, checking that a backup with a folder that cannot be read fails and stays in place. It uses file-backed `DocumentFile` destinations, so system document-provider permission handling is outside this check.

`UsbPeripheralPortsTest` opens real Android MIDI ports against `PeripheralMidiPeer`, a service
in a separate process of the test APK. It checks byte-stream round trips, exclusive input-port
occupancy, a missing light port, cancellation before a delayed open callback, peer process death,
final releases, and a MIDI identity request between two lights answered once as a Launchpad MK2. It also makes the peer stop reading, like a computer with no program reading
MIDI, and checks that the release and overflow deadlines still hand the connection back. The production endpoint filter rejects this virtual service. These checks do
not establish USB peripheral support, desktop compatibility, or USB cable latency.

`LargeTextLayoutTest` checks both languages at default and enlarged text sizes. Below API 30,
it checks the download and import actions and requires the recovery action to be absent; from
API 30 it also checks the recovery action's rendered text. `ZipThemeResourcesTest` creates its
WebP fixture with the legacy encoder below API 30, so the alias and extension check runs there too.

`AppUpdateWrappingTest` changes only size and density through API 34, letting the phone app's
landscape orientation turn the display. The `wm user-rotation` read-back used to save and restore
the rotation preference is available from API 31; API 30 only has a write-only
`wm set-user-rotation` command. Through API 34 the navigation bar, rebuilt after a density
change, re-locks a locked rotation to the one the display shows, so the test locks rotation only
from API 35, and waits for the window configuration from API 33. On API 33 and 34 a rotation
already locked is refused before anything changes. Below API 33 the size-and-density path runs
only when auto-rotate is on or the rotation is locked to 0, which that re-locking leaves
unchanged; another lock is refused before anything changes. Every version still
checks the activity's density and font scale and the rendered text layout. `DisplaySettings`
reads the window configuration in both the Android 12 layout (the display's configuration printed
before its `Display:` line, rotation as `mRotation`) and the later one (`mDisplayRotation`).

`LibraryAndFileTest.launcherEmptyLibrarySettingsThenPopulatedLibrary` grants legacy storage
access before checking that every workspace the app reads is empty, including `Documents/Unipad`
below API 30. Remaining packs cause a precondition failure that names their full paths; the
check never deletes them. `emptyLibraryPreconditionRejectsPacksInEveryWorkspace` creates a
temporary pack in each available workspace and checks both that diagnostic and preservation of
the pack's contents, then removes only its own fixture.

`ComputerPadPortLoadTest` drives the computer pad screen against the same peer, which also sends
lights on request and reports how many bytes reached its press port. Ten connect–disconnect rounds,
each with a tap, a pad held through the disconnect and a light, carry no light and no late press or
release into the next round. All 80 positions show every palette color 0–127 and turn off by note off
at any velocity, note on 0 and CC 0, with no byte sent back. A flood of 40,000 lights leaves the main
thread answering within Android's five-second input limit and each position at its last color, and
a press right after still goes out. `touchToSendCallTimesInsideThePhone` injects 10,000 press–release
pairs at 100 a second (about two minutes; `-Pandroid.testInstrumentationRunnerArguments.computerPadLatencyPairs=<n>` changes the count) and
saves the time from the window receiving each touch to the MIDI send call as
`computer_pad/touch_to_send.txt`; only missing or reordered messages fail it. On an emulator these
times are the emulator's. The check with a real phone and computer is
[docs/computer-pad-usb-check.md](../../../docs/computer-pad-usb-check.md).

## Run on a borrowed device

Use JDK 21 and the Android SDK. Borrow a test device, preferably a real phone, and set
`ANDROID_SERIAL` to the serial printed by the lending tool. In the commands below, replace
`<serial>` with that same value. Use emulators only for OS compatibility checks or screen shapes
unavailable on phones. Do not create, wipe or stop a shared device yourself; use your
lending tool to borrow and return it.

For the base-feature subset on Android 12+, use the [base-feature commands and explicit skip
list](java/com/kimjisub/launchpad/basefeatures/README.md#run-only-this-suite). The older
`run-base-features.sh` entry still requires API 33+.

The browser fallback check requires an installed and enabled browser that handles
`https://play.google.com/store/apps/details` links. It also runs on devices with the Play Store:
`AppUpdateNoticeTest.storeOpensInABrowserWithoutPlay` temporarily disables its active handler
and restores its saved per-user enabled state in `finally`. A missing browser fails the check.
Before running, check that the following command lists an active browser for user 0.
Query an installed browser explicitly because a preferred app can hide browsers from an implicit
query. This example checks Chrome; replace its package name for another browser.
On API 24 through 28, remove `--query-flags 131072` because the older shell does not support it:

```bash
adb -s <serial> shell cmd package query-activities --components --user 0 --query-flags 131072 \
  -p com.android.chrome \
  -a android.intent.action.VIEW \
  -d 'https://play.google.com/store/apps/details?id=com.kimjisub.launchpad'
```

Do not count skips or missing tests as a passing run. The fake Play update manager tests
run without a Play Store install or network access. The browser check force-stops browsers before
reaching the app's failure notice, then checks that its store action brings a browser to the
foreground without waiting for a network response. The handler tests save package enabled states,
including inactive handlers, and the active handler list. Below API 29 the tests query the package
API with the same flags because the older shell cannot accept query flags. From API 29 onward they
use the shell, which also avoids package visibility filtering on API 30 and later. Both paths
query each installed package explicitly: domain preferences can hide browsers from an implicit query
even with `MATCH_ALL`. The installed package list comes from the shell and must contain only
`package:name` lines. Each activity query must return component lines (`package/class`) or exactly
`No activities found`.
Unexpected or empty output fails the query. After restoration, they read the device
again and compare both with the saved values. A separate test deliberately fails an assertion after
disabling the handlers and checks that restoration succeeds while preserving the original failure.
`storeHandlerQueryRejectsErrorsInsteadOfReportingNoApps` preserves this distinction with the
unsupported-option output, a package-manager error, component lines followed by an error and empty output.

Use that serial as `ANDROID_SERIAL` so no other connected device is touched. Run from this repository. Keep the APKs
installed after the check: uninstalling deletes every pack in the debug app's storage.

```bash
ANDROID_SERIAL=<serial> ./gradlew :app:connectedDebugAndroidTest :design:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true --console=plain

# A focused check; the final verification must still run both complete suites.
ANDROID_SERIAL=<serial> ./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.StoreTest --console=plain
```

To check several classes or methods in one run, name them to the runner script. Gradle passes
only the first class of a comma-separated `class=A,B` to the device and still reports success,
so do not use that form. The script runs the selection as one anchored `tests_regex`, then
fails unless the JUnit XML lists every `@Test` of each selected class (or each selected
`Class#method`), no other test, and no failure, error or skip. It records per-selection counts
and reasons in `.ci-results/ui-status.txt`. Like the complete run, it uninstalls both apps first.

```bash
ANDROID_SERIAL=<serial> bash scripts/ci-connected-tests.sh \
  com.kimjisub.launchpad.UniPackLegacyArchiveDeviceTest \
  com.kimjisub.launchpad.unipack.SoundNameCaseDeviceTest#internalStorageChoosesTheExactNameFirst
```

To test APKs built on another computer without building here, see
[Testing a build made on another computer](../../../scripts/PREBUILT_TESTS.md).

Debug variants request AGP's device code preparation before execution using
`android.experimental.force-aot-compilation`. This retains a fresh Orchestrator process per
test, the same APKs, all assertions, and normal release variant configuration. The offline
API 35 run without preparation captured startup ANRs during instrumentation DEX loading and
verification, before four tests entered their bodies. Android may use its debug-compatible
verification filter rather than native optimization; the purpose is to finish code validation
before starting the timed app process. This functional suite is not a cold-start benchmark.
The property is also used by the [AndroidX benchmark plugin](https://android.googlesource.com/platform/frameworks/support/+/refs/heads/androidx-main/benchmark/gradle-plugin/src/main/kotlin/androidx/benchmark/gradle/BenchmarkPlugin.kt).

Repeat the exact complete-suite command three times. Each invocation must execute the connected
tasks; reports must show zero failures and zero skips. A comma-separated class selector executes
only its first class; run several focused classes through `scripts/ci-connected-tests.sh` as shown
above. The complete-suite command deliberately has no selector. Archive the XML and raw runner output
between runs because the next invocation overwrites them. Gradle tasks marked `SKIPPED` are not
skipped JUnit tests; use the test report totals. Do not add `@Ignore`, assumptions, class exclusion
filters, or weaker assertions to hide a failing screen test. The base-feature API-specific
assumptions listed in its README remain separate skips and never count as passes.

Reports for each module: `<module>/build/reports/androidTests/connected/debug/index.html`.
Raw results and logcats: `<module>/build/outputs/androidTest-results/connected/debug/`.
Screenshots are kept in the shell-owned `/data/local/tmp/unipad_tests` on the borrowed device,
which survives uninstalling both the target and test applications. `BaseUITest` uses the root;
feature screens use `basefeatures-captures/`, readiness failures use
`activity-readiness-captures/`, Store cancellation uses `store-cancel-captures/<prefix>/` and Store download progress uses
`store-progress-captures/<prefix>/`.
`scripts/ci-connected-tests.sh` empties this root before the tests start (a run that cannot
empty it stops) and copies it to `<results>/captures/` when it ends, pass or fail;
`<results>/captures-pull.txt` says what was copied. Each run replaces `<results>/captures/`, so give
every batch of a split run its own `CI_RESULTS_DIR`. Without that script, clear the root
before each run and pull it with `adb -s <serial> pull /data/local/tmp/unipad_tests` after
the complete run and before returning the device. The capture helper stages files in app-writable external storage, copies
them as shell and removes the staging file; it checks that each preserved file is nonempty
and has the same byte count as its source. Android 11 keeps the app's external folder closed
to the shell, so the helper opens that folder for traversal and the staged file for reading
before the copy. The catalogue fixture does not disable other application network clients.
If a check requires an offline device, save and restore its network settings and use a
transport that survives disconnection. Keep the connection used by wireless ADB available.

After Gradle has uninstalled the debug app, check these files from that run still exist:

```bash
adb -s <serial> shell pm list packages com.kimjisub.launchpad.dev
# The target and test packages must no longer be listed.
for capture in settings-english-language-row file-import-result store-downloaded; do
  adb -s <serial> shell test -s "/data/local/tmp/unipad_tests/basefeatures-captures/$capture.png" || exit 1
done
```

After these checks, restore the original network state and return the borrowed device.

Debug verification configures without `keystore.properties`; never copy real signing
credentials. Release signing still requires a real local key and is outside this verification. Pull requests run `.github/workflows/unit-tests.yml`; use its fake Firebase fixture
(`cp .github/fixtures/google-services.json app/google-services.json`) locally. Run debug assembly,
all debug/release Kotlin compiles, `lint`, and both modules' available unit tests locally.

## Practice mode transitions

`basefeatures.PracticeTransitionTest` checks step practice → autoplay → step practice,
including a chain wait, and compares recovered pad lights with ordinary autoplay. It identifies
each decoded sound request separately and checks the pad view's rendered colour. Four lock/unlock
cases cover 1 s and 10 s interruptions before a partial chord, including the final chord. The fixtures
keep lights and later notes far enough apart for screen automation; exact 5000 ms note spacing and
the 800 ms timed-guide boundary are checked with a controlled clock in
`PlayActivityViewModelPracticeTransitionsTest`. `PlayActivityViewModelStepToAutoPlayTest` also checks
pack-light requests and guide removal across its 72 transition cases.

Run the screen checks with their neighbouring playback regressions:

```bash
ANDROID_SERIAL=<serial> bash scripts/ci-connected-tests.sh \
  com.kimjisub.launchpad.basefeatures.PracticeTransitionTest \
  com.kimjisub.launchpad.basefeatures.StepToAutoPlayTest \
  com.kimjisub.launchpad.basefeatures.AutoPlayChainWaitTest \
  com.kimjisub.launchpad.basefeatures.PlaybackInterruptionTest
```

## How controls and data are located

- Launch helpers await the requested activity's completed `onCreate` lifecycle event before
  existing accessibility/screen assertions. They retain the former `startActivitySync` launch
  bound (45 seconds) without waiting for global queue idleness.
- Every launch to Main (`launchToMainActivity`, used by `launchToMainScreen`, `AppLaunchTest`,
  the Settings relaunch and the Store startup check) waits up to 45 seconds for `MainActivity` to
  resume, then 20 seconds for its window and 20 seconds for its content. The window wait uses
  `ActivityReadiness` to require a laid-out, focused main activity or an app-owned focused dialog. Splash finishes before
  Main starts, so a window wait right after launch would end in that gap on a slow device.
- Readiness failures save the screenshot, resumed activity state, focused windows and hierarchy
  under `/data/local/tmp/unipad_tests/activity-readiness-captures/`.
- Selecting the test pack waits 20 seconds for its detail panel; Import waits 15 seconds for the
  system file picker and saves a `file_picker_not_opened` screenshot when it does not open.
- `AnrDialogWatcher` runs during every `BaseUITest` test and presses Wait on the system
  "isn't responding" dialog, logged under the `AnrDialogWatcher` tag. On a stalled emulator a
  background job can miss its deadline and the dialog would otherwise cover the app until the
  current wait runs out.
- Store transition waits treat a temporarily absent Compose root as an empty pending result,
  then still require the exact store list and its displayed state within the same deadline.
- `BaseUITest` writes `TestUniPack` before each test: an 8x8 pack with two chains, LED,
  AutoPlay and silent WAV files. No existing user pack is selected or deleted.
- Main's pack row/detail use `main_pack_<folder>` / `main_detail_<folder>` semantics tags,
  exported as resource IDs for the shared UI Automator helper. Selection waits for the exact
  pack detail and retries a refreshed row only while that detail is absent.
- `SoundDurationDeviceTest` and `AutoMappingDeviceTest` resolve confirmation, fit, restore and
  missing-backup text through `BaseUITest.str` and the app's string resources. They keep the
  device/app language unchanged, including on Korean phones; autoplay file and backup
  assertions are identical in every language. Mapping menu clicks wait for save/restore
  message bars to leave the bottom rows before tapping, including when restoring twice.
  Two scenarios instead press Restore while its message bar is still up, and check that the
  bar lies wholly over the open menu, clear of every pad left visible: one on the
  device's own screen, one with the screen set to a tablet size (`wm size 1000x1600`,
  `wm density 266`, about 960 x 600 dp) and put back afterwards. A third sets a small split-screen
  size (`wm size 1080x1140`, `wm density 420`, about 434 x 411 dp in landscape): it checks that the Restore row has moved up
  clear of the bar and that pressing it opens its confirmation while the bar is up.
  On Android 10 and later, two scenarios extend the accessibility message timeout to 20 seconds
  and confirm Restore while the mapping bar is still showing. One taps the exposed top of the row
  to isolate the queued restore's position; the other requires the entire row to clear the mapping
  bar and taps its centre. The restore bar must leave the Restore row pressable even as it replaces
  the preceding bar. The timeout setting and window size are restored afterwards.
  Two scenarios press Back while a bar is up and read every frame of the closing menu: the bar must
  go at once, the menu rows must slide out without dropping, and a bar still waiting behind the one
  whose Undo was pressed must not show over the pads afterwards. Another taps Undo again while its bar
  slides out and requires the autoplay from before fitting to stay. These three slow animations down
  themselves (`withSlowedAnimations`), because Gradle runs device tests with animations off.
- Settings, Theme and other Play controls use translated text/content descriptions. Old FAB and `fragment_panel` IDs are gone. Back in Play opens/closes the option
  panel; Quit returns to Main.
- `StoreTest` uses `createEmptyComposeRule` with the activity's real semantics tree. Tags
  `store_list`, `store_pack_<Firebase child key>` and `store_detail` identify the list, the exact
  row and its detail. The test checks the title and producer inside the detail, as well as the
  Download affordance. It scrolls to a known final row and verifies the row's bounds against
  system bar/cutout insets. No control is guessed by its coordinates.
- `StoreCatalog` is an activity-scoped Koin factory. Production always uses
  `FirebaseStoreCatalog`, retaining the original Firebase child/count subscriptions, key fallback,
  error handling and detach on activity destruction. Tests replace only this factory with 30
  uniquely named packs and restore the default factory and previous count afterward.
- Play options use `play_options` and `play_option_<R.string id>` tags, exported as resource IDs.
  Opening waits until the panel's full width is visible; closing waits until it is gone. Option
  lookup refetches the scroll panel and searches for the exact row with a visible switch.
  Segmented Play Mode buttons use a separate text lookup; they are not switch rows.
- Pads/chain buttons are native views without accessibility IDs. Helpers read actual `PadView` /
  `ChainView` bounds on the main thread and send device taps to those bounds. They do not infer
  pad geometry from unnamed accessibility buttons or wait for accessibility idle on every pad tap.
  The tap-order test also reads the native text views.
- Wait for an observed state, then assert it. Compose actions synchronize with recomposition;
  UI Automator helpers refetch nodes that went stale and use a 500 ms global idle wait,
  restored after each test. LED/AutoPlay animations can keep the screen busy indefinitely;
  all explicit state waits and assertions retain their original timeouts and expectations.
  Failure-only label collection avoids consuming the entire AutoPlay while building diagnostics.

## Screen test inventory

| Class and test | What it verifies |
|---|---|
| `LargeTextLayoutTest.englishDefault` / `koreanDefault` | Default font scale 1.0 and density 420: producer, totals, pack history/properties and scrollable footer text remain readable and Theme opens. Fixed dates and short-metadata captures support pixel comparisons. |
| `LargeTextLayoutTest.englishLarge420` / `koreanLarge420` | Font scale 2.0 (drawn at the app's 1.3 cap, which the test checks on the activity), density 420: logo/version do not overlap, multi-digit capacity and pack dates/properties remain readable, footer actions are reachable and Theme opens. |
| `LargeTextLayoutTest.englishLarge540` / `koreanLarge540` | Font scale 2.0 (drawn at the 1.3 cap), density 540: the same line-bound and scroll checks at the largest phone display size. Each case restores app locales, font scale and any density override in `finally`. |
| `SearchKeyboardLayoutTest.importButtonIsFullyReachableAboveKeyboardAtDefaultFont` / `importButtonIsFullyReachableAboveKeyboardAtLargestFont` | Types a matching search at font scales 1.0 and 2.0 (the activity draws 2.0 at the 1.3 cap), keeps the keyboard open, and injects physical drags to reveal the import action. Requires the full measured button height and width to remain visible above the actual keyboard inset; clipped bounds alone cannot pass. Gboard's one-time "Keyboard font size updated" notice is closed with its OK button before the keyboard is measured (`basefeatures.KeyboardNoticeTest`). Keeps the search-close, Store and import controls available while typing, verifies search-close works with the keyboard open, and restores an unset font scale by deleting the setting. Saves before/after screenshots and drag coordinates. |
| `PackFoldersTest.packsAreFiledRenamedAndTakenBackWithoutTouchingTheirFiles` | Makes a folder, fills it with two packs from all packs, searches inside it, is refused a taken name, renames it, deletes it and takes that back. The packs' files, times, bookmark and play count stay the same, a new store reads the same folders from the record, and a filed pack plays. |
| `PackFoldersTest.aRefusedWriteKeepsTheFoldersAndThePicks` | Takes the write permission from the folder record while moving a pack: the record, the picked pack and the chosen destination stay, and the same move works once writing is possible. |
| `PackFoldersTest.theFirstScreenNamesTheWayToTheFolders` | The first list says "Folders" with a folder icon, as Back leaves the app from there; once another list was open an arrow takes its place and Back leads to the folders too. |
| `PackFoldersTest.anImportedPackIsChosenWithoutPlayingItsPreview` | Imports an archive and closes its result: the pack's row is chosen, its panel and the notice are shown, and its preview does not start. With the media volume at 0 no preview starts by itself, so there only `PackPreviewControllerTest` and `MainActivityListLedTest` prove the silence. |
| `PackFoldersTest.deletingAFolderSaysThePacksStayEvenInLargeText` | On a 640 × 360 dp screen with text at 1.3 and a long folder name, "Your packs are kept" is whole in the folder deletion dialog. |
| `PackFoldersTest.aBrokenRecordLeavesAllPacksPlayableAndIsNotOverwritten` | Starts with a cut-off folder record: all packs are listed and play, the folders say they cannot be read instead of showing none, and the file is left as it was. |
| `PackFoldersTest.takingADeletionBackLeavesWhatChangedMeanwhile` | Deletes a folder, then files one of its packs elsewhere and makes a folder of the same name as another window would, and takes the deletion back: the folder returns as "연습 (2)" with the two untouched packs, and the notice counts the one that stayed. |
| `PackFoldersTest.aPackReplacedOutsideTheAppAsksForItsFolderAgain` | Puts a copy of a filed pack in its place, as a file manager does: the copy is unfiled and reported, the other packs keep their folder. |
| `SearchKeyboardLayoutTest.unsetFontScaleIsRestoredAfterSearch` | Prepares an unset font scale inside the running test, runs the large-text search scenario, and requires the setting to be absent afterward. The previous cleanup command leaves scale 2.0 behind and fails this check. |
| `SystemExitPolicyDeviceTest.anrReasonIsRedactedOnTheDevice` | Builds the exit text redaction with Android's own regex engine, which rejects some patterns the JVM unit tests accept, and checks that intent data is removed from an ANR reason. |
| `TombstoneReaderDeviceTest.crashingThreadFramesAreReadOnTheDevice` | Reads a native crash record with Android's own regex engine and keeps only the crashing thread's library and function names; a user's file name is not kept. |
| `InstallIdDeviceTest.anInstallIdIsSeenThenDeletedAndNotAskedForAgain` | The Installations SDK keeps its ID where the app looks for it; deleting it leaves none, and deleting again writes no file. Needs a network. |
| `RecordingQueueDeviceTest.aQueuedRecordIsDeletedWithItsPayloadAndTheQueueStillWorks` | The transport SDK keeps the records waiting to be sent where the app looks for them; deleting them leaves none, also of a large payload, and the SDK can queue again. The record is for an address that cannot exist. |
| `SystemExitServerCheckTest.debugCollectionRequiresAnExplicitServerCheck` | Debug crash collection stays disabled; an explicit argument uploads pending reports for a one-off system exit check. |
| `AppLaunchTest.testAppLaunch` | Launch and remain running after permission handling. |
| `AppLaunchTest.testSplashScreenTransition` | Startup reaches the current main screen. |
| `AppLaunchTest.testSplashFooterStaysAboveNavigationBar` | Splash copyright is above the navigation bar, then startup reaches Main. |
| `AppLaunchTest.testMainScreenElements` | The seeded pack is present on Main. |
| `AppLaunchTest.testNavigationFlow` | App remains running after taps in the lower screen area (smoke check). |
| `AppLaunchTest.testPermissionHandling` | App remains usable after launch permissions are handled. |
| `AppLaunchTest.testPlayActivityNavigation` | Select the pack, enter Play, Back opens options, Quit returns to Main. |
| `MainActivityTest.testMainNavigationButtonsAndSettingsReturn` | Current Store/Import/Settings buttons exist; Settings opens and returns. |
| `MainActivityTest.testMainScreenSorting` | Each sort method is saved/shown; order toggles and restores. |
| `MainActivityTest.testSortNamesFollowAppLanguageChange` | Switching UniPad to Korean through the per-app language setting turns the sort bar and its list Korean at once and after a relaunch. API 33+ (per-app language); API 35 full runs do not skip it. |
| `MainActivityTest.testRefreshWaitsForDeletionEvenWhenAnEarlierReadFinishes` | Hold a real list scan and deletion at file-operation gates; completing the old scan cannot start queued reads until deletion finishes. |
| `MainActivityTest.testLaunchAndRecreateReadThePackListOnce` | Opening Main and recreating it read the pack list exactly once each. |
| `MainActivityTest.testReturningToMainReadsThePackListOnce` | Each return from Store and Settings reads the pack list exactly once. |
| `MainActivityTest.testStoreActivityNavigation` | Store opens from Main and Back returns. |
| `MainActivityTest.testPreviewControlShowsItsNameOnLongPress` | A long press on the chosen row's preview control shows its name. |
| `MainActivityTest.testAnotherAppsSoundComesBackAfterAPreview` | Another holder of audio focus is paused by a preview and given the focus back when the preview is stopped by its control and when it ends by itself. |
| `MainActivityTest.testAnotherAppTakingTheSoundEndsAPreview` | Another holder taking audio focus during a preview, for a moment as a call does or for good, ends the preview; the first holder gets the focus back only after the former. |
| `MainActivityTest.testAnotherAppsSoundStaysOutWhenThePreviewGivesItBackForGood` | The way a preview gives audio focus back when headphones are pulled out: another holder is stopped and, from Android 9, not given the focus again. |
| `MainActivityTest.testAnotherAppsSoundStaysOutWhenPlayFollowsAPreview` | Play pressed during a preview: another holder of audio focus gets a pause, then a stop, and no focus in between. |
| `MainActivityTest.testAnotherAppsSoundComesBackWhenThePlayScreenNeverOpens` | Play pressed during a preview while no play screen opens: another holder of audio focus stays paused, and gets the focus back once the app is left. |
| `MainActivityTest.testUnipackDeletion` | Confirmed delete removes files/history, preserves another history, and reinstall resets history. |
| `MainActivityTest.testUnipackDeletionCancel` | Cancel preserves files and history. |
| `MainActivityTest.testUnipackDeletionFailureKeepsHistory` | Deleting a pack the app cannot empty reports an error and keeps history; fixture failure is an assertion, not a skip. |
| `MainActivityTest.testTestPackInstallClearsLeftoverDeletionFixture` | Installing the test pack removes a deletion failure fixture left by a stopped run, including one stranded mid-step. |
| `SettingsTest.testSettingsActivityNavigation` | Settings opens and returns to Main. |
| `SettingsTest.narrowWindowLeavesTheSettingsContentReadable` | With the display set to about half a phone's width (as in split screen) and restored after, the settings categories become named icons, the storage rows keep their names on one line with the app storage mark at least 10 dp wide beside the count, and the theme list keeps the default theme's name at least 60 dp wide. |
| `SettingsTest.testSettingsModification` | Tap-order setting changes its switch and preference; category navigation works. |
| `SettingsTest.testSettingsPersistence` | Changed slide setting survives cleared-task relaunch. |
| `SettingsTest.showFirstPlayTipsAgainOpensNothingAndChangesNoOtherSetting` | Settings › Play's first row turns both first-play tips back on without opening anything or changing another setting. |
| `SettingsTest.testInfoRowsFollowDeviceLanguage` | Language/push identifier hints use translated resources. |
| `SettingsTest.testLanguageRowOpensSystemAppLanguageScreen` | On API 33+ the language row opens the system's language screen for UniPad, which lists Korean (any entry starting with `한국어`, since Samsung adds the region) and stays open; Back returns to Settings. Below 33 tapping it leaves Settings open. |
| `SettingsTest.testLinksWithoutHandlingAppKeepSettingsOpen` | Missing URL/mail handlers leave Settings open with an error. If the system enables a disabled handler again at the tap (Samsung re-enables Gmail), that tap is not counted: the handler is closed and disabled again and the tap repeated, at most three times, and a handler that keeps returning fails the test. |
| `SettingsTest.testOpenSourceLicenseRowOpensLicenseList` | The license row opens the library's current license screen, which shows the bundled list; Back returns to Settings. |
| Every `BackupFolderTest` case | Starts with Documents/Unipad holding one backed-up folder and no saved folder or permission; removes both after. |
| `BackupFolderTest.connectMakesTheMissingFolderBeforeThePickerOpens` | With no Documents/Unipad, Connect makes it before the system folder picker opens in Documents; choosing it there connects it. On Android 10 it checks App Storage and the absence of folder backup settings instead. |
| `BackupFolderTest.settingsAsksForTheFolderAgainWhenItsPermissionIsGone` | A saved backup folder whose permission is gone shows Connect again, not Disconnect. On Android 10, which has no folder backup settings, Storage shows App Storage and offers neither Connect nor Disconnect. |
| `BackupFolderTest.disconnectAfterThePermissionIsGoneKeepsSettingsOpen` | Connect Documents/Unipad through the system folder picker: the folder and its lasting read/write permission are saved, the recovery offer counts the one backed-up folder and Later closes it. Disconnect after its permission is gone forgets it and Settings stays open. On Android 10 it checks App Storage and the absence of those settings instead. |
| `BackupFolderTest.settingsCountsOnlyFinishedBackups` | With a folder and a ZIP a killed export left beside the backed-up folder, connecting Documents/Unipad in Settings offers to restore 1 pack and the folder row counts 1; once the backed-up folder is gone, the row counts 0 after returning from Restore. On Android 10 it checks App Storage and the absence of those settings instead. |
| `BackupFolderTest.restoreAsksForTheFolderAgainWhenItsPermissionIsGone` | Restore offers Grant Access again for a saved folder whose permission is gone. |
| `BackupFolderTest.restoreRefusesAFolderOtherThanUnipad` | Choosing Documents itself from Restore is refused: nothing saved, no permission kept, Grant Access still offered. |
| `BackupFolderTest.restoreAcceptsTheUnipadFolder` | Opening Unipad in the picker shows the backed-up folder that Documents does not; choosing it from Restore saves it with lasting read/write permission and lists the backed-up folder. |
| `BackupFolderTest.movesIntoTheConnectedFolderTakeThePackName` | With Documents/Unipad connected from Restore, moves a pack into it as a folder and as a ZIP through the system documents provider: each backup holds exactly the pack's name and contents, and the source is removed. A partial entry a killed export left is not listed for restore and is removed by the next export; another hidden file stays. A pack whose name a file in the folder already holds is not moved: its source stays whole and no partial entry is left. |
| `BackupFolderTest.aRestoreLeftHalfwayWaitsAndFinishesOnReturn` | Twelve packs of 60 files are moved into Documents/Unipad, then restored to App Storage from the Restore screen, which keeps the display on while the restore runs and lets it turn off again once it ends. Hiding the screen during the restore holds it between files: after the file in progress, nothing more is written for four seconds and some packs are still missing. Coming back shows that the restore is continuing and ends with every pack complete and no partial copy in the staging folder. |
| `BackupFolderTest.aRestoreGoesOnWhenTheFontSizeIsRaisedPastTheCap` | A twelve-pack restore from Documents/Unipad is left, the system font size is raised to 2.0 and the screen is shown again: the Restore screen is not recreated and follows the system's 2.0 while the restore runs, the restore ends with every pack whole and no partial copy in the staging folder, the result stays on screen, and the next screen opened draws at 1.3. |
| `BackupFolderTest.settingsWithoutFolderPickerReportsIt` | With the folder picker disabled, Connect shows a message and Settings stays open; the picker is enabled again after. On Android 10 it checks App Storage and the absence of those settings instead. |
| `BackupFolderTest.restoreWithoutFolderPickerStaysOpen` | With the folder picker disabled, Grant Access leaves Restore open. |
| `BackupFolderTest.themeImportWithoutFilePickerStaysOpen` | With the file pickers disabled, theme ZIP import leaves the theme screen open. |
| `BackupFolderTest.packImportWithoutFilePickerStaysOpen` | With the file picker disabled, Import leaves Main open. |
| `ThemeTest.testThemeActivityNavigation` | Open themes, apply an available alternate theme, open Add, and return; restore original theme. Refetch Apply during preview recomposition and require the stored selection within the existing deadline. |
| `CoverScreenOrientationDeviceTest.screensTurnWithTheDeviceOnlyOnACoverScreen` | Main, settings, MIDI connection, theme and store each ask for sensor landscape on a phone. On a sideways foldable emulator (Android 16 QPR2 or later, which lists the built-in screens) each is opened folded, unfolded and folded again: folded it leaves the orientation to the device, unfolded it asks for landscape. |
| `ThemePreviewLayoutTest.narrowPreviewShowsEveryChainButton` | In a 180 × 260 dp preview, all eight chain buttons and the full pad grid fit beside the logo. |
| `ThemePreviewLayoutTest.widePreviewShowsTheWholeLogo` | In a 320 × 120 dp preview, pads and chains fit without covering or clipping the logo. |
| `ThemePreviewLayoutTest.squarePreviewShowsPadsChainsAndLogo` | In a 220 × 220 dp preview, pads, chains and logo stay fully inside the preview. |
| `ThemePreviewLayoutTest.logoFreePreviewShowsPadsAndChains` | A narrow preview without a custom logo keeps the complete pad grid and all eight chains visible, with no logo node. |
| `ThemePreviewLayoutTest.realThemePreviewShowsEveryPart` | The real theme screen shows the complete default preview, captures it and restores the original theme selection. Optional fold pose and rotation arguments check the selected physical display. |
| `ThemePreviewLayoutTest.realThemePreviewRestoresSavedLogoFreeTheme` | With S Skin saved, the real-screen check still validates the default preview and restores S Skin afterwards. |
| `StoreTest.testStoreActivityNavigation` | The store tab opens with the fixture installed and Back returns to the library tab. |
| `StoreTest.testStoreUnipackBrowsing` | Scroll both ends, select a known row, verify its detail, close detail then Store. |
| `StoreTest.testStoreLastRowClearOfSystemBars` | Final row is outside system bars/cutouts and opens the correct detail. |
| `StoreTest.testStoreDetailHasNoWebsiteButton` | A store entry's detail offers no website button: entries carry only their download address. |
| `StoreTest.testNoPermissionDialogBeforeDownload` | On API 24–29, only required storage permissions are granted as test setup. Real launcher starts Splash, then Main/Store/detail browsing without dismissing permission dialogs. On API 33+, the test first grants notification permission to reproduce a prior download, then revokes it without killing the test process before startup; permission remains denied after browsing. Lifecycle assertions prevent bypassing Splash. |
| `PlayActivityTest.testPlayActivityControls` | Feedback/LED controls toggle; AutoPlay transport appears and Play/Pause changes. |
| `PlayActivityTest.testPlayActivityChainSwitching` | Chain controls can switch while Play remains active. |
| `PlayActivityTest.testPlayActivityRecording` | Recording setting toggles and play input remains available. |
| `PlayActivityTest.testPlayActivityVolumeControl` | Hardware volume changes and pad taps keep Play active. |
| `PlayActivityTest.testPlayActivityAutoPlayControls` | Pause, Next, Previous, Resume and disable use current transport controls. |
| `PlayActivityTest.testPlayActivityPadViewPatterns` | Corners, lines, diagonals, ring, rapid, grid, spiral and zigzag input keep Play active. |
| `PlayActivityTest.testImportOpensPickerAndCancelReturnsToMain` | Current Import opens the system picker; cancel returns to Main. No longer ignored. |
| `PlayActivityTest.testReconnectOpensDeviceSelectionFromSettings` | Settings reconnect opens device selection and returns. No longer ignored. |
| `ZeroDurationLedTest` | Maximum finite repeats with no delay, zero delay or negative delay finish with their final lights and allow the next pad to play. |
| `PlayActivityTest.testPlayActivityLEDAnimation` | LED/feedback options and repeated pad input keep Play active. |
| `PlayActivityTest.testPlayActivityTraceLogFeature` | Trace Log toggles through input and chain changes. |
| `PlayActivityTest.testTapOrderNumbersNeedTraceLogSwitch` | Exact tap order numbers occur on the expected pads only with Trace Log enabled. |
| `basefeatures.PerformanceChoicesTest.reopenedPackStartsWithEmptyTracesAndRecordingOff` | A pack opened again starts with no traces on any chain and Trace Log off; presses on either chain leave no trace until it is turned on. |
| `PlayActivityTest.testPlayActivityUIVisibilityFeatures` | Hide UI hides/restores Menu; Back still reaches options; watermark switches restore. |
| `PlayActivityTest.testPlayActivityRecordingClipboard` | Stopping recording copies chain and touch commands to the clipboard. |
| `PlayActivityTest.testPlayScreenStaysClearOfSystemBarsAndCutout` | Pad grid, chains, Menu and Quit stay within the safe area. |
| `PlayActivityTest.testPadGridStaysCentredWhenTheWindowChanges` | Under resizes and rotations (20:9 with a punch-hole camera on either side, 16:9, split screen, upright tablet), the pad grid stays within 1 dp of the app content's centre line; content edges must match the window or system bar/cutout boundaries and pads, chains, Menu and logo stay in the safe area without covering each other. Unsupported forced rotations are reported as unverified while the actual layout is still checked. |
| `PlayActivityTest.testStretchedPadsStayCentredWhenTheWindowChanges` | The same check for a pack with stretched pads (`squareButton=false`). Presses at each pad's edges and corners are checked by `basefeatures.PadEdgeTouchTest`. |
| `PlayActivityTest.testEveryChainOfASmallPackWithManyChainsCanBeSelected` | A 4×3 pack with 24 chains shows every chain button inside the safe area, clear of the pads, in normal and Pro light mode; selecting chains 24, 5 and 18 and pressing the first pad is recorded. |
| `PlayActivityTest.testRightOnlyChainsKeepTheirSizeInANarrowWindow` | A 4×4 pack with eight chains keeps pad-sized chain buttons in a narrow resizable window; all eight chains, pads, menu and logo stay clear. |
| `PlayActivityTest.testBoundsOutsideTheResizedWindowNeverCountAsSettled` | Stale accessibility bounds outside the resized window never become a valid observation. |
| `PlayActivityTest.testBoundsWaitForTwoMatchingReadingsInsideTheResizedWindow` | Ignore stale, missing and single fresh readings; require two matching bounds inside the current window. |
| `PlayActivityTest.testSettledMenuOutsideTheSafeAreaStillFails` | The same safe-area verdict used by the window-change checks rejects a settled menu under a system bar and accepts one inside the safe area. |
| `PlayActivityTest.testContentCentreAcceptsSystemInsetsButRejectsAppInsetsAndDisplacedPads` | The device-free geometry rule accepts window-sized or system-inset content and rejects extra app insets and displaced pads; JVM tests also cover every edge and the 1 dp boundary. |
| `PlayActivityTest.testRotationMismatchRetriesTheWholeLayoutObservation` | Repeat the complete layout observation when the initial rotation is wrong but later correct; a persistently wrong rotation still fails after the bounded retries when forcing is supported. Unsupported forcing still retries changes of the actual rotation and checks its layout. |
| `PlayActivityTest.testMenuOutsideTheWindowIsReportedAsALayoutFailure` | Move the real menu's parent outside the window after Play opens and require a layout failure, then restore the parent. |
| `PlayPressFeedbackTest.playControlsActWithoutFrameworkRipple` | Menu, an option row, Auto mapping, the dialog's Cancel, the AutoPlay mode and Pause are each held down while every app window is read: no Compose ripple host view or RippleDrawable exists, and each control still acts on release. |
| `PlayPressFeedbackTest.undoOnTheResultNoticeActsWithoutFrameworkRipple` | Undo on the notice after Auto mapping is held down: no RippleDrawable exists, the button still looks pressed, and release brings the previous autoplay back. |
| `PlayPressFeedbackTest.undoKeepsItsOverlayWhileHeldFromTheKeyboard` | Undo focused from the keyboard keeps its overlay while Enter is held and after that press is called off; a full Enter then acts once. |
| `PlayOptionPanelSkinContrastTest.defaultSkin`, `darkSkin`, `midGreySkin`, `knownLimitGreySkin` | Actual screenshot text/icon contrast on each skin, including documented colour limits. |
| `PlayInfoCardLanguageTest.koreanCardNamesAnUntitledPackAndItsChains`, `englishCardNamesAnUntitledPackAndItsChains` | In Korean and English, the option panel's pack info card names a pack without a title and, expanded, its pad grid and chain count in the app language. |
| `UntitledPackNameTest.listRowAndDetailShowTheFolderName` | A pack without a title shows its folder name in its list row and in the detail panel heading. |
| `DiagnosticTest.testDiagnoseUIHierarchy` | Diagnostic screen/tree capture; not a replacement for a behavioural assertion. |

The expected number of tests is the count of `@Test` annotations in each module's
`src/androidTest`; print it with `python3 scripts/check_connected_results.py --expected-only app design`.
A green report with fewer discovered tests is insufficient: Gradle can finish successfully when
the app APK failed to install and no app test ran. GitHub CI does not run the UI suite; run
`ANDROID_SERIAL=<device> bash scripts/ci-connected-tests.sh` on a local device (phone or emulator) before pushing.
It clears earlier results, then fails unless each module's JUnit XML lists exactly the expected
number with no failure, error or skip and Gradle printed no install failure. It records the counts
and reasons in `.ci-results/ui-status.txt`; the file is deleted when a run starts, so a missing
`ui-status.txt` means that run never finished. Read each `key=value` as a whole line: besides the
checker's `verdict=` (kept as it was) the file holds
`run_verdict=` (`pass` only when the script exits 0), `test_verdict=` (the checker's verdict, or
`not_run` when the connected tests never started), `connected_gradle_exit_code=` (the connected
Gradle invocation's own exit code, `not_run` before it starts, `unfinished` when the run was stopped
before the script read that code — Gradle may have ended by then, so read `gradle-ui.txt`),
`first_failure=` (`none`, or the stage and cause of the first failure on one line) and one
`cleanup_failure=` per failed cleanup step. A Gradle failure keeps its exit code even when every test
passed: `test_verdict=pass` with `run_verdict=fail` says the tests passed but Gradle itself failed,
and `first_failure` quotes what Gradle reported without guessing why, adding when `gradle-ui.txt`
could not be fully saved. A cleanup failure fails a passing run but never replaces an earlier cause
or exit code; a stop signal that arrives while the run is finishing is recorded as a
`cleanup_failure` and the remaining cleanup and `ui-status.txt` still follow. Below API 30 some tests are filtered by `@SdkSuppress`,
which fails the test count check. The [base feature tests](java/com/kimjisub/launchpad/basefeatures/README.md)
run on API 31+ with one named platform-language skip below API 33 (pass the device SDK as
`CONNECTED_TEST_DEVICE_API`); for other suites on older devices pass the classes or methods that run there.

The former FAB method names now describe Import, reconnect and the Main navigation buttons.
The renames are in [#130](https://github.com/kimjisub/unipad-android/pull/130), so earlier failure
reports remain traceable through its diff.
Some smoke checks only prove that the app stays on its screen; stronger basic-function scenarios
live in the [base feature suite](java/com/kimjisub/launchpad/basefeatures/README.md). They are not
claimed here as audio or hardware proof.

## Other instrumented checks (included in the complete run)

| Class | Tests / purpose |
|---|---|
| `basefeatures.AccessibilityClickTest` | Eleven checks cover stale lookups, rejected actions on replaced versus live nodes, one accepted click, the shared 10-second budget, retained exceptions/captures, rotated picker replacement and keyboard timeout diagnostics. |
| `basefeatures.LaunchpadMainScreenTest.launchpadTopKeysChooseAPackAndOpenIt` | On the main screen with four packs, connects the virtual Launchpad S and checks the connection banner, then presses its top keys: next chooses a pack (exactly one row reads as chosen, and Play appears), next again chooses another, previous returns to the first, and the third key opens the play screen. Saves screenshots after connecting and after choosing. |
| `basefeatures.KeyboardNoticeTest` | Six device-free checks of which keyboard notice the keyboard tests close before measuring the keyboard: Gboard's "Keyboard font size updated" notice, which appears once after the font size changes, is closed with its own OK button, also when another notice sits above it; another notice with the same OK button is left open, so the layout is judged with it showing; a font size notice without its own close button fails instead of closing another; a keyboard without a notice or without Gboard's suggestion row is left alone. |
| `basefeatures.PlaybackInterruptionTest` | Home and lock for 1/10 seconds preserve guide/step mode and wait for manual Play; the in-screen menu keeps playing while device selection and the notification shade interrupt; repeated focus gains do not resume; disabling lights preserves sound and song time and discards finite animations. Free-play screen/controller pad input requests audio after permanent focus loss. Audio-focus changes and controller input are simulated; these checks record audio-engine requests and screen/lifecycle state, not real calls, audible speaker output or physical Launchpad delivery. |
| `PlayOptionPanelContrastTest` | `defaultSkinPanelUsesDarkReadableText`, `fallbackDarkPanelKeepsWhiteText`, `skinPanelColoursStayReadable`: panel text contrast. `defaultSkinKeepsItsAccentAndDarkensOnlyQuit`, `darkSkinLiftsDefaultAccentAndKeepsQuit`, `midGreySkinMarksStayReadable`: accent/arrow/Quit contrast. `readableSkinsKeepTheirTextColours`, `midGreyCardFillsThinJustEnoughForBodyContrast`, `midGreySkinTextReachesBodyContrast`, `knownLimitsGetTheMostReadableColour`, `readableSkinAccentIsPreserved`: text/fill contrast limits and preserved readable colours. |
| `AppUpdateNoticeTest.downloadAndInstallAreSeparateChoices` | Compact offer, download progress and ready notice; installation starts only after an explicit choice. |
| `AppUpdateNoticeTest.downloadFinishingDuringPlayWaitsForTheList` | Completing a download while playing keeps Play in front; the ready notice waits for return to the list. |
| `AppUpdateNoticeTest.selectingAPackHidesTheCard` | Selecting a pack hides the compact update notice; deselecting restores it. |
| `AppUpdateNoticeTest.laterRestsAcrossRestartButTheLinkStillChecks` | Later survives a task restart; the manual check still works during the seven-day rest. |
| `AppUpdateNoticeTest.checkingByHandWithNothingNewSaysSo` | Manual checking with no update shows and dismisses the result. |
| `AppUpdateNoticeTest.failedInstallKeepsTheAppAndOffersRetryAndStore` | Failed installation keeps the pack list and offers retry and store choices. |
| `AppUpdateNoticeTest.storeOpensInABrowserWithoutPlay` | Temporarily disables an active Play Store handler; the failure notice's store choice brings a force-stopped browser to the foreground. Original handler states are restored and reread. |
| `AppUpdateNoticeTest.storeWithNeitherPlayNorBrowserSaysSoAndKeepsTheApp` | With active handlers temporarily disabled, the store choice reports unavailability and keeps the app; original handler states are restored and reread. |
| `AppUpdateNoticeTest.storeAppStatesAreRestoredAfterAnAssertionFails` | An assertion failure after disabling the handlers preserves the failure and restores the original handler states. |
| `AppUpdateNoticeTest.restsAreKeptOnDisk` | Decline time and pending download state persist in preferences. |
| `AppDatabaseMigrationTest` | `migrate1To2_keepsBookmarksAndPlayHistory`, `v1Database_opensThroughTheAppBuilder`, `newerDatabase_isWipedInsteadOfThrowing`: real SQLite upgrade/open/downgrade. |
| `UnipackRepositoryDeleteTest` | `delete_removesOnlyThatPacksRow`, `reinstallAfterDelete_startsWithoutHistory`, `delete_missingRowCountsAsDeleted`: real Room delete history behaviour. |
| `LeftoverDownloadNotificationTest` | `startupRemovesOnlyUnfinishedDownloadProgress`: the start-up cleanup removes a download progress notification left by a killed process and keeps finished downloads and other channels' notifications. |
| `ZipThemeResourcesTest` | `zipTheme_loadsIconAndImages`, `zipTheme_acceptsTheAlternateStemsAndExtensions`: theme image resource loading. |
| `TransferConfigurationLifecycleTest` | `workspaceSourceSurvivesLifecycleAndEdits`, `sourceSelectionSurvivesLifecycle`: filtering, selection, recreation and background/foreground. `selectionReadWaitsForFilteredRow`: a temporarily absent filtered row is awaited before its checkbox state is read. |
| `PackValidationMemoryDeviceTest` | Streamed ZIPs with one 400 MiB line: `oversizedDownloadedKeySoundFailsWithoutCrashingOrLeavingFiles` checks downloaded `keySound` validation; `oversizedImportedInfoFailsWithoutCrashingOrLeavingFiles` checks file-imported `info` validation through a read-only provider (API 29+). Both assert the real memory failure, finished failure notification and empty workspace. `fileImportKeepsItsMetadataOnlyCheckForTheSameLargeKeySound` preserves metadata-only file import. Optional `memoryEvidence=<label>` captures the start and failed notification. |
| `PackFailureNotificationDeviceTest` | `missingDownloadShowsFailureWithoutProgressAndCanBeDismissed`, `connectionLostDuringFastDownloadShowsFailureWithoutProgress`, `invalidImportShowsFailureWithoutProgressAndCanBeDismissed`: real local HTTP 404, a connection reset right after fast progress (when Android drops further progress updates) and invalid ZIP failures leave only one notification, with the existing failure translation, no progress, and allow dismissal. API 29+ file-provider test APIs. Optional `notificationEvidence=<label>` saves notification shade screenshots. |
| `service.PackDownloadJobDeviceTest` | Android 15+: the user-initiated job that keeps a store download on the network in the background, run by the real job scheduler while the download waits on a local server. `aStoppedJobLeavesTheDownloadGoingAndRunsAgain`: stopping the job (`cmd jobscheduler timeout`) removes its notification without failing the download, and it runs again. `aDownloadThatEndsLeavesTheOthersJobRunning`: each download has its own job and one notification. The cut-off itself needs a server outside the phone. |
| `StoreDownloadProgressDeviceTest` | Real store screen downloading from a local server. `topArrowWhileDownloadingKeepsTheStoreAndTheDownload`: the top arrow closes the detail, then refuses to leave mid-download and the pack still installs. `unknownSizeShowsTheWordAloneAndAnOpenEndedBar`: with no Content-Length the pack's row shows the importing word alone and an indeterminate bar. `unpackingShowsAnOpenEndedBarInsteadOfStartingOver`: while unpacking the row's bar is indeterminate. In these and the interrupted cases the open detail must repeat no percent, size, count or bar. `interruptedDownloadContinuesAndInstalls`: a connection that breaks halfway is continued with a range request, without a failure or falling progress, and the pack installs. `smallerFileAfterAnInterruptionInstalls`: when the file was replaced by a smaller one meanwhile, that file is installed. |
| `SettingsTabLanguagesTest` | Every settings category but Theme in all 18 languages the app ships, at the system's largest text (drawn at the app's 1.3 cap), one case per script group (`latinLanguages`, `otherScripts`): no text in the settings tab ends in an ellipsis, leaves out lines or is wider than its box, and Storage marks the app's own folder in every language and, on Android 13+, names it in that language. Restores the language and text size. |
| `StoreTabDownloadDeviceTest` | The store tab of the real main screen downloading from a local server, with an offline catalogue. `downloadGoesOnWhileTheLibraryTabIsOpen`: opening the library tab mid-download keeps the download going, the store tab shows a progress ring, the pack appears in the library and the store row then says Downloaded. `failureSeenFromTheLibraryMarksTheStoreTab`: a download that fails while the library tab is open marks the store tab, read as "Failed" by screen readers; the store row says Failed and opening the store clears the mark. `storeTabRingRisesWhileTheLibraryTabIsOpen`: with the server sending the pack in pieces, the store tab's ring takes at least two values between empty and full while the library tab is open, never going back. `storeTabRingFollowsDecodingWhileTheLibraryTabIsOpen`: the same while a smaller edition's MP3 sounds are decoded. `onlyTheRowShowsProgressWhileTheStoreIsOpen`: with the store open the pack's row has the only bar and percent; the store tab draws no ring but keeps its value for screen readers, and the detail's download button stays in place, disabled, named importing with the percent as its value, until it is Play. `twoDownloadsEachShowInTheirOwnRow`: two packs received at once each have their own bar. `startingADownloadBringsItsCutRowIntoSight`: a chosen row half hidden by the list's bottom edge scrolls wholly into sight when its download starts. `packDeletedFromTheLibraryCanBeDownloadedAgain`: a downloaded pack whose folder is removed is offered for download again when the store tab opens, and downloads again. `backFromTheLibraryWhileDownloadingKeepsTheDownload`: Back from the library mid-download keeps the main screen, says a download is running and the download finishes; once it has, Back leaves. `fileImportMarksTheOpenStoreEntry` and `warningImportMarksTheOpenStoreEntry`: invoke the real file-picker callback with a ZIP from a document provider while the store stays selected; after dismissing the success or warning result, the same row must say Downloaded without reopening the tab or retrying. |
| `basefeatures.EmptyLibraryTest` | The empty library has one primary action, no rail or recovery button, guide steps that disappear when ended, offline copy, and a recovery entry in Settings > Storage. Checks cancellation before folder connection and screenshots Korean/English phone, short phone, large text and tablet layouts. Below Android 11 the recovery entry stays absent. |
| `api.ServerCertificateDeviceTest` | The app's own HTTP client on the device's TLS stack and network security config, against a local HTTPS server with a self-signed certificate. `appClientRefusesAServerTheDeviceDoesNotTrust`: the handshake fails and no request reaches the server. `sameServerAnswersAClientThatTrustsItsCertificate`: control showing the server itself works. `storeInstallsAPackFromTheRealServer`: needs the internet; the real store download path fetches `OMFG - Hello` from `unipack.unipad.io`, shows the downloaded result, saves its metadata and sounds, and reads the installed pack. On Android 7.0, the server's ISRG Root X1 comes from the app's host-specific network security config. Only the catalogue entry is replaced; the HTTP client, archive validation and installation are unchanged. `storeDownloadFromAnUntrustedServerFailsWithoutCrashing`: only the catalogue is replaced; the real store screen marks the download failed, installs nothing and stays open. |
| `UniPackImportOverlapDeviceTest` | `overlappingImportsKeepBothResultsAndExistingPack`: simultaneous imports preserve both packs and the existing pack, and query their file names off the main thread. API 29+ platform APIs; API 35 full runs do not skip it. |
| `basefeatures.PlaybackInitializationTest` | Six real-screen checks: non-square packs retain their animations, starting autoplay restores playback lights, attaching a controller preserves the next sound and animation, selecting a chain outside the pack changes nothing, and a pack whose sound files all fail shows the indicator's red mark, carrying the failure count for screen readers and drawing no sentence, with the menu grouping each cause and its count above the filenames and Retry. With every sound file rejected, a manual press and auto play still light the pack’s red pad while the recording engine receives no sound request. Screenshots accompany each case. Not in `BaseFeaturesSuite`. |
| `basefeatures.KeyLedDirectoryTest.subdirectoriesDoNotShowWarningsOrPreventPlayback` | Direct `keyLED` files still light the pad and the pack exits without warnings when the directory also contains subfolders; nested files stay ignored. Not in `BaseFeaturesSuite`. |
| `UniPackLegacyArchiveDeviceTest` | `theDeviceReadsCp949`, `aKoreanWindowsArchiveWithAReadmeBesideThePackImports`: the device offers CP949 (not only EUC-KR), and the real importer opens an archive zipped on Korean Windows (CP949 entry names without the UTF-8 flag, CP949 text files) with two wrapper folders, adjacent readmes, dot files and `__MACOSX`; both Korean sound paths and installed bytes are checked. |
| `basefeatures.AutoPlayTouchChainTest` | `seekingPastTheEndSkipsThePressWaitingForMain`: seeking past the end while command delivery waits for the main thread prevents that press from playing. `chainCommandBeforeAPressChangesTheChainOnce`: a chain command followed by a press changes the chain once even when the main thread is briefly busy; the press plays the selected chain's sound. `autoplayTouchOnAPadThatMovesTheChainStaysOnTheNewChain`: autoplay `touch` on a pad whose sound moves the chain stays on the new chain and plays its sounds. Not in `BaseFeaturesSuite`. |
| `basefeatures.AutoPlayChainWaitTest` | Switching from guide play while it waits for the second chain preserves the remaining delay instead of playing the first note immediately. Captures the chain hint and sound request count after switching; the recording engine opens no speaker. Not in `BaseFeaturesSuite`. |
| `basefeatures.AutoPlayTimingTest` | A sound's parsed chain move does not run a second time after the next chain command. Pausing past the next sound's original deadline preserves its unfinished delay on resume. Captures include the chain changes and the sound request count after resume; the recording engine decodes audio but opens no speaker. Not in `BaseFeaturesSuite`. |
| `basefeatures.ManualChainSelectionTest` | A screen chain button, keyboard selection and the controller callback preserve a manual choice made within a pad's pending 100 ms chain move. Captures record selection timing and the final chain. Controller callbacks do not verify physical hardware. Not in `BaseFeaturesSuite`. |
| `basefeatures.PadInputOwnershipTest` | Twelve checks: releasing the input that started the current endless sound request and pack light ends both, even while an earlier input remains pressed. This is checked with two real pointers and a finger followed by a controller press. Releasing the earlier finger preserves the later finger's output. A player's release preserves a newer autoplay loop, and autoplay releases its own loop while an older finger remains. In both mixed-input orders, feedback stays after the current loop ends and clears when the last input releases. A later LED file on the same pad also turns off a light left by the first file. Releasing a later endless file clears the earlier finished file's light as well. Captures include request counts, stopped voices, pack light and feedback values. The recording engine decodes audio but opens no speaker. Not in `BaseFeaturesSuite`. |
| `basefeatures.PlaybackAndArchiveBoundaryTest` | Manual pending chain moves survive pause and disabling autoplay. The real import dialog reports separate sibling packs, while a root pack or wrapped pack containing a nested backup still imports and preserves both the selected metadata and backup. Not in `BaseFeaturesSuite`. |
| `basefeatures.SoundAvailabilityTest` | Four checks using the real Android decoder, Oboe engine and controller callback: a press while decoding is gated consumes its sound/light turn and follows its chain move; a screen press then is told to screen readers only, while the indicator keeps drawing just its percentage (captured as `availability-screen-loading-pressed`); the same rules hold with the output stream closed and after reopening it. Captures show loading, chain, next mapping, light and requested filenames. Only the decoding gate and request recorder are in the test APK. These checks do not record external PCM or inject physical MIDI. Not in `BaseFeaturesSuite`. |
| `basefeatures.SoundLoadingNoticeTest` | Partial/all-failed/light-only packs; original archive filenames in failure details even when stored under aliases; unique-file counts across all four causes, grouped once by reason with filenames below; details and recreation; retry re-inspects files and can recover; a decoder the system releases before setup is replaced and all three sounds load without a notice; physical 5 s/claimed 700 s WAV loads while physical 700 s/claimed 60 s WAV is excluded before decoding. Failures are found through the indicator's red mark and its count for screen readers; the indicator draws no sentence, and the retry confirmation has no sentence either. A synthetic report of 100,000 failures keeps details responsive. Injected allocation failures and synthetic reports verify reporting/rendering only, not physical device memory safety. |
| `basefeatures.PackProblemPresentationTest` | English/Korean checks for partial-pack playback without a dialog, a shared problem indicator, source lines with separate spoken line numbers, a 48 dp guide target, an unopenable pack and a separate deletion confirmation. Injected start-failure states check the three recovery titles, recreation and reopening. A missing theme verifies a silent return to the default theme. Start-failure injection checks presentation, not physical memory exhaustion. |
| `basefeatures.ThemeFailurePresentationTest` | English/Korean captures of the theme memory-result dialog with one restart action and Close. Injects the result state and hides the pads/loading indicator as a failed theme load does; does not exhaust physical device memory. |
| `basefeatures.AudioOutputInterruptionTest` | Eight checks: when Android reports the switch to the speaker, playback (autoplay or hand-played) sends a stop-all request, leaves no endless loop sounding and waits for Play; reopening the output or regaining audio focus does not restart it; fresh hand input still plays; denied audio focus still blocks Play; unrelated actions and a delivery after `onStop` change nothing; a failed output reopen cannot revive the song. The recording engine opens no speaker and does not observe physical headphones or routing. Not in `BaseFeaturesSuite`.  Two localized checks deny an explicit focus request, then run the actual screen stop/resume path: returning focus clears the indicator and menu failure row before a fresh pad press, restores the Play accessibility name, and keeps autoplay suspended at its prior position. |
| `basefeatures.AudioOutputFailureTest` | Output startup failures keep English/Korean recovery actions on screen; reopening after the injected engine recovers creates a playable screen. When every sound fails to decode, in English and Korean read from the app's own strings, the pack stays open: the indicator's red mark and the menu button give the count, the mark opens the failure list with both file names and one reason/count heading, "Try again" reaches its "Load again" confirmation and cancels back, and the menu's quit closes the pack. |
| `basefeatures.PracticeInputTest` | Two checks: wrong and repeated pads keep the pending note and every remaining chord member; a pad pressed on another chain does not complete the guided step, even when the first chain is selected again afterwards. The recording engine opens no speaker. Not in `BaseFeaturesSuite`. |
| `basefeatures.PracticeTransitionTest` | Six checks: partial-chord replay matches normal autoplay lights; returning to steps across a chain wait preserves each input and a fresh run's sound and rendered lights after explicitly clearing old animations; 1 s and 10 s lock interruptions restore only the pending pad, including the final group. Uses decoded sound identities and real pad colours without opening a speaker. Not in `BaseFeaturesSuite`. |
| `basefeatures.PracticeProgressTest` | Step practice waits for its final pad and clears its guide when stopped. Seeking in guide practice shows the upcoming pad at the new position. Pausing guide play enters step practice: a real pad tap advances the guide, and resuming restores the timed screen hint. `resumingAfterPlayingThePausedStepKeepsTheWrittenGapAfterIt`: pausing before the first note, playing it as a step and resuming 2 s later guides the next note 1000 ms after the resume, as written after the played note, and the third 1000 ms after that; the played note is not guided again and only its own press sounds. `restartingAfterPracticeEndsInStepsKeepsTheWrittenGap`: ending timed practice with a final step, starting step practice again, playing the first note and resuming after 2 s keeps the next note at its written 1000 ms gap. Due times are read from the hints the play screen is asked to draw. Resume assertions precede screenshots so image capture does not consume the assertion window. Screenshots and observed guide state accompany each case. The recording engine opens no speaker. Not in `BaseFeaturesSuite`. |
| `audio.MultichannelDecodeDeviceTest` | Four-channel and 5.1 PCM WAV and AAC files decode to stereo with their frame counts intact. Each speaker is isolated and every output sample is compared with the stereo mix, including negative WAV values and the omitted LFE channel. AAC checks compare the isolated speaker signal level with a lossy decoding tolerance. Source and decoded WAVs are retained; these checks do not claim external audio output. |
| `basefeatures.AutoPlayChordTest` | `chordsPlayInOneMainMessageWhileMainIsIdle`, `chordsPlayInOneMainMessageWhileFramesKeepMainBusy`: the eight sounds autoplay presses at the same time are requested within one main-thread message, with the main thread idle and with every frame holding it for 8 ms; each chord's spread is logged under `AutoPlayChord`. Not in `BaseFeaturesSuite`. |
| `SoundNameCaseDeviceTest` | `appStorageFindsTheStoredFile`, `internalStorageFindsTheStoredFile`, `internalStorageChoosesTheExactNameFirst`: a keySound name that differs from its file only in case (`End.wav` for `END.wav`, `FX/Sweep.wav` for `fx/sweep.wav`) finds the stored file under its stored name both in app storage, which ignores case, and in the case-sensitive internal folder. Where files differ only in case (`End.wav` and `END.wav`, `fx/a.wav` and `FX/a.wav`), the exactly named file wins, a name matching neither takes the first in path order (`end.wav` → `END.wav`), and a folder named like a sound (`dir.wav`, `DIR.wav`) is reported as a missing sound. |
| `unipack.SoundIdentityObservationDeviceTest` | `storageOnlyNormalizationKeepsIdentityOnInternalStorage`, `identicalOriginalsKeepBothContentsOnInternalStorage`, `recordInternalAndExternalImportSelections`: checks storage-only normalization, separately preserved identical originals on internal storage, and ten original archive sound identities through real import, native decode and runner play requests on internal and app-specific external storage. Case failures are observations; test success only confirms the report was produced. See [the observation input and commands](../sharedTest/assets/sound-identity/README.md). |
| `PackWebsiteDeviceTest` | `bareAddress_opensHttps`, `webSchemes_areKept`, `uppercaseSchemes_openWithTheNormalizedScheme`, `bareAddressWithPort_opensHttps`, `otherSchemes_doNotOpenAnything`: capture outgoing intents on the device; bare addresses, including hosts with ports, gain HTTPS; HTTP(S) schemes are normalized to lowercase; other schemes dispatch no activity. In an instrumented run `unipad.io` addresses also gain `no_analytics=1`; other hosts are unchanged. No network response is required. |
| `BrowserLinksDeviceTest` | `instrumentedRunMarksOnlyOfficialPages`: the test runner marks the process, and the shared link helper adds `no_analytics=1` to the getting-started, theme, homepage and MIDI help addresses, keeps fragments, and leaves other hosts unchanged. `themeGuideOpensMarkedAddress` (API 26+, it uses `ActivityMonitor.onStartActivity`): the theme screen's "Create your own theme" entry sends the marked theme guide address; with `captureBrowserLinks=true` it opens Chrome, waits for the marked address bar, captures it and closes Chrome. |
| `unipack.PackReadingCompatibilityDeviceTest` | `differentlyCasedSoundFolders_areBothReadAfterExtraction` extracts a real archive into case-sensitive storage and reads both `Sounds/a.wav` and `sounds/b.wav` after unwrapping. `canonicalSoundNames_preserveTheStoredSpelling` resolves composed references to decomposed Hangul and Latin names without changing the stored spelling. |
| `PackMetadataCompatibilityDeviceTest` | Missing dimensions and an invalid final chain refuse the pack. An invalid written chain reports its value error without claiming the key is missing. Empty and unsupported websites offer no inactive button. Before/after screenshots use `captureLabel` under `basefeatures-captures/pack-metadata-<label>-*.png`. |
| `PackCompatibilityPlaybackDeviceTest` | `normalizedSoundPathAndInvalidColor_keepTheIntendedPlayback`: the real play screen resolves a Unicode-equivalent Windows-style sound path, keeps a valid green light after a signed colour token, and sends one playback request for the smallest loop input. Real WAV decoding is used with a recording engine that never opens a speaker. Screenshots use `captureLabel` (default `after`) under `basefeatures-captures/pack-compatibility-<label>-{warning,light}.png`. |
| `unipack.KeyLedNameOrderDeviceTest` | `appStorageKeepsTheNamesAndQueuesThemByTheirComposedForm`, `internalStorageKeepsTheNamesAndQueuesThemByTheirComposedForm`, `anUnpackedArchiveKeepsTheNamesAndQueuesThemByTheirComposedForm`: two keyLed files on one pad named as in corpus cases KL-026 to KL-030 (decomposed and composed Latin and Hangul, and a name outside the Basic Multilingual Plane) keep their stored code points in app storage, the internal folder and a `PackArchive.extract` result, and queue 10 ms before 20 ms. Each case logs the listed names as code points under `KeyLedNameOrder`. |
| `basefeatures.LegacyBundledThemeTest` | `legacySelectionStillDisplaysAndPlaysAfterExtractedFilesAreGone`: a saved `zip://sskin` selection is shown as applied and renders the bundled pad pixels even without the extracted folder; playback preserves the selection. |
| `MainThreadFileAccessTest` | `startupCleanupListsWorkspacesOffTheMainThread`, `mainScreenMovesTheOldUnipadFolderOffTheMainThread`, `storageSettingsAndTransferListWorkspacesOffTheMainThread`, `deletingAZipThemeRemovesItsFolderOffTheMainThread`, `autoMappingReadsTheAutoPlayFileOffTheMainThread`: StrictMode sees no disk access on the main thread from startup staging cleanup, workspace listing, pack counting, the old "Unipad" folder move, theme deletion or the autoPlay re-read. API 28+ (`penaltyListener`); API 35 full runs do not skip it. |
| `MidiSelectScreenTest` | Status actions leave the model list available; virtual decoded pad input updates the state, a reconnect preserves its transport, choosing an unknown model targets the list, and detected firmware adds no explanatory line. The web button attempts the guide address and a missing browser leaves the screen usable (API 26+). Confirmation, model selection, recreation, background return, Korean switches, and a small window at maximum text size remain covered. Synthetic unknown-model fixtures cover choosing a model and returning to the keyboard in both languages; USB lifecycle unit tests cover the corresponding connection facts. |
| `MidiSelectRotationTest` | Runs the real `MidiSelectScreenTest` rule chain from outside it and checks both `accelerometer_rotation` and `user_rotation` after the activity closes. Covers a portrait lock, auto-rotate enabled with a saved angle, the existing Korean small-window/large-text test, and a test that changes both settings and fails, whose original error must survive cleanup. Each check restores the device settings it found. |
| `MidiSelectScreenReaderOrderTest` | Reads the Korean connection screen with TalkBack enabled and checks status, named web guide, reconnect, selected model and confirmation order. Saves the observed accessibility tree; it does not hear spoken output. |
| `ScreenReaderFocusTest` | With TalkBack on and frames stepped by hand, a page opens with its title off screen: the title takes the screen reader's focus when it comes on screen, also when the reader dropped its focus on the backdrop; a focus moved to another element, a keyboard focus moved away, a closed page and a title that never comes within the limit leave the screen reader's focus where it is. |
| `MidiConnectionGuidanceTest` | English and Korean status fixtures at normal and maximum device text sizes: no device, permission, connected, long wait, unknown model, pad input while active and idle, and disconnected. Checks a single title line, no title ellipsis at either size, action visibility, 48 dp web/action targets, no USB help entry and a visible confirmation. Checks that reconnect progress retains its accessible name and saves each actual phone render. Screen rules wake and unlock the phone before launching the activity. Fixtures do not establish USB permission or hardware detection. |
| `midi.ComputerPadScreenTest` | Against `PeripheralMidiPeer` (the virtual service also used by `UsbPeripheralPortsTest`): Settings opens the computer pad without a pack and an emulator shows nothing found; the help says that phones without MIDI in their USB settings cannot use it and that only the computer app shows whether the computer receives; several fingers send one press and one release per pad, dragging and leaving the grid release, and lights stay after release; a system cancel and a rotation release held pads and the port survives the rotation; a window resize that keeps the pads in place and large enough releases them, and the same finger still down sends nothing until it lifts; a window too small for 32 dp pads says so and sends nothing for held or new fingers until it grows back; on a phone in landscape the connected screen's help and disconnect buttons are not cut off; leaving releases, closes the ports and coming back waits for the user; coming back while the left session's ports are still closing keeps Connect again off with the reason beside it until they close, while Search again stays available; a screen reader reads row, column, number and light, and its click is one press–release pair; a USB launchpad or a MIDI app on this phone holding the connection is named and not taken over; losing the endpoint clears presses and lights and asks to stop the computer's sound; cancelling while connecting closes the late result and allows a new connection. Captures go under `computer_pad/`. These checks do not establish USB peripheral support, desktop compatibility or cable latency. |
| `midi.ComputerPadPortLoadTest` | `tenReconnectionsCarryNoPressOrLightIntoTheNextRound`, `everyPositionShowsEveryColorAndTurnsOffWithoutSendingAnything`, `aFloodOfLightsKeepsTheScreenAnsweringAndAPressRightAfterGoesOut`, `touchToSendCallTimesInsideThePhone`: against `PeripheralMidiPeer`, ten reconnections carry nothing over, all 80 positions take every color and every way of turning off with nothing sent back, 40,000 lights leave the main thread answering and the last colors in place, and the time from a touch reaching the window to the MIDI send call is saved as `computer_pad/touch_to_send.txt` (about two minutes). Not USB testing; emulator times are the emulator's. |
| `midi.ComputerPadLayoutTest` | `aWindowTooSmallFor32dpPadsLocksInputAndSaysSo`, `aPhoneSizedWindowHasNoLockAndButtonsAreAtLeast48dp`, `doubleSizedTextScrollsTheGuideButNotThePads`: a window too small for 32 dp pads locks input and says so; `theTooSmallNoteCanBeReadWholeWithLargeText`: in 300×220 and 220×300 dp windows at font scales 1.0, 1.3 and 2.0 the lock note's text is not cut off and its end can be scrolled into the note; a phone-sized window has no lock and 48 dp buttons; at font scale 2.0 the guide scrolls, the action buttons stay in view without scrolling and the pads do not move. `aShortWindowKeepsTheWayBackAndEveryActionWithinReach`: in three split-screen window sizes (411×400, 411×440 and 450×380 dp) at font scales 1.0, 1.3 and 2.0, with three actions offered, the back button and every action lie whole inside the window, directly or after scrolling; a size the device's screen cannot hold is skipped and logged, and at least one must be measured. The test turns the phone back to how it was held. |
| `AppUpdateLayoutTest` | `englishDefault`, `koreanDefault`, `englishLarge`, `koreanLarge`, `offlineLookupCanRetryWithoutClaimingUpToDate`, `unsupportedPlayKeepsTheStoreFallbackBehindATap`, `backgroundStatusesKeepSearchSelectionSettingsAndImportInFront`, `automaticStatusKeepsKeyboardFocusOnTheUpdateControl`, `largeTextInformationStaysAboveTheUpdateControl`: the information scroll area stays above the fixed update control; background responses preserve search focus, pack selection, Settings and the import picker; offline query failure/retry and unsupported Play keep the pack accessible; the same pack at default/200% text; no update, offer, downloading, ready and failed states; the logo, settings and first pack retain their bounds, and the panel's first fact stays in view in the same column (only its height and the space above it fit the room the notice leaves). Automatic responses open no choices; tapping the small notice opens the existing choices, with a full accessibility name and a 48 dp target. |
| `AppUpdateResultLocalizationTest` | Spanish, Indonesian and Brazilian Portuguese at 1080 × 2400 / density 420: no-update and failed-check dialogs and the failed-install card have translated, fully drawn text and buttons. Closing returns to the list; retrying a failed check shows the successful no-update result. The controlled source never downloads, installs or opens a store. Captures `update_results_<language>_*`. |
| `AppUpdateWrappingTest` | English, Korean, Spanish, Indonesian and Brazilian Portuguese: the update control's label (`update_check`) and the failed status are read from their drawn lines at 720 × 1440 / density 320 with 200% text and at 1080 × 2400 / density 420 with default text, plus English and Korean at 1080 × 2400 / density 420 with 200% text; the label is never cut short, the target stays at least 48 dp and it does not overlap Settings or the information above it. Captures `update_wrap_<language>_*` show the update control in each state. |
| `InfoPanelEdgeTest` | `packPanelOnA640x360Phone`, `packPanelOnA640x360PhoneWithLargeText`, `packPanelOnA868x411Phone`, `packPanelOnA868x411PhoneWithLargeText`, `libraryPanelWithTheUpdateNoticeOnA640x360Phone`, `libraryPanelWithTheUpdateNoticeOnA640x360PhoneWithLargeText`, `libraryPanelWithTheUpdateNoticeOnA868x411PhoneWithLargeText`: in Korean at 720 × 1280 / density 320 and 1080 × 2280 / density 420, with text at 1.0 and 1.3, the chosen pack's panel and the library panel with the update notice either hold every fact whole or end their scrolling part on a fact that shows at least 12 dp of itself; with less room than that under the header, on a fact starting right under the header's last line or on the header itself; never on an empty band. Captures `info_edge_<pack|library>_<display>_<scale>`. |
| `FontScaleCapTest` | `capIsTheLargestAndroid13Step`, `everyAppScreenAppliesTheCap`, `textStopsGrowingAtTheCapOnOpen`, `capFollowsChangesWhileTheScreenIsOpen`, `capSurvivesRotationAndAppLanguage`: the app follows the system font size up to 1.3 (`MAX_FONT_SCALE`) and draws larger settings as 1.3, without changing the phone's setting. Every app activity in the manifest extends `FontCappedActivity`. At 0.85, 1.0, 1.15, 1.29, 1.3, 1.5, 1.8 and 2.0 the 12, 16 and 24 sp text laid out on the settings screen, in a dialog and in a popup over it, and a view's sp size from the screen's display metrics, equal the system's own size up to 1.3 (Android 14's non-linear scaling included) and the 1.3 sizes above it. While the screen is open, 1.3 → 1.0 → 2.0 → 1.5 → 1.15 → 2.0 → 1.0 recreates it only for a change across the cap; rotation keeps the capped screen and an app language other than the system's keeps the cap. |
| `basefeatures.FirstRunGuideLocalizationTest` | All 18 app languages in the empty library: the title, description, primary action, file action and guide link are visible, and the primary action, found by its tag because six languages name the first step the same, is an enabled button with its own label. Non-English labels must not fall back to English. Captures `first-guide-<language>-default`. |
| `ImportResultDialogTest` | `progressShowsOnlyItsTitle`, `eachFailureShowsItsOneLineAndTheSameActions`: the import progress window holds its title and bar only; a failed import shows the red status, one cause line (not a zip, not a UniPack with its pack structure link, cannot open, or none for any other failure) and no other text than the 'Choose another file' and 'Close' buttons, each calling its action. |
| `FontScaleWorkStateTest` | Nine activity regressions for a font-size change across the cap: a document provider holds either its name query or its file open while Main imports; success keeps Play and the imported file, warning and error remain until dismissed, and a failed deletion keeps its result. A controlled USB endpoint checks that an active connection or attempt survives the change and that disconnect or failure releases the pending cap. Transfer preparation keeps pack selection, destination and move mode through Settings round trips and then moves only the selected pack; a separate preparation check retains ZIP format and move mode without exporting to an external folder. Saves `font-work-state` captures. |
| `basefeatures.PlayFontScaleDeferralTest` | `recordingKeepsTheScreenUntilItStops`, `autoplayKeepsTheScreenUntilItStops`: raising the system font size from 1.0 to 2.0 during a recording or autoplay does not recreate the play screen, which keeps running and follows the system's 2.0 meanwhile; once the recording or autoplay is stopped, the screen is recreated at 1.3 with the same ViewModel and the pack still loaded. Captures `font-cap-*`. Not in `BaseFeaturesSuite`. |
| `basefeatures.PlayIndicatorScreenReaderTest` | `aLostOutputIsAnnouncedAndReadAtOneStopOverTheMark`: the audio output opens for the pack and then cannot be opened again, through a recording engine. The "audio output unavailable" state must arrive as a live region content change, then be exactly one screen reader stop, lying inside the indicator over its red mark, at least 24 dp each way and pressable; the indicator draws no sentence. It first waits for TalkBack to be running after the pack opened, since a UiAutomation connection without the screen reader's flag switches it off (`FeatureScreen.automation()` keeps that flag). Runs on API 24 and later (checked on Android 9 and 12). Captures `indicator-output-lost`. TalkBack (Google's or Samsung's) is switched on for the test, because Compose sends live region changes only while a screen reader runs, and restored after; what it speaks is not heard. Not in `BaseFeaturesSuite`. |
| `basefeatures.PlayIndicatorPlacementTest` | Where the play indicator shows a lost audio output (through a recording engine whose output cannot open again), in whatever window the device gives: beside the pads where 48 dp are free, above them where the row there is tall enough, otherwise not drawn, with the "audio output unavailable" state (API 30+) and a "!" on the menu button. The menu shows the state with "Load again" at its top in every case (`menu_output_lost`, `menu_output_reload`). In every case the drawn box draws no words and covers no pad, chain or menu button, and the announcer lies over the red mark or, when nothing is drawn, in a 1 dp corner; once the menu is open it is in that corner in every case, off the menu's title. A box above the pads is left out while the menu is open; where nothing is drawn, "Hide UI" still leaves the menu button (captured as `-hide-ui`). `aLostOutputIsShownWhereThereIsRoomAndOtherwiseInTheMenu` uses the device's own window; `inNarrowerWindowsALostOutputIsShownWhereThereIsRoomAndOtherwiseInTheMenu` turns Pro light mode on and checks the same in the display's own window and with its long side cut to 60, 53 and 49 percent, landscape (from Android 15 through `DisplaySettings.with`, which locks the rotation and puts the lock back; on Android 13 and 14 through the same call with the rotation left free, since no lock survives a size change there, so the play screen's landscape request turns the display; before, the rotation preference is written again after each size change); `inAPortraitWindowALostOutputIsShownAboveThePads` turns the play screen to portrait with Pro light mode on. Each prints the window, the room left of and above the pads and the case found, and captures `indicator-<case>-<window>-<dpi>[-pro]` with its `-menu` shot. On a Galaxy Note10 (Android 12, navigation bar on the left) the full window is beside, the cut windows with Pro light mode are not drawn (measured while the box still held a three-line sentence, which needed about 88 dp above the chains; 51 to 99 dp were free), and portrait is above. Not in `BaseFeaturesSuite`. |
| `basefeatures.PlayMenuPagesTest` | `aMenuPageStartsAtItsTitleAndBackReturnsToTheSamePlace`: with one sound that cannot be read, the menu is dragged a little, the failure list opens with its title holding the focus, and Back returns to the same scroll position; the retry confirmation's title takes the focus too. `aScreenReaderStartsAMenuPageAtItsTitle`: with TalkBack on, the failure list opened from the indicator puts the screen reader's focus on its title. `withTheOutputLostTheOtherModesAreDimmedAndSayWhy`: once the audio output cannot be opened again, the indicator draws no sentence, the menu's first row holds just the "audio output unavailable" state and "Load again", every play mode in the menu is disabled and (API 30+) carries that state, pressing one starts nothing and leaves the menu open, and "Load again" opens the pack anew. Captures `menu-scrolled`, `menu-failure-page`, `menu-back-same-place`, `menu-failure-page-screen-reader`, `menu-output-lost-modes`. Not in `BaseFeaturesSuite`. |
| `basefeatures.PlayModeLabelsTest` | Spanish, Indonesian and Brazilian Portuguese play menus at 720 × 1440 / density 320 with 200% text and at 1080 × 2400 / density 420 with default text: each play-mode name is drawn whole (no cut, no break inside a word, read from the drawn lines) and guide play, step practice and autoplay can each be chosen. English and Korean default menus also keep their side-by-side layout. Every displayed option stays at least 44 dp high, and labels are checked again after each selection. Each mode exports its selected state and button role. `selectedModesCanBeTurnedOffWithScreenReader` checks the Android accessibility node has a click action even while selected, invokes that action for all three modes and checks the return to free play. Captures `play-mode-<language>-*`, including Spanish autoplay selected with 200% text. Not in `BaseFeaturesSuite`. |
| `MainScreenReaderOrderTest` | `english`, `korean`: the items a screen reader steps through on the pack list and what it says for each, read from the accessibility tree by TalkBack's rules (`ScreenReaderOrder`): logo, version, play count, pack count and size with their values, the small update notice, Settings, sort method, sort order with its direction, Search, Store, Import, then the pack rows (title first, no hidden Play label) and the guide actions. The notice is named once in each of its states (check, offer, downloading with its percentage, ready, failed); no control is unnamed; a selected row's Play flag is the next item. The list's name, the way to the folders and picking packs come before the rows. It does not drive TalkBack itself or hear its speech. |
| `OggOpusEndTrimDeviceTest` | Generated mono, stereo and 5.1 Ogg Opus tones decode to their exact 14,448-frame granule length at 48 kHz, even with a `.wav` filename; real audio remains at both ends. |
| `ConvertedMp3DecodeDeviceTest` | `convertedMp3KeepsTheWavFramesAndStart`: a 0.6 s stereo WAV and its libmp3lame 192 kbit/s conversion with a Xing/LAME header decode to the WAV's 26,460 frames within one frame and with no start offset, so the decoder removes the encoder delay and padding. `packedInputGivesTheSameFramesAsOneFramePerInput`: the MP3 of that pair, decoded twice by one decoder instance, gives the same PCM. When the device's MP3 decoder is in `AudioFileDecoder`'s list of decoders measured with packed input, the first decode must have approved packed input, so the second has several frames per input; on any other decoder there must be no verdict. It is never skipped. Sound files pushed to `/data/local/tmp/unipad_converted_mp3/in` are decoded the same way and their PCM is left in the app's external cache folder `converted-mp3-out` (with one `decoded.jsonl` row per entry) for `adb pull` and comparing whole packs on the host. A folder, or a name with whitespace that the shell copy cannot pass, gets a `skipped` row; a copy of no bytes gets `copy_failed`, never a decoding failure; a PCM file that cannot be written keeps `pcm_error` on its row. No sound is played. |
| `Mp3EditionExpandDeviceTest` | `editionSoundIsStoredAsTheOriginalWaveAndThePackOpens`: a pack holding the MP3 of `converted-mp3` (as a store pack's MP3 edition does) is expanded with the device's own decoder the way a store download stores it. The MP3 becomes a 16-bit PCM WAVE file the pack reader reads directly, with the WAV's rate, channels and 26,460 frames within one frame and no start offset; keySound names the `.wav`, the MP3 is gone and the pack opens with both sounds. No sound is played. |
| `StoreMp3EditionDeviceTest` | A store pack downloaded from the real store screen with the device's storage, HTTP client and MP3 decoder; only the catalogue, the count's server and the file server are local. `aDroppedEditionIsContinuedDecodedAndCountedOnce`: a transfer cut twice continues from the byte it stopped at, never asks for the original, shows the percent decoded in the pack's row, never going back, while 400 MP3s are decoded, installs WAVE files and counts one download. `aPackWithoutAnEditionIsReceivedFromItsOriginalAddress` (404) and `anEditionThatCannotBeDecodedIsReplacedByTheOriginal` install the original byte for byte and count one download. `leavingTheStoreWhileDecodingInstallsNothingAndNeverAsksForTheOriginal`: closing the store mid-decode leaves no pack, no staging folder and no entry in the folder record. `anEditionStartsUnfiledAndStaysDownloadedWhereverItIsMoved`: the installed edition is unfiled; put in a folder and then moved to the app's internal storage, it keeps the folder and the reopened store still says Downloaded, without another request. |
| `MpegFallbackDecodeDeviceTest` | `mp3ThatLooksLikeARingtoneDecodesLikeTheSameFileWithoutThoseBytes`: a generated 0.3 s MP3 with a `:` and a `=` in its Info frame, which the MIDI extractor of a Galaxy S22+ (Android 16) and of the Android 17 emulator claims and finds no track in, decodes to the same PCM as the file without those two bytes, and that is the tone's 13,230 frames within one. `mpegFramesDecodeAsThroughThePlatformExtractor`: four generated MP3s (plain, after an ID3v2 tag, after an Info frame, and MPEG-2 mono after an Info frame of another bit rate) decode to the same PCM whether their packets come from the platform extractor or from the app's own reading of the MPEG frames. No sound is played. |
| `AudioFormatDecodeDeviceTest` | `pcmWavUsesAnExactlySizedArray` checks an exact PCM allocation; `mp3UsesPhysicalCapacityForAllSpellings` checks one bounded allocation for three MP3 spellings; `opusDoesNotExceedLegacyPcmPeak` checks actual Opus allocations including its stereo down-mix; `aacReservesWholePacketsOnOldAndNewDecoders` checks full-packet allocation for mono, stereo, quad and surround AAC on the supported Android versions; `decodesPcmWav`, `decodesMp3`, `decodesOggVorbis`, `decodesAacInM4a`, `decodesMp3NamedWavByItsContent`, `decodesTaggedMp3NamedWavByItsContent`: `OboeAudioEngine` decodes a 0.3 s 440 Hz tone in each format packs use (an MP3 under a `.wav` name, bare as official packs ship it and with an ID3v2 tag) with the device's codecs, to the right rate, length, level and pitch. No sound is played. |
| `DisplaySettingsTest` | Display override waits require the written user rotation preference to read back, along with the applied size, density and completed layout, within the same 10-second deadline. Window dimensions follow the actual activity rotation: a landscape activity may stay landscape while the restored user preference is portrait. Checks reject an old rotation preference even when the window is already settled, and a real-device nested override preserves existing size, density and user rotation settings even when its block throws. `restoresPortraitUserLockWhileTheActivityStillRequiresLandscape` keeps a landscape activity open while restoring a portrait user lock. Below API 35, where `DisplaySettings.with` refuses to lock rotation because the navigation bar rebuilt by a density change overwrites the lock, these two device checks instead restore nested size and density overrides through `withPhoneDisplay` when its block throws while keeping the rotation setting found, check that `withPhoneDisplay` refuses a rotation locked to 1 and leaves it locked, and confirm the refusal leaves size, density and rotation unchanged. Two parsing checks use an API 31 emulator's window dump, where display 0's configuration precedes its `Display:` line and names the rotation `mRotation`, and reject another display's configuration. `AppearanceAndInsetsTest` uses the same scope for phone side bars and tablet bottom bars; both the preference and window configuration settle before navigation overlays change. Below API 35 neither scope locks the rotation: the tablet bottom bars keep the rotation found, and on a display that needs phone dimensions for a side bar (a naturally landscape tablet, or one wider than 480 dp) only the size and density change and the screen's own landscape requests turn the display, without the per-assertion `wm user-rotation lock` used from API 35. A written user rotation must also still read as written 500 ms after its last write: Android 15 puts back a rotation it saved while a fixed-orientation home screen was in front once that screen leaves, so a rotation it replaces is written again, three writes in all, before the wait fails with that reason, and with the home screen in front the rotation is written behind a blank test screen (`RotationNeutralActivity`) and the home screen brought back only for free rotation or a lock to the natural rotation; for another lock the blank screen stays in front until the next activity opens, preventing the fixed-orientation home screen and navigation bar from locking the display back to 0. A read-back that differs within 300 ms of the shell write itself is read again rather than written over (time spent returning to the home screen counts toward those 300 ms), since right after a density change the first read-back can still be the old value; a timeout names the last value read and the number of writes. Eight checks run that wait on a fake clock: `aLateReadBackRightAfterAWriteIsReadAgainNotWrittenOver` (a read-back 145 ms late gets one write), `aRotationAndroidKeepsReplacingIsWrittenAgainOnlyAfterTheReadLagAndThenFails` (rewrites come at least 300 ms apart and the third replaced write fails), `aRotationAndroidReplacedOnceIsWrittenAgainAndKept` (two writes), `aReplacementAfterTheHomeScreenReturnsIsWrittenAgainAtOnce` (a replacement after the read lag is rewritten at the first read that sees it), `aSlowLayoutReadDoesNotHideAReplacementDuringTheHold` (a slow layout query does not hide a replacement during the hold), `aRotationReplacedDuringALayoutReadIsReadAgainBeforeAcceptingIt` (the rotation preference is read again after a layout query, including a replacement while that query runs), `runningOutOfTimeNamesTheLastReadAndTheWrites`, and `withoutALayoutCheckTheWindowsAreReadOnlyForAFailure` (the keep below reads the window dump only for a failure message). Below API 33, `withPhoneDisplay` first waits up to 10 s for the auto-rotate switch and user rotation to become a setting a size or density change leaves as it is, since a Samsung Android 12 phone kept `user_rotation` at 3 for about 5 s after a landscape screen closed; three more fake-clock checks cover that wait (`aRotationLeftByAClosedLandscapeScreenIsAwaitedBeforeTheResize`, `aRotationThatStaysLockedIsReturnedAfterTheWait`, `aSettingThatAlreadySurvivesIsReadOnce`). Layout is polled throughout the hold as in display setup before the read-lag wait was added, and the rotation preference is read again after each layout query before it can pass. Tests that turn the display under their own screen (`AppearanceAndInsetsTest`, `ThemePreviewLayoutTest`, `OrientationOverride.show`) write through `DisplaySettings.keepUserRotation`: the same write, read-back wait, rewrites and 500 ms keep check, without waiting for the window layout to complete, since those tests wait for what they check themselves. `rotationLockTheHomeScreenWouldUndoStaysBehindTheBlankScreen` locks rotation 1 from the home screen, checks for two seconds that the blank screen stays in front and the lock reads `lock 1`, and that restoring `lock 0` brings the home screen back; `blankScreenAndHomeRotationsReadFromTheDump` checks how the blank screen is recognised in the activity dump in both record forms. `aRestoredLockTheScreenInFrontDoesNotShowIsNamedAsTheCause` checks that a closing test's failure to put back a lock other than the natural rotation, with the lock holding but the display not turned to it, names the home screen in front and the natural-rotation start as the cause. `rotationLockWrittenOnTheHomeScreenSurvivesOpeningAnApp` leaves a save of rotation 0 behind (locked while an app showed, then home, then free), locks rotation 1 on the home screen and checks it still reads `lock 1` for a second after an app opens; below API 35 it checks the refusal instead. |
| `SavedSettingsTest` | `restore` (in `SavedSettings.kt`), which every test uses to put back an app setting it changed, leaves the restored value in the settings file itself when it returns, 20 writes in a row: the setters save with `apply()`, whose write can be lost when the orchestrator ends the test process right after, and the next test then starts from the value left behind. |
| `SystemWaitTest` | When the waits in `DisplayOverlays` give up (`SystemWait`): a read the device took 17.7 seconds to answer counts two seconds of the ten, as in the restore that failed on a busy Android 13 emulator; a state that stays the same gives up after ten seconds of answered reads, and slow reads still count two seconds each; a change in the state starts the ten seconds again; a state that keeps changing gives up at five minutes. |
| `SystemWindowStateTest` | Reading the system's own windows for the waits in `DisplayOverlays`: a home app that is resumed, drawn, focused and has the current resources counts as settled; a pending relaunch, an undrawn window, older resources, a display still frozen for a rotation or the system's "isn't responding" dialog do not, and the dialog is named only when it is visible and owned by the system. `thisDevicesHomeScreenReadsAsSettled` presses Home and reads the device's real output. |

| design `ExampleInstrumentedTest.useAppContext` | Design module instrumentation uses the expected target package. |

The startup permission fixture uses Android's test-only
`PermissionManager.revokePostNotificationPermissionWithoutKillForTest` through reflection,
because it is not in the public SDK. It borrows shell permission identity only for that call
and always releases it in `finally`. It also clears the prior permission decision flags so
a later download can still request permission as on a fresh installation. A normal runtime permission revocation would kill the
target process containing the instrumentation. The forced grant keeps this regression
reproducible when run alone or after any earlier test, including `StoreDownloadTest`'s real
notification Allow action. No dialog is dismissed during startup or browsing.

`StoreCatalogTest` is a JVM unit test for the extracted feed: original key fallback, added/changed
pack events, count forwarding and detaching both subscriptions.

## Verification history

The September 26–27 record predates [#130](https://github.com/kimjisub/unipad-android/pull/130): 36 tests,
13 failures before the first FAB migration, then 35 passes and one Store browsing failure on
offline API 35. By `f093afba`, that migration was already in main. #130 preserved every existing
screen scenario and records three complete runs of its final commit.

Historical ignored Import/Reconnect tests had been reported as failures by the connected test
engine. They are now ordinary tests of the actual Import and Settings controls. No test is ignored.

## Limits

- This suite does not prove Firebase production availability or production downloads. It tests
  store UI with a controlled catalogue; real HTTP/import behaviour has separate code tests.
- The instrumentation lives in the app process. Settings persistence rebuilds the cleared task;
  it does not kill and restart that process.
- Emulator checks do not prove real USB MIDI hardware behavior, audible output, or every OS/device.
- The deletion failure fixture nests folders inside the pack until the innermost one is beyond the
  kernel's path length limit, so the app cannot empty the pack. Permission bits were not used
  because Android 10's emulated storage ignores them. If the fixture cannot be built, the test
  fails explicitly instead of silently skipping, and it removes the folders afterwards. If a run
  stops before that cleanup, the next test pack install takes the folders apart before deleting.

## Overlapping file imports (isolated device regression)

`UniPackImportOverlapDeviceTest` runs the real importer and pack reader against two controlled
Android input pipes. Both ZIPs have the same display name and different metadata and silent WAV
files. A third pack already exists under that name. Both input requests must reach their gates
before either receives bytes; the first import then finishes before the second input is released.
The test checks separate output folders, every relative file path and SHA-256, the unchanged
existing pack, parsed titles and sound counts, and temporary ZIP cleanup. Timestamps and operation
ids appear in the instrumentation output. The main thread only constructs the importers and runs
their normal callbacks; all waits have a 15-second limit and run off the main thread.

This test requires API 29+ for `ContentResolver.wrap`. It uses a unique directory under the app's
cache, redirects only its import cache and input resolver, removes that directory in `finally`,
and cancels only notifications carrying its unique ZIP name. It never uses the library workspace,
plays sound, launches an activity, or contacts a pack server. Failure and cancellation preservation
remain covered separately by `UniPackInstallOverlapTest`; this device test covers two successes.

Borrow a device (a phone first) and set `ANDROID_SERIAL` to its serial:

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
adb -s "$ANDROID_SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$ANDROID_SERIAL" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$ANDROID_SERIAL" shell am instrument -w -r \
  -e class com.kimjisub.launchpad.UniPackImportOverlapDeviceTest \
  com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.BrowserTestRunner
```

Keep the device offline during this check so application startup cannot send test traffic.
Restore its prior network state afterward. Direct instrumentation
avoids Gradle uninstalling existing app data. `adb` exits zero even for a JUnit failure: require
`OK (1 test)` and status code `0` for the test, not just the shell exit code.

For the before/after comparison, export parent `c7bb0af67578be3cea90ea812499a0f81aa336e3`
of fix merge `5a8bca8d5d6b3ac90786ef49857e86b52a3980af` into a separate temporary directory,
copy this exact test there, build both APKs, and run the same command on the same borrowed device.
That source selects the output path in each constructor before creating the folder, so this
schedule deterministically completes both imports into the same folder and fails the distinct
folder assertion; the final hashes also show the second pack replacing the first. Record the
exported source, test hash, APK hashes, raw output, and exit codes. Do not switch the working branch.

## Requirement-level native evidence

- `PackRootNamesDeviceTest` proves case sensitivity at the pack directory, loads all five
  uppercase root names, and rejects `info.txt` and `keySounds` (three tests).
- `AudioFormatPadDeviceTest` forwards decoding, native loading and native playback to the
  real engine for WAV, MP3, OGG, M4A and both MP3-under-WAV variants (six tests).
  It verifies buffer identity and the selected pad's native sound ID; it does not capture
  the rendered output waveform.
- [The native evidence runner](../../../scripts/NATIVE_GRAMMAR_RESULTS.md) preserves
  requirement IDs, the reviewed fixed test manifest and original results. Audio output
  conformance stays unverified without an output waveform.

### External audio output

`EmulatorOutputScreenTest` loads an original fixed pack and injects real screen
touches. With a host session it coordinates external emulator recording; only
the host WAV verdict counts as an audio pass. See [the capture commands, stable
result names and evidence contract](../../../scripts/AUDIO_OUTPUT.md).

### Upgrade over the published build

Not an instrumented test: release builds are not debuggable, so `scripts/upgrade_check.py`
installs the published build and the candidate over each other on a rooted emulator and
compares packs, database rows and settings before and after. See [its usage, scenarios and
evidence](../../../scripts/UPGRADE_CHECK.md).
Use that emulator helper for OS compatibility checks; verify upgrade behavior on a borrowed
phone separately. The helper's root requirement does not make an emulator a phone functional gate.

### Release candidate without Firebase, and its bytecode and manifest

Also outside the instrumented suite, run on the release candidate:
`scripts/firebase_off_check.py` disables Firebase's start-up provider on a rented, rooted
emulator and walks the main screen, Store, Settings and a play screen without a crash, then
checks Firebase starts once enabled again ([usage](../../../scripts/FIREBASE_OFF_CHECK.md)).
That rooted emulator check is for OS compatibility; it does not replace functional checks
on a borrowed phone.
`scripts/check_release_bundle.py` compares the candidate with the published build without a
device: diagnostic keys kept after R8, no system media player construction, and permission,
feature, query and receiver changes in the merged manifest
([usage](../../../scripts/RELEASE_BUNDLE_CHECK.md)).

### Rotation and covering windows

`RotationPlaybackTest` enables all three system animation scales at 1.0 and restores
the prior values in `finally`. It checks a short focus transition with a held
controller input, then manual playback and autoplay across landscape/reverse-landscape
and display-size changes. The exact pad/logo colors, rendered logo, running loop
and unchanged autoplay state must survive beyond the focus grace period. Opening
the notification shade must still release sounds and lights and require manual
resume. Audio assertions record real runner requests; they do not prove speaker output.
`LogoLedEvidenceTest` also enables animations explicitly so Gradle's animation
disabling cannot hide a rotation regression. On Android 10 a rotation requested within about
two seconds after `wm size` is written and then put back to the previous value by the system,
with or without an orientation request from the app; at 720x840 Android 10 also ignores the
app's landscape request, so the play screen stayed portrait. The shared `DisplayRotation.freeze`
(also used by `PlayActivityTest`) therefore counts a rotation only once the display still has it
three seconds after the request, asks again otherwise, and the test prints the number of requests
per layout (`rotationRequests=`). Each layout must still reach its own width, orientation,
density and 32 visible chain buttons, and the rotation is checked again before the captures; a
layout that does not settle names each of those values as last seen. Android reports the play
screen as landscape only while its app area, after the display cutout and navigation bar, is wider
than tall, so the compact landscape layout uses a 720x960 display: at 720x840 an Android 12 phone
with a 77 px cutout band left 667x720 (333x336 dp), a portrait configuration on a landscape display.
This test runs on API 29 on its own (verified on the Android 10 emulator); the rest of the base
feature suite runs on API 31+. Only API 31-32 skips its platform-language case; API 33+ runs it.
See the explicit skip list in the base-feature README.

### Scroll position through resizing

`basefeatures.ResizeScrollPositionTest` opens the library with 16 local packs, Settings,
the play options, and Store with an offline catalogue. On a tablet-sized display (a phone-sized one
for Settings, whose community places a tablet shows without scrolling) it scrolls
each screen, records the first visible text and scroll position, rotates to a taller window
and back, then changes the landscape window width and height and restores them. Both comparisons
must preserve the original position. Pack lists compare their stable row identities, including a
partially visible first row. The library also checks that sorting clears the saved position.
On a phone-sized landscape display the library window narrows past 560 dp, where the
information panel goes under the list, and widens back: the list keeps its scroll position and
first row, and an open search keeps its query, its focus and the keyboard. A search keyboard put
away with Back is watched through both changes and must not come back, while the panel stays in
view and the field keeps its focus and query.
The taller-window position and scroll range are printed
so a run shows when the entire content fits. Captures are named
`basefeatures-captures/resize-{library,search,settings,options,store}-*.png`.

The existing animated playback rotation checks also turn the device itself; large-screen
Android can ignore an activity-only orientation request. Their expected rotation, playback
checks and time limits are unchanged, and the device rotation is unfrozen during cleanup.

`basefeatures.ResizeScrollMutationTest` exercises the production scroll helpers in small
Compose fixtures. It checks a resize during an unfinished touch gesture, a list whose row
width changes while flinging, an explicit list reset during dragging, and content shrink/growth.
A controlled Compose clock checks that content growth does not interrupt a fling; matching
control cases establish that scrolling and restoration work without the competing changes.
All nine cases run on a phone-sized window or larger and save resize captures under
`resize-mutation/`.

## Browser visit analytics

`BrowserTestRunner` marks only the current instrumented app process as a test run. The shared
`browse` helper adds `no_analytics=1` to `unipad.io` pages in that process, including the
getting-started, theme, homepage and MIDI help links. Existing query text and fragments are
preserved; other hosts are unchanged. No preference or file stores this signal. A normal app
launch, including a manual launch on an emulator without instrumentation, keeps its original
addresses. Such manual test visits require a separate analytics exclusion mechanism.

`BrowserLinksTest` checks the URL policy on the JVM. `BrowserLinksDeviceTest` checks the runner
signal and outgoing intents; `PackWebsiteDeviceTest` checks the same path for pack metadata.
For an offline Chrome capture of the real theme button, pass the instrumentation argument
`captureBrowserLinks=true`; without it the test intercepts the outgoing intent without opening
an external app. The capture waits for Chrome's address bar, so dismiss Chrome's first-run and
notice screens (for example "Enhanced ad privacy in Chrome") before the run. Save the borrowed
device's network state before an offline normal-launch comparison and restore it after capturing
both addresses. Use a transport that survives disconnection; do not drop wireless ADB.

### Store first-play guide

The guide runs in the main screen's Store tab. `basefeatures.StoreGuideTest` checks entry from
an empty library, normal Store entry without a tip, hiding the tip, choosing a pack, relaunching,
playing the downloaded pack with the first-pad tip, and opening the file picker after a list failure.
It also imports a ZIP through a document provider while the failed Store tab stays selected, retries,
and checks that the imported pack is marked downloaded and opens with its sounds loaded.
`StoreGuideTest.failedListKeepsBothActionsReachableAtTheRequiredSizes` fails the list on a
640×360 dp phone (Korean and English, font scale 1.0 and 2.0, with and without the tip) and on a
914×411 dp phone (a tablet checks its own size instead): Try again and Import UniPack must each sit
wholly inside the failure's place, scrolling if needed, clear of the panel under it and at least
48 dp on both sides. A bounds rectangle that ends on the place's edge was cut by it and does not
pass. The two actions sit side by side on the small phone and one above the other elsewhere; the
screen reader reads the title, then both actions as buttons; Import UniPack opens the file picker
and Try again asks the catalogue again and leaves the failure.
`StorePackPanelLayoutTest` measures the guide title and list-failure line at 200% font size in the
narrow panel, including every spaced language, and checks that Hide tip remains reachable.
The step rail belongs only to the guide, and the store's pack information and round action button
keep the tab's normal layout. `StoreTabDownloadDeviceTest` checks that receiving a pack continues
while the library tab is open.
