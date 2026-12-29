"""Verify the connected-test runner fails unless every source test ran and passed."""
import importlib.util
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import signal
import subprocess
import tempfile
import unittest
from unittest.mock import patch

# The fake runs start many processes each; run a few tests at a time (see concurrent_tests.py).
from concurrent_tests import load_tests_side_by_side as load_tests, run_alone  # noqa: F401
from forced_stop import kill_once_started

RUNNER = Path(__file__).resolve().parents[1] / "ci-connected-tests.sh"
CHECKER = RUNNER.with_name("check_connected_results.py")
COMMAND = ":app:connectedDebugAndroidTest :design:connectedDebugAndroidTest --no-daemon --console=plain"
RESULTS = "build/outputs/androidTest-results/connected"
FIRST = "com.example.FirstTest"
SECOND = "com.example.second.SecondTest"
SUPPRESSED = "@SdkSuppress(minSdkVersion = 29)\n"
SELECTED = ":app:connectedDebugAndroidTest --no-daemon --console=plain " \
           "-Pandroid.testInstrumentationRunnerArguments.tests_regex=^(?:{})$"
FIRST_REGEX = r"com\.example\.FirstTest#.*"
SECOND_REGEX = r"com\.example\.second\.SecondTest#.*"
SECOND_METHOD_REGEX = r"com\.example\.second\.SecondTest#test1"
SELECTED_COMMAND = SELECTED.format(FIRST_REGEX + "|" + SECOND_METHOD_REGEX)
SELECTED_ALL_COMMAND = SELECTED.format(FIRST_REGEX + "|" + SECOND_REGEX)
SELECTED_FIRST_COMMAND = SELECTED.format(FIRST_REGEX)
SELECTED_SECOND_METHOD_COMMAND = SELECTED.format(SECOND_METHOD_REGEX)
TEST_PACKAGES = ("com.kimjisub.launchpad.dev", "com.kimjisub.launchpad.dev.test", "com.kimjisub.design.test")
CAPTURES = "/data/local/tmp/unipad_tests"
CAPTURES_CLEAR = f"-s emulator-5678 shell rm -rf {CAPTURES}"
CAPTURES_CHECK = f"-s emulator-5678 shell if [ -d {CAPTURES} ]; then echo present; else echo absent; fi"
# The exit handler force-stops these and then looks for test processes left on the device.
STOPPED_PACKAGES = ("androidx.test.orchestrator", "com.kimjisub.launchpad.dev.test",
                    "com.kimjisub.launchpad.dev", "com.kimjisub.design.test")


def source(tests, class_name="ExampleTest", header=""):
    package, _, name = class_name.rpartition(".")
    body = "".join(f"    @Test\n    fun test{i}() {{}}\n" for i in range(tests))
    return (f"package {package}\n\n" if package else "") + \
        f"{header}class {name} {{\n    @get:Rule val rule = Rule()\n{body}}}\n"


def source_path(class_name):
    return "src/androidTest/java/" + class_name.replace(".", "/") + ".kt"


def case(index, outcome=None, class_name="ExampleTest"):
    return class_name, f"test{index}", outcome


def junit_xml(cases):
    rows = []
    for class_name, name, outcome in cases:
        child = f"<{outcome} message='x'>trace</{outcome}>" if outcome else ""
        rows.append(f"<testcase name='{name}' classname='{class_name}'>{child}</testcase>")
    return ("<?xml version='1.0' encoding='UTF-8' ?>\n<testsuites><testsuite name='ExampleTest'>"
            + "".join(rows) + "</testsuite></testsuites>\n")


def passed(count, class_name="ExampleTest"):
    return [case(i, class_name=class_name) for i in range(count)]


class ConnectedTestRunnerTest(unittest.TestCase):
    @run_alone  # Patches subprocess.run for the whole process while it builds the fixture.
    def test_fake_output_and_start_markers_need_no_cat_or_touch_processes(self):
        text = "DEVICE_SETTINGS_READY\nINSTRUMENTATION_CODE: -1\n' %s $HOME $(exit 99)\n\n"
        # Build fresh fixtures without running the full driver a second time just to test them.
        with patch.object(subprocess, "run"):
            root, _ = self.run_runner(probe_output=text, gradle_output=text)
        starts = "".join(f"10-25 12:00:00.000 123 456 I TestRunner: started: {method}({name})\n"
                         for name, method in (("ExampleTest", "test0"), ("ExampleTest", "test1"),
                                              ("DesignTest", "test0")))
        command = ["bash", "-c", "cat() { return 97; }; touch() { return 98; }; "
                   "export -f cat touch; exec \"$@\"", "fixture"]
        env = dict(os.environ, GRADLE_EXIT="0", LOGCAT_EXIT="0", HANG="")
        for args, expected in ((["./adb", "DeviceSettingsProbe"], text),
                               (["./adb", "TestRunner:I"], starts),
                               (["./gradlew"], text + "\n")):
            with self.subTest(args=args):
                result = subprocess.run(command + args, cwd=root, env=env, capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(result.stdout, expected)
        self.assertTrue((root / "logcat-ready").exists())

    def run_runner(self, gradle_exit=0, logcat_exit=0, serial="emulator-5678",
                   sources=None, results=None, gradle_output="gradle-output", stale=None, tests=(), starts=None,
                   probe_output="DEVICE_SETTINGS_READY\nINSTRUMENTATION_CODE: -1\n", earlier=None,
                   kill_during_tests=False, term_during_tests=False, captures=None, left_on_device=None, pull_exit=0, clear_exit=0,
                   check_fails_after_tests=False, adb_notice=False, term_during_preparation=False,
                   install_exit=0, restore_fails=False, preparation_signal=signal.SIGTERM, tee_exit=0,
                   term_during_restore=False, source_replacements=None, result_xml=None):
        """Run the script with fake adb/Gradle; Gradle writes `results` ({module: cases}).

        `sources` maps a module to its ExampleTest count or to {class name: (count, header)}.
        `earlier` maps result file names to contents a previous run left behind. With
        `kill_during_tests` the connected tests hang and the runner is SIGKILLed; the exit code is returned.
        `term_during_tests` sends SIGTERM to the runner's process group instead, as a time limit does.
        `captures` maps file names to contents the tests save in the device capture folder and
        `left_on_device` those an earlier run left there. Clearing the folder exits with `clear_exit`;
        pulling copies everything and then exits with `pull_exit`. With `check_fails_after_tests` adb
        fails to look at the folder once the connected tests ran. With `adb_notice` adb also prints a
        server notice on stderr each time it looks at the folder. With `term_during_preparation` the
        app-side settings check hangs and the runner's process group gets `preparation_signal`; the exit
        code is returned. `install_exit` is adb's exit code for the preparation installs, and with
        `restore_fails` adb fails every rotation read after the first, so restoring the settings fails.
        With `term_during_restore` that read hangs instead and the process group gets SIGTERM while the
        exit handler runs; with `term_during_restore="runner"` only the script gets it, and the read fails
        a second later. A nonzero `tee_exit` makes saving the connected Gradle output fail with it.
        """
        sources = {"app": 2, "design": 1} if sources is None else sources
        results = {"app": passed(2), "design": passed(1)} if results is None else results
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        for module, classes in sources.items():
            if isinstance(classes, int):
                classes = {"DesignTest" if module == "design" else "ExampleTest": (classes, "")}
            for class_name, (count, header) in classes.items():
                path = root / module / source_path(class_name)
                path.parent.mkdir(parents=True, exist_ok=True)
                text = source(count, class_name, header)
                for before, after in (source_replacements or {}).get(module, {}).items():
                    text = text.replace(before, after)
                path.write_text(text)
        for module, cases in (stale or {}).items():
            path = root / module / RESULTS / "debug/TEST-old.xml"
            path.parent.mkdir(parents=True)
            path.write_text(junit_xml(cases))
        results = {module: [("DesignTest" if module == "design" and classname == "ExampleTest" else classname, name, outcome)
                            for classname, name, outcome in cases] for module, cases in results.items()}
        for module, cases in results.items():
            path = root / "fake-results" / module / RESULTS / "debug/emulator-5678 - 15/TEST-new.xml"
            path.parent.mkdir(parents=True)
            path.write_text((result_xml or {}).get(module, junit_xml(cases)))
        for name, content in (earlier or {}).items():
            path = root / ".ci-results" / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content)
        starts = [item for cases in results.values() for item in cases] if starts is None else starts
        starts_output = "".join(
            f"10-25 12:00:00.000 123 456 I TestRunner: started: {name}({classname})\n"
            for classname, name, _ in starts)
        adb = root / "adb"
        # Fixed responses belong to this invocation; shell builtins avoid a child per read/marker.
        adb.write_text("#!/bin/bash\nprintf '%s\\n' \"$*\" >> adb-calls.txt\n"
                       "if [[ \"$*\" == *'logcat -d'* ]]; then echo diagnostic-output; exit \"$LOGCAT_EXIT\"; fi\n"
                       f"if [[ \"$*\" == *'TestRunner:I'* ]]; then printf '%s' {shlex.quote(starts_output)}; : > logcat-ready; fi\n")
        with adb.open("a") as script:
            script.write('if [[ "$*" == *DeviceSettingsProbe* && -n "$PROBE_HANG" ]]; then : > probe-started; sleep 60; fi\n'
                         'if [[ "$*" == *" install -r "* ]]; then exit "$INSTALL_EXIT"; fi\n'
                         'if [[ -n "$RESTORE_FAILS" && "$*" == *"settings get system accelerometer_rotation" ]] && '
                         '(( $(grep -c "settings get system accelerometer_rotation" adb-calls.txt) > 1 )); then\n'
                         '  echo "error: device offline" >&2; exit 1; fi\n'
                         'if [[ -n "$RESTORE_HANG" && "$*" == *"settings get system accelerometer_rotation" ]] && '
                         '(( $(grep -c "settings get system accelerometer_rotation" adb-calls.txt) > 1 )); then\n'
                         '  : > restore-started; [[ "$RESTORE_HANG" == runner ]] || sleep 60\n'
                         '  sleep 1; echo "error: device offline" >&2; exit 1; fi\n')
            script.write(f'if [[ "$*" == *DeviceSettingsProbe* ]]; then printf \'%s\' {shlex.quote(probe_output)}; fi\n')
        for folder, files in (("fake-saved-captures", captures), ("fake-device-captures", left_on_device)):
            for name, content in (files or {}).items():
                path = root / folder / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content)
        with adb.open("a") as script:
            script.write(f'if [[ "$*" == *"shell rm -rf {CAPTURES}" ]]; then\n'
                         '  [[ "$CLEAR_EXIT" == 0 ]] && rm -rf fake-device-captures; exit "$CLEAR_EXIT"; fi\n'
                         f'if [[ "$*" == *"shell if [ -d {CAPTURES} ]"* ]]; then\n'
                         '  [[ -n "$ADB_NOTICE" ]] && echo "* daemon started successfully" >&2\n'
                         '  if [[ -n "$CHECK_FAILS" ]] && grep -qx connected-tests adb-calls.txt; then\n'
                         '    echo "error: device offline" >&2; exit 1; fi\n'
                         '  if [[ -d fake-device-captures ]]; then echo present; else echo absent; fi; exit; fi\n'
                         f'if [[ "$*" == *" pull {CAPTURES} "* ]]; then\n'
                         '  cp -R fake-device-captures "${@: -1}" || exit\n'
                         '  exit "$PULL_EXIT"; fi\n')
        adb.chmod(0o755)
        gradle = root / "gradlew"
        gradle_stdout = shlex.quote(gradle_output + "\n")
        gradle.write_text("#!/bin/bash\n[[ \"$*\" == *assembleDebug* ]] && exit 0\nprintf '%s\\n' \"$*\" > gradle-args.txt\nprintf '%s\\n' \"$@\" > gradle-argv.txt\nprintf '%s\\n' connected-tests >> adb-calls.txt\n"
                          "for ((i=0; i<100; i++)); do [[ -f logcat-ready ]] && break; sleep 0.01; done\n"
                          "if [[ -n \"${HANG:-}\" ]]; then : > connected-started; sleep 60; fi\n"
                          "if [[ -d fake-saved-captures ]]; then mkdir -p fake-device-captures; cp -R fake-saved-captures/. fake-device-captures/; fi\n"
                          "if [[ -d fake-results ]]; then cp -R fake-results/. .; fi\n"
                          f"printf '%s' {gradle_stdout}\nexit \"$GRADLE_EXIT\"\n")
        gradle.chmod(0o755)
        if tee_exit:
            tee = root / "tee"
            tee.write_text("#!/bin/bash\nif [[ \"$1\" == *gradle-ui.txt ]]; then cat > /dev/null; "
                           f"exit {tee_exit}; fi\nexec {shlex.quote(shutil.which('tee'))} \"$@\"\n")
            tee.chmod(0o755)
        env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"],
                   GRADLE_EXIT=str(gradle_exit), LOGCAT_EXIT=str(logcat_exit),
                   PULL_EXIT=str(pull_exit), CLEAR_EXIT=str(clear_exit),
                   CHECK_FAILS="1" if check_fails_after_tests else "", ADB_NOTICE="1" if adb_notice else "",
                   INSTALL_EXIT=str(install_exit), RESTORE_FAILS="1" if restore_fails else "",
                   PROBE_HANG="1" if term_during_preparation else "",
                   RESTORE_HANG={False: "", True: "1"}.get(term_during_restore, term_during_restore))
        env.pop("ANDROID_SERIAL", None)
        if serial is not None:
            env["ANDROID_SERIAL"] = serial
        command = ["bash", str(RUNNER), *tests]
        if term_during_preparation:
            return root, kill_once_started(command, root, env, "probe-started", sig=preparation_signal)
        if term_during_restore:
            return root, kill_once_started(command, root, env, "restore-started", sig=signal.SIGTERM,
                                           group=term_during_restore is True)
        if kill_during_tests or term_during_tests:
            env["HANG"] = "1"
            return root, kill_once_started(command, root, env, "connected-started",
                                           sig=signal.SIGTERM if term_during_tests else signal.SIGKILL)
        result = subprocess.run(command, cwd=root, env=env, capture_output=True, text=True)
        return root, result

    def platform_locale_run(self, api=31, xml_failures=1, **options):
        name = 'com.kimjisub.launchpad.basefeatures.AppearanceAndInsetsTest'
        method = 'languageAndSkinSelectionPersistAndPlayLoadsSelectedSkin'
        xml = (f'<testsuite tests="1" failures="{xml_failures}" errors="0" skipped="0">'
               f'<testcase classname="{name}" name="{method}"><failure>'
               'org.junit.AssumptionViolatedException: Requires API 33: LocaleManager.applicationLocales\n'
               '\tat org.junit.Assume.assumeTrue(Assume.java:68)\n</failure></testcase></testsuite>')
        arguments = dict(gradle_exit=1,
                         gradle_output="FAILURE: Build failed with an exception.\n* What went wrong:\n"
                                       "Execution failed for task ':app:connectedDebugAndroidTest'.\n"
                                       "> There were failing tests. See the report at: report.html\n",
                         sources={'app': {name: (1, '')}, 'design': {'DesignTest': (1, '')}},
                         results={'app': [(name, method, 'failure')], 'design': passed(1, 'DesignTest')},
                         source_replacements={'app': {'test0': method}},
                         result_xml={'app': xml, 'design': '<testsuite tests="1" failures="0" errors="0" skipped="0">'
                                     '<testcase classname="DesignTest" name="test0"/></testsuite>'})
        arguments.update(options)
        with patch.dict(os.environ, {'CONNECTED_TEST_DEVICE_API': str(api)}):
            return self.run_runner(**arguments)

    @run_alone
    def test_platform_locale_reporter_failures_are_separate_skips(self):
        _, result = self.platform_locale_run(gradle_exit=0, gradle_output='BUILD SUCCESSFUL\n')
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        for line in ('total_passed=1', 'total_skipped=1', 'total_failure=0',
                     'raw_xml_failures=1', 'connected_gradle_exit_code=0', 'run_verdict=pass',
                     'first_failure=none'):
            self.assertIn(line, result.stdout)

    @run_alone
    def test_platform_locale_skips_do_not_excuse_gradle_failure(self):
        _, result = self.platform_locale_run()
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        for line in ('total_skipped=1', 'connected_gradle_exit_code=1', 'run_verdict=fail',
                     'test_verdict=pass'):
            self.assertIn(line, result.stdout)

    @run_alone
    def test_platform_locale_skips_do_not_hide_another_gradle_task_failure(self):
        output = ("FAILURE: Build failed with an exception.\n* What went wrong:\n"
                  "Execution failed for task ':app:connectedDebugAndroidTest'.\n"
                  "> There were failing tests. See the report at: report.html\n"
                  "Execution failed for task ':app:mergeDebugAndroidTestAssets'.\n"
                  "> Could not read an input file.\n")
        _, result = self.platform_locale_run(gradle_output=output)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn('run_verdict=fail', result.stdout)

    @run_alone
    def test_platform_locale_reporter_exception_keeps_other_gradle_errors(self):
        for options in ({'gradle_exit': 2}, {'gradle_output': 'Unknown platform error: There were failing tests.'}):
            _, result = self.platform_locale_run(**options)
            self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
            self.assertIn('run_verdict=fail', result.stdout)
        _, result = self.platform_locale_run(api=37)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn('run_verdict=fail', result.stdout)
        _, result = self.platform_locale_run(xml_failures=2)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn('run_verdict=fail', result.stdout)

    @run_alone
    def test_platform_locale_reporter_exception_keeps_cleanup_failure(self):
        _, result = self.platform_locale_run(restore_fails=True, gradle_exit=0, gradle_output='BUILD SUCCESSFUL\n')
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn('cleanup_failure=', result.stdout)
        self.assertIn('run_verdict=fail', result.stdout)

    def assert_probe_packages_removed(self, root):
        calls = (root / "adb-calls.txt").read_text().splitlines()
        probe = next(i for i, call in enumerate(calls) if "DeviceSettingsProbe" in call)
        for package in TEST_PACKAGES[:2]:
            self.assertIn(f"-s emulator-5678 uninstall {package}", calls[probe + 1:])
            if "connected-tests" in calls:
                self.assertLess(calls.index(f"-s emulator-5678 uninstall {package}", probe + 1),
                                calls.index("connected-tests"))

    def test_design_only_run_removes_probe_packages_before_connected_tests(self):
        root, result = self.run_runner(tests=["DesignTest"], results={"design": passed(1)})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assert_probe_packages_removed(root)

    def test_failed_probe_removes_its_packages_without_starting_connected_tests(self):
        root, result = self.run_runner(probe_output="INSTRUMENTATION_CODE: 0\n")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse((root / "gradle-args.txt").exists())
        self.assert_probe_packages_removed(root)

    def test_unconfirmed_app_settings_stop_before_connected_tests(self):
        root, result = self.run_runner(probe_output="INSTRUMENTATION_CODE: -1\n")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse((root / "gradle-args.txt").exists())

    def status(self, root):
        return (root / ".ci-results/ui-status.txt").read_text()

    def assert_diagnostics(self, root, exit_code, command=COMMAND):
        self.assertEqual((root / "gradle-args.txt").read_text().strip(), command)
        self.assertIn("gradle-output", (root / ".ci-results/gradle-ui.txt").read_text())
        self.assertIn("diagnostic-output", (root / ".ci-results/logcat.txt").read_text())
        self.assertRegex(self.status(root), rf"exit_code={exit_code}\nelapsed_seconds=\d+\n")
        self.assertCountEqual([line for line in (root / "adb-calls.txt").read_text().splitlines()
                          if not any(part in line for part in ("shell settings", "shell wm ", "DeviceSettingsProbe", " install -r ",
                                                               " shell pgrep -f "))],
                         [f"-s emulator-5678 uninstall {package}" for package in TEST_PACKAGES]
                         + [f"-s emulator-5678 uninstall {package}" for package in TEST_PACKAGES[:2]]
                         + ["connected-tests"]
                         + [f"-s emulator-5678 shell am force-stop {package}" for package in STOPPED_PACKAGES]
                         + ["-s emulator-5678 logcat -c", "-s emulator-5678 logcat -d -v threadtime",
                            CAPTURES_CLEAR, CAPTURES_CHECK, CAPTURES_CHECK,
                            "-s emulator-5678 logcat -v threadtime TestRunner:I AndroidTestOrchestrator:I *:S"])

    def assert_rejected(self, root, result, *reasons, command=COMMAND):
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assert_diagnostics(root, result.returncode, command)
        status = self.status(root)
        self.assertIn("verdict=fail", status.splitlines())
        for reason in reasons:
            self.assertIn(reason, status)

    def test_records_settings_before_and_after_the_suite(self):
        root, result = self.run_runner()
        self.assertEqual(result.returncode, 0, result.stderr)
        record = json.loads((root / ".ci-results/device-settings.json").read_text())
        self.assertEqual(set(record["final"]["values"]), set(record["before"]["values"]))
        self.assertEqual(len(record["final"]["values"]), 6)
        self.assertEqual(self.status(root).splitlines()[0],
                         (root / ".ci-results/device-settings-summary.txt").read_text().strip())
        self.assertIn("verified_at=", self.status(root).splitlines()[0])

    def test_success_runs_full_suite_on_allocated_device(self):
        root, result = self.run_runner()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assert_diagnostics(root, 0)
        status = self.status(root)
        for line in ("app_expected=2", "app_discovered=2", "design_expected=1",
                     "design_discovered=1", "verdict=pass"):
            self.assertIn(line, status.splitlines())

    def captures(self, root):
        folder = root / ".ci-results/captures"
        return {str(path.relative_to(folder)): path.read_text() for path in folder.rglob("*") if path.is_file()}

    def test_saved_screens_are_copied_into_this_runs_results(self):
        root, result = self.run_runner(captures={"basefeatures-captures/two-fingers.png": "png"},
                                       earlier={"captures/old.png": "earlier run"})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.captures(root), {"basefeatures-captures/two-fingers.png": "png"})
        self.assertIn(f"-s emulator-5678 pull {CAPTURES} .ci-results/captures",
                      (root / "adb-calls.txt").read_text().splitlines())

    def test_screens_left_on_the_device_by_an_earlier_run_are_not_taken_as_this_runs(self):
        root, result = self.run_runner(captures={"basefeatures-captures/two-fingers.png": "png"},
                                       left_on_device={"basefeatures-captures/five-fingers.png": "earlier run",
                                                       "conformance-screen/pack.png": "earlier run"})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.captures(root), {"basefeatures-captures/two-fingers.png": "png"})
        calls = (root / "adb-calls.txt").read_text().splitlines()
        self.assertLess(calls.index(CAPTURES_CLEAR), calls.index("connected-tests"))

    def test_run_that_saved_no_screens_copies_none_and_replaces_the_earlier_copy_log(self):
        root, result = self.run_runner(left_on_device={"basefeatures-captures/two-fingers.png": "earlier run"},
                                       earlier={"captures/two-fingers.png": "earlier run",
                                                "captures-pull.txt": "earlier pull error"})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertFalse((root / ".ci-results/captures").exists())
        self.assertEqual((root / ".ci-results/captures-pull.txt").read_text(),
                         "No screens were saved on the device.\n")

    def test_device_folder_that_cannot_be_cleared_stops_the_run_and_copies_nothing(self):
        root, result = self.run_runner(clear_exit=1, captures={"two-fingers.png": "png"},
                                       left_on_device={"five-fingers.png": "earlier run"})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f"Could not clear {CAPTURES} on the device", result.stderr)
        self.assertFalse((root / "gradle-args.txt").exists())
        self.assertFalse((root / ".ci-results/captures").exists())
        self.assertNotIn(f"-s emulator-5678 pull {CAPTURES} .ci-results/captures",
                         (root / "adb-calls.txt").read_text().splitlines())
        self.assertEqual((root / ".ci-results/captures-pull.txt").read_text(),
                         "Not copied: the run stopped before the device folder was cleared.\n")
        self.assertIn("verdict=fail", self.status(root).splitlines())
        self.assertRegex(self.status(root), r"exit_code=1\n")
        record = json.loads((root / ".ci-results/device-settings.json").read_text())
        self.assertEqual(set(record["final"]["values"]), set(record["before"]["values"]))

    def test_adb_server_notices_are_not_taken_as_the_folder_state(self):
        root, result = self.run_runner(captures={"two-fingers.png": "png"}, adb_notice=True,
                                       left_on_device={"five-fingers.png": "earlier run"})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.captures(root), {"two-fingers.png": "png"})
        self.assertIn("verdict=pass", self.status(root).splitlines())

    def test_failed_screen_copy_is_reported_without_changing_the_verdict(self):
        root, result = self.run_runner(captures={"two-fingers.png": "png"}, pull_exit=1,
                                       earlier={"captures/old.png": "earlier run"})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn(f"Could not copy {CAPTURES}", result.stderr)
        self.assertEqual(self.captures(root), {"two-fingers.png": "png"})
        self.assertIn("Copy failed: captures/ may hold only some of this run's screens.",
                      (root / ".ci-results/captures-pull.txt").read_text())
        self.assertIn("verdict=pass", self.status(root).splitlines())

    def test_adb_failing_to_look_at_the_folder_is_reported_not_taken_as_no_screens(self):
        root, result = self.run_runner(captures={"two-fingers.png": "png"}, check_fails_after_tests=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn(f"Could not check {CAPTURES} on the device", result.stderr)
        self.assertIn("error: device offline", (root / ".ci-results/captures-pull.txt").read_text())
        self.assertIn("verdict=pass", self.status(root).splitlines())

    def test_failed_suite_still_copies_saved_screens(self):
        root, result = self.run_runner(captures={"missing-play.png": "png"},
                                       results={"app": [case(0), case(1, "failure")], "design": passed(1)})
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.captures(root), {"missing-play.png": "png"})

    def test_device_capture_folder_matches_the_capture_helper(self):
        helper = (RUNNER.parents[1] / "app/src/androidTest/java/com/kimjisub/launchpad/TestCaptures.kt").read_text()
        self.assertIn(f'const val DIRECTORY = "{CAPTURES}"', helper)
        self.assertIn(f"\nCAPTURES_ON_DEVICE={CAPTURES}\n", RUNNER.read_text())

    def test_gradle_failure_is_not_hidden_by_tee(self):
        root, result = self.run_runner(gradle_exit=7)
        self.assertEqual(result.returncode, 7, result.stderr)
        self.assert_diagnostics(root, 7)

    def test_logcat_failure_does_not_hide_gradle_failure(self):
        root, result = self.run_runner(gradle_exit=7, logcat_exit=9)
        self.assertEqual(result.returncode, 7, result.stderr)
        self.assert_diagnostics(root, 7)

    def test_gradle_failure_keeps_its_exit_code_when_results_are_also_wrong(self):
        root, result = self.run_runner(gradle_exit=7, results={"design": passed(1)})
        self.assertEqual(result.returncode, 7, result.stderr)
        self.assertIn("verdict=fail", self.status(root).splitlines())

    def outcome(self, root):
        """The run's own lines of ui-status.txt: one value per key, cleanup failures as a list."""
        fields = {"cleanup_failure": []}
        for line in self.status(root).splitlines()[1:]:
            key, _, value = line.partition("=")
            if key == "cleanup_failure":
                fields[key].append(value)
            elif key in ("exit_code", "run_verdict", "test_verdict", "verdict",
                         "connected_gradle_exit_code", "first_failure"):
                fields.setdefault(key, value)
        return fields

    def assert_outcome(self, root, exit_code, run_verdict, test_verdict, gradle, first_failure,
                       verdict=None, cleanup=()):
        fields = self.outcome(root)
        expected = {"exit_code": str(exit_code), "run_verdict": run_verdict, "test_verdict": test_verdict,
                    "connected_gradle_exit_code": str(gradle), "first_failure": first_failure,
                    "verdict": verdict or ("fail" if test_verdict == "not_run" else test_verdict),
                    "cleanup_failure": list(cleanup)}
        self.assertEqual(fields, expected, self.status(root))

    def test_passing_run_reports_both_verdicts_and_gradles_code(self):
        root, result = self.run_runner()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assert_outcome(root, 0, "pass", "pass", 0, "none")
        # The run's lines follow the settings summary in this order; the checker's lines come after them.
        lines = self.status(root).splitlines()
        self.assertRegex("\n".join(lines[1:7]), r"^exit_code=0\nelapsed_seconds=\d+\nrun_verdict=pass\n"
                         r"test_verdict=pass\nconnected_gradle_exit_code=0\nfirst_failure=none$")
        self.assertEqual(lines[7:], (root / ".ci-results/ui-status.txt").read_text().splitlines()[7:])
        self.assertIn("verdict=pass", lines[7:])
        self.assertFalse(any(line.startswith(("exit_code=", "run_verdict=", "test_verdict=", "first_failure=",
                                              "connected_gradle_exit_code=", "cleanup_failure="))
                             for line in lines[7:]), lines[7:])

    def test_gradle_failure_after_passing_tests_keeps_its_code_and_says_the_tests_passed(self):
        # Every JUnit result and every test start is there; only Gradle's own verdict failed.
        output = ("gradle-output\n> Task :app:connectedDebugAndroidTest FAILED\n\n"
                  "FAILURE: Build failed with an exception.\n\n* What went wrong:\n"
                  "Execution failed for task ':app:connectedDebugAndroidTest'.\n"
                  "> There were failing tests. See the report at: file:///report/index.html\n\n"
                  "* Try:\n> Run with --stacktrace option to get the stack trace.\n\nBUILD FAILED in 2m")
        root, result = self.run_runner(gradle_exit=1, gradle_output=output)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assert_diagnostics(root, 1)
        self.assert_outcome(root, 1, "fail", "pass", 1,
                            "connected_tests: Gradle exited 1; test check passed; Gradle reported: "
                            "Execution failed for task ':app:connectedDebugAndroidTest'. "
                            "There were failing tests. See the report at: file:///report/index.html")
        for line in ("app_discovered=2", "design_discovered=1", "test_starts=3"):
            self.assertIn(line, self.status(root).splitlines())

    def test_gradle_failure_without_a_description_still_names_its_code(self):
        root, result = self.run_runner(gradle_exit=7)
        self.assertEqual(result.returncode, 7, result.stdout + result.stderr)
        self.assert_outcome(root, 7, "fail", "pass", 7, "connected_tests: Gradle exited 7; test check passed")

    def test_failing_test_is_reported_as_a_test_failure_and_gradle_failure(self):
        root, result = self.run_runner(gradle_exit=1, results={"app": [case(0), case(1, "failure")],
                                                               "design": passed(1)})
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assert_outcome(root, 1, "fail", "fail", 1, "connected_tests: Gradle exited 1; test check failed: app: 1 failure")

    def test_hundreds_of_check_reasons_still_leave_the_summary_and_gradles_code(self):
        # A full run that lost every start record: one reason line per test, far more than a pipe holds.
        long_class = "com.kimjisub.launchpad.conformance.UniPackConformanceCompatibilityScenarioTest"
        count = 1500
        root, result = self.run_runner(gradle_exit=1, starts=[],
                                       sources={"app": {long_class: (count, "")}, "design": 1},
                                       results={"app": passed(count, long_class), "design": passed(1)})
        self.assertEqual(result.returncode, 1, result.stderr[-2000:])
        reasons = [line for line in self.status(root).splitlines() if line.startswith("reason=")]
        self.assertGreater(len("\n".join(reasons)), 64 * 1024)  # more than a pipe buffer holds
        self.assert_outcome(root, 1, "fail", "fail", 1,
                            f"connected_tests: Gradle exited 1; test check failed: {reasons[0][len('reason='):]}")
        record = json.loads((root / ".ci-results/device-settings.json").read_text())
        self.assertEqual(set(record["final"]["values"]), set(record["before"]["values"]))

    def test_failing_test_with_successful_gradle_is_a_test_check_failure(self):
        root, result = self.run_runner(results={"app": [case(0), case(1, "failure")], "design": passed(1)})
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assert_outcome(root, 1, "fail", "fail", 0, "test_check: app: 1 failure")

    def test_install_failure_in_the_connected_tests_is_named_before_the_missing_results(self):
        line = "INSTALL_FAILED_INSUFFICIENT_STORAGE: Failed to override installation location"
        root, result = self.run_runner(gradle_exit=1, results={"design": passed(1)},
                                       starts=passed(1, "DesignTest"), gradle_output=f"gradle-output\n{line}")
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assert_outcome(root, 1, "fail", "fail", 1,
                            f"connected_tests: Gradle exited 1; test check failed: install failure: {line}")
        # The checker lists the missing results first; the install failure that explains them is named.
        reasons = [line for line in self.status(root).splitlines() if line.startswith("reason=")]
        self.assertIn("reason=app: no JUnit results (sources have 2)", reasons)
        self.assertEqual(reasons[-1], f"reason=install failure: {line}")

    def test_failed_preparation_install_stops_before_the_connected_tests(self):
        root, result = self.run_runner(install_exit=1)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertFalse((root / "gradle-args.txt").exists())
        self.assert_outcome(root, 1, "fail", "not_run", "not_run",
                            "device_preparation: installing the app APK for preparation exited 1")
        calls = (root / "adb-calls.txt").read_text().splitlines()
        install = next(i for i, call in enumerate(calls) if " install -r " in call)
        for package in TEST_PACKAGES[:2]:
            self.assertIn(f"-s emulator-5678 uninstall {package}", calls[install + 1:])

    def test_failed_preparation_reports_that_no_connected_test_ran(self):
        root, result = self.run_runner(probe_output="INSTRUMENTATION_CODE: 0\n")
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assert_outcome(root, 1, "fail", "not_run", "not_run",
                            "device_preparation: the app-side settings check (DeviceSettingsProbe) exited 1")

    def test_uncleared_capture_folder_is_the_cause_not_a_test_failure(self):
        root, result = self.run_runner(clear_exit=1, left_on_device={"five-fingers.png": "earlier run"})
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assert_outcome(root, 1, "fail", "not_run", "not_run",
                            f"device_preparation: could not clear {CAPTURES} on the device (after removing it: present)")

    def test_signal_during_preparation_is_reported_as_an_interrupted_preparation(self):
        root, exit_code = self.run_runner(term_during_preparation=True)
        self.assertEqual(exit_code, 143)
        self.assertFalse((root / "gradle-args.txt").exists())
        self.assert_outcome(root, 143, "fail", "not_run", "not_run",
                            "interrupted: SIGTERM (exit 143) during device_preparation "
                            "(the app-side settings check (DeviceSettingsProbe))")

    def test_sigint_during_preparation_is_reported_as_an_interrupted_preparation(self):
        root, exit_code = self.run_runner(term_during_preparation=True, preparation_signal=signal.SIGINT)
        self.assertEqual(exit_code, 130)
        self.assertFalse((root / "gradle-args.txt").exists())
        self.assert_outcome(root, 130, "fail", "not_run", "not_run",
                            "interrupted: SIGINT (exit 130) during device_preparation "
                            "(the app-side settings check (DeviceSettingsProbe))")

    def test_signal_while_finishing_still_restores_what_it_can_and_writes_the_summary(self):
        # A second stop request (or the first, after the tests ended) must not end the exit handler.
        root, exit_code = self.run_runner(term_during_restore=True)
        self.assertEqual(exit_code, 1)
        fields = self.outcome(root)
        self.assertEqual(len(fields["cleanup_failure"]), 2, self.status(root))
        self.assertIn("received SIGTERM while finishing the run", fields["cleanup_failure"])
        self.assertIn("restoring the device settings was stopped before it finished", fields["cleanup_failure"])
        self.assert_outcome(root, 1, "fail", "pass", 0, "cleanup: " + fields["cleanup_failure"][0],
                            cleanup=fields["cleanup_failure"])

    def test_signal_to_the_script_alone_does_not_hide_the_cleanup_step_failing_meanwhile(self):
        # The step keeps running after the signal and then fails; the handled signal must not mask its code.
        root, exit_code = self.run_runner(term_during_restore="runner")
        self.assertEqual(exit_code, 1)
        fields = self.outcome(root)
        self.assertEqual(len(fields["cleanup_failure"]), 2, self.status(root))
        self.assertIn("received SIGTERM while finishing the run", fields["cleanup_failure"])
        restore = [line for line in fields["cleanup_failure"] if line.startswith("restoring the device settings ")]
        self.assertEqual(len(restore), 1, fields["cleanup_failure"])
        self.assertTrue(restore[0].startswith("restoring the device settings exited 1: "), restore)
        self.assertIn("accelerometer_rotation", restore[0])
        self.assert_outcome(root, 1, "fail", "pass", 0, "cleanup: " + fields["cleanup_failure"][0],
                            cleanup=fields["cleanup_failure"])

    def test_gradle_output_that_could_not_be_saved_is_named_beside_gradles_failure(self):
        root, result = self.run_runner(gradle_exit=7, tee_exit=3)
        self.assertEqual(result.returncode, 7, result.stdout + result.stderr)
        self.assert_outcome(root, 7, "fail", "pass", 7,
                            "connected_tests: Gradle exited 7; test check passed; saving the Gradle output "
                            "to gradle-ui.txt exited 3, so gradle-ui.txt may be incomplete")

    def test_gradle_output_that_could_not_be_saved_fails_a_passing_run(self):
        root, result = self.run_runner(tee_exit=3)
        self.assertEqual(result.returncode, 3, result.stdout + result.stderr)
        self.assert_outcome(root, 3, "fail", "pass", 0,
                            "connected_tests: saving the Gradle output to gradle-ui.txt exited 3")

    def test_signal_during_the_tests_leaves_gradles_code_unfinished(self):
        root, exit_code = self.run_runner(term_during_tests=True)
        self.assertEqual(exit_code, 143)
        self.assert_outcome(root, 143, "fail", "fail", "unfinished",
                            "interrupted: SIGTERM (exit 143) during connected_tests (the connected tests (Gradle))")

    def test_cleanup_failure_after_a_passing_run_is_the_cause(self):
        root, result = self.run_runner(restore_fails=True)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        failure = "restoring the device settings exited 1: Device settings finish failed: "
        fields = self.outcome(root)
        self.assertEqual(len(fields["cleanup_failure"]), 1, self.status(root))
        self.assertTrue(fields["cleanup_failure"][0].startswith(failure), fields["cleanup_failure"])
        self.assertIn("accelerometer_rotation", fields["cleanup_failure"][0])
        self.assert_outcome(root, 1, "fail", "pass", 0, "cleanup: " + fields["cleanup_failure"][0],
                            cleanup=fields["cleanup_failure"])

    def test_cleanup_failure_does_not_replace_the_first_cause_or_its_code(self):
        root, result = self.run_runner(gradle_exit=7, restore_fails=True,
                                       results={"app": [case(0), case(1, "failure")], "design": passed(1)})
        self.assertEqual(result.returncode, 7, result.stdout + result.stderr)
        fields = self.outcome(root)
        self.assertEqual(len(fields["cleanup_failure"]), 1, self.status(root))
        self.assertTrue(fields["cleanup_failure"][0].startswith("restoring the device settings exited 1: "))
        self.assert_outcome(root, 7, "fail", "fail", 7, "connected_tests: Gradle exited 7; test check failed: app: 1 failure",
                            cleanup=fields["cleanup_failure"])

    def test_run_stopped_during_tests_leaves_no_earlier_summary(self):
        earlier = {"ui-status.txt": "exit_code=0\nelapsed_seconds=151\nverdict=pass\n",
                   "ui-check.txt": "verdict=pass\n", "logcat.txt": "earlier-run-logcat\n"}
        root, exit_code = self.run_runner(earlier=earlier, kill_during_tests=True)
        self.assertEqual(exit_code, -9)
        for name in earlier:
            self.assertFalse((root / ".ci-results" / name).exists(), f"{name} from the earlier run remains")

    def test_run_stopped_by_a_time_limit_stops_the_device_tests_before_restoring_settings(self):
        root, exit_code = self.run_runner(term_during_tests=True)
        self.assertEqual(exit_code, 143)
        calls = (root / "adb-calls.txt").read_text().splitlines()
        tests_started = calls.index("connected-tests")
        stops = [calls.index(f"-s emulator-5678 shell am force-stop {package}", tests_started)
                 for package in STOPPED_PACKAGES]
        self.assertEqual(stops[0], min(stops), "Orchestrator must stop before it starts the next test")
        waited = next(i for i, call in enumerate(calls) if i > tests_started and " shell pgrep -f " in call)
        restore_read = calls.index("-s emulator-5678 shell settings get system accelerometer_rotation", tests_started)
        self.assertLess(max(stops), waited)
        self.assertLess(waited, restore_read)
        self.assertLess(waited, calls.index("-s emulator-5678 logcat -d -v threadtime"))
        status = self.status(root)
        self.assertIn(" test_apps=stopped\n", status)
        self.assertRegex(status, r"exit_code=143\n")

    def test_refused_selection_leaves_no_earlier_summary(self):
        root, result = self.run_runner(tests=["com.example.Missing"],
                                       earlier={"ui-status.txt": "exit_code=0\nverdict=pass\n"})
        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertFalse((root / ".ci-results/ui-status.txt").exists())

    def test_missing_device_id_fails_before_driving_any_device(self):
        earlier = {"ui-status.txt": "exit_code=0\nverdict=pass\n", "ui-check.txt": "verdict=pass\n",
                   "logcat.txt": "earlier-run-logcat\n"}
        for serial in (None, ""):
            with self.subTest(serial=serial):
                root, result = self.run_runner(serial=serial, earlier=earlier)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse((root / "adb-calls.txt").exists())
                self.assertFalse((root / "gradle-args.txt").exists())
                for name in earlier:
                    self.assertFalse((root / ".ci-results" / name).exists(), f"{name} from the earlier run remains")

    def test_successful_gradle_without_app_results_fails(self):
        root, result = self.run_runner(results={"design": passed(1)})
        self.assert_rejected(root, result, "app_discovered=0\n", "app: no JUnit results")

    def test_discovered_count_must_equal_source_count(self):
        for discovered in (1, 3):
            with self.subTest(discovered=discovered):
                root, result = self.run_runner(results={"app": passed(discovered), "design": passed(1)})
                self.assert_rejected(root, result, "app_expected=2\n", f"app_discovered={discovered}\n",
                                     f"app: discovered {discovered} tests, sources have 2")

    def test_failed_errored_or_skipped_tests_fail(self):
        for outcome in ("failure", "error", "skipped"):
            with self.subTest(outcome=outcome):
                root, result = self.run_runner(results={"app": [case(0), case(1, outcome)], "design": passed(1)})
                self.assert_rejected(root, result, "app_discovered=2\n", f"app: 1 {outcome}")

    def test_install_failure_in_gradle_output_fails(self):
        for line in ("Failed to install APK(s): app-debug.apk",
                     "INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected"):
            with self.subTest(line=line):
                root, result = self.run_runner(gradle_output=f"gradle-output\n{line}\nBUILD SUCCESSFUL")
                self.assert_rejected(root, result, f"install failure: {line}")

    def test_duplicate_names_cannot_replace_missing_tests_in_full_run(self):
        root, result = self.run_runner(results={"app": [case(0), case(0)], "design": passed(1)})
        self.assert_rejected(root, result, "duplicate test ExampleTest#test0", "missing test1")

    def test_duplicate_selected_test_is_rejected_explicitly(self):
        root, result = self.run_selection([FIRST], passed(2, FIRST) + [case(0, class_name=FIRST)])
        self.assert_rejected(root, result, f"duplicate test {FIRST}#test0", command=SELECTED_FIRST_COMMAND)

    def test_repeated_starts_fail_even_when_xml_merges_duplicates(self):
        root, result = self.run_runner(starts=passed(2) + [case(0)] + passed(1, "DesignTest"))
        self.assert_rejected(root, result, "duplicate test start ExampleTest#test0")

    def test_missing_start_evidence_fails(self):
        root, result = self.run_runner(starts=[])
        self.assert_rejected(root, result, "missing test start ExampleTest#test0")

    def test_aggregate_suite_is_excluded_from_selected_discovery(self):
        suite = "com.example.AggregateSuite"
        classes = {FIRST: (2, ""), suite: (0, "@RunWith(Suite::class)\n")}
        root, result = self.run_selection([FIRST], passed(2, FIRST), app_classes=classes)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assert_diagnostics(root, 0, SELECTED_FIRST_COMMAND +
                                f" -Pandroid.testInstrumentationRunnerArguments.notClass={suite}")

    def test_full_discovery_excludes_all_aggregate_suites(self):
        suites = ("com.example.AggregateSuite", "com.example.OtherSuite")
        classes = {FIRST: (2, ""), suites[0]: (0, "@RunWith(Suite::class)\n"),
                   suites[1]: (0, "@org.junit.runner.RunWith(org.junit.runners.Suite.class)\n")}
        root, result = self.run_runner(sources={"app": classes, "design": 1},
                                       results={"app": passed(2, FIRST), "design": passed(1)})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assert_diagnostics(root, 0, COMMAND +
                                " -Pandroid.testInstrumentationRunnerArguments.notClass=" + ",".join(suites))

    def test_suite_children_reported_twice_fail(self):
        suite = "com.example.AggregateSuite"
        root, result = self.run_selection([FIRST], passed(2, FIRST) * 2,
                                          app_classes={FIRST: (2, ""), suite: (0, "@RunWith(Suite::class)\n")})
        self.assert_rejected(root, result, f"duplicate test {FIRST}#test0",
                             command=SELECTED_FIRST_COMMAND +
                             f" -Pandroid.testInstrumentationRunnerArguments.notClass={suite}")

    def test_previous_run_results_are_not_counted(self):
        root, result = self.run_runner(results={"design": passed(1)}, stale={"app": passed(2)})
        self.assert_rejected(root, result, "app_discovered=0\n")
        self.assertFalse((root / "app" / RESULTS / "debug/TEST-old.xml").exists())


    def run_selection(self, tests, app_results, app_classes=None):
        """Select tests among two app classes and the design test; Gradle writes `app_results`."""
        app_classes = app_classes or {FIRST: (2, ""), SECOND: (2, "")}
        return self.run_runner(tests=tests, sources={"app": app_classes, "design": 1},
                               results={"app": app_results})

    def test_runner_arguments_are_data_for_agps_device_shell_quoting(self):
        suites = ["com.example.AggregateSuite", "com.example.OtherSuite"]
        classes = {FIRST: (2, ""), SECOND: (2, ""),
                   **{suite: (0, "@RunWith(Suite::class)\n") for suite in suites}}
        root, result = self.run_selection([FIRST, f"{SECOND}#test1"],
                                          passed(2, FIRST) + [case(1, class_name=SECOND)],
                                          app_classes=classes)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        prefix = "-Pandroid.testInstrumentationRunnerArguments."
        arguments = dict(arg[len(prefix):].split("=", 1)
                         for arg in (root / "gradle-argv.txt").read_text().splitlines()
                         if arg.startswith(prefix))
        # AGP quotes these values for the device shell; literal quote characters would
        # become part of the regex or class name and silently select no tests.
        pattern = arguments["tests_regex"]
        self.assertIsNotNone(re.fullmatch(pattern, FIRST + "#test0"))
        self.assertIsNotNone(re.fullmatch(pattern, FIRST + "#test1"))
        self.assertIsNotNone(re.fullmatch(pattern, SECOND + "#test1"))
        self.assertIsNone(re.fullmatch(pattern, SECOND + "#test0"))
        self.assertIsNone(re.fullmatch(pattern, "com.other.Test#test1"))
        self.assertEqual(arguments["notClass"].split(","), suites)

    def test_selected_classes_run_as_one_anchored_regex_and_pass_when_all_ran(self):
        root, result = self.run_selection([FIRST, f"{SECOND}#test1"],
                                          passed(2, FIRST) + [case(1, class_name=SECOND)])
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assert_diagnostics(root, 0, SELECTED_COMMAND)
        status = self.status(root)
        for line in (f"{FIRST}_expected=2", f"{FIRST}_discovered=2", f"{SECOND}#test1_expected=1",
                     f"{SECOND}#test1_discovered=1", "verdict=pass"):
            self.assertIn(line, status.splitlines())
        self.assertNotIn("design_", status)

    def test_selected_class_missing_from_results_fails_with_its_name(self):
        # Gradle passing `class=A,B` runs only A and still succeeds.
        root, result = self.run_selection([FIRST, SECOND], passed(2, FIRST))
        self.assert_rejected(root, result, f"{SECOND}_discovered=0\n",
                             f"{SECOND}: discovered 0 tests, sources have 2; missing test0, test1",
                             command=SELECTED_ALL_COMMAND)

    def test_selected_test_missing_from_a_class_is_named(self):
        root, result = self.run_selection([FIRST], [case(1, class_name=FIRST)],
                                          app_classes={FIRST: (2, "")})
        self.assert_rejected(root, result, f"{FIRST}: discovered 1 tests, sources have 2; missing test0",
                             command=SELECTED_FIRST_COMMAND)

    def test_sdk_suppressed_class_with_fewer_results_fails_and_says_why(self):
        root, result = self.run_selection([FIRST], [], app_classes={FIRST: (2, SUPPRESSED)})
        self.assert_rejected(root, result, f"{FIRST}: discovered 0 tests, sources have 2",
                             "the class has @SdkSuppress(minSdkVersion = 29)",
                             command=SELECTED_FIRST_COMMAND)

    def test_failed_errored_or_skipped_selected_tests_fail(self):
        for outcome in ("failure", "error", "skipped"):
            with self.subTest(outcome=outcome):
                root, result = self.run_selection([FIRST], [case(0, class_name=FIRST),
                                                            case(1, outcome, FIRST)],
                                                  app_classes={FIRST: (2, "")})
                self.assert_rejected(root, result, f"{FIRST}: 1 {outcome}", command=SELECTED_FIRST_COMMAND)

    def test_tests_outside_the_selection_fail(self):
        root, result = self.run_selection([f"{SECOND}#test1"],
                                          [case(1, class_name=SECOND), case(0, class_name=FIRST)])
        self.assert_rejected(root, result, f"1 tests ran outside the selection: {FIRST}#test0",
                             command=SELECTED_SECOND_METHOD_COMMAND)

    def test_unknown_class_or_method_fails_before_driving_any_device(self):
        for selector in ("com.example.Missing", f"{FIRST}#missing"):
            with self.subTest(selector=selector):
                root, result = self.run_selection([selector], passed(2, FIRST))
                self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
                self.assertIn(selector, result.stderr)
                self.assertFalse((root / "adb-calls.txt").exists())
                self.assertFalse((root / "gradle-args.txt").exists())


class TestStartLogTest(unittest.TestCase):
    def judge(self, events, cases=None):
        spec = importlib.util.spec_from_file_location("checker", CHECKER)
        checker = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(checker)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            module = root / "app"
            report = module / RESULTS / "TEST-example.xml"
            report.parent.mkdir(parents=True)
            report.write_text(junit_xml(passed(1) if cases is None else cases))
            log = root / "starts.txt"
            log.write_text("".join(f"10-25 12:00:00.000 {pid} {pid} I {tag}: {message}\n"
                                   for pid, tag, message in events))
            lines, reasons = [], []
            checker.judge_starts(log, [str(module)], lines, reasons)
            return lines, reasons

    def run_events(self, pid, methods=("test0",)):
        return [(pid, "TestRunner", f"run started: {len(methods)} tests"),
                *[(pid, "TestRunner", f"started: {method}(ExampleTest)") for method in methods],
                (pid, "TestRunner", f"run finished: {len(methods)} tests, 0 failed, 0 ignored")]

    def collection(self, methods=("test0",)):
        return [(100, "AndroidTestOrchestrator", "Multiple test parameter null, starting test collection"),
                *self.run_events(200, methods)]

    def test_single_method_collection_is_not_a_second_execution(self):
        lines, reasons = self.judge(self.collection() + self.run_events(300))
        self.assertEqual(reasons, [])
        self.assertIn("collection_starts=1", lines)
        self.assertIn("test_starts=1", lines)

    def test_repeated_real_single_method_runs_fail(self):
        _, reasons = self.judge(self.collection() + self.run_events(300) + self.run_events(400))
        self.assertIn("duplicate test start ExampleTest#test0: 2 starts", reasons)

    def test_suite_and_leaf_duplicates_in_collection_fail(self):
        _, reasons = self.judge(self.collection(("test0", "test0")) + self.run_events(300))
        self.assertIn("duplicate collection test ExampleTest#test0: 2 starts", reasons)

    def test_direct_multiple_test_run_is_not_collection(self):
        lines, reasons = self.judge(self.run_events(300, ("test0", "test1")), passed(2))
        self.assertEqual(reasons, [])
        self.assertIn("collection_starts=0", lines)
        self.assertIn("test_starts=2", lines)

    def test_collection_does_not_replace_missing_execution(self):
        _, reasons = self.judge(self.collection())
        self.assertIn("missing test start ExampleTest#test0", reasons)

    def test_unfinished_collection_is_rejected(self):
        _, reasons = self.judge(self.collection()[:-1] + self.run_events(300))
        self.assertIn("incomplete test collection lifecycle", reasons)

    def test_missing_collection_record_is_rejected(self):
        events = self.collection()
        del events[2]
        _, reasons = self.judge(events + self.run_events(300))
        self.assertIn("incomplete test collection starts", reasons)

    def test_reused_collection_pid_counts_as_execution_after_collection_ends(self):
        lines, reasons = self.judge(self.collection() + self.run_events(200))
        self.assertEqual(reasons, [])
        self.assertIn("test_starts=1", lines)


class SuiteCountTest(unittest.TestCase):
    """`--suite` counts the tests of the classes a JUnit suite lists, from their sources."""

    def count(self, listed, sources):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for class_name, text in sources.items():
                path = root / "app" / source_path(class_name)
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text, encoding="utf-8")
            entries = "".join(f"    {name}::class,\n" for name in listed)
            suite = root / "app" / source_path("com.example.ExampleSuite")
            suite.write_text("package com.example\n\n@RunWith(Suite::class)\n"
                             f"@Suite.SuiteClasses(\n{entries})\nclass ExampleSuite\n", encoding="utf-8")
            return subprocess.run(["python3", str(CHECKER), "--suite", str(suite), "app"],
                                  cwd=root, capture_output=True, text=True)

    def test_counts_only_listed_classes_including_qualified_annotations(self):
        result = self.count(["FirstTest", SECOND], {
            FIRST: source(2, FIRST),
            SECOND: source(1, SECOND).replace("@Test", "@org.junit.Test"),
            "com.example.UnlistedTest": source(5, "com.example.UnlistedTest"),
        })
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(result.stdout, "suite_expected=3\n")

    def test_listed_class_without_tests_fails_and_names_it(self):
        result = self.count(["FirstTest", "EmptyTest"], {
            FIRST: source(2, FIRST),
            "com.example.EmptyTest": source(0, "com.example.EmptyTest"),
        })
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("verdict=fail", result.stdout)
        self.assertIn("com.example.EmptyTest declares no @Test", result.stdout)


if __name__ == "__main__":
    unittest.main()
