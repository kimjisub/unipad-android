# Base features preflight

This is a deterministic **debug-build integration suite**, separate from the legacy UI tests.
It taps real screens and feeds the real pack parser, importer, runners, database and MIDI driver.
It does not contact production pack servers, increment real download statistics or play audio
through the host speaker. Version-specific skips are reported separately from passes.

## Run only this suite

Borrow a test device, preferably a real phone, with a dedicated, disposable app installation,
English system language and no screen-lock PIN. Use Android 12 (API 31) or newer for this suite.
Use emulators only for OS compatibility checks or screen shapes unavailable on phones.
The suite refuses an installation containing non-fixture packs. It only removes its named fixture
folders/rows; it does not clear the whole database or app data.

Use your environment's device-lending tool to borrow and return the device and run protected
native suites. The example below uses a `devices.py`-compatible command supplied by that
environment; it is not included in this repository. Set `DEVICES_TOOL` to its path.

```bash
export DEVICES_TOOL=/path/to/devices.py
python3 "$DEVICES_TOOL" up-android 12
export ANDROID_SERIAL='<serial-printed-by-the-lending-tool>'
python3 "$DEVICES_TOOL" lease "$ANDROID_SERIAL"
export DEVICE_GENERATION='<generation-from-the-lease>'
```

For an OS compatibility check, borrow the selected boundary version instead (for example,
`up-android 17 --purpose compatibility`). Functional checks use a phone. The catalogue and downloads
use test doubles. Keep the network connection needed for wireless ADB; do not disable that
connection while the phone is lent. If your transport permits an offline device, save its network
settings first and restore those settings before returning it.

Run the classes listed in `BaseFeaturesSuite`. This Python entry passes a list of selectors in
both Bash and Zsh, refuses an empty class list and propagates the runner's exit code:

```bash
python3 - <<'PYTHON'
import importlib.util
import os
from pathlib import Path
import subprocess
spec = importlib.util.spec_from_file_location("results", "scripts/check_connected_results.py")
results = importlib.util.module_from_spec(spec)
spec.loader.exec_module(results)
suite = Path("app/src/androidTest/java/com/kimjisub/launchpad/basefeatures/BaseFeaturesSuite.kt").read_text()
listed = results.SUITE_CLASSES.search(suite)
assert listed, "Missing suite class list"
names = results.CLASS_LITERAL.findall(listed.group(1))
assert names, "Empty suite class list"
classes = [name if "." in name else "com.kimjisub.launchpad.basefeatures." + name for name in names]
serial = os.environ["ANDROID_SERIAL"]
api = subprocess.check_output(["adb", "-s", serial, "shell", "getprop", "ro.build.version.sdk"], text=True).strip()
env = dict(os.environ, CONNECTED_TEST_DEVICE_API=api)
raise SystemExit(subprocess.call([
    "python3", os.environ["DEVICES_TOOL"], "native", serial,
    "--generation", os.environ["DEVICE_GENERATION"], "--", "scripts/ci-connected-tests.sh", *classes,
], env=env))
PYTHON
```

The connected runner excludes aggregate suites during discovery, checks every selected test
result and saves captures. `CONNECTED_TEST_DEVICE_API` is the device's actual SDK level, not its
Android version number; the result checker also accepts it as `--device-api`.

### Version-specific skips

All declared tests must still appear in the JUnit XML. The checker prints discovered, executed,
passed, failed, errored and skipped counts; executed excludes skips, and passed excludes skips,
failures and errors. Only this named skip is allowed below API 33. Every other skip, missing
result, duplicate result or failure still fails the run. Without a device API, all skips fail.
Run this case on an API 33+ phone when one is available; an emulator compatibility check does
not replace that phone check.

The connected XML reporter writes the JUnit assumption as a skip and Gradle succeeds. An
assumption written as a failure (as the reporter of Android Gradle plugin 9.4 did) stays a failure.
The connected runner preserves every nonzero Gradle exit as a failed run, even when the XML
contains only allowed skips. It records the original `connected_gradle_exit_code` in
`ui-status.txt`. Failed device restoration also fails the run.

| Test | Below API 33 | Reason |
|---|---|---|
| `AppearanceAndInsetsTest.languageAndSkinSelectionPersistAndPlayLoadsSelectedSkin` | Skipped | Changes `LocaleManager.applicationLocales`, added in API 33, and verifies recreated Settings and skin rendering. |

`BaseFeaturesSuite` includes this case. `AudioOutputFailureTest` is not in the suite; its four cases set
the app language through AppCompat below API 33 and run on Android 12 without skips. Run them separately:

```bash
export CONNECTED_TEST_DEVICE_API=$(adb -s "$ANDROID_SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')
python3 "$DEVICES_TOOL" native "$ANDROID_SERIAL" --generation "$DEVICE_GENERATION" -- \
  scripts/ci-connected-tests.sh com.kimjisub.launchpad.basefeatures.AudioOutputFailureTest
```

ZIP import uses `MediaStore.Downloads` (API 29), so it runs on
Android 12; rotation, insets and lifecycle checks also run there without API 33 assumptions.

### API 33+ suite and process recovery

`scripts/run-base-features.sh` still requires API 33+ and rejects skips. Use it only on such a
borrowed device with airplane mode enabled; it also runs the separate process-death recovery
check described below. Use a transport that stays connected in airplane mode. It is
not the Android 12 entry point.

```bash
python3 "$DEVICES_TOOL" native "$ANDROID_SERIAL" --generation "$DEVICE_GENERATION" -- \
  scripts/run-base-features.sh "$ANDROID_SERIAL"
```

With `PREBUILT_TESTS=1` both scripts test APKs built elsewhere; see
[PREBUILT_TESTS.md](../../../../../../../../scripts/PREBUILT_TESTS.md).

The shell runner uses an explicit serial for every device action and checks the JUnit footer:
`adb shell am instrument` alone can exit zero after a failed test. The footer must count exactly
the `@Test` methods declared by the classes `BaseFeaturesSuite` lists
(`scripts/check_connected_results.py --suite`), and this additional runner permits no skips.
The suite includes every `MidiAppConnectionTest` case; read the current expected count with
`python3 scripts/check_connected_results.py --suite <BaseFeaturesSuite.kt> app`.
That class name is fully qualified in the suite so the source counter can resolve it outside
the `basefeatures` package; removing the entry lowers the expected count by its test methods.
It does not start a device. Before instrumentation it prepares both installed debug packages
with `cmd package compile -f -m speed`, matching the merged Gradle debug test preparation.
This completes code verification outside the app startup deadline; it does not change app startup,
assertions or timeouts. Debuggable packages may report a `verify` compiler filter rather than
full optimization. Archive `dumpsys package dexopt` with the run output.
No baseline fixture is downloaded. Screenshots are copied by the shell to
`/data/local/tmp/unipad_tests/basefeatures-captures/`, so they survive the target and test
applications being uninstalled at the end of a complete Gradle run. `scripts/ci-connected-tests.sh`
and `scripts/run-base-features.sh` empty that folder before the tests start and copy it to
`<results>/captures/` when they end, failed or not; `captures-pull.txt` records the copy.
Without that script, clear the shell-owned folder before a new run to avoid mistaking older
captures for new ones, and pull it with `adb -s <serial> pull /data/local/tmp/unipad_tests`
before returning the borrowed device with `python3 "$DEVICES_TOOL" down`.
`MidiAppConnectionTest` saves its screens there too, as `midi-apps-<step>.png`.
Readiness failure screenshots, activity state and hierarchy are kept under the same root.

## Screen transition synchronization

Below API 33, the main-search keyboard layout cases invoke the displayed button's
accessibility action to avoid stale injected touch coordinates after navigation restoration.
They still require the real keyboard and drag the content above it.

`FeatureScreen` retains the 10-second node, scroll and state deadlines. On API 34+,
queries clear `UiAutomation`'s accessibility cache before reading the current window;
locale recreation, rotation and DocumentsUI replacement can otherwise leave a previous
window or null child nodes in the cached tree. Click helpers reacquire only on a stale
node, within the same deadline. Query and click operations temporarily cap UI Automator's
implicit idle wait at 500 ms, as the legacy helper does: playing animation can continue
producing accessibility events and replace a node during the default 10-second idle wait.
The explicit 10-second checks and their expected controls remain unchanged; the previous
idle setting is restored after each operation. `ActivityReadiness`, shared with legacy
launcher tests, waits within the feature tests' existing 10-second budget for the resumed
activity to be laid out and for its window or an app-owned dialog to have focus before
querying controls. Legacy launches wait up to 45 seconds for the requested activity to finish creation,
then up to 45 seconds for MainActivity to resume, then up to 20 seconds for its window
to be laid out and focused (an app-owned dialog may hold focus). The former "App did not start"
check is now this window-readiness check; the later main-screen content checks remain.
A missing-node capture also saves the hierarchy and
resumed activity's locale, layout size and focus state.

The language/skin check waits for the initial Settings window to be laid out and focused,
and for the requested locale to reach a ready Settings window before scrolling. It still
checks Korean and English text, fresh-screen scroll position, the requested skin preference after the Apply handler runs and
rendered pad pixels. The ZIP check always opens the real picker drawer, selects the Downloads root
inside that drawer and confirms its toolbar title before selecting the ZIP. That root's title is
read from the Downloads provider's own text, in the configured device languages and its
untranslated default, so the check runs in any system language without changing it: the provider
can retain an earlier translation after a system language change (a Korean-only Galaxy Note10
still showed "Downloads" after English had been removed). Both lookups stay scoped
to the picker drawer or toolbar. The Store guide uses the tagged Get a pack button, since
the progress step can have the same text. A failed-list check saves its screen, hierarchy
and catalogue attachment state before asserting. The ZIP check still checks the result text, pack title, Play now action and imported pack id; a result dialog
owns focus, so MainActivity focus is not a prerequisite for inspecting that dialog.
The picker accessibility action has one 10-second lookup budget. It reacquires a stale
node before acceptance, including a rejected action whose node no longer refreshes.
It stops immediately after acceptance and fails a rejected action on a live node
without sending it again. Terminal failures retain the exception plus the screen,
hierarchy and activity state. `AccessibilityClickTest` checks this policy, replaces a
rotated picker and verifies exactly one accepted roots click. Keyboard timeout messages
also record the selected input method and whether its window exists and is visible;
the keyboard deadline and stable-boundary condition are unchanged.

## Existing coverage and the gaps this suite fills

Existing coverage is an inventory, not a claim that the entire legacy suite passed in this change.
Those tests continue to run separately; their maintenance is covered by the complete run in
[the instrumented test inventory](../../../../../README.md). The merged
`UniPackImportOverlapDeviceTest` already supplies the importer analytics argument using a no-op
sink; this suite does not change that file.

| Base feature | Existing tests | New deterministic screen coverage | Status and remaining check |
|---|---|---|---|
| 1. Start, empty/populated library, settings | `AppLaunchTest`, `MainActivityTest`, `SettingsTest`, `MainActivityListLedTest`, `PackSearchTest` | `launcherEmptyLibrarySettingsThenPopulatedLibrary` | Automatic for launcher, both library states and opening/closing settings. Fresh install permission flows remain a separate check. |
| 2. ZIP import, result, opening pack; retired share links | `UniPackInstallOverlapTest`, `UniPackImportOverlapDeviceTest`, `PackImportUsageTest` check importer files/races/outcomes | `filePickerImportsZipShowsResultAndOpensImportedPack`, `sharedCodeLinkHasNoHandlingActivity`, `retiredScreenHasNoActivityRegistration` | Automatic for actual document picker/import/result/play, unchanged size display, no main-thread file access during import/result rendering, and absence of the retired share link/screen. |
| 3. Sound request, keyLED, chains, simultaneous fingers and cancellation | `SoundRunnerTest`, `LedRunnerDeliveryTest`, `PlayActivityViewModelLedTest`, `PlayActivityTest` | `padTouchRequestsSoundFromLoadedPack`, `padPressedWhileTheClosedOptionsWindowFadesOutPlays`, `twoSimultaneousFingersPlayBothPadsAndReleaseBoth`, `fingerLiftedAfterChainChangeStopsOnlyTheLoopItStarted`, `MultiTouchPadModeTest`, `MultiTouchSlideModeTest`, `MouseInputTest`, `HeldPadLayoutChangeTest`, `HeldPadLeavingScreenTest`, `MixedPointerInputTest`, `PadEdgeTouchTest` (see below) | Partial: automatic request IDs, displayed LED color/on/off, actual chain-button input, a pad pressed while the closed options window still fades out, injected multi-finger touchscreen gestures in both pad input modes, per-pad and whole-gesture cancellation, repeat cancellation, re-press and finite-sample release rules, lifting or cancelling a finger after the chain changed, for sounds and keyLED loops (the shared chain-release cases), a held pad released when the play screen pauses behind another activity or Home hides it, an injected mouse on pads and chains, and presses at every pad's edges and corners on square and stretched packs. Audible output/latency and real fingers need a real device/headphones. |
| 4. AutoPlay start/pause/stop, practice hints | `AutoPlayRunnerTest`, `PlayActivityTest.testPlayActivityAutoPlayControls` | `autoplayStartsPausesResumesAndStopsThroughScreenControls`, `guideAndStepPracticeShowHintsAndStepWaitsForPadInput`, `stepPracticeContinuesPastAMoveToAChainThePackLacks`, `stepPracticeFollowsHintsAcrossChainsAndEndsOnlyAfterTheLastPad`, `stepPracticeFollowsALongSongOverEightChainsToItsLastPad` | Partial: automatic controls, frozen/resumed progress, sound requests, guide light, practice waiting/advancing, a pad whose sound moves to a chain the pack lacks, and a whole step practice: a short four-pad sequence over two chains is followed by pressing each hinted pad and the hinted chain button. Practice does not move on a press on the wrong chain or an unhinted pad, and only the last pad ends it (mode off, runner stopped, controls gone). A whole song on an 8x8 pack with eight chains (`LongPracticeSong`: 651 autoPlay commands, 140 steps with chords and `touch` notes, nine chain moves up, down and back) is stepped through to its last pad: every hint matches the song's next group, each move waits for its chain button, practice ends only after the last pad, and the app process neither restarts nor reports an error state. The song is written by the test, not a recorded pack, and its sounds are silent. |
| 5. MIDI discovery, input, output | `MidiConnectionLifecycleTest`, driver tests, logo/velocity tests | `virtualLaunchpadIsDiscoveredPadInputPlaysAndKeyLedSendsPackets`, `virtualLaunchpadReconnectsWhilePlayingAndRestoresInputAndLights`, all nine `MidiAppConnectionTest` cases, `LaunchpadMainScreenTest.launchpadTopKeysChooseAPackAndOpenIt` | Partial: synthetic app-layer connection/banner, real Launchpad S decoder, pad/chain input, sound request, encoded LED on/off output, detach and reattach while the same play screen stays open; a new connection requests sound and sends LED on/off packets while the detached driver stays inert. The first connection drains its own LED on/off cycle before detaching, and the second connection requires an off packet after its new on packet. The apps-on-this-phone tab also discovers test services through Android's real MIDI service, opens only the selected ports, carries pad input and light output, preserves a connection across screen recreation, handles a stopped service, input-only and busy light ports, and refuses an app connection while a USB connection is held, then connects on retry once it is released. Korean help, a narrow window and large text are covered. USB enumeration/permission, cable/electrical behavior and third-party app compatibility require separate checks. |
| 6. Store/download, delete/history/bookmark | `StoreTest` uses an offline `StoreCatalog`; `UniPackDownloadPathTest`, `MainActivityTest.testUnipackDeletion`, `UnipackRepositoryDeleteTest` | `offlineCatalogDownloadUpdatesResultAndLibrary`, `deletePackRemovesFilesHistoryAndBookmarkReinstallStartsFresh`, `deleteConfirmationIgnoresRightAndMiddleClicksButNotLeftClicks` | Automatic fake catalog → ZIP → downloaded state/library; delete removes files and only its record, reinstall starts without history/bookmark; injected right/middle mouse clicks on the confirmation do not delete, a left click still acts. The real Store list and one real download on the release candidate: `scripts/release_store_check.py` (see below). |
| 7. Language, skin, rotation, bars/cutout, keyboard | `SettingsTest.testInfoRowsFollowDeviceLanguage`, `ThemeTest`, `PlayActivityTest.testPlayScreenStaysClearOfSystemBarsAndCutout`, `StoreTest.testStoreLastRowClearOfSystemBars` | `languageAndSkinSelectionPersistAndPlayLoadsSelectedSkin`, `rotationKeepsPackAndChainAndPadsStayClearOfBarsAndCutout`, `mainScreenButtonsStayClearOfSideNavigationBarAndCutout`, `settingsScreenStaysClearOfSideNavigationBarAndCutout`, `themeScreenStaysClearOfSideNavigationBarAndCutout`, `transferScreenStaysClearOfSideNavigationBarAndCutout`, `midiSelectScreenStaysClearOfSideNavigationBarAndCutout`, `midiSelectRotatesAfterReopeningFromReverseLandscape`, `midiSelectRotatesAfterReopeningFromReverseLandscapeAgain`, `midiSelectRotatesAfterReopeningFromReverseLandscapeThirdTime`, `midiSelectRotatesAfterReopeningFromReverseLandscapeFourthTime`, `midiSelectRotatesWithExistingNavigationSettings`, `settingsScreenEndsAboveTabletNavigationBar`, `themeScreenEndsAboveTabletNavigationBar`, `transferScreenEndsAboveTabletNavigationBar`, `midiSelectScreenEndsAboveTabletNavigationBar`, `emptyLibraryGuideStaysClearOfGestureNavigation`, `mainScreenSearchKeyboardCoversLeftPanelWithoutSqueezingIt`, `mainScreenSearchResultsScrollAboveKeyboard`, `mainScreenNoSearchResultsScrollAboveKeyboard`, `transferScreenSearchResultsScrollAboveKeyboardOnTablet` | Partial: per-app English/Korean settings, apply/persist/render skin, both landscape rotations, pack/chain preservation, bounds vs actual system insets. The play, main, settings (both categories), theme, transfer and MIDI device screen tests turn on three-button navigation and a punch-hole cutout themselves (`DisplayOverlays`, restored afterwards) and check every control on screen lies clear of the side bar and the cutout in both landscape rotations. The MIDI device screen is also reopened after the main screen's reverse-landscape check, twelve times switching those overlays each time (four tests of three rounds) and ten times under the device's own settings. The tablet tests turn on three-button navigation and lower the display density until the smallest width is 720 dp and lock the display in landscape (`wm density`, `wm user-rotation`, restored afterwards), so the bar, or the taskbar holding its buttons, runs along the bottom in landscape; they drag every list on the settings (both categories), theme, transfer (30 packs) and MIDI device screens to its end and check every control then lies above the bar. The empty library test turns on gesture navigation and the largest font size (2.0, restored afterwards; the app draws it at its 1.3 cap), scrolls the guide to its end and checks its buttons stay above the gesture handle. The search keyboard covers the main screen's left panel without resizing it; dragging the results in the strip left above the keyboard brings the last row, and the "no results" clear button, above it. On the tablet-sized transfer screen a search matching ten of the packs likewise leaves the last match draggable above the keyboard. On a landscape phone that keyboard reaches up to the transfer screen's search field and leaves none of its list in view, which this suite does not change. The main and transfer windows explicitly draw edge-to-edge and request `adjustResize`. Below API 30 they hide the status bar when created and whenever their window regains focus, without `FLAG_FULLSCREEN`, which otherwise blocks the keyboard insets needed by Compose. Their lists reserve the keyboard space while the panels remain full height. The four keyboard tests and `SearchKeyboardLayoutTest` can also run separately below API 33 (verified on API 29); they do not require the platform language API. `SearchWindowReturnTest` checks the status bar remains hidden after returning from settings, playing and the system file picker on the main screen, and after the file picker or a dialog on the transfer screen. It reads the actual system status-bar window below API 30. The keyboard tests share the actual keyboard window boundary, independent of the insets received by the app. `SearchKeyboardLayoutTest` also requires the complete import button to remain reachable by physical drags at font scales 1.0 and 2.0, checks the search actions, dismissal/reopening and closing search, and restores an originally unset font scale. The play rotation test also requires both overlays to reach each rotated window before checking all 64 pads and visible chain buttons, retaining the loaded pack and chain, then tapping a pad. Other form factors still need repeated device configurations. |
| 8. Background/lock/return while playing | `AudioFocusPolicyTest` covers focus policy; transfer lifecycle test covers a different screen | `playingSurvivesHomeAndScreenLockWithoutLosingPackOrChain`, `playingReturnsAfterBackgroundActivityDestruction` | Partial: Home, screen off/on, silence on leave, same activity/viewmodel/process/chain and a new sound request after returning. The additional destruction test sends play behind Home, clears the stopped activity's `ViewModelStore` and requests `Activity.recreate()`, then waits for the old activity to be destroyed. Clearing the store explicitly prevents configuration recreation from retaining the loaded viewmodel. Returning through its recent-apps card must create a different activity and viewmodel, reload a different pack object from the saved intent path, lay out all 64 pads with nonempty bounds and request the expected sound again. The instrumented process stays alive; the old viewmodel and loaded pack do not survive this return. This models loss of activity-scoped state with public lifecycle APIs and does not change device-wide developer settings. `ProcessRecoveryDriver` additionally kills the stopped app process and verifies cold startup and saved-state restoration through Recents; see the process-death section below. OEM eviction decisions and lock/power policies still need separate checks. |

The held-pad layout checks wait for the accessibility window to match the new view bounds after
relayout, as the rotation/insets checks do, before injecting a new press. A configuration and new
pad bounds alone can precede the system window transaction, causing the first DOWN to be cancelled
before the layout change under test. The held-state and input cancellation assertions remain strict.

## Touch cancellation regression (base feature 3)

`twoSimultaneousFingersPlayBothPadsAndReleaseBoth` retains its simultaneous-pointer
press/release check and then runs three isolated scenarios, each with a fresh synthetic pack:

- `cancelledTouchesReleaseOnlyTheirPadsAndCanBePressedAgain`: injects DOWN/CANCEL/UP through the actual window
  and cancels an individual pointer with a cancelled POINTER_UP. A single cancelled pad loses its pressed light and
  looping keyLED execution and requests stopping its infinite voice. With two fingers held,
  a POINTER_UP carrying FLAG_CANCELED releases only that finger and preserves the other.
  A fresh press/release also leaves the other voice running. Repeated whole-gesture CANCEL
  and a following UP request no extra stop; a fresh press works. Finite samples continue on either UP or CANCEL.
- `wholeTouchStreamCancellationReleasesBothPads`: injects two touchscreen pointers through
  `UiAutomation` and cancels their whole stream. Both pressed lights, keyLED executions and
  infinite voices must release, with one stop request for each voice.
- `slideTouchCancellationStillReleasesBothPads`: injects two pointers and CANCEL through
  the actual window with Slide Mode enabled (checked as applied on the play screen) and verifies both infinite voices stop, with no extra stop from
  a repeated CANCEL or following UP.

These are synthetic events delivered to real screen input paths, not physical-finger checks.
`RecordingAudio.loops` records the requested repeat count; `stoppedVoices` records stop keys
(including empty key 0 on initial press). Resetting request history also resets the silence boundary
used by `ringingLoops`, so a fresh fixture starts with consistent playback tracking.
The `TouchCancellation` log tag prints the scenarios
and request snapshots. This is request evidence only, not proof of audible playback or silence.
Screenshots wait for the actual pad LED drawable to clear and two display frames to draw.
Captured PNGs include `single-pad-cancel`, `one-of-two-pads-cancel`, `whole-cancel-before`
and `whole-cancel-after`, plus the same pair with a `slide-cancel` prefix.
The former per-pad input ignored CANCEL. The current Compose input already turns
CANCEL into releases, so these checks protect that behavior without restoring the old listeners.
Every gesture goes through `Fingers`. The OS rejects duplicate events after CANCEL; defensive
repeat events are dispatched directly to the real Activity window (`Fingers.redeliverEnd`).
The first cancellation always uses UiAutomation. A failed screenshot after a failed release
check is attached to that failure instead of replacing it.

Run the existing test entry, or run the full BaseFeaturesSuite as above:

```bash
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.basefeatures.TouchPlaybackTest#twoSimultaneousFingersPlayBothPadsAndReleaseBoth \
  --no-daemon --console=plain
adb -s "$ANDROID_SERIAL" logcat -d -s TouchCancellation:I '*:S'
```

## Lifting a finger after the chain changed (base feature 3)

`fingerLiftedAfterChainChangeStopsOnlyTheLoopItStarted` plays the six cases of the shared
`chain-release-v1` corpus (`app/src/sharedTest/assets/chain-release-v1`, a byte copy of
unipad.io `meta/unipack-conformance/chain-release-v1`, checked against its manifest) with
injected fingers on the play screen, Slide Mode off: a pad held while another finger taps a chain
button, a pack that moves the chain 100 ms after a sound, two held pads with one lifted, a
cancelled finger followed by a new press of the same pad, a pad cycling through infinite, once and
three-times sounds, and a plain press and release. The corpus packs have no lights, so the test
gives each one a keyLED animation per sound line (`ChainReleaseLights`, written next to the unpacked
pack; the corpus files are unchanged): it lights a cell of its own in the pack's last columns and
repeats as often as its sound plays, endlessly for an infinite loop. Each step checks the sound
requests, which loops are still running, the chain, the press lights and which of those cells are
lit; lifting or cancelling a finger must stop only the infinite loop and the endless LED animation
that finger started.

The screen runs in real time, so it does not check when finite samples end, the instant before a
pack's timer moves the chain, the cells of finite LED animations, or a lift of a finger the system
already ended (the system never delivers it). `ChainReleaseCorpusTest` replays the same cases
through `PadTouchTracker`, `PlayActivityViewModel`, `SoundRunner` and `LedRunner` on a virtual clock
and checks all of these. Both are request and app LED state evidence only, not audible output or a
connected Launchpad's lights. The `ChainRelease` log tag prints every step and the
corpus files' SHA-256; captures are `chain-release-CR-001-<step>` and `chain-release-CR-003-<step>`.

```bash
./gradlew :app:testDebugUnitTest --tests 'com.kimjisub.launchpad.unipack.runner.ChainReleaseCorpusTest'
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.basefeatures.TouchPlaybackTest#fingerLiftedAfterChainChangeStopsOnlyTheLoopItStarted \
  --no-daemon --console=plain
adb -s "$ANDROID_SERIAL" logcat -d -s ChainRelease:I '*:S'
```

## Several fingers on the play screen

`Fingers` injects one multi-finger touchscreen gesture through `UiAutomation.injectInputEvent`
(`ACTION_DOWN`, `ACTION_POINTER_DOWN`, `ACTION_MOVE`, `ACTION_POINTER_UP`, `ACTION_UP`), so the app
receives it through the normal window dispatch. Results are the runner's sound requests
(`RecordingAudio.plays`) and the `PRESSED` light channel of every pad. Each case runs in both pad
input modes: Slide Mode off (the first-install default; a finger stays on the pad it first pressed)
and on (dragging moves the press). The test sets the preference and restores it afterwards.

| Case | Slide Mode off: `MultiTouchPadModeTest` | Slide Mode on: `MultiTouchSlideModeTest` |
|---|---|---|
| A. Two pads at once | `TouchPlaybackTest.twoSimultaneousFingersPlayBothPadsAndReleaseBoth` | `twoSimultaneousFingersPlayBothPadsAndReleaseBoth` |
| B. Five-finger chord | `fiveSimultaneousFingersPlayAndLightEveryPad` | same |
| C. Hold one pad, tap another three times | `heldPadStaysLitWhileAnotherPadIsTappedRepeatedly` | same |
| D. Drag onto the neighbour | `dragOntoNeighbourKeepsFirstPadAndPlaysNothingNew` (by design) | `dragOntoNeighbourMovesPressAndPlaysNewPad` |
| E. Two fingers dragged together | `twoFingersDraggedTogetherEachKeepTheirFirstPad` | `twoFingersDraggedTogetherEachMoveTheirOwnPad` |
| F. Lift one of two fingers | `liftingOneOfTwoFingersReleasesOnlyItsPad` | same |
| I. Palm on the margin beside the grid while a pad is held | `palmTouchingEdgeWhilePlayingPlaysNothingAndPadsKeepPlaying` | same |
| I. Palm resting on the margin before any pad is touched | `palmRestingOnEdgeBeforePlayingPlaysNothingAndPadsStillPlay` | same |
| J. Palm resting on the margin, another finger taps the chain buttons | `chainButtonSwitchesChainWhilePalmRestsOnEdge` | same |
| K. A pad held, another finger taps the chain buttons | `chainButtonSwitchesChainWhilePadIsHeld` | same |

A and B also check the screen itself, held and after release (`FeatureScreen.capturePads`).
A press sets the `PRESSED` channel and the pad view at once, but the display shows it only after
the next frame, so a screenshot taken on the channel alone could show the last pressed pad still
dark. The check waits, within the usual deadline, for one screenshot in which every pad's centre
pixel is the colour its own view draws and exactly the pressed pads hold a light, and saves that
screenshot: `two-fingers`, `five-fingers`, `five-fingers-slide`, each with a `-released` capture.
On failure the message lists each differing pad's view state, view colour and screen colour.

The margin point lies between the system back-gesture zone and the leftmost pad or chain button.
In J and K the chain buttons are tapped to the second chain and back, and must request no sound.
Case G cancellation is checked by the touch cancellation regression above in both modes.
Case H, lifting a finger after the chain changed, is checked above. Leaving the screen while
fingers remain held remains a separate check.
Injected touches do not prove how many fingers a given touchscreen recognises.

## A mouse on the play screen

`Mouse` injects what a USB mouse or trackpad sends an app (Android laptops, Chromebooks, tablets
with a mouse): hover moves while no button is held, then `ACTION_DOWN`, `ACTION_BUTTON_PRESS`,
`ACTION_MOVE`, `ACTION_BUTTON_RELEASE` and `ACTION_UP`, from the mouse source with the mouse tool
type. `MouseInputTest` checks that a left click plays a pad for as long as it is held, that
hovering plays nothing, a held drag with Slide Mode off and on, that right and middle presses
leave no pad playing, and that a left click on a chain button switches chain after the pointer
crossed the pads (Compose used to stop handing the embedded chain buttons that press).

## A pad held while the screen changes or another pointer joins

These classes check what happens to a pad that is still held when something other than a
plain lift ends it. `HeldPadTest` gives every first-chain pad its own endless loop (`loop` 0 in
`keySound`, a copy of the silent WAV per pad), so each sound request names the pad that made it and
a pad left playing shows as a loop nothing stopped (`RecordingAudio.ringingLoops`). Each case
first shows the held pad played, lit and loops with the pointer still down, then makes the change.
`HeldPadTest` uses the existing `RecordingAudio` constructor decoder for all its subclasses,
including layout changes: setup asserts that all 65 referenced files contain identical silence
and decodes it once. Byte-identical files share its PCM with separate load tokens and sound IDs;
the identity map keeps equal decoded values from merging file names. If a file changes after
setup, its different bytes use the real decoder. Cancellation is checked before and after reading
the bytes. `HeldPadAudioPreparationTest` checks all 65 sound identities, changed content at the
same path, and cancellation that becomes true only on the second check. Other fixtures retain
the default real decoder. No separate decoder-setting method or reuse state is installed.
The screen's existing 10-second preparation condition and all input/release assertions remain.
`ReceivedInput` records every touch and mouse event the play window received (action, device,
source, pointer ID and tool type; moves left out), logs it under the `ReceivedInput` tag and
quotes it in failure messages.

`HeldPadLayoutChangeTest` holds a pad with a finger (`Fingers`) through:

| Test | Change while the pad is held |
|---|---|
| `heldPadStopsWhenScreenTurnsToPortrait` | landscape → portrait (the screen's requested orientation) |
| `heldPadStopsWhenScreenTurnsBackToLandscape` | portrait → landscape |
| `heldPadStopsWhenWindowShrinks` | display shrunk to two thirds with `wm size`, then restored |
| `heldPadStopsWhenWindowGrowsBack` | shrunk display returned with `wm size reset`; the window must match its original bounds and no override may remain |

The pads must be laid out again. If the system cancels the touch at the change (one `ACTION_CANCEL`
for the held finger), the held pad must already be dark and silent at that moment. The test then
injects one `ACTION_CANCEL` of its own for that finger (`Fingers.forgetCancelled()`), allowed to go
undelivered: Android 17 still counts an injected gesture as down after the system cancelled it in
the window, and refuses the next `ACTION_DOWN` ("pointers already down") until the injecting side
ends it too. The window, whose touch already ended, must receive nothing from that cancel
(`HeldPadTest.forgetCancelledFingers`). Without a cancel,
the held pad is either released at the change or kept until the finger lifts; lit and looping must
agree, and no other pad may play. After the lift nothing is lit or looping, and the first tap in the
new layout plays and lights the pad under it. The play screen releases held pads when it lays the
grid out again (`PadTouchTracker.setGrid`); on the API 35 and 37 emulators the system did not cancel
the touch for any of the four changes.

`HeldPadLeavingScreenTest` holds a pad with a finger, Slide Mode off and on, while the play screen
leaves the front in two ways. `heldPadStopsWhenPlayScreenIsPaused` and
`heldPadStopsWhenPlayScreenIsPausedInSlideMode` pause it behind a floating activity
(`ActivityScenario.moveToState(STARTED)`) that leaves it visible, as the notification shade or a
call screen does. `heldPadStopsWhenAppGoesHome` and `heldPadStopsWhenAppGoesHomeInSlideMode` press
Home, as when switching apps. With the finger still down, the held pad's loop must stop and its
press light go off. The play screen then comes back (`moveToState(RESUMED)`, or its task brought to
the front as from recent apps); once its window is ready again the finger lifts (or the system's
cancel, which is logged, stands for the lift), nothing is lit or looping, and pressing the same pad
again plays, lights and loops it until it is lifted.

On the API 35 and 37 emulators the system cancelled the held touch when Home hid the play window, so
the Home cases pass through the shared cancellation handling, including the injected cancel above
that lets the same pad be pressed again on Android 17. It did not cancel it when the play screen
only paused; the paused cases are the ones that check the play screen lets go of the pad itself
(`padTouch.cancel()` in `PlayActivity.onPause`).

`MixedPointerInputTest` holds a pad with one pointer while the other presses and lifts from a
second pad, then the first lifts: mouse first and finger first, each with Slide Mode off and on.
The mouse is `Mouse`. The finger is `Touchscreen`, a second touchscreen created as a kernel input
device with the platform `uinput` shell tool: events injected through UiAutomation all arrive as
the same device (`-1`). With a held injected mouse press, the API 35 emulator ends that press as
soon as an injected finger lands, and the API 37 emulator refuses the finger (`Invalid DOWN event -
pointers already down for device DeviceId(-1)`); a real mouse and touchscreen are two devices. Each case checks
one `TOOL_TYPE_MOUSE` pointer and one `TOOL_TYPE_FINGER` pointer from the touchscreen's device ID
went down and ended.

The mouse is positioned before the finger presses, and a stationary `Mouse.press` injects no
extra hover. Android 14 rejects another device's hover during a held touch; the stationary click
still exercises the real press. On Android 13, a pending mouse hover exit can precede the finger's
`ACTION_CANCEL` and prevent Compose from synthesizing its release. The window must release held
pads directly on cancellation. Input delivery, sound, light and release checks stay unchanged;
received events include device, source, flags, pointer count and tool types. Captures preserve
the first press, second press, second release and final release.

Android may still end the first device's gesture in a window when another device starts one there
(input flag `enable_multi_device_same_window_stream` off, as on the API 35 and 37 emulators; the system
logs `Canceling pointers for device …`). The test accepts that only as one `ACTION_CANCEL` for
the first pointer before the second device's press, and then requires the first pad to stop at
that moment. Otherwise both pads must play until each is lifted. Either way, lifting one pointer
must not stop the other's pad or leave its own playing. A cancelled injected mouse press is
forgotten during the assertions without sending a release. During teardown, a cancel resets
system gesture monitors that can still hold the injected mouse device after the window's cancel;
window delivery is not required for that reset. All active input injections still require success. The kernel touchscreen still receives a
physical lift, so its active slot is released even if the window cancelled its gesture.

Every virtual touchscreen has a unique name and physical port. Android can group input nodes
sharing a port even when their names differ. Failed registration and failed finger cleanup both
close the shell streams, ending `uinput` and removing its device. `InputToolsCleanupTest` checks
that overlapping devices resolve to different IDs, both disappear on close, and a lookup failure
after registration removes the device while preserving the original failure. It also checks
that cancelled-mouse teardown sends no new window event and a new mouse helper can hover; its
finger also comes from a `Touchscreen`. It runs separately
from the release preflight. Layout-test cleanup waits within the existing 10-second checks
for the display override to disappear and the play window's landscape orientation and original
bounds to return before the next test starts.

| Checked on the API 35 and 37 emulators | Result |
|---|---|
| Held pad through portrait/landscape and window shrink/grow, finger UP after the change | Pass; released at the relayout, no system cancel |
| Mouse then finger, finger then mouse, Slide Mode off and on | Pass; Android cancelled the first device at the second device's press in all four |
| Held pad while the play screen pauses, Slide Mode off and on (API 35 only) | Pass; no system cancel, the play screen released the pad |
| Held pad while Home hides the play screen, Slide Mode off and on (API 35 only) | Pass; the system cancelled the touch |

All three classes are in `BaseFeaturesSuite`. To run only one on the borrowed device
(a phone for functional checks, a boundary-version emulator for compatibility):

```bash
ANDROID_SERIAL="$ANDROID_SERIAL" ./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.basefeatures.HeldPadLayoutChangeTest
```

Check that all four layout cases ran and archive the XML and raw runner output before
starting the mixed-input invocation, which overwrites those results. Run one class per
Gradle invocation; a comma-separated selector can execute only its first class.

```bash
ANDROID_SERIAL="$ANDROID_SERIAL" ./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kimjisub.launchpad.basefeatures.MixedPointerInputTest
```

`HeldPadLayoutChangeTest` resets the display size after each test; if a run is killed, run
`adb -s "$ANDROID_SERIAL" shell wm size reset` before using the device for anything else.

Not established by these tests:

- Both devices held at once in one window: needs an Android version or device that streams two
  devices to the same window; the API 35 and 37 emulators always took the cancel path.
- Free-form or split-screen window resizing: the emulator's display size was changed instead;
  freeform windows are not enabled on the test emulator.
- A real USB mouse, trackpad or finger, and the sound actually heard: a recorded play or stop
  request proves only that the app asked for it.

## Device settings the screen tests change

Both repository test scripts reset leftover font/animation scales and require app-process
confirmation before tests; see [device preparation and results](../../../../../../../../scripts/DEVICE_SETTINGS.md).

Closing a test's screens (`FeatureScreen.close`) puts back the rotation lock the test began with
and waits until the display shows it (`DisplaySettings.restoreLockedRotation`). The connected runner
starts every test in a process of its own, and with auto-rotate off the system's UI automation
connection locks the rotation, when a test process ends, to the rotation the display showed when
that process started. Below Android 13 the navigation bar rebuilt after a density or navigation
overlay change also locks the rotation to the one a landscape screen shows. On an Android 12 phone
a test process started while the home screen was still turning back from reverse landscape, and the
lock of 270 degrees it left made a later tablet bar test refuse to change the density. A lock or
display that does not return within 10 seconds fails the closing test, naming what it read. Screens
closed inside a display change that locks the rotation itself (`DisplaySettings.with` with a
rotation) leave the lock to that change, which puts back the lock it found when it ends.
A run started with `./gradlew` alone from a lock other than the natural rotation fails at the first
close: the lock holds, but a phone's home screen in front shows only the natural rotation, and the
failure says so. `scripts/ci-connected-tests.sh` moves such a lock to the natural rotation before
the run and puts it back afterwards.

`DisplayOverlays` switches the emulated navigation mode and display cutout,
`emptyLibraryGuideStaysClearOfGestureNavigation` sets the largest font size, and the tablet tests in
`AppearanceAndInsetsTest` lower the display density and lock the display in landscape; each is
restored in `finally`. The checks accept either landscape rotation: before API 36 an activity can
retain reverse landscape despite the user rotation lock. Both still require a bottom navigation bar.
The side-bar checks wait for the screen's controls, the side bar and cutout to reach its window,
and matching view and refreshed accessibility-root bounds before requesting each rotation, then
check them again afterwards.
`cmd overlay` returns before the system applies the change: on Android 13 the navigation bar
window follows one to three seconds later. When one test restored the previous navigation mode and
the next enabled three-button navigation again within that time, with a forced rotation in between,
Android 13 could keep the gesture bar under a three-button overlay, or leave the view at the display
width while the system window had already been narrowed. With three-button navigation chosen once
by hand in the device's Settings app, rotating the same screens without switching overlays passed
on Android 13 and 14, so this came from the test's own overlay switching, not from the app.
On Samsung Android 12 phones, the navigation fixture also saves and restores
`navigation_bar_gesture_while_hidden`: selecting an AOSP overlay alone changes bar resources
without selecting Samsung's gesture mode. A run stopped inside the fixture leaves both; the
repository runners record them before the run and write them back afterwards
([device preparation](../../../../../../../../scripts/DEVICE_SETTINGS.md)). The same mode and rendered-inset checks still apply.
Tablet-density checks below API 33 use the existing size-and-density helper; API 33+ keeps its
window-configuration wait.

`DisplayOverlays` therefore waits, after enabling and after restoring a navigation overlay, until
the reported navigation mode and the bar's thickness match what the enabled overlays define. It
reads those with `cmd overlay lookup` and `dumpsys window displays`. Android 10 has no `lookup`,
so there a navigation overlay is switched without waiting. Android 12 runs the navigation
overlay checks with the same read-back wait as newer versions. Switching only the
cutout (the play screen's window-change tests, which run on every version) does not wait.
On tablets from Android 12L, three-button navigation uses `taskbar_frame_height`. A transient
gesture taskbar advertises `ANIMATE_RESIZING` and uses the home app's
`transient_taskbar_stashed_height`; a pinned gesture taskbar uses the taskbar height when its source
also reports `SUPPRESS_SCRIM` and `INSETS_ROUNDED_CORNER`. Phone navigation keeps its existing
orientation-specific dimensions. The wait still requires the requested navigation mode and the
exact pixel thickness.

These waits on the system (the navigation bar and the home app) give up after ten seconds in which
what they read stays the same (`SystemWait`). Two kinds of time do not count towards those ten
seconds. One is a read the device takes more than two seconds to answer: on a busy Android 13
emulator, restoring gesture navigation after `settingsScreenEndsAboveTabletNavigationBar`, one
`dumpsys window displays` took 16 seconds, so a deadline counted from the overlay command gave up
on the only read it had made, a second after the command, while the system switched mode 18.7
seconds after it. The other is a change in what the wait reads: each different state restarts the
ten seconds, because the system is still applying the change. On an Android 17 emulator the mode
switched within three seconds but the home app, which owns the taskbar, kept rebuilding it (and
skipped 257 frames) for more than ten seconds. A restore that never lands leaves the state where it
is and still fails after ten seconds; any wait fails after five minutes whatever it reads. Each
different state a navigation wait reads is logged under `DisplayOverlays`, with how long the read
took, and a failure names how long the wait ran, how much of it the device did not answer, how
many reads and changes it saw and the navigation overlay enabled at that point.
Before switching a navigation overlay, `DisplayOverlays` also waits until the bar matches the
overlays already enabled, so a restore the previous test could not see through to the end is
finished (or named as this test's failure) before this test changes anything.

The theme side-bar check temporarily gives a tablet portrait natural dimensions and a smallest
width of 480 dp. Density alone cannot give a naturally landscape tablet a side bar at rotation 0.
It also rotates the display itself, because a tablet can ignore activity rotation requests after
its metrics change. Both landscape rotations still require a real side bar and cutout before
checking every control. Size, density and user rotation are restored in `finally`; the separate
tablet bottom-bar check continues to use tablet dimensions. The language/skin check reopens fresh
Settings and finds the English row whether it is initially visible or needs scrolling, then still
checks the locale, persisted skin, and rendered pad pixels.
A navigation overlay change also relaunches the home app. On a busy emulator that took several
seconds, and opening the main screen meanwhile made the system time out pausing the home app and
show its "isn't responding" dialog, which then held the input focus the main screen's readiness
check waits for. So, while the home app is in front, a navigation overlay change first waits for it
to settle from any earlier change and afterwards until it has the new resources, is resumed with no
relaunch pending, has drawn its window and holds focus, with the display no longer frozen for a
rotation (`SystemWindowState`, read from `dumpsys activity activities` and `dumpsys window windows`).
On an Android 12 One UI phone the home app read as drawn while the display was still frozen turning
back to portrait from the closed reverse-landscape screen; the next landscape screen started then
had its window laid out at 0x0 and never resized, which left the screen black. This waits on the
system, not on the app, and leaves every check of the app's screens as it was. When the system's "isn't responding"
dialog is on screen, the failure of that wait, of the navigation bar wait and of the screen readiness
check names the process it is for; the dialog is never answered or closed.
After the same overlay changes and a rotation, that phone's System UI also took up to 35 seconds
to lay out its navigation bar again. Meanwhile every screenshot was black and a tap on the app was
lost, although the app's window already read as laid out and focused. So the side-bar and
bottom-bar checks first wait, up to 60 seconds, until a screenshot shows more than black, and fail
naming that wait if it never does.
`midiSelectRotatesAfterReopeningFromReverseLandscape`, `…Again`, `…ThirdTime` and `…FourthTime`
repeat that sequence three times each, twelve rounds in all; one round took 63 to 103 seconds on an
Android 12 phone and the runner itself 140 to 170, so each runs alone within the connected runner's
10-minute limit;
`midiSelectRotatesWithExistingNavigationSettings` rotates the same screens ten times without
changing any overlay, in whatever navigation mode the device has (it prints `navigation_mode` and
names it in failures). It covers a side bar only when that mode is three-button (`0`).
A half turn keeps the window's frame, and on an API 37 emulator accessibility went on mapping the
new layout through the previous rotation for a few reads, so the main screen's top bar was reported
mirrored along the bottom edge. Before dragging lists and again before the check, the test reads
the controls until each lies on a clickable view or Compose element the app laid out there
(`FeatureScreen.controlsWhereLaidOut`, which prints how many reads it waited out). The first read
after a rotation must hold for 500 ms: the mirroring starts with the system's rotation animation,
about 75 ms after the rotation on an Android 18 emulator, and lasts about a second, so a single
early read passed and the bounds read after it were mirrored. This shows only with window animations
on, as in `scripts/run-base-features.sh`; the connected Gradle run turns them off. The free-area
check itself is unchanged, so a control the app really places under a bar still fails.
A failure names every control outside the free area by its description, resource name or text and
its class, with the iteration and rotation, and points to that step's screenshot, window dump and
hierarchy (`existing-navigation-<iteration>-<screen>-<orientation>.png`, `-windows.txt`, `.xml`).
Nodes refresh themselves through the public accessibility API; no synthetic
accessibility events are sent. The reported visible window region must lie inside the view; it
can be shorter than the whole window where a tablet taskbar covers it. The whole refreshed root
must still equal the view. A bounds mismatch remains a failure, and its screenshot, hierarchy,
view state and native window dump are saved together.
The empty-library guide scroll starts in the middle of its viewport so the
system cannot consume it as a swipe-up navigation gesture after a navigation-mode change and rotation.
Like the tablet checks, it waits until the rendered rows stop moving rather than trusting a missing
Compose scroll event. It still checks the same buttons against the actual system insets. If a run is
killed in between, restore the recorded settings before returning the device. The example
below is for a compatibility emulator that originally used these defaults; on a phone,
restore its saved values rather than resetting its display or navigation preferences:

```bash
adb -s "$ANDROID_SERIAL" shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
adb -s "$ANDROID_SERIAL" shell cmd overlay disable com.android.internal.display.cutout.emulation.hole
adb -s "$ANDROID_SERIAL" shell settings put system font_scale 1.0
adb -s "$ANDROID_SERIAL" shell wm density reset
# Check: no "Override density" line remains.
adb -s "$ANDROID_SERIAL" shell wm density
adb -s "$ANDROID_SERIAL" shell wm user-rotation free
# Check: prints "free".
adb -s "$ANDROID_SERIAL" shell wm user-rotation
# Check: only navbar.gestural is marked [x] among the navbar/cutout overlays.
adb -s "$ANDROID_SERIAL" shell cmd overlay list | grep -E 'navbar|cutout'
```

Use the navigation mode the emulator had before (`navbar.threebutton` instead of `navbar.gestural`)
if it was not gesture navigation.

## Pressing the edges of a pad

`PadEdgeTouchTest` rewrites the fixture as a single chain in which every pad has its own silent
sound file, opens it and presses each pad with one injected finger at its centre and, 4 px inside
the pad, the middle of every edge and every corner. Every press must request that pad's own sound,
and every pad must lie inside the grid the touch position is divided over. It runs three shapes:
a 4 × 3 pack with stretched pads (`squareButton=false`, the shape of the drum packs that use it),
an 8 × 8 stretched pack and an 8 × 8 square pack. Stretched pads used to be sized from the play
area before its padding was taken off, so the lower edge of each pad played the pad below and the
right edge the pad beside it; the square check keeps the usual layout covered by the same presses.

## Fixture and isolation

`FeatureScreen` reuses `TestUniPack` (small generated silent WAVs, 8 × 8 pads, two chains,
keyLED and AutoPlay) without editing its implementation. A second silent WAV gives chain 2 a
different sound ID, so changing only a label cannot pass the chain check. ZIPs contain those
same local files; file import goes through MediaStore Downloads and the Android document picker.
Every owned folder and its saved row are removed after a test. The temporary Downloads entry is
also removed. Preference/locale changes and injected modules are restored in `finally`.

`FakeNetwork` injects Retrofit services backed by an OkHttp application interceptor: it returns
ZIP bytes for the exact store fixture URL and fails on an unexpected URL. The fake catalogue
implements the merged `StoreCatalog` subscription, with the same activity attachment/detachment
contract as production. It needs no Firebase snapshots or SDK-private constructors. Keep the device offline before app launch because
application initialization still initializes Firebase/analytics.

`RecordingAudio` uses the real WAV decoder and records `SoundRunner.Engine` start/load/play/stop
requests without starting native audio output. `MidiConnection.attachTransport` temporarily wires
a driver to a packet recorder and the same connection observers/controller listeners. Tests
initialize the normal listener wiring, then attach and detach on the main thread. It refuses to
replace a real connection. Normal application code never calls it.

`MidiAppConnectionTest` runs between `VirtualMidiTest` and `SharedMidiPadTest` in the same
instrumentation process. It uses only local test-APK MIDI services in separate processes,
with no server requests or skipped cases. Each case cancels searches and pending connections,
disconnects, waits for the shared USB gate to become available and clears the controller.
The language rule restores the previous language; narrow-window cases restore window size,
and the large-text case restores the original font scale. The neighbouring synthetic
Launchpad cases detach their transports in `finally`. No legacy helper is changed.

The production seams are optional scoped service/engine providers. Normal launches keep the original shared
Retrofit client and Oboe engine. The existing `appModule` catalogue binding keeps its production
Firebase implementation; only tests replace it. The MIDI transport entry point has no normal caller. Existing runner/MIDI unit tests
are retained to check the default paths.

## Signed release candidate

**Do not report this debug suite as verification of a signed release candidate.** Current Gradle
configuration builds androidTest against the `.dev` debug application; instrumentation lives in
the target process and needs target classes/Koin. A production-signed, non-debuggable, R8-minified
candidate has a different package/signature and may have removed those classes/seams. Rebuilding
or re-signing it for this suite would change the artifact being verified.

QA should run this suite on a debug build of the **same source commit**, record the commit and APK
hashes, then separately install the exact signed candidate APK/splits from the approved build on a
test device. Drive the eight features with external UI automation/manual checks and attach
candidate hashes, captures and results. The signed-candidate check must include startup, local ZIP
import/playback, skin/rotation, Home/lock/return and real audible output. Real server/USB checks
are separate and explicitly reported when hardware/network is unavailable. Do not replace the
candidate gate with a debug pass. A future standalone external UIAutomator test APK can cover
black-box candidate screens without using in-process injection; it cannot observe internal sound
requests or replace production repositories in an unchanged candidate.

## Release candidate against the real Store

`scripts/release_store_check.py` drives the installed release app from outside, on one rented,
rooted, online emulator on API 33 or newer (no instrumentation, so the candidate is not rebuilt). It reads
the same Store list the app subscribes to and checks that the Store screen counts and shows every
listed pack (title and producer), downloads one pack, by default the smallest file, sized with HEAD
requests that download nothing, and checks that a first download on a fresh install asks for the
notification permission, the app shows the pack as downloaded, its folder holds `info`, the
library lists it, and its database record starts with no bookmark, no plays and no last-played
date. It refuses a debuggable build, and a pack already in the library or database, before
changing anything on the device.

This legacy helper requires a rooted device. Use an emulator run only for OS compatibility;
it does not replace checking the candidate's Store actions on a borrowed phone. The helper
has not been adapted to unrooted phones by the base-feature changes above.

Each run adds one to the downloaded pack's public download count, so run it once per candidate,
on a fresh installation (the library is not scrolled to find the new pack). Packs without a code,
packs shown with the same title and producer as another, and packs the app would fetch through the
legacy download function are not picked by default. For the run it sets the app language to English
and marks the app's analytics as debug events (`debug.firebase.analytics.app`). Afterwards the
language is set back, and the property is set back to its earlier value or, when it had none, to
`.none.`, Firebase's off value (a system property cannot be removed). The downloaded pack and the
permission answer stay. The verdict is in `<out>/store-check.json` whatever stops the run, with
screenshots and screen snapshots of each step beside it.

The screen is used only through the device rental's UI entry (`devices.py ui DEVICE --generation
TOKEN -- ...`, agent-device in the rental's own session): launching the app, snapshots, presses, the
list drags (600 ms pans), Back and screenshots. When the check ends, passed or failed, it sets the
language and analytics property back and then closes that session; each step runs even if the one
before it fails or times out, and such a failure is listed in `cleanup_errors` in `store-check.json`
without changing the verdict. Returning the rental (`devices.py down`) then retires the session. A UI
command is given longer than the rental's own per-command limit, so the rental ends a stuck command
itself. The check needs a device rental that offers this UI entry; without one it cannot run. adb is kept for inspecting and
preparing the app, never for input: root, API level, package flags and notification permission state,
setting and restoring the app language and analytics property, stopping the app before launch, finding
the pack folders, and copying the app database to read the pack's record. Reading the list stops after
one screen per listed pack plus three; a list still showing new rows then fails with its last screen
saved as `store-list-unsettled`.

```bash
bundletool build-apks --mode=universal --bundle=app-release.aab --output=candidate.apks
unzip -o candidate.apks universal.apk
python3 devices.py up-android 17 --purpose compatibility   # prints DEVICE
GENERATION=$(python3 devices.py lease DEVICE | python3 -c 'import json,sys; print(json.load(sys.stdin)["generation"])')
python3 devices.py ui DEVICE --generation "$GENERATION" -- install com.kimjisub.launchpad "$PWD/universal.apk"
python3 scripts/release_store_check.py --serial DEVICE --generation "$GENERATION" \
  --devices-tool /path/to/devices.py --out store-check
python3 devices.py down
```

## Things the emulator cannot establish

- USB Launchpad: use a physical supported controller, verify permission/discovery, simultaneous pads,
  chain selection, LED on/off and detach/reconnect on the exact candidate.
- Audible output/latency: perform a silent-safe headphone check, including sample timing and recovery
  after background/focus loss. A recorded play request proves only that the app asked to play.
- API 24-30: this suite is intended for API 31+. Run the compatible focused checks and
  candidate startup/import/playback separately on older supported OS versions. API 31-32
  runs all suite cases except the explicitly reported platform-language assumption above.
- OEM process eviction, long locks, low-memory conditions, tablets and cutouts: run separate candidate
  checks on those devices/configurations. The rotation test asserts only insets actually present on
  the device under test; a rectangular emulator cannot prove behavior around a notch.
- Live store servers: this suite never contacts them; the release candidate check above reads the
  real list and downloads one pack.

## Returning after real background process death

`run-base-features.sh` also runs `ProcessRecoveryDriver` after the in-process suite. This is a
second instrumentation entry targeting the **test APK itself**, not UniPad. Its process survives
`am kill com.kimjisub.launchpad.dev`, so it can press Recents, select the retained task and verify
cold application startup and restoration without starting another target instrumentation.
Run on a borrowed API 33+ phone with no screen-lock PIN. The driver itself does not need airplane mode, so
a phone connected by wireless ADB can run it with the focused commands below: debug builds send no
Firebase reports and the pack is prepared on the device. The result records `airplane_mode`.
`run-base-features.sh` still requires airplane mode for the whole preflight. The card is found by the
task's name in the recent apps of the Pixel launcher and of Samsung's.

`ProcessRecoverySetup` first prepares the existing `TestUniPack` silent fixture in normal target
instrumentation. The independent driver is Java using platform accessibility/input APIs only:
AGP excludes the app's runtime dependencies (including Kotlin) from the test APK, so self-targeted
instrumentation cannot use them. The driver opens the fixture through the library, presses a pad, goes
Home and waits for the play activity to stop. It requires the old PID to disappear after `am kill`,
then returns through Recents. The restored PID must differ, the play activity must receive a saved
state Bundle, the same pack path/title must finish loading and another pad must reach the audio
engine. Returning to a fresh launcher screen cannot pass. It checks system exit history and the
crash/events logs for Java/native crashes and ANRs. The fixture has only silence; real audible
output, OEM eviction decisions and actual memory pressure remain separate checks.

`ProcessRecoveryProbe` exists only in `src/debug`. Its component is disabled by default; the driver
enables it before startup and disables it again in cleanup. On both process starts it adds an observer through the existing
optional audio engine binding; all calls still delegate to the normal decoder/native engine.
Lifecycle observations record PID, saved state, loaded pack and pad coordinates, writing on a
background thread. In `finally` the driver removes its fixture, disables the observer and stops the
app. A killed driver can leave its fixture and observer enabled; the base runner restores the
disabled default and removes this fixture before its next suite. Use a disposable installation. It never clears all app data. Screenshots, hierarchies, events,
logcat and system exit history are copied to `<results>/process-recovery`; the runner refuses failed,
missing or incomplete verdicts. The independent recovery check still runs after a failed base
suite so both results are available; the full preflight fails if either check fails or is incomplete.
Archive a failed round before rerunning it.

For a focused run after building and installing both debug APKs:

```bash
adb -s "$ANDROID_SERIAL" shell am instrument -w -r \
  com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.ProcessRecoverySetup
adb -s "$ANDROID_SERIAL" shell am instrument -w -r \
  com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.ProcessRecoveryDriver
adb -s "$ANDROID_SERIAL" pull /data/local/tmp/unipad_tests/process-recovery <round-output>
```

### Options while pads are held

`OptionWindowInputTest`, included in `BaseFeaturesSuite`, holds endless-loop pads through opening the options panel with Back
(in both pad modes) and with a virtual Launchpad function key. It checks immediate sound and
press-light release, ignored drags while open and after closing until the original finger lifts,
ignored controller pads and chain buttons, and normal fresh presses after closing. A separate
case checks that autoplay keeps its held pad and reaches its next command while options remain
open. Captures show the open panel before the immediate-release assertions.
