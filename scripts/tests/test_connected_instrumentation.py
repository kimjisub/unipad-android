"""Verify runs of a finished build: what is accepted as a build, how it runs and how it is judged."""
import json
import os
from pathlib import Path
import re
import shlex
import signal
import subprocess
import sys
import tempfile
import unittest

# The fake runs start many processes each; run a few tests at a time (see concurrent_tests.py).
from concurrent_tests import load_tests_side_by_side as load_tests  # noqa: F401
from forced_stop import kill_once_started

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))
import connected_instrumentation  # noqa: E402
import prebuilt_tests  # noqa: E402

SERIAL = "192.168.0.2:5555"
APP = "com.example.AppTest"
OTHER = "com.example.OtherTest"
DESIGN = "com.example.design.DesignTest"
SUITE = "com.example.AllTests"
FEATURES = "com.kimjisub.launchpad.basefeatures"
FEATURE_FOLDER = "app/src/androidTest/java/com/kimjisub/launchpad/basefeatures"
JUNIT = "build/outputs/androidTest-results/connected/debug/TEST-192.168.0.2_5555.xml"
PACKAGES = ("com.kimjisub.launchpad.dev", "com.kimjisub.launchpad.dev.test")


def source(class_name, tests):
    package, _, name = class_name.rpartition(".")
    return f"package {package}\n\nclass {name} {{\n" + "".join(f"    @Test\n    fun {t}() {{}}\n" for t in tests) + "}\n"


def event(class_name, test, code, numtests, **values):
    values = {"class": class_name, "current": "1", "numtests": str(numtests), "test": test, **values}
    return "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k, v in values.items()) + \
        f"INSTRUMENTATION_STATUS_CODE: {code}\n"


def ran(tests, end="INSTRUMENTATION_RESULT: stream=\n\nOK\n\nINSTRUMENTATION_CODE: -1\n", announced=None):
    """What `am instrument -r` prints for (class, test, end code[, stack]); an end code of None never ends."""
    text = ""
    for class_name, test, code, *stack in tests:
        text += event(class_name, test, 1, announced or len(tests))
        if code is not None:
            text += event(class_name, test, code, announced or len(tests), **({"stack": stack[0]} if stack else {}))
    return text + end


def passes(*names, class_name=APP):
    return [(class_name, name, 0) for name in names]


ALL_APP = passes("one", "two") + passes("three", class_name=OTHER)
ALL_DESIGN = passes("pad", class_name=DESIGN)


class Checkout:
    """A small checkout with a finished build, a fake adb and a Gradle that must not run."""

    def __init__(self, test):
        temp = tempfile.TemporaryDirectory()
        test.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for script in ("ci-connected-tests.sh", "run-base-features.sh", "check_connected_results.py",
                       "prepare_device_settings.py", "prebuilt_tests.py", "connected_instrumentation.py",
                       "native_grammar_results.py"):
            self.write(f"scripts/{script}", (SCRIPTS / script).read_text())
        self.write("build.gradle", "root build\n")
        self.write("app/src/androidTest/java/AppTest.kt", source(APP, ["one", "two"]))
        self.write("app/src/androidTest/java/OtherTest.kt", source(OTHER, ["three"]))
        self.write("app/src/androidTest/java/AllTests.kt",
                   "package com.example\n\n@RunWith(Suite::class)\n@Suite.SuiteClasses(AppTest::class)\nclass AllTests\n")
        self.write("design/src/androidTest/java/DesignTest.kt", source(DESIGN, ["pad"]))
        self.built = self.rebuild()

    def rebuild(self, *args, then=""):
        """Let `build` make the record from a Gradle that only writes the files Gradle would, then run `then`."""
        made = [*prebuilt_tests.APKS, prebuilt_tests.UTIL / "orchestrator-1.apk",
                prebuilt_tests.UTIL / "test-services-1.apk"]
        unit = prebuilt_tests.UNIT_RESULTS / "TEST-a.xml"
        self.gradle(f"if [[ $* == *testDebugUnitTest* ]]; then echo unit output; mkdir -p {unit.parent}; "
                    f"echo '<testsuite/>' > {unit}; exit; fi\n"
                    + "".join(f"mkdir -p {path.parent}; echo {path.name} > {path}\n" for path in made) + then)
        result = self.prebuilt("build", *args)
        self.gradle("echo ran > gradle-ran; exit 64\n")
        return result

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        return path

    def gradle(self, body):
        self.write("gradlew", "#!/bin/bash\n" + body).chmod(0o755)

    def prebuilt(self, *args):
        return subprocess.run([sys.executable, "scripts/prebuilt_tests.py", *args], cwd=self.root,
                              capture_output=True, text=True)

    def adb(self, app="", design="", starts=(), install_fails="", hang=False, api=34, extra=""):
        lines = "".join(f"12-31 12:00:00.000 1 1 I TestRunner: started: {test}({name})\n" for name, test, *_ in starts)
        run = ': > tests-started; sleep 60' if hang else f"printf '%s' {shlex.quote(app)}"
        # Settings live in files, so a run that leaves one changed shows.
        script = self.write("bin/adb", f"""#!/bin/bash
printf '%s\\n' "$*" >> adb-calls.txt
set -- "${{@:3}}"
command="$*"
{extra}
case "$command" in
  'logcat -v'*) printf '%s' {shlex.quote(lines)} ;;
  *getprop*) echo {api} ;;
  *airplane_mode_on*) echo 1 ;;
  *get-current-user*) echo 0 ;;
  'shell settings get global '*) cat "settings/${{command##* }}" 2>/dev/null || echo null ;;
  'shell settings put global '*) mkdir -p settings; set -- $command; echo "$6" > "settings/$5" ;;
  'shell settings delete global '*) rm -f "settings/${{command##* }}" ;;
  *DeviceSettingsProbe*) printf 'DEVICE_SETTINGS_READY\\nINSTRUMENTATION_CODE: -1\\n' ;;
  *'[ -d '*) echo absent ;;
  install*) if [[ -n "{install_fails}" && "$command" == *"{install_fails}"* && "$command" == *' -t '* ]]; then
      echo 'adb: failed to install x.apk: Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]' >&2; exit 1; fi ;;
  *AndroidTestOrchestrator*) cat settings/* > settings-during-tests.txt; {run} ;;
  *'instrument'*design*) printf '%s' {shlex.quote(design)} ;;
esac
""")
        script.chmod(0o755)
        self.write("sdk/platform-tools/adb", script.read_text()).chmod(0o755)

    def environment(self, **extra):
        env = dict(os.environ, PATH=f"{self.root / 'bin'}{os.pathsep}{os.environ['PATH']}", ANDROID_SERIAL=SERIAL,
                   ANDROID_HOME=str(self.root / "sdk"), PREBUILT_TESTS="1", **extra)
        env.pop("CONNECTED_TEST_DEVICE_API", None)
        return env

    def connected(self, *tests, **extra):
        return subprocess.run(["bash", "scripts/ci-connected-tests.sh", *tests], cwd=self.root,
                              env=self.environment(**extra), capture_output=True, text=True)

    def calls(self):
        path = self.root / "adb-calls.txt"
        return [line.split(" ", 2)[2] for line in path.read_text().splitlines()] if path.exists() else []

    def status(self):
        return (self.root / ".ci-results/ui-status.txt").read_text()

    def gradle_ran(self):
        return (self.root / "gradle-ran").exists()


class PrebuiltRunTest(unittest.TestCase):
    def run_all(self, app=None, design=None, starts=None, tests=(), **options):
        checkout = Checkout(self)
        app = ALL_APP if app is None else app
        checkout.adb(app if isinstance(app, str) else ran(app), ran(ALL_DESIGN) if design is None else design,
                     ALL_APP + ALL_DESIGN if starts is None else starts, **options)
        return checkout, checkout.connected(*tests)

    def assert_failed(self, checkout, result, *lines):
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertFalse(checkout.gradle_ran())
        status = checkout.status()
        self.assertIn("run_verdict=fail\n", status)
        self.assertIn("test_verdict=fail\n", status)
        for line in lines:
            self.assertIn(line, status)

    def test_passes_without_gradle_and_records_the_tested_files(self):
        checkout, result = self.run_all()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertFalse(checkout.gradle_ran())
        status = checkout.status()
        for line in ("run_verdict=pass", "test_verdict=pass", "connected_instrumentation_exit_code=0",
                     "app_discovered=3", "design_discovered=1", "first_failure=none"):
            self.assertIn(line, status.splitlines())
        self.assertNotIn("gradle", status)
        for path in prebuilt_tests.APKS:
            self.assertIn(f"prebuilt_apk={path} sha256={prebuilt_tests.sha256(checkout.root / path)}\n", status)

    def test_device_steps_are_gradles(self):
        checkout, _ = self.run_all()
        calls = checkout.calls()
        calls = calls[calls.index("logcat -c"):]
        base = "install --bypass-low-target-sdk-block -t"
        util = f"--force-queryable --user 0 {prebuilt_tests.UTIL}"
        steps = [f"{base} --user 0 {prebuilt_tests.APP_APK}",
                 "shell cmd package compile -m speed -f com.kimjisub.launchpad.dev",
                 f"{base} -g --user 0 {prebuilt_tests.APP_TEST_APK}",
                 "shell cmd package compile -m speed -f com.kimjisub.launchpad.dev.test",
                 f"{base} -g {util}/orchestrator-1.apk", f"{base} -g {util}/test-services-1.apk",
                 "shell CLASSPATH=$(pm path androidx.test.services) app_process / "
                 f"androidx.test.services.shellexecutor.ShellMain am instrument -r -w -e notClass {SUITE} "
                 "-e targetInstrumentation com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.BrowserTestRunner "
                 "androidx.test.orchestrator/androidx.test.orchestrator.AndroidTestOrchestrator",
                 *[f"uninstall {name}" for name in (*PACKAGES, *connected_instrumentation.UTIL_PACKAGES)],
                 f"{base} -g --user 0 {prebuilt_tests.DESIGN_TEST_APK}",
                 "shell cmd package compile -m speed -f com.kimjisub.design.test",
                 f"shell am instrument -r -w -e notClass {SUITE} "
                 "com.kimjisub.design.test/androidx.test.runner.AndroidJUnitRunner",
                 "uninstall com.kimjisub.design.test"]
        self.assertEqual([call for call in calls if call in steps], steps, "\n".join(calls))
        # Animations are off, and adb installs unchecked, only while the tests run.
        self.assertEqual((checkout.root / "settings-during-tests.txt").read_text().split(), ["0"] * 4)
        self.assertEqual(sorted(path.name for path in (checkout.root / "settings").iterdir()), [])

    def test_module_settings_match_the_gradle_build(self):
        app, design = ((SCRIPTS.parent / name / "build.gradle").read_text() for name in ("app", "design"))
        modules = connected_instrumentation.MODULES
        for text, module in ((app, modules["app"]), (design, modules["design"])):
            self.assertEqual(re.search(r'testInstrumentationRunner = "([^"]+)"', text).group(1), module.runner)
            self.assertEqual("execution = 'ANDROIDX_TEST_ORCHESTRATOR'" in text, module.orchestrated)
            self.assertEqual("animationsDisabled = true" in text, module.animations_disabled)
            self.assertIn("'android.experimental.force-aot-compilation', true", text)
        self.assertEqual(re.search(r'applicationId = "([^"]+)"', app).group(1) + ".dev", modules["app"].app_package)

    def test_selection_runs_only_its_module_with_the_quoted_regex(self):
        chosen = passes("two") + passes("three", class_name=OTHER)
        checkout, result = self.run_all(app=chosen, starts=chosen, tests=[f"{APP}#two", OTHER])
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        command = next(call for call in checkout.calls() if "targetInstrumentation" in call)
        words = shlex.split(command.split("ShellMain ", 1)[1])
        regex = words[words.index("tests_regex") + 1]
        self.assertTrue(re.fullmatch(regex, f"{APP}#two") and re.fullmatch(regex, f"{OTHER}#three"))
        self.assertIsNone(re.fullmatch(regex, f"{APP}#one"))
        self.assertEqual(words[words.index("notClass") + 1], SUITE)
        self.assertFalse(any("design" in call and "install" in call and "uninstall" not in call
                             for call in checkout.calls()))

    def test_failed_test_fails_and_keeps_its_trace(self):
        failed = [(APP, "one", -2, "java.lang.AssertionError: 1\n\tat AppTest"), *ALL_APP[1:]]
        checkout, result = self.run_all(app=failed)
        self.assert_failed(checkout, result, "app: 1 failure", "connected_tests: the test runner exited 1",
                           f"1 of 3 tests failed, first {APP}#one")
        self.assertIn("AssertionError: 1\n\tat AppTest</failure>", (checkout.root / "app" / JUNIT).read_text())

    def test_app_crash_during_a_test_fails_that_test(self):
        crash = "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n"
        checkout, result = self.run_all(app=ran([ALL_APP[0], (APP, "two", None)], crash, announced=3))
        self.assert_failed(checkout, result, "app: 1 failure", "the instrumentation crashed: Process crashed.",
                           "app: missing three in com.example.OtherTest")

    def test_tests_that_never_ran_fail(self):
        checkout, result = self.run_all(app=ran(ALL_APP[:2], announced=3))
        self.assert_failed(checkout, result, "2 of 3 tests ended", "app: discovered 2 tests, sources have 3")

    def test_fewer_tests_than_the_sources_fail_even_when_the_runner_is_content(self):
        checkout, result = self.run_all(app=ALL_APP[:2])
        self.assert_failed(checkout, result, "connected_instrumentation_exit_code=0",
                           "app: discovered 2 tests, sources have 3")

    def test_output_cut_short_or_empty_fails(self):
        for app, reason in ((ran(ALL_APP, end=""), "ended without its final code"), ("", "no test results"),
                            ("INSTRUMENTATION_FAILED: x/y\n", "INSTRUMENTATION_FAILED: x/y")):
            with self.subTest(reason=reason):
                checkout, result = self.run_all(app=app)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(reason, checkout.status())

    def test_unlisted_skip_fails(self):
        for code in (-3, -4):
            with self.subTest(code=code):
                checkout, result = self.run_all(app=[(APP, "one", code), *ALL_APP[1:]])
                self.assert_failed(checkout, result, "app: 1 skipped", f"unexpected_skip={APP}#one",
                                   "connected_instrumentation_exit_code=0")

    def test_install_failure_fails_with_its_cause_and_runs_nothing(self):
        checkout, result = self.run_all(install_fails="app-debug-androidTest.apk")
        self.assert_failed(checkout, result, "test check failed: install failure: Failed to install APK",
                           "INSTALL_FAILED_INSUFFICIENT_STORAGE")
        self.assertFalse(any("am instrument -r" in call for call in checkout.calls()))

    def test_repeated_test_fails(self):
        checkout, result = self.run_all(app=[*ALL_APP, ALL_APP[0]])
        self.assert_failed(checkout, result, f"duplicate test {APP}#one: 2 reports")

    def test_stopped_run_puts_the_settings_back_and_removes_the_apps(self):
        checkout = Checkout(self)
        checkout.adb(hang=True)
        code = kill_once_started(["bash", "scripts/ci-connected-tests.sh"], checkout.root, checkout.environment(),
                                 "tests-started", sig=signal.SIGTERM)
        self.assertEqual(code, 143)
        self.assertEqual(sorted(path.name for path in (checkout.root / "settings").iterdir()), [])
        calls = checkout.calls()
        started = next(i for i, call in enumerate(calls) if "targetInstrumentation" in call)
        for package in PACKAGES:
            self.assertIn(f"uninstall {package}", calls[started:])
        self.assertIn("interrupted: SIGTERM (exit 143) during connected_tests", checkout.status())


class PrebuiltCheckTest(unittest.TestCase):
    def refused(self, change, *reasons):
        """After `change` both device scripts must stop with the reason, before any adb call."""
        checkout = Checkout(self)
        checkout.adb(ran(ALL_APP), ran(ALL_DESIGN), ALL_APP + ALL_DESIGN)
        change(checkout)
        for script in ("ci-connected-tests.sh", "run-base-features.sh"):
            with self.subTest(script=script):
                result = subprocess.run(["bash", f"scripts/{script}"], cwd=checkout.root,
                                        env=checkout.environment(), capture_output=True, text=True)
                self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
                for reason in reasons:
                    self.assertIn(reason, result.stderr)
                self.assertEqual(checkout.calls(), [])
                self.assertFalse(checkout.gradle_ran())

    def test_missing_record(self):
        self.refused(lambda c: (c.root / prebuilt_tests.RECORD).unlink(), "record.json is missing")

    def test_missing_apk(self):
        self.refused(lambda c: (c.root / prebuilt_tests.APP_APK).unlink(),
                     f"{prebuilt_tests.APP_APK} is missing")

    def test_replaced_apk(self):
        self.refused(lambda c: c.write(str(prebuilt_tests.APP_TEST_APK), "another build"),
                     f"{prebuilt_tests.APP_TEST_APK} is not the APK recorded")

    def test_sources_newer_than_the_build_even_with_older_times(self):
        def change(checkout):
            path = checkout.write("app/src/androidTest/java/AppTest.kt", source(APP, ["one"]))
            os.utime(path, (0, 0))
            checkout.write("app/src/main/New.kt", "class New")
            (checkout.root / "design/src/androidTest/java/DesignTest.kt").unlink()
        self.refused(change, "app/src/androidTest/java/AppTest.kt changed", "app/src/main/New.kt was added",
                     "DesignTest.kt is missing", "build again")

    def test_unknown_value_is_refused(self):
        checkout = Checkout(self)
        env = dict(checkout.environment(), PREBUILT_TESTS="yes")
        for script in ("ci-connected-tests.sh", "run-base-features.sh"):
            result = subprocess.run(["bash", f"scripts/{script}"], cwd=checkout.root, env=env,
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 2)
            self.assertIn("PREBUILT_TESTS must be 1 or unset", result.stderr)

    def test_outputs_keys_and_editor_files_are_no_sources(self):
        checkout = Checkout(self)
        for name in ("app/build/other.txt", "app/.cxx/a", "app/.DS_Store", "app/upload.jks", "app/release/a.json"):
            checkout.write(name, "x")
        self.assertEqual(checkout.prebuilt("check").returncode, 0)

    def test_failed_build_leaves_no_record(self):
        checkout = Checkout(self)
        self.assertEqual(checkout.built.returncode, 0, checkout.built.stderr)
        self.assertEqual(checkout.rebuild(then="exit 7\n").returncode, 7)
        self.assertFalse((checkout.root / prebuilt_tests.RECORD).exists())

    def test_sources_changed_during_the_build_leave_no_record(self):
        checkout = Checkout(self)
        result = checkout.rebuild(then="echo changed >> build.gradle\n")
        self.assertEqual(result.returncode, 1)
        self.assertIn("build.gradle changed", result.stderr)
        self.assertFalse((checkout.root / prebuilt_tests.RECORD).exists())


class PrebuiltBaseFeaturesTest(unittest.TestCase):
    def test_runs_without_gradle_and_records_the_tested_files(self):
        checkout = Checkout(self)
        checkout.write(f"{FEATURE_FOLDER}/BaseFeaturesSuite.kt", f"package {FEATURES}\n\n@RunWith(Suite::class)\n"
                       "@Suite.SuiteClasses(\n    FirstTest::class,\n)\nclass BaseFeaturesSuite\n")
        checkout.write(f"{FEATURE_FOLDER}/FirstTest.kt", source(f"{FEATURES}.FirstTest", ["one", "two"]))
        self.assertEqual(checkout.rebuild().returncode, 0)
        checkout.adb(extra="""case "$command" in
  *ProcessRecoverySetup*) printf 'PROCESS_RECOVERY_PREPARED\\nINSTRUMENTATION_CODE: -1\\n'; exit ;;
  *ProcessRecoveryDriver*) printf 'PROCESS_RECOVERY_PASSED\\nINSTRUMENTATION_CODE: -1\\n'; exit ;;
  *BaseFeaturesSuite*) echo 'OK (2 tests)'; exit ;;
esac""")
        result = subprocess.run(["bash", "scripts/run-base-features.sh", SERIAL], cwd=checkout.root,
                                env=checkout.environment(), capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertFalse(checkout.gradle_ran())
        status = (checkout.root / ".ci-results/base-features/ui-status.txt").read_text()
        self.assertIn(f"prebuilt_apk={prebuilt_tests.APP_APK} sha256=", status)
        calls = checkout.calls()
        self.assertLess(calls.index(f"uninstall {PACKAGES[0]}"), calls.index(f"install -r {prebuilt_tests.APP_APK}"))


class PrebuiltNativeGrammarTest(unittest.TestCase):
    def run_native(self, *build_options, stale=()):
        """Only the device script is replaced: how it runs a finished build is covered above."""
        checkout = Checkout(self)
        checkout.write("app/src/androidTest/assets/audio-formats/a.wav", "x")
        self.assertEqual(checkout.rebuild(*build_options).returncode, 0)
        for name in stale:
            checkout.write(name, "<testsuite/>")
        checkout.write("scripts/ci-connected-tests.sh", 'echo "prebuilt=$PREBUILT_TESTS"\n')
        checkout.write("bin/git", "#!/bin/bash\n[[ $1 != rev-parse ]] || echo commit\n").chmod(0o755)
        checkout.adb()
        return checkout, subprocess.run(
            [sys.executable, "scripts/native_grammar_results.py", "--output", "round", "--grammar-version", "1",
             "--grammar-revision", "a"], cwd=checkout.root, env=checkout.environment(), capture_output=True, text=True)

    def test_copies_only_the_recorded_unit_results(self):
        checkout, result = self.run_native("--native-grammar", stale=[str(prebuilt_tests.UNIT_RESULTS / "TEST-older.xml")])
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertFalse(checkout.gradle_ran())
        output = checkout.root / "round"
        self.assertEqual([path.name for path in (output / "raw/unit").iterdir()], ["TEST-a.xml"])
        self.assertEqual((output / "unit.log").read_text(), "unit output\n")
        self.assertEqual((output / "device.log").read_text(), "prebuilt=1\n")
        report = json.loads((output / "results.json").read_text())
        self.assertTrue(report["commands"][0]["prebuilt"])
        self.assertIn(prebuilt_tests.APP_APK.as_posix(), report["prebuilt"]["apkSha256"])

    def test_build_without_unit_results_is_refused_before_the_device(self):
        checkout, result = self.run_native()
        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn("build --native-grammar", result.stderr)
        self.assertEqual(checkout.calls(), [])
        self.assertFalse((checkout.root / "round").exists())


if __name__ == "__main__":
    unittest.main()
