#!/usr/bin/env python3
"""Record and normalize the borrowed device before running Android UI tests."""
import argparse
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
import json
from pathlib import Path
import re
import subprocess
import time

SETTINGS = (
    ("system", "font_scale"),
    ("global", "window_animation_scale"),
    ("global", "transition_animation_scale"),
    ("global", "animator_duration_scale"),
)
# Keep these as found rather than normalizing them. Instrumentation's own disconnect can
# overwrite the saved angle after a JUnit rule has already restored it.
ROTATION_SETTINGS = ("accelerometer_rotation", "user_rotation")
# Display size and density overrides set with `wm`. Tests that turn the display into a tablet or a
# larger screen put them back when they end, but a run stopped inside one (a time limit, a killed
# process) leaves them on the emulator, and every later run starts on that screen.
DISPLAY_OVERRIDES = ("size", "density")
# Samsung's screen resolution setting keeps its density here, and `wm density` reports it as an
# override even when nobody set one: `wm density reset` returns to it, not to the physical density
# (a Galaxy S8+ at WQHD+ reports "Override density: 560" over a physical 420 straight after a reset).
# A density override equal to this value is the device's own default. Samsung's matching size
# setting is not used: on that phone it reads 720,1280 while `wm size` reports no override.
DEFAULT_DENSITY_SETTING = ("secure", "default_display_density_forced")
PROBE = "com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.DeviceSettingsProbe"
# Packages whose processes run the tests, Orchestrator first so it cannot start the next test. A run
# stopped by a time limit or a signal ends Gradle on the computer, but the instrumentation it started
# keeps running on the device and can write the rotation again after the exit handler restored it.
TEST_PACKAGES = ("androidx.test.orchestrator", "com.kimjisub.launchpad.dev.test",
                 "com.kimjisub.launchpad.dev", "com.kimjisub.design.test")
# Process ids still running these packages, or an `am instrument` that started one of them: that
# process holds the UiAutomation connection whose disconnect can freeze the rotation again. Every
# dot is written as [.] so that the device shell running this command does not match itself.
TEST_PROCESSES = ("^(com[.]kimjisub[.](launchpad[.]dev|design[.]test)|androidx[.]test[.]orchestrator)([.:].*)?$"
                  "|commands[.]am[.]Am instrument.*(com[.]kimjisub[.]|androidx[.]test[.]orchestrator)")


def now():
    return datetime.now(timezone.utc).isoformat()


def is_default(key, value, device_defaults=None):
    if key.startswith("display."):
        return value == "" or value == (device_defaults or {}).get(key)
    if value in ("", "null"):
        return True
    try:
        return Decimal(value) == 1
    except InvalidOperation:
        return False


class DeviceSettings:
    def __init__(self, adb, serial, directory):
        self.command = [adb, "-s", serial]
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True)
        self.path = self.directory / "device-settings.json"

    def adb(self, *args, timeout=30):
        return subprocess.run(self.command + list(args), check=True, text=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout).stdout.strip()

    def display_override(self, name):
        """The override `wm` reports for the display's size or density, or "" when it has none."""
        match = re.search(rf"^Override {name}: (\S+)$", self.adb("shell", "wm", name), re.MULTILINE)
        return match.group(1) if match else ""

    def snapshot(self):
        values = {f"{namespace}.{key}": self.adb("shell", "settings", "get", namespace, key)
                  for namespace, key in SETTINGS}
        values.update({f"display.{name}": self.display_override(name) for name in DISPLAY_OVERRIDES})
        snapshot = {"time": now(), "values": values}
        density = self.adb("shell", "settings", "get", *DEFAULT_DENSITY_SETTING)
        if density not in ("", "null"):
            snapshot["device_defaults"] = {"display.density": density}
        return snapshot

    def rotation_snapshot(self):
        return {key: self.adb("shell", "settings", "get", "system", key) for key in ROTATION_SETTINGS}

    def reset(self, full_key):
        namespace, key = full_key.split(".")
        if namespace == "display":
            self.adb("shell", "wm", key, "reset")
        else:
            self.adb("shell", "settings", "put", namespace, key, "1.0")

    def save(self, record):
        self.path.write_text(json.dumps(record, indent=2) + "\n")
        before = record.get("before", {}).get("values", {})
        after = record.get("after", {}).get("values", {})
        changes = "; ".join(f"{key}={before.get(key)!r}->{after.get(key)!r}"
                            for key in record.get("reset", [])) or "none"
        summary = (f"device_settings: status={record['status']} time={record['started_at']} "
                   f"reset={changes} verified_at={record.get('verified_at', 'pending')} "
                   f"rotation_restore={record.get('rotation_restore_status', 'pending')} "
                   f"test_apps={record.get('test_apps_stop', {}).get('status', 'pending')}")
        (self.directory / "device-settings-summary.txt").write_text(summary + "\n")

    def prepare(self):
        record = {"started_at": now(), "status": "preparing", "reset": []}
        self.save(record)  # Replace any summary from a previous run even if the device is unreachable.
        try:
            record["before"] = self.snapshot()
            record["rotation_before"] = self.rotation_snapshot()
            defaults = record["before"].get("device_defaults")
            record["reset"] = [key for key, value in record["before"]["values"].items()
                               if not is_default(key, value, defaults)]
            self.save(record)
            for full_key in record["reset"]:
                self.reset(full_key)
            deadline = time.monotonic() + 10
            while True:
                record["after"] = self.snapshot()
                self.save(record)
                defaults = record["after"].get("device_defaults")
                if all(is_default(key, value, defaults) for key, value in record["after"]["values"].items()):
                    break
                if time.monotonic() >= deadline:
                    raise RuntimeError("Device settings did not return to their defaults")
                time.sleep(0.2)
            record["status"] = "awaiting_app"
        except (subprocess.SubprocessError, RuntimeError) as error:
            record["status"] = "failed"
            record["error"] = str(error)
            raise
        finally:
            self.save(record)

    def verify(self):
        record = json.loads(self.path.read_text())
        try:
            output = self.adb("shell", "am", "instrument", "-w", "-r", PROBE, timeout=60)
            (self.directory / "device-settings-app.txt").write_text(output + "\n")
            # am instrument may report failure with exit code zero. Require our app-side verdict.
            if "DEVICE_SETTINGS_READY\n" not in output + "\n" or "INSTRUMENTATION_CODE: -1" not in output:
                raise RuntimeError("The app did not confirm the default device settings")
            record["status"] = "ready"
            record["verified_at"] = now()
        except (subprocess.SubprocessError, RuntimeError) as error:
            record["status"] = "failed"
            record["error"] = str(error)
            raise
        finally:
            self.save(record)

    def running_tests(self):
        """Ids of the test processes still running on the device; empty once all have ended."""
        return self.adb("shell", f"pgrep -f '{TEST_PROCESSES}'; true").split()

    def stop(self):
        """Force-stop the test packages and wait until no test process is left on the device."""
        record = json.loads(self.path.read_text())
        stop = record["test_apps_stop"] = {"started_at": now(), "status": "stopping", "errors": []}
        try:
            # Try every package even when one fails: any one left running can still write.
            for package in TEST_PACKAGES:
                try:
                    self.adb("shell", "am", "force-stop", package)
                except subprocess.SubprocessError as error:
                    stop["errors"].append(str(error))
            deadline = time.monotonic() + 10
            while True:
                stop["remaining"] = self.running_tests()
                if not stop["remaining"]:
                    break
                if time.monotonic() >= deadline:
                    raise RuntimeError(f"Test processes still running after force-stop: {stop['remaining']}")
                time.sleep(0.2)
            if stop["errors"]:
                raise RuntimeError(f"Could not force-stop every test package: {stop['errors']}")
            stop["status"] = "stopped"
        except (subprocess.SubprocessError, RuntimeError) as error:
            stop["status"] = "failed"
            stop["error"] = str(error)
            raise
        finally:
            stop["finished_at"] = now()
            self.save(record)

    def finish(self):
        record = json.loads(self.path.read_text())
        errors = []
        original = record.get("rotation_before")
        if original is None:
            # Preparation stopped before it read the rotation, so there is nothing to put back.
            record["rotation_restore_status"] = "not_saved"
        else:
            observed = {}
            try:
                observed = self.rotation_snapshot()
                record["rotation_before_restore"] = observed
            except subprocess.SubprocessError as error:
                errors.append(error)
            # Attempt both restores even when one fails or the initial read was unavailable.
            for key, value in original.items():
                if observed.get(key) == value:
                    continue
                try:
                    if value == "null":
                        self.adb("shell", "settings", "delete", "system", key)
                    else:
                        self.adb("shell", "settings", "put", "system", key, value)
                except subprocess.SubprocessError as error:
                    errors.append(error)
            try:
                restored = self.rotation_snapshot()
                record["rotation_after_restore"] = restored
                if restored != original:
                    raise RuntimeError(f"Rotation settings were not restored: {original} -> {restored}")
            except (subprocess.SubprocessError, RuntimeError) as error:
                errors.append(error)
            record["rotation_restore_status"] = "failed" if errors else "restored"
            if errors:
                record["rotation_restore_errors"] = [str(error) for error in errors]
        try:
            record["final"] = self.snapshot()
        except subprocess.SubprocessError as error:
            record["final_error"] = str(error)
            errors.append(error)
        finally:
            self.save(record)
        if errors:
            raise errors[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("prepare", "verify", "stop", "finish"))
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--results", required=True)
    args = parser.parse_args()
    settings = DeviceSettings(args.adb, args.serial, args.results)
    try:
        getattr(settings, args.phase)()
    except (subprocess.SubprocessError, RuntimeError) as error:
        parser.exit(1, f"Device settings {args.phase} failed: {error}\n")


if __name__ == "__main__":
    main()
