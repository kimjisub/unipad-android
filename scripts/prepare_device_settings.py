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
# Recorded before the run and written back after it: instrumentation's own disconnect can overwrite
# the saved angle after a JUnit rule has already restored it. Auto-rotate, or a lock to the natural
# rotation, is kept as found. A lock to any other rotation is moved to the natural one for the run:
# below Android 13 a size or density change re-locks it there, so the display tests refuse to start
# from it, and a phone held in reverse landscape kept the landscape checks from turning the display
# (a Galaxy Note10 on Android 12 left at user_rotation 3 failed 12 of them).
ROTATION_SETTINGS = ("accelerometer_rotation", "user_rotation")
NATURAL_ROTATION = "0"
OTHER_ROTATIONS = ("1", "2", "3")
# Display size and density overrides set with `wm`. Tests that turn the display into a tablet or a
# larger screen put them back when they end, but a run stopped inside one (a time limit, a killed
# process) leaves them on the emulator, and every later run starts on that screen.
DISPLAY_OVERRIDES = ("size", "density")
# Samsung's screen resolution setting. Its presence marks a phone with that setting, but it cannot say
# which resolution the phone is set to: Samsung copies every `wm size` and `wm density` into it and keeps
# the copy after a reset (after a test's `wm density 266` it reads 266, after `wm size 1600x2560` the size
# reads 1600,2560).
DEFAULT_DENSITY_SETTING = ("secure", "default_display_density_forced")
DEFAULT_SIZE_SETTING = ("secure", "default_display_size_forced")
# What the phone itself records, which `wm` never writes. Choosing a resolution in the display settings
# writes its density to persist.sys.display_density (a Galaxy S8+: 560 at WQHD+, 420 at FHD+), and
# ro.sf.init.lcd_density is the whole panel's (560). A lower resolution is the whole panel scaled by
# their ratio (1440x2960 * 420 / 560 = 1080x2220), shown in `wm size` as an override. `wm density`
# reports the chosen density as an override unless it is the physical one (420 on that phone, so FHD+
# shows none). `wm density reset` returns to the whole panel's density, not the chosen one, and `wm
# size reset` to the whole panel, so a setting a test left goes back with `wm size <that resolution>`
# and `wm density <the chosen density>`.
CHOSEN_DENSITY_PROPERTY = "persist.sys.display_density"
PANEL_DENSITY_PROPERTY = "ro.sf.init.lcd_density"
# The navigation mode the display tests switch (`DisplayOverlays`): the framework navigation overlay
# and, on Samsung's Android 12, its own gesture preference, which One UI reads to choose the mode. The
# tests put back what they found, but a run stopped inside one leaves the phone in the test's mode, and
# the preference alone without the matching overlay gives a bar of the wrong size. Both are recorded
# before the run and written back after it, the preference first as the tests do.
SAMSUNG_GESTURES = ("global", "navigation_bar_gesture_while_hidden")
NAVIGATION_OVERLAY = "com.android.internal.systemui.navbar."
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


def resolution_defaults(snapshot):
    """The size and density Samsung's resolution setting gives, from the densities the phone records,
    or the reason they cannot be told."""
    try:
        chosen, panel = int(snapshot["chosen_density"]), int(snapshot["panel_density"])
        width, height = (int(part) for part in snapshot["physical_size"].split("x"))
    except ValueError:
        return None, (f"Samsung's screen resolution setting is on, but {CHOSEN_DENSITY_PROPERTY} "
                      f"{snapshot['chosen_density']!r}, {PANEL_DENSITY_PROPERTY} {snapshot['panel_density']!r} "
                      f"and the physical size {snapshot['physical_size']!r} do not say which resolution it chose")
    if chosen == panel:
        return {"display.density": str(chosen)}, None
    if chosen > panel or (width * chosen) % panel or (height * chosen) % panel:
        return None, (f"{CHOSEN_DENSITY_PROPERTY} {chosen} is not a resolution of the {width}x{height} panel "
                      f"at density {panel}")
    return {"display.density": str(chosen), "display.size": f"{width * chosen // panel}x{height * chosen // panel}"}, None


def is_default(key, value, snapshot=None):
    defaults = (snapshot or {}).get("device_defaults", {})
    if key in defaults:
        # Samsung's resolution setting: the display runs at its density even when `wm density` reports
        # no override, as that density is the physical one; and its size, which is no override only for
        # the whole panel.
        if key == "display.density":
            value = value or snapshot.get("physical_density", "")
        return value == defaults[key]
    if key.startswith("display."):
        return value == ""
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

    def display(self, name):
        """What `wm` reports for the display's size or density: {"physical": …, "override": …},
        an empty string for either it does not report."""
        output = self.adb("shell", "wm", name)
        return {kind: match.group(1) if match else ""
                for kind, match in ((kind, re.search(rf"^{kind.capitalize()} {name}: (\S+)$", output, re.MULTILINE))
                                    for kind in ("physical", "override"))}

    def snapshot(self):
        values = {f"{namespace}.{key}": self.adb("shell", "settings", "get", namespace, key)
                  for namespace, key in SETTINGS}
        display = {name: self.display(name) for name in DISPLAY_OVERRIDES}
        values.update({f"display.{name}": display[name]["override"] for name in DISPLAY_OVERRIDES})
        snapshot = {"time": now(), "values": values}
        density = self.adb("shell", "settings", "get", *DEFAULT_DENSITY_SETTING)
        if density in ("", "null"):
            return snapshot
        snapshot["samsung_density_setting"] = density
        snapshot["samsung_size_setting"] = self.adb("shell", "settings", "get", *DEFAULT_SIZE_SETTING)
        snapshot["chosen_density"] = self.adb("shell", "getprop", CHOSEN_DENSITY_PROPERTY)
        snapshot["panel_density"] = self.adb("shell", "getprop", PANEL_DENSITY_PROPERTY)
        snapshot["physical_size"] = display["size"]["physical"]
        snapshot["physical_density"] = display["density"]["physical"]
        defaults, problem = resolution_defaults(snapshot)
        if problem:
            snapshot["resolution_error"] = problem
        else:
            snapshot["device_defaults"] = defaults
        return snapshot

    def rotation_snapshot(self):
        return {key: self.adb("shell", "settings", "get", "system", key) for key in ROTATION_SETTINGS}

    def navigation_snapshot(self):
        """Samsung's gesture preference (`null` where the phone has none) and the enabled navigation
        overlay (None where none is enabled, or below Android 8, which has no `cmd overlay`)."""
        overlays = self.adb("shell", "cmd", "overlay", "list", ";", "true").splitlines()
        enabled = (line.strip()[3:].strip() for line in overlays if line.strip().startswith("[x]"))
        return {"samsung_gestures": self.adb("shell", "settings", "get", *SAMSUNG_GESTURES),
                "overlay": next((name for name in enabled if name.startswith(NAVIGATION_OVERLAY)), None)}

    def restore_settings(self, prepared):
        """Write the font and animation settings back to what preparation left where they differ: a run
        stopped inside a test leaves its font size (the largest, 2.0) and Gradle's animations off (0).
        What was found, for the record."""
        found = {f"{namespace}.{key}": self.adb("shell", "settings", "get", namespace, key)
                 for namespace, key in SETTINGS}
        changed = {key: value for key, value in found.items() if value != prepared[key]}
        for full_key in changed:
            namespace, key = full_key.split(".")
            if prepared[full_key] == "null":
                self.adb("shell", "settings", "delete", namespace, key)
            else:
                self.adb("shell", "settings", "put", namespace, key, prepared[full_key])
        restored = {f"{namespace}.{key}": self.adb("shell", "settings", "get", namespace, key)
                    for namespace, key in SETTINGS}
        if restored != {key: prepared[key] for key in restored}:
            raise RuntimeError(f"Font and animation settings were not restored: {prepared} -> {restored}")
        return {"status": "restored" if changed else "unchanged", "found": changed}

    def restore_navigation(self, original):
        """Write the recorded navigation mode back where it differs; what was found, for the record."""
        found = self.navigation_snapshot()
        gestures = original["samsung_gestures"]
        if found["samsung_gestures"] != gestures:
            if gestures == "null":
                self.adb("shell", "settings", "delete", *SAMSUNG_GESTURES)
            else:
                self.adb("shell", "settings", "put", *SAMSUNG_GESTURES, gestures)
        overlay = original["overlay"]
        if found["overlay"] != overlay:
            if overlay is None:
                self.adb("shell", "cmd", "overlay", "disable", found["overlay"])
            else:
                self.adb("shell", "cmd", "overlay", "enable-exclusive", "--category", overlay)
        restored = self.navigation_snapshot()
        if restored != original:
            raise RuntimeError(f"Navigation settings were not restored: {original} -> {restored}")
        return {"status": "unchanged" if found == original else "restored", "found": found}

    def unlock_rotation(self, record):
        """Move a lock to a rotation other than the natural one to the natural rotation, recording it
        in `rotation_prepared`; `finish` writes the recorded lock back."""
        found = record["rotation_before"]
        if found["accelerometer_rotation"] == "1" or found["user_rotation"] not in OTHER_ROTATIONS:
            return
        self.save(record)
        self.adb("shell", "settings", "put", "system", "user_rotation", NATURAL_ROTATION)
        prepared = self.rotation_snapshot()
        record["rotation_prepared"] = prepared
        if prepared["user_rotation"] != NATURAL_ROTATION:
            raise RuntimeError(f"Display rotation stayed locked to {prepared['user_rotation']} after locking it "
                               f"to {NATURAL_ROTATION}")

    def reset(self, full_key, device_defaults=None):
        namespace, key = full_key.split(".")
        if full_key in (device_defaults or {}):
            # Samsung's resolution setting: write its own size and density back, as either reset returns
            # to the whole panel instead. Writing the physical density leaves no override, as the
            # setting does.
            self.adb("shell", "wm", key, device_defaults[full_key])
        elif namespace == "display":
            self.adb("shell", "wm", key, "reset")
        else:
            self.adb("shell", "settings", "put", namespace, key, "1.0")

    def save(self, record):
        self.path.write_text(json.dumps(record, indent=2) + "\n")
        before = record.get("before", {}).get("values", {})
        after = record.get("after", {}).get("values", {})
        changes = "; ".join(f"{key}={before.get(key)!r}->{after.get(key)!r}"
                            for key in record.get("reset", [])) or "none"
        display_restore = record.get("display_restore", {}).get("status")
        summary = (f"device_settings: status={record['status']} time={record['started_at']} "
                   f"reset={changes} verified_at={record.get('verified_at', 'pending')} "
                   + (f"rotation_prepared={record['rotation_prepared']['user_rotation']} "
                      if "rotation_prepared" in record else "")
                   + f"settings_restore={record.get('settings_restore', {}).get('status', 'pending')} "
                   + f"navigation_restore={record.get('navigation_restore', {}).get('status', 'pending')} "
                   + f"rotation_restore={record.get('rotation_restore_status', 'pending')} "
                   + (f"display_restore={display_restore} " if display_restore else "")
                   + f"test_apps={record.get('test_apps_stop', {}).get('status', 'pending')}")
        (self.directory / "device-settings-summary.txt").write_text(summary + "\n")

    def prepare(self):
        record = {"started_at": now(), "status": "preparing", "reset": []}
        self.save(record)  # Replace any summary from a previous run even if the device is unreachable.
        try:
            record["before"] = self.snapshot()
            record["rotation_before"] = self.rotation_snapshot()
            record["navigation_before"] = self.navigation_snapshot()
            before = record["before"]
            if "resolution_error" in before:
                raise RuntimeError(f"{before['resolution_error']}: the display size and density cannot be "
                                   "put back. Choose the screen resolution again in the phone's display settings")
            self.unlock_rotation(record)
            record["reset"] = [key for key, value in before["values"].items() if not is_default(key, value, before)]
            self.save(record)
            for full_key in record["reset"]:
                self.reset(full_key, before.get("device_defaults"))
            deadline = time.monotonic() + 10
            while True:
                record["after"] = self.snapshot()
                self.save(record)
                if all(is_default(key, value, record["after"]) for key, value in record["after"]["values"].items()):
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

    def restore_display(self, before):
        """Write the display size and density Samsung's resolution setting gives back where they differ;
        what was found and changed, for the record."""
        keys = ("display.size", "display.density")
        defaults = before["device_defaults"]
        found = self.snapshot()["values"]
        changed = {key: found[key] for key in keys if not is_default(key, found[key], before)}
        for key in changed:
            self.reset(key, defaults)
        deadline = time.monotonic() + 10
        while True:
            values = self.snapshot()["values"]
            if all(is_default(key, values[key], before) for key in keys):
                return {"status": "restored" if changed else "unchanged", "found": changed,
                        "values": {key: values[key] for key in keys}}
            if time.monotonic() >= deadline:
                raise RuntimeError(f"Display did not return to the {defaults.get('display.size', 'whole panel')} "
                                   f"resolution at density {defaults['display.density']}: "
                                   f"{ {key: values[key] for key in keys} }")
            time.sleep(0.2)

    def finish(self):
        record = json.loads(self.path.read_text())
        errors = []
        before = record.get("before", {})
        if "device_defaults" in before:
            # Tests end with `wm size reset` or `wm density reset`, which go to the whole panel rather
            # than the resolution the phone is set to. Put that resolution back first: Android 10 writes
            # a requested rotation again after `wm size`, and the rotation restore below follows it.
            try:
                record["display_restore"] = self.restore_display(before)
            except (subprocess.SubprocessError, RuntimeError) as error:
                record["display_restore"] = {"status": "failed", "error": str(error)}
                errors.append(error)
        prepared = record.get("after")
        if prepared is None:
            # Preparation stopped before it had the settings at their defaults.
            record["settings_restore"] = {"status": "not_saved"}
        else:
            try:
                record["settings_restore"] = self.restore_settings(prepared["values"])
            except (subprocess.SubprocessError, RuntimeError) as error:
                record["settings_restore"] = {"status": "failed", "error": str(error)}
                errors.append(error)
        # Before the rotation: a navigation overlay change relaunches the home screen, and the rotation
        # restore below reads its result back last.
        navigation = record.get("navigation_before")
        if navigation is None:
            record["navigation_restore"] = {"status": "not_saved"}
        else:
            try:
                record["navigation_restore"] = self.restore_navigation(navigation)
            except (subprocess.SubprocessError, RuntimeError) as error:
                record["navigation_restore"] = {"status": "failed", "error": str(error)}
                errors.append(error)
        original = record.get("rotation_before")
        if original is None:
            # Preparation stopped before it read the rotation, so there is nothing to put back.
            record["rotation_restore_status"] = "not_saved"
        else:
            rotation_errors = []
            observed = {}
            try:
                observed = self.rotation_snapshot()
                record["rotation_before_restore"] = observed
            except subprocess.SubprocessError as error:
                rotation_errors.append(error)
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
                    rotation_errors.append(error)
            try:
                restored = self.rotation_snapshot()
                record["rotation_after_restore"] = restored
                if restored != original:
                    raise RuntimeError(f"Rotation settings were not restored: {original} -> {restored}")
            except (subprocess.SubprocessError, RuntimeError) as error:
                rotation_errors.append(error)
            record["rotation_restore_status"] = "failed" if rotation_errors else "restored"
            if rotation_errors:
                record["rotation_restore_errors"] = [str(error) for error in rotation_errors]
            errors.extend(rotation_errors)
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
