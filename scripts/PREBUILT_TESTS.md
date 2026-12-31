# Testing a build made on another computer

The device scripts normally build the app themselves. When the computer with the devices should not
build, build on another one, copy the outputs over and test exactly those files. The tests, the
verdict, screen captures, settings restoration and result files stay the same.

## 1. Build

On the computer that builds, in a copy of the checkout (Git is not needed there):

```bash
python3 scripts/prebuilt_tests.py build
```

This runs one Gradle build of the app, its test APK and the `design` module's test APK, and collects the
AndroidX Test Orchestrator APKs Gradle would otherwise install from its cache. It then writes
`app/build/outputs/prebuilt-tests/record.json` with the SHA-256 of every source file and every APK. A
failed build, or sources that change during it, leaves no record.

`native_grammar_results.py` also needs two unit test classes. Add `--native-grammar` for it: their results
and log are recorded too, and a failure among them stays a failure in that script's report.

## 2. Copy

Copy `app/build/outputs`, `design/build/outputs` and, with `--native-grammar`, `app/build/test-results` to
the same places in the checkout on the computer with the device.

## 3. Test

Set `PREBUILT_TESTS=1`; everything else about the commands stays the same:

```bash
PREBUILT_TESTS=1 ANDROID_SERIAL=<serial> bash scripts/ci-connected-tests.sh [CLASS[#METHOD]...]
PREBUILT_TESTS=1 ANDROID_SERIAL=<serial> bash scripts/run-base-features.sh
PREBUILT_TESTS=1 ANDROID_SERIAL=<serial> python3 scripts/native_grammar_results.py ...
```

Before any device is touched, the script compares the sources and APKs with the record, by content and not
by time. It stops with exit code 2 and the reason when the record or an APK is missing, an APK is not the
recorded one, or any file under `app/`, `design/` or `gradle/` (or a root Gradle file) differs from what was
built. `python3 scripts/prebuilt_tests.py check` runs the same comparison alone. The APKs' hashes are in
`ui-status.txt` and `prebuilt.txt` (`prebuilt_apk=<path> sha256=<hash>`), or under `prebuilt` in
`native_grammar_results.py`'s `results.json`.

Each computer signs debug builds with its own key, and Android refuses an update signed with another. The
scripts therefore uninstall the debug app first, which deletes its packs on that device.

## How the tests run without Gradle

`connected_instrumentation.py` takes the steps of the engine Gradle runs
(`com.android.tools.androidtest:android-test-engine`): the same install flags, ahead-of-time compilation,
animations off, a fresh process per app test through Orchestrator, and removal at the end. It writes JUnit
XML where Gradle does, so `check_connected_results.py` judges both kinds of run alike. `am instrument` exits 0
whatever happened, so it reads the output instead and exits 1 for a failed install or test, a crash, an
output cut short, or fewer finished tests than the runner announced. As with Gradle, `design` is not started
after `app` failed.

`ui-status.txt` then has `connected_instrumentation_exit_code` in place of `connected_gradle_exit_code`, and
the raw output is in `instrumentation.txt` instead of `gradle-ui.txt`.

The runner, Orchestrator and animation settings are repeated in `connected_instrumentation.py`;
`test_connected_instrumentation.py` fails when they no longer match the modules' `build.gradle`.
