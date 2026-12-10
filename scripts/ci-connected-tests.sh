#!/usr/bin/env bash
set -euo pipefail

# Usage: ci-connected-tests.sh [CLASS[#METHOD]...]
# With no arguments every test of both modules runs; otherwise only the named classes or methods.
RESULTS="${CI_RESULTS_DIR:-.ci-results}"
# Where TestCaptures keeps screenshots on the device (TestCaptures.DIRECTORY).
CAPTURES_ON_DEVICE=/data/local/tmp/unipad_tests
# Only the exit handler writes these, so a run that stops before it leaves none, not an earlier verdict.
rm -f "$RESULTS"/ui-status.txt "$RESULTS"/ui-check.txt "$RESULTS"/logcat.txt "$RESULTS"/captures-pull.txt
rm -rf "$RESULTS"/captures
# Use only the device (phone or emulator) named by ANDROID_SERIAL: a local one or the hosted runner's.
: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to the serial of the device (phone or emulator) from adb devices}"
MODULES=(app design)
CHECKER="$(dirname "${BASH_SOURCE[0]}")/check_connected_results.py"
SELECTION=()
RUNNER_ARGS=()
# Keep the anchored selection, but exclude aggregate suites before APK discovery:
# their children otherwise run again as individually discovered classes.
for test in "$@"; do SELECTION+=(--test "$test"); done
if ! plan="$(python3 "$CHECKER" --plan ${SELECTION[@]+"${SELECTION[@]}"} "${MODULES[@]}")"; then
  echo "$plan" >&2
  exit 2
fi
read -r -a MODULES <<< "$(sed -n 's/^modules=//p' <<< "$plan")"
if (( $# )); then
  RUNNER_ARGS+=("-Pandroid.testInstrumentationRunnerArguments.tests_regex='$(sed -n 's/^tests_regex=//p' <<< "$plan")'")
fi
not_class="$(sed -n 's/^not_class=//p' <<< "$plan")"
if [[ -n "$not_class" ]]; then
  # Quotes preserve comma-separated values through Gradle's property parsing.
  RUNNER_ARGS+=("-Pandroid.testInstrumentationRunnerArguments.notClass='$not_class'")
fi
mkdir -p "$RESULTS"
for output in gradle-ui.txt test-starts.txt preflight-build.txt device-settings-app.txt; do
  : > "$RESULTS/$output"
done
SETTINGS="$(dirname "${BASH_SOURCE[0]}")/prepare_device_settings.py"
device_settings() {
  python3 "$SETTINGS" "$1" --serial "$ANDROID_SERIAL" --results "$RESULTS"
}
# Results left by an earlier run must never be counted as this run's tests.
for module in "${MODULES[@]}"; do
  rm -rf "$module/build/outputs/androidTest-results/connected"
done
SECONDS=0
log_pid=""
probe_installed=0
captures_cleared=0
# What the run is doing, so the exit handler can name the first cause of a failure.
stage=device_preparation
step="recording and resetting the device settings"
failure=""
interrupted=""
# The connected Gradle invocation's own exit code; not_run until it starts, unfinished while it runs.
connected_gradle_exit_code=not_run
cleanup_failures=()
# Prints present or absent; when adb itself fails, prints what adb reported instead.
# adb's own notices (such as a restarted server) go to stderr and are ignored while adb succeeds.
captures_on_device() {
  local state errors="$RESULTS"/captures-check-errors.txt
  if state="$(adb -s "$ANDROID_SERIAL" shell "if [ -d $CAPTURES_ON_DEVICE ]; then echo present; else echo absent; fi" 2> "$errors")"; then
    state="$(tr -d '\r' <<< "$state")"
  else
    state="$(cat "$errors")${state:+$'\n'$state}"
  fi
  rm -f "$errors"
  printf '%s\n' "$state"
}
# Copies the screens this run saved; never changes the verdict.
copy_captures() {
  local log="$RESULTS"/captures-pull.txt state
  if [[ "$captures_cleared" -ne 1 ]]; then
    echo "Not copied: the run stopped before the device folder was cleared." > "$log"
    # An explicit status: inside the exit handler bash 5 would return the status that triggered it.
    return 0
  fi
  state="$(captures_on_device)"
  case "$state" in
    absent) echo "No screens were saved on the device." > "$log" ;;
    present)
      if ! adb -s "$ANDROID_SERIAL" pull "$CAPTURES_ON_DEVICE" "$RESULTS"/captures > "$log" 2>&1; then
        echo "Copy failed: captures/ may hold only some of this run's screens." >> "$log"
        echo "Could not copy $CAPTURES_ON_DEVICE; see captures-pull.txt" >&2
      fi ;;
    *)
      printf 'Could not check %s on the device:\n%s\n' "$CAPTURES_ON_DEVICE" "$state" > "$log"
      echo "Could not check $CAPTURES_ON_DEVICE on the device; see captures-pull.txt" >&2 ;;
  esac
  return 0
}
remove_probe_packages() {
  local failed=0
  adb -s "$ANDROID_SERIAL" uninstall com.kimjisub.launchpad.dev > /dev/null || failed=1
  adb -s "$ANDROID_SERIAL" uninstall com.kimjisub.launchpad.dev.test > /dev/null || failed=1
  return "$failed"
}
# Joins lines into one, so each value in ui-status.txt stays on its own line.
one_line() {
  local text="${1//$'\r'/}"
  printf '%s' "${text//$'\n'/ }"
}
# The first failure Gradle describes under "* What went wrong:", on one line; empty when it describes none.
gradle_error() {
  awk '/^\* What went wrong:/ { found = 1; next }
       found && /^\* / { exit }
       found && NF { sub(/^> /, ""); printf "%s%s", separator, $0; separator = " "; if (++lines == 2) exit }' \
    "$1" 2> /dev/null || true
}
# Runs one cleanup command; a failure is recorded and fails the run, but never replaces an earlier cause.
cleanup_step() {
  local what="$1" errors="$RESULTS"/cleanup-errors.txt status=0 detail
  shift
  "$@" 2> "$errors" || status=$?
  cat "$errors" >&2
  if [[ "$status" -ne 0 ]]; then
    detail="$(tail -n 1 "$errors")"
    cleanup_failures+=("$(one_line "$what exited $status${detail:+: $detail}")")
    if [[ "$result" -eq 0 ]]; then result=1; fi
  fi
  rm -f "$errors"
  return 0
}
# The cause of the failure the run stopped on, read before the exit handler's own steps can fail.
entry_failure() {
  if [[ -n "$interrupted" ]]; then
    echo "interrupted: $interrupted (exit $result) during $stage ($step)"
  elif [[ -n "$failure" ]]; then
    echo "$stage: $failure"
  elif [[ "$stage" == connected_tests && "$connected_gradle_exit_code" =~ ^[0-9]+$ \
          && "$connected_gradle_exit_code" -ne 0 ]]; then
    echo "connected_tests: Gradle exited $connected_gradle_exit_code"
  else
    echo "$stage: $step exited $result"
  fi
}
finish() {
  result=$?
  trap - EXIT
  local first_failure="" check_reason gradle_reason
  if [[ "$result" -ne 0 ]]; then first_failure="$(entry_failure)"; fi
  # A run cut short ends on the computer, but the tests it started keep running on the device and
  # could still write settings after they are restored: stop them before anything else is read.
  cleanup_step "stopping the test apps on the device" device_settings stop
  if [[ "$probe_installed" -eq 1 ]]; then
    cleanup_step "removing the preparation APKs" remove_probe_packages
  fi
  if [[ -n "$log_pid" ]]; then
    kill "$log_pid" 2>/dev/null || true
    wait "$log_pid" 2>/dev/null || true
  fi
  adb -s "$ANDROID_SERIAL" logcat -d -v threadtime > "$RESULTS"/logcat.txt 2>&1 || true
  copy_captures
  # Gradle can succeed without installing the app, so the reports decide; a Gradle failure keeps its code.
  check=0
  python3 "$CHECKER" --gradle-output "$RESULTS"/gradle-ui.txt --test-starts "$RESULTS"/test-starts.txt ${SELECTION[@]+"${SELECTION[@]}"} "${MODULES[@]}" \
    > "$RESULTS"/ui-check.txt 2>&1 || check=$?
  if [[ "$result" -eq 0 && "$check" -ne 0 ]]; then result=1; fi
  # verdict= stays the checker's; test_verdict says the same, or not_run when the connected tests never started.
  test_verdict="$(sed -n 's/^verdict=//p' "$RESULTS"/ui-check.txt | tail -n 1)"
  if [[ "$connected_gradle_exit_code" == not_run ]]; then
    test_verdict=not_run
  elif [[ -z "$test_verdict" ]]; then
    test_verdict=fail
  fi
  # An install failure explains the missing results that the checker lists before it.
  check_reason="$(sed -n 's/^reason=\(install failure: .*\)/\1/p' "$RESULTS"/ui-check.txt | head -n 1)"
  check_reason="${check_reason:-$(sed -n 's/^reason=//p' "$RESULTS"/ui-check.txt | head -n 1)}"
  if [[ "$first_failure" == "connected_tests: Gradle exited "* ]]; then
    # Gradle's exit code is kept as found: a passing test check is reported, not taken as the cause.
    if [[ "$test_verdict" == pass ]]; then
      first_failure+="; test check passed"
    else
      first_failure+="; test check failed${check_reason:+: $check_reason}"
    fi
    gradle_reason="$(gradle_error "$RESULTS"/gradle-ui.txt)"
    first_failure+="${gradle_reason:+; Gradle reported: $gradle_reason}"
  elif [[ -z "$first_failure" && "$check" -ne 0 ]]; then
    first_failure="test_check: ${check_reason:-the checker exited $check}"
  fi
  cleanup_step "restoring the device settings" device_settings finish
  if [[ -z "$first_failure" && ${#cleanup_failures[@]} -gt 0 ]]; then
    first_failure="cleanup: ${cleanup_failures[0]}"
  fi
  if [[ "$result" -eq 0 ]]; then run_verdict=pass; else run_verdict=fail; fi
  cat "$RESULTS"/device-settings-summary.txt > "$RESULTS"/ui-status.txt
  {
    printf 'exit_code=%s\nelapsed_seconds=%s\n' "$result" "$SECONDS"
    printf 'run_verdict=%s\ntest_verdict=%s\nconnected_gradle_exit_code=%s\n' \
      "$run_verdict" "$test_verdict" "$connected_gradle_exit_code"
    printf 'first_failure=%s\n' "$(one_line "${first_failure:-none}")"
    for cleanup_failure in ${cleanup_failures[@]+"${cleanup_failures[@]}"}; do
      printf 'cleanup_failure=%s\n' "$cleanup_failure"
    done
  } >> "$RESULTS"/ui-status.txt
  cat "$RESULTS"/ui-check.txt >> "$RESULTS"/ui-status.txt
  rm -f "$RESULTS"/ui-check.txt
  cat "$RESULTS"/ui-status.txt
  exit "$result"
}
trap finish EXIT
trap 'interrupted=SIGINT; exit 130' INT
trap 'interrupted=SIGTERM; exit 143' TERM
device_settings prepare
step="clearing the device capture folder"
# Screens an earlier run left on the device must never be copied as this run's.
adb -s "$ANDROID_SERIAL" shell rm -rf "$CAPTURES_ON_DEVICE" || true
captures_state="$(captures_on_device)"
if [[ "$captures_state" != absent ]]; then
  printf 'Could not clear %s on the device (after removing it: %s)\n' "$CAPTURES_ON_DEVICE" "$captures_state" >&2
  failure="$(one_line "could not clear $CAPTURES_ON_DEVICE on the device (after removing it: $captures_state)")"
  exit 1
fi
captures_cleared=1
# A run stopped early leaves the apps installed with the permissions its tests gave them,
# so every run starts from a device these apps are not installed on.
for package in com.kimjisub.launchpad.dev com.kimjisub.launchpad.dev.test com.kimjisub.design.test; do
  adb -s "$ANDROID_SERIAL" uninstall "$package" > /dev/null 2>&1 || true
done
stage=preflight_build
step="the Gradle build of the app and test APKs"
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain 2>&1 | tee "$RESULTS"/preflight-build.txt
stage=device_preparation
probe_installed=1
step="installing the app APK for preparation"
adb -s "$ANDROID_SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
step="installing the test APK for preparation"
adb -s "$ANDROID_SERIAL" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
step="the app-side settings check (DeviceSettingsProbe)"
device_settings verify
# Preparation starts the app and creates data; Gradle must still install it fresh.
step="removing the preparation APKs"
remove_probe_packages
probe_installed=0
step="clearing the device log"
adb -s "$ANDROID_SERIAL" logcat -c
# Stream throughout the run: the device's ring buffer can drop the first starts.
adb -s "$ANDROID_SERIAL" logcat -v threadtime TestRunner:I AndroidTestOrchestrator:I '*:S' > "$RESULTS"/test-starts.txt 2>&1 &
log_pid=$!
tasks=()
for module in "${MODULES[@]}"; do tasks+=(":$module:connectedDebugAndroidTest"); done
stage=connected_tests
step="the connected tests (Gradle)"
connected_gradle_exit_code=unfinished
# Read Gradle's own code: the exit handler reports it next to the checker's verdict.
set +e
./gradlew "${tasks[@]}" --no-daemon --console=plain ${RUNNER_ARGS[@]+"${RUNNER_ARGS[@]}"} 2>&1 | tee "$RESULTS"/gradle-ui.txt
pipeline=("${PIPESTATUS[@]}")
set -e
connected_gradle_exit_code="${pipeline[0]}"
if [[ "${pipeline[0]}" -ne 0 ]]; then exit "${pipeline[0]}"; fi
if [[ "${pipeline[1]}" -ne 0 ]]; then
  failure="saving the Gradle output to gradle-ui.txt exited ${pipeline[1]}"
  exit "${pipeline[1]}"
fi
