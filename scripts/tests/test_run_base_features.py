"""Verify the base-features runner passes only when every test its suite's classes declare passed."""
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

# The fake runs start many processes each; run a few tests at a time (see concurrent_tests.py).
from concurrent_tests import load_tests_side_by_side as load_tests, run_alone  # noqa: F401
from forced_stop import kill_once_started

SCRIPTS = Path(__file__).resolve().parents[1]
SUITE_DIR = "app/src/androidTest/java/com/kimjisub/launchpad/basefeatures"
SUITE = """@RunWith(Suite::class)
@Suite.SuiteClasses(
    FirstTest::class,
    SecondTest::class,
)
class BaseFeaturesSuite
"""


def test_class(name, tests):
    body = "".join(f"    @Test fun case{i}() {{}}\n" for i in range(tests))
    return f"class {name} : PlaybackScreenTest() {{\n{body}}}\n"


def instrumentation(tests, footer=None, status_codes=()):
    lines = [f"INSTRUMENTATION_STATUS_CODE: {code}" for code in status_codes]
    return "\n".join(lines + [footer or f"OK ({tests} tests)"]) + "\n"


class BaseFeaturesRunnerTest(unittest.TestCase):
    @run_alone  # Patches subprocess.run for the whole process while it builds the fixture.
    def test_fake_output_and_start_markers_need_no_cat_or_touch_processes(self):
        text = "' %s $HOME $(exit 99)\n\n"
        probe = "DEVICE_SETTINGS_READY\nINSTRUMENTATION_CODE: -1\n" + text
        output = instrumentation(5) + text
        setup = "PROCESS_RECOVERY_PREPARED\nINSTRUMENTATION_CODE: -1\n" + text
        recovery = "PROCESS_RECOVERY_PASSED\nINSTRUMENTATION_CODE: -1\n" + text
        # The runner's existing cases cover preparation; this case exercises only its fake commands.
        with patch.object(subprocess, "run"):
            root, _ = self.run_runner(output, probe_output=probe, setup=setup, recovery=recovery)
        command = ["bash", "-c", "cat() { return 97; }; touch() { return 98; }; "
                   "export -f cat touch; exec \"$@\"", "fixture"]
        adb = "./sdk/platform-tools/adb"
        for args, expected in (([adb, "DeviceSettingsProbe"], probe),
                               ([adb, "ProcessRecoverySetup"], setup),
                               ([adb, "ProcessRecoveryDriver"], recovery),
                               ([adb, "am", "instrument"], output),
                               (["./gradlew"], "")):
            with self.subTest(args=args):
                result = subprocess.run(command + args, cwd=root, env=dict(os.environ, HANG=""),
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(result.stdout, expected)
        for marker in ("suite-ran", "recovery-ran", "gradle-ran"):
            self.assertTrue((root / marker).exists())

    def run_runner(self, output, classes=None, probe_output="DEVICE_SETTINGS_READY\nINSTRUMENTATION_CODE: -1\n",
                   earlier=None, kill_during_suite=False, serial="emulator-5678", recovery="PROCESS_RECOVERY_PASSED\nINSTRUMENTATION_CODE: -1\n",
                   setup="PROCESS_RECOVERY_PREPARED\nINSTRUMENTATION_CODE: -1\n", build_fails=False,
                   on_device=None, stuck_captures=False, adb_notices=False):
        """Run the script against fake adb/Gradle; `am instrument` prints `output`.

        `earlier` maps result file names to contents a previous run left behind, and `on_device`
        names screens a previous run left in the device's capture folder. The suite saves
        `current.png` there. With `stuck_captures` removing the device folder fails and leaves it.
        With `adb_notices` every adb call succeeds but also prints server notices on stderr. With
        `kill_during_suite` the suite hangs and the runner is SIGKILLed; the exit code is returned.
        """
        classes = {"FirstTest": 2, "SecondTest": 3} if classes is None else classes
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        (root / "scripts").mkdir()
        for script in ("run-base-features.sh", "check_connected_results.py", "prepare_device_settings.py"):
            if (SCRIPTS / script).exists():
                shutil.copy(SCRIPTS / script, root / "scripts" / script)
        suite_dir = root / SUITE_DIR
        suite_dir.mkdir(parents=True)
        (suite_dir / "BaseFeaturesSuite.kt").write_text(SUITE)
        (suite_dir / "PlaybackScreenTest.kt").write_text("abstract class PlaybackScreenTest\n")
        for name, tests in classes.items():
            (suite_dir / f"{name}.kt").write_text(test_class(name, tests))
        for name, content in (earlier or {}).items():
            path = root / ".ci-results/base-features" / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content)
        device_captures = root / "device-evidence/basefeatures-captures"
        for name in on_device or ():
            device_captures.mkdir(parents=True, exist_ok=True)
            (device_captures / name).write_text("old screenshot")
        adb = root / "sdk/platform-tools/adb"
        adb.parent.mkdir(parents=True)
        # Quote each run's fixed responses once; printf and redirection need no extra processes.
        adb.write_text("#!/bin/bash\n"
                       "[[ -n \"${ADB_NOTICES:-}\" ]] && printf '* daemon not running; starting now at tcp:5037\\n"
                       "* daemon started successfully\\n' >&2\n"
                       "case \"$*\" in\n"
                       "  *'shell pm disable '*|*'shell pm enable '*) echo 'Shell cannot change component state' >&2; exit 255 ;;\n"
                       "  *'shell run-as '*'rm -rf /storage/'*) echo 'External storage is not mounted for run-as' >&2; exit 1 ;;\n"
                       "  *getprop*) echo 34 ;;\n"
                       "  *airplane_mode_on*) echo 1 ;;\n"
                       f"  *DeviceSettingsProbe*) printf '%s' {shlex.quote(probe_output)} ;;\n"
                       f"  *ProcessRecoverySetup*) printf '%s' {shlex.quote(setup)} ;;\n"
                       f"  *ProcessRecoveryDriver*) : > recovery-ran; mkdir -p device-evidence/process-recovery; echo current > device-evidence/process-recovery/after-return.png; printf '%s' {shlex.quote(recovery)} ;;\n"
                       "  *'pull /data/local/tmp/unipad_tests/process-recovery '*) cp -R device-evidence/process-recovery \"${@: -1}\" ;;\n"
                       + ("  *'rm -rf /data/local/tmp/unipad_tests/basefeatures-captures') "
                          "echo 'rm: Permission denied' >&2; exit 1 ;;\n" if stuck_captures else
                          "  *'rm -rf /data/local/tmp/unipad_tests/basefeatures-captures') rm -rf device-evidence/basefeatures-captures ;;\n")
                       + "  *'[ -d /data/local/tmp/unipad_tests/basefeatures-captures ]'*) "
                       "if [[ -d device-evidence/basefeatures-captures ]]; then echo present; else echo absent; fi ;;\n"
                       "  *'pull /data/local/tmp/unipad_tests/basefeatures-captures '*) cp -R device-evidence/basefeatures-captures \"${@: -1}\" ;;\n"
                       f"  *'am instrument'*) : > suite-ran; mkdir -p device-evidence/basefeatures-captures; "
                       "echo current > device-evidence/basefeatures-captures/current.png; "
                       f"[[ -n \"${{HANG:-}}\" ]] && sleep 60; printf '%s' {shlex.quote(output)} ;;\n"
                       "esac\n")
        adb.chmod(0o755)
        gradle = root / "gradlew"
        gradle.write_text("#!/bin/bash\n: > gradle-ran\n" + ("exit 1\n" if build_fails else ""))
        gradle.chmod(0o755)
        env = dict(os.environ, ANDROID_HOME=str(root / "sdk"))
        env.pop("ANDROID_SERIAL", None)
        if adb_notices:
            env["ADB_NOTICES"] = "1"
        command = ["bash", "scripts/run-base-features.sh", *([] if serial is None else [serial])]
        if kill_during_suite:
            env["HANG"] = "1"
            return root, kill_once_started(command, root, env, "suite-ran")
        result = subprocess.run(command, cwd=root, env=env, capture_output=True, text=True)
        return root, result

    def test_build_failure_removes_previous_recovery_verdict_and_captures(self):
        earlier = {"process-recovery.txt": "PROCESS_RECOVERY_PASSED\n",
                   "process-recovery-setup.txt": "PROCESS_RECOVERY_PREPARED\n",
                   "process-recovery/after-return.png": "old screenshot",
                   "captures/old.png": "old screenshot"}
        root, result = self.run_runner(instrumentation(5), earlier=earlier, build_fails=True,
                                       on_device=["old.png"])
        self.assertNotEqual(result.returncode, 0)
        for name in earlier:
            path = root / ".ci-results/base-features" / name
            self.assertFalse(path.exists() and path.read_text(), str(path))
        self.assertFalse((root / ".ci-results/base-features/process-recovery").exists())
        self.assertFalse((root / ".ci-results/base-features/captures").exists())
        self.assertIn("No screens were saved", (root / ".ci-results/base-features/captures-pull.txt").read_text())
        self.assertFalse((root / "recovery-ran").exists())

    def test_copies_only_this_runs_screens_from_the_device(self):
        root, result = self.run_runner(instrumentation(5), on_device=["old.png"],
                                       earlier={"captures/older.png": "old screenshot"})
        self.assertEqual(result.returncode, 0, result.stderr)
        captures = root / ".ci-results/base-features/captures"
        self.assertEqual(sorted(p.name for p in captures.iterdir()), ["current.png"])
        self.assertEqual((captures / "current.png").read_text(), "current\n")

    def test_failed_base_suite_still_copies_its_screens(self):
        root, result = self.run_runner(instrumentation(5, footer="FAILURES!!!\nTests run: 5, Failures: 1"))
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertTrue((root / ".ci-results/base-features/captures/current.png").exists())

    def test_device_folder_that_cannot_be_cleared_stops_before_building(self):
        root, result = self.run_runner(instrumentation(5), on_device=["old.png"], stuck_captures=True)
        self.assertEqual(result.returncode, 1)
        self.assertIn("Could not clear /data/local/tmp/unipad_tests/basefeatures-captures", result.stderr)
        self.assertFalse((root / "gradle-ran").exists())
        self.assertFalse((root / ".ci-results/base-features/captures").exists())
        self.assertIn("Not copied", (root / ".ci-results/base-features/captures-pull.txt").read_text())

    def test_adb_server_notices_do_not_count_as_a_leftover_folder(self):
        root, result = self.run_runner(instrumentation(5), on_device=["old.png"], adb_notices=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue((root / "gradle-ran").exists())
        captures = root / ".ci-results/base-features/captures"
        self.assertEqual(sorted(p.name for p in captures.iterdir()), ["current.png"])
        self.assertFalse((root / ".ci-results/base-features/captures-check-errors.txt").exists())

    def test_new_captures_replace_previous_directory_without_nesting(self):
        root, result = self.run_runner(instrumentation(5),
                                       earlier={"process-recovery/after-return.png": "old screenshot"})
        self.assertEqual(result.returncode, 0, result.stderr)
        captures = root / ".ci-results/base-features/process-recovery"
        self.assertEqual((captures / "after-return.png").read_text(), "current\n")
        self.assertFalse((captures / "process-recovery").exists())

    def test_missing_or_incomplete_preparation_stops_before_process_recovery(self):
        for setup in ("INSTRUMENTATION_CODE: 0\n", "PROCESS_RECOVERY_PREPARED\n"):
            with self.subTest(setup=setup):
                root, result = self.run_runner(instrumentation(5), setup=setup)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse((root / "recovery-ran").exists())

    def test_process_recovery_is_required_after_the_in_process_suite(self):
        root, result = self.run_runner(instrumentation(5))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue((root / "recovery-ran").exists())

    def test_failed_base_suite_still_checks_process_recovery_and_fails(self):
        root, result = self.run_runner(instrumentation(5, footer="FAILURES!!!\nTests run: 5, Failures: 1"))
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertTrue((root / "recovery-ran").exists())

    def test_process_recovery_failure_or_missing_verdict_fails_preflight(self):
        for recovery in ("PROCESS_RECOVERY_FAILED\n", "INSTRUMENTATION_CODE: 0\n",
                         "PROCESS_RECOVERY_PASSED\n", "PROCESS_RECOVERY_PASSED\nINSTRUMENTATION_CODE: 0\n",
                         "PROCESS_RECOVERY_PASSED\nPROCESS_RECOVERY_FAILED\n"):
            with self.subTest(recovery=recovery):
                _, result = self.run_runner(instrumentation(5), recovery=recovery)
                self.assertNotEqual(result.returncode, 0)

    def test_unconfirmed_app_settings_stop_before_running_the_suite(self):
        root, result = self.run_runner(instrumentation(5), probe_output="INSTRUMENTATION_CODE: -1\n")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse((root / "suite-ran").exists())

    def test_records_settings_before_and_after_the_suite(self):
        root, result = self.run_runner(instrumentation(5))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue((root / ".ci-results/base-features/device-settings.json").exists())

    def test_run_stopped_during_suite_leaves_no_earlier_summary(self):
        root, exit_code = self.run_runner(instrumentation(5), earlier={"ui-status.txt": "exit_code=0\n"},
                                          kill_during_suite=True)
        self.assertEqual(exit_code, -9)
        self.assertFalse((root / ".ci-results/base-features/ui-status.txt").exists())

    def test_missing_device_id_leaves_no_earlier_summary(self):
        for serial in (None, ""):
            with self.subTest(serial=serial):
                root, result = self.run_runner(instrumentation(5), serial=serial,
                                               earlier={"ui-status.txt": "exit_code=0\n"})
                self.assertEqual(result.returncode, 2, result.stderr)
                self.assertFalse((root / ".ci-results/base-features/ui-status.txt").exists())
                self.assertFalse((root / "suite-ran").exists())
                self.assertFalse((root / "gradle-ran").exists())

    def test_refused_suite_leaves_no_earlier_summary(self):
        root, result = self.run_runner(instrumentation(2), classes={"FirstTest": 2},
                                       earlier={"ui-status.txt": "exit_code=0\n"})
        self.assertEqual(result.returncode, 2, result.stderr)
        self.assertFalse((root / ".ci-results/base-features/ui-status.txt").exists())

    def test_passes_when_footer_counts_every_declared_test(self):
        _, result = self.run_runner(instrumentation(5))
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_fails_when_fewer_or_more_tests_ran_than_declared(self):
        for tests in (4, 6, 50):
            with self.subTest(tests=tests):
                _, result = self.run_runner(instrumentation(tests))
                self.assertEqual(result.returncode, 1)
                self.assertIn("did not pass all 5 tests", result.stderr)

    def test_fails_on_failed_instrumentation_even_with_matching_count(self):
        for footer in ("FAILURES!!!\nTests run: 5,  Failures: 1", "INSTRUMENTATION_FAILED: x\nOK (5 tests)"):
            with self.subTest(footer=footer):
                _, result = self.run_runner(instrumentation(5, footer=footer))
                self.assertEqual(result.returncode, 1)
                self.assertIn("Base features failed", result.stderr)

    def test_fails_when_a_test_was_skipped(self):
        _, result = self.run_runner(instrumentation(5, status_codes=(1, 0, -4)))
        self.assertEqual(result.returncode, 1)
        self.assertIn("skipped", result.stderr)

    def test_listed_class_without_source_fails_before_building(self):
        root, result = self.run_runner(instrumentation(2), classes={"FirstTest": 2})
        self.assertEqual(result.returncode, 2)
        self.assertIn("SecondTest", result.stderr)
        self.assertFalse((root / "gradle-ran").exists())


if __name__ == "__main__":
    unittest.main()
