"""Exercise contaminated devices, failed resets, and app-side acknowledgement."""
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location("prepare_device_settings", Path(__file__).resolve().parents[1] / "prepare_device_settings.py")
settings = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(settings)


class DeviceSettingsTest(unittest.TestCase):
    def device(self, values=None, overrides=None, samsung_density=None, physical_size="1080x2400",
               panel_density="560", samsung_settings=None):
        """A borrowed device. `samsung_density` turns on Samsung's screen resolution setting at that
        density, as a Galaxy S8+ (Android 9) reports it: the resolution chosen in the display settings
        writes its density to persist.sys.display_density, and ro.sf.init.lcd_density is the whole
        panel's; `wm density` reports the chosen density as an override unless it is the physical 420."""
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        device = settings.DeviceSettings("adb", "borrowed-device", directory.name)
        values = dict(values or {f"{ns}.{key}": "1.0" for ns, key in settings.SETTINGS})
        values.setdefault("system.accelerometer_rotation", "0")
        values.setdefault("system.user_rotation", "0")
        values.update({f"display.{name}": "" for name in settings.DISPLAY_OVERRIDES})
        values.update({f"display.{name}": value for name, value in (overrides or {}).items()})
        physical = {"size": physical_size, "density": "420"}
        properties = {}
        if samsung_density:
            properties = {"persist.sys.display_density": samsung_density,
                          "ro.sf.init.lcd_density": panel_density}
            values["secure.default_display_density_forced"] = samsung_density
            if "density" not in (overrides or {}) and samsung_density != physical["density"]:
                values["display.density"] = samsung_density
            # The secure settings hold whatever `wm` last wrote, as on the phone.
            values.update(samsung_settings or {})
        # The navigation overlays installed, each enabled or not, as `cmd overlay list` prints them.
        self.overlays = {settings.NAVIGATION_OVERLAY + mode: mode == "threebutton"
                         for mode in ("threebutton", "twobutton", "gestural")}
        calls = []
        # Process ids the device reports for each look at the test processes; then none are left.
        self.running = []

        def adb(*args, **kwargs):
            calls.append(args)
            if args[:2] == ("shell", "wm"):
                name = args[2]
                if args[3:] == ("reset",):
                    # A reset goes to the whole panel whatever resolution the phone is set to: no size
                    # override, and on a Samsung phone the panel's density (560 over a physical 420).
                    values[f"display.{name}"] = panel_density if name == "density" and samsung_density else ""
                    return ""
                if args[3:]:
                    # Like Android, a value equal to the physical one is reported as no override.
                    values[f"display.{name}"] = "" if args[3] == physical[name] else args[3]
                    if samsung_density:
                        # Samsung copies every value written with `wm` into its resolution setting,
                        # and a reset leaves the copy as it is (a Galaxy S8+).
                        values[f"secure.default_display_{name}_forced"] = args[3].replace("x", ",")
                    return ""
                override = values[f"display.{name}"]
                return f"Physical {name}: {physical[name]}" + (f"\nOverride {name}: {override}" if override else "")
            if args[:2] == ("shell", "getprop"):
                return properties.get(args[2], "")
            if args[:3] == ("shell", "cmd", "overlay"):
                if args[3] == "list":
                    return "android\n" + "\n".join(f"{'[x]' if on else '[ ]'} {name}"
                                                    for name, on in self.overlays.items())
                if args[3] == "enable-exclusive":
                    for name in self.overlays:
                        self.overlays[name] = name == args[5]
                elif args[3] == "disable":
                    self.overlays[args[4]] = False
                return ""
            if args[:3] == ("shell", "am", "force-stop"):
                return ""
            if args[0] == "shell" and args[1].startswith("pgrep -f "):
                return self.running.pop(0) if self.running else ""
            if args[:2] == ("shell", "settings"):
                key = ".".join(args[3:5])
                if args[2] == "get":
                    return values.get(key, "null")
                if args[2] == "delete":
                    values.pop(key, None)
                else:
                    values[key] = args[5]
                return ""
            return "INSTRUMENTATION_RESULT: stream=fontScale=1.0\nDEVICE_SETTINGS_READY\n\nINSTRUMENTATION_CODE: -1"

        device.adb = adb
        return device, values, calls

    def test_resets_all_four_contaminated_settings_and_records_final_values(self):
        original = {f"{ns}.{key}": "2.0" if ns == "system" else "10" for ns, key in settings.SETTINGS}
        device, values, calls = self.device(original)
        device.prepare()
        device.verify()
        values["global.animator_duration_scale"] = "10"
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["before"]["values"], original | {"display.size": "", "display.density": ""})
        self.assertEqual(set(record["reset"]), set(original))
        self.assertTrue(all(record["after"]["values"][key] == "1.0" for key in original))
        # A setting changed during the run is put back to what preparation left.
        self.assertEqual(record["settings_restore"], {"status": "restored", "found": {"global.animator_duration_scale": "10"}})
        self.assertEqual(record["final"]["values"]["global.animator_duration_scale"], "1.0")
        self.assertEqual(record["status"], "ready")
        self.assertIn("verified_at", record)
        self.assertEqual(len([args for args in calls if args[2] == "put"]), 5)
        summary = (device.directory / "device-settings-summary.txt").read_text()
        self.assertIn("system.font_scale='2.0'->'1.0'", summary)
        self.assertEqual(len(summary.splitlines()), 1)

    def test_display_overrides_left_by_a_stopped_test_are_reset_and_recorded(self):
        device, values, calls = self.device(overrides={"size": "1600x2560", "density": "240"})
        device.prepare()
        device.verify()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["before"]["values"]["display.density"], "240")
        self.assertEqual(record["before"]["values"]["display.size"], "1600x2560")
        self.assertEqual(set(record["reset"]), {"display.size", "display.density"})
        self.assertIn(("shell", "wm", "density", "reset"), calls)
        self.assertIn(("shell", "wm", "size", "reset"), calls)
        self.assertFalse(any(args[2] == "put" for args in calls))
        self.assertEqual(record["after"]["values"]["display.density"], "")
        self.assertEqual(record["final"]["values"]["display.size"], "")
        self.assertEqual(record["status"], "ready")
        summary = (device.directory / "device-settings-summary.txt").read_text()
        self.assertIn("display.density='240'->''", summary)

    def test_a_display_without_overrides_is_left_alone(self):
        device, _, calls = self.device()
        device.prepare()
        self.assertFalse(any(args[2:] and args[-1] == "reset" for args in calls))
        record = json.loads(device.path.read_text())
        self.assertEqual(record["reset"], [])
        self.assertEqual(record["before"]["values"]["display.density"], "")

    @staticmethod
    def display_writes(calls):
        return [args for args in calls if args[:2] == ("shell", "wm") and args[3:]]

    def run_display_test(self, device):
        """What PlayActivityTest and LargeTextLayoutTest do to the display: tablet and phone sizes, then
        `wm size reset`; a large text density, then `wm density reset` where they found no override."""
        for size in ("1080x1920", "1600x2560", "reset"):
            device.adb("shell", "wm", "size", size)
        for density in ("266", "reset"):
            device.adb("shell", "wm", "density", density)

    def test_samsung_resolution_density_is_the_default_and_is_not_reset(self):
        device, _, calls = self.device(samsung_density="560")
        device.prepare()
        device.verify()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["before"]["values"]["display.density"], "560")
        self.assertEqual(record["before"]["device_defaults"], {"display.density": "560"})
        self.assertEqual(record["reset"], [])
        self.assertEqual(self.display_writes(calls), [])
        self.assertEqual(record["display_restore"]["status"], "unchanged")
        self.assertEqual(record["status"], "ready")
        self.assertIn(" reset=none ", (device.directory / "device-settings-summary.txt").read_text())

    def test_samsung_density_left_by_a_stopped_test_returns_to_the_chosen_resolution(self):
        # Samsung copied the test's 240 into its setting, which therefore cannot say the phone's density.
        device, values, calls = self.device(overrides={"density": "240"}, samsung_density="560",
                                            samsung_settings={"secure.default_display_density_forced": "240"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["reset"], ["display.density"])
        self.assertEqual(self.display_writes(calls), [("shell", "wm", "density", "560")])
        self.assertEqual(record["after"]["values"]["display.density"], "560")
        self.assertEqual(record["status"], "awaiting_app")
        self.assertIn("display.density='240'->'560'",
                      (device.directory / "device-settings-summary.txt").read_text())

    def test_samsung_size_setting_does_not_excuse_a_size_override(self):
        device, _, calls = self.device(overrides={"size": "720x1280"}, samsung_density="560",
                                       samsung_settings={"secure.default_display_size_forced": "720,1280"})
        device.prepare()
        self.assertEqual(json.loads(device.path.read_text())["reset"], ["display.size"])
        self.assertEqual(self.display_writes(calls), [("shell", "wm", "size", "reset")])

    def lower_resolution(self, overrides=None, samsung_settings=None):
        """A Galaxy S8+ set to FHD+ in its display settings, as the phone reports it: persist 420 on a
        1440x2960 panel whose own density is 560, a size override of 1080x2220 and no density override,
        as 420 is the physical density; Samsung's setting reads 1080,2220 and 420 until `wm` writes it."""
        return self.device(overrides={"size": "1080x2220"} | (overrides or {}), samsung_density="420",
                           physical_size="1440x2960",
                           samsung_settings={"secure.default_display_size_forced": "1080,2220"} | (samsung_settings or {}))

    def test_samsung_lower_resolution_keeps_its_size_and_density(self):
        device, values, calls = self.lower_resolution()
        device.prepare()
        device.verify()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["before"]["values"]["display.size"], "1080x2220")
        self.assertEqual(record["before"]["values"]["display.density"], "")
        self.assertEqual(record["before"]["device_defaults"], {"display.density": "420", "display.size": "1080x2220"})
        self.assertEqual(record["reset"], [])
        self.assertEqual(self.display_writes(calls), [])
        self.assertEqual(values["display.size"], "1080x2220")
        self.assertEqual(record["final"]["values"]["display.size"], "1080x2220")
        self.assertEqual(record["status"], "ready")

    def test_samsung_hd_plus_runs_at_its_own_density(self):
        # HD+ on the same phone: 720x1480 at 280, which `wm density` reports as an override. Without
        # it the display runs at the physical 420, which HD+ never uses.
        for density, writes in (("280", []), ("", [("shell", "wm", "density", "280")])):
            with self.subTest(density=density):
                device, values, calls = self.device(overrides={"size": "720x1480", "density": density},
                                                    samsung_density="280", physical_size="1440x2960")
                device.prepare()
                record = json.loads(device.path.read_text())
                self.assertEqual(record["before"]["device_defaults"],
                                 {"display.density": "280", "display.size": "720x1480"})
                self.assertEqual(self.display_writes(calls), writes)
                self.assertEqual(record["after"]["values"]["display.density"], "280")
                self.assertEqual(record["status"], "awaiting_app")

    def test_the_whole_panel_at_a_lower_resolution_density_returns_to_that_resolution(self):
        # A size reset alone left the S8+ at 1440x2960 with FHD+'s density 420; the next preparation
        # must not take that screen as the phone's own.
        device, values, calls = self.lower_resolution(overrides={"size": ""})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["reset"], ["display.size"])
        self.assertEqual(self.display_writes(calls), [("shell", "wm", "size", "1080x2220")])
        self.assertEqual(values["display.size"], "1080x2220")
        self.assertEqual(record["after"]["values"]["display.size"], "1080x2220")
        self.assertEqual(record["status"], "awaiting_app")
        self.assertIn("display.size=''->'1080x2220'",
                      (device.directory / "device-settings-summary.txt").read_text())

    def test_a_density_left_by_a_stopped_test_at_lower_resolution_keeps_the_resolution_size(self):
        device, values, calls = self.lower_resolution(
            overrides={"density": "320"}, samsung_settings={"secure.default_display_density_forced": "320"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["reset"], ["display.density"])
        self.assertEqual(self.display_writes(calls), [("shell", "wm", "density", "420")])
        self.assertEqual(values["display.size"], "1080x2220")
        self.assertEqual(record["after"]["values"], record["before"]["values"] | {"display.density": ""})
        self.assertEqual(record["status"], "awaiting_app")

    def test_a_size_left_by_a_stopped_test_at_lower_resolution_returns_to_that_resolution(self):
        device, values, calls = self.lower_resolution(
            overrides={"size": "1600x2560"}, samsung_settings={"secure.default_display_size_forced": "1600,2560"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["reset"], ["display.size"])
        self.assertEqual(self.display_writes(calls), [("shell", "wm", "size", "1080x2220")])
        self.assertEqual(record["after"]["values"]["display.size"], "1080x2220")
        self.assertEqual(record["after"]["values"]["display.density"], "")
        self.assertEqual(record["status"], "awaiting_app")

    def test_a_run_killed_at_lower_resolution_returns_to_that_resolution(self):
        # The S8+ at FHD+ after a run killed without its exit handler, read on the phone: the tests'
        # size and density resets left the whole panel at density 560, and Samsung's setting kept the
        # copies of their 1600x2560 and 266. Taking the setting's 266 as the phone's density put the
        # display at 1440x2960 and 266, and preparation passed.
        device, values, calls = self.lower_resolution(
            overrides={"size": "", "density": "560"},
            samsung_settings={"secure.default_display_size_forced": "1600,2560",
                              "secure.default_display_density_forced": "266"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(set(record["reset"]), {"display.size", "display.density"})
        self.assertEqual(set(self.display_writes(calls)),
                         {("shell", "wm", "size", "1080x2220"), ("shell", "wm", "density", "420")})
        self.assertEqual((values["display.size"], values["display.density"]), ("1080x2220", ""))
        self.assertEqual(record["status"], "awaiting_app")

    def test_a_run_killed_at_full_resolution_returns_to_the_panel_density(self):
        device, values, calls = self.device(
            overrides={"size": "1600x2560", "density": "266"}, samsung_density="560", physical_size="1440x2960",
            samsung_settings={"secure.default_display_size_forced": "1600,2560",
                              "secure.default_display_density_forced": "266"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(set(self.display_writes(calls)),
                         {("shell", "wm", "size", "reset"), ("shell", "wm", "density", "560")})
        self.assertEqual((values["display.size"], values["display.density"]), ("", "560"))
        self.assertEqual(record["status"], "awaiting_app")

    def test_a_lower_resolution_size_that_does_not_stay_stops_preparation(self):
        device, values, _ = self.lower_resolution(overrides={"size": "1600x2560"})
        adb = device.adb

        def ignore_size(*args, **kwargs):
            result = adb(*args, **kwargs)
            if args[:3] == ("shell", "wm", "size") and args[3:]:
                values["display.size"] = ""
            return result

        device.adb = ignore_size
        with patch.object(settings.time, "monotonic", side_effect=[0, 11]):
            with self.assertRaisesRegex(RuntimeError, "did not return to their defaults"):
                device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["status"], "failed")
        self.assertEqual(record["after"]["values"]["display.size"], "")

    def test_a_resolution_the_phone_does_not_record_stops_before_any_change(self):
        for chosen, panel in (("", "560"), ("420", ""), ("421", "560"), ("600", "560")):
            with self.subTest(chosen=chosen, panel=panel):
                device, values, calls = self.lower_resolution()
                adb = device.adb
                properties = {"persist.sys.display_density": chosen, "ro.sf.init.lcd_density": panel}
                device.adb = lambda *args, **kwargs: (properties[args[2]] if args[:2] == ("shell", "getprop")
                                                      else adb(*args, **kwargs))
                with self.assertRaisesRegex(RuntimeError, "cannot be put back"):
                    device.prepare()
                device.finish()
                self.assertEqual(self.display_writes(calls), [])
                self.assertEqual(values["display.size"], "1080x2220")
                record = json.loads(device.path.read_text())
                self.assertEqual(record["status"], "failed")
                self.assertNotIn("display_restore", record)

    def test_finish_puts_back_the_lower_resolution_a_test_reset(self):
        device, values, calls = self.lower_resolution()
        device.prepare()
        device.verify()
        self.run_display_test(device)
        self.assertEqual((values["display.size"], values["display.density"]), ("", "560"))
        self.assertEqual(values["secure.default_display_size_forced"], "1600,2560")
        calls.clear()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(set(self.display_writes(calls)),
                         {("shell", "wm", "size", "1080x2220"), ("shell", "wm", "density", "420")})
        self.assertEqual(record["display_restore"]["status"], "restored")
        self.assertEqual(record["display_restore"]["found"], {"display.size": "", "display.density": "560"})
        self.assertEqual(record["final"]["values"]["display.size"], "1080x2220")
        self.assertEqual(record["final"]["values"]["display.density"], "")
        self.assertEqual(record["rotation_restore_status"], "restored")
        self.assertIn(" display_restore=restored test_apps=",
                      (device.directory / "device-settings-summary.txt").read_text())

    def test_finish_puts_the_display_back_before_the_rotation(self):
        device, values, calls = self.lower_resolution()
        device.prepare()
        self.run_display_test(device)
        values["system.user_rotation"] = "1"
        calls.clear()
        device.finish()
        writes = [i for i, args in enumerate(calls) if args[:2] == ("shell", "wm") and args[3:]]
        rotation = calls.index(("shell", "settings", "put", "system", "user_rotation", "0"))
        self.assertLess(max(writes), rotation)

    def test_finish_leaves_an_untouched_lower_resolution_alone(self):
        device, _, calls = self.lower_resolution()
        device.prepare()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(self.display_writes(calls), [])
        self.assertEqual(record["display_restore"]["status"], "unchanged")

    def test_finish_reports_a_lower_resolution_it_could_not_put_back(self):
        device, values, _ = self.lower_resolution()
        device.prepare()
        self.run_display_test(device)
        adb = device.adb

        def ignore_size(*args, **kwargs):
            result = adb(*args, **kwargs)
            if args[:3] == ("shell", "wm", "size") and args[3:]:
                values["display.size"] = ""
            return result

        device.adb = ignore_size
        with patch.object(settings.time, "monotonic", side_effect=[0, 11]):
            with self.assertRaisesRegex(RuntimeError, "did not return to the 1080x2220 resolution at density 420"):
                device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["display_restore"]["status"], "failed")
        self.assertEqual(record["rotation_restore_status"], "restored")
        self.assertEqual(record["final"]["values"]["display.size"], "")

    def test_finish_puts_back_the_panel_density_of_a_phone_at_full_resolution(self):
        device, values, calls = self.device(samsung_density="560", physical_size="1440x2960")
        device.prepare()
        device.adb("shell", "wm", "density", "266")
        calls.clear()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(self.display_writes(calls), [("shell", "wm", "density", "560")])
        self.assertEqual(record["display_restore"]["status"], "restored")
        self.assertEqual((values["display.size"], values["display.density"]), ("", "560"))

    def test_samsung_full_resolution_leaves_the_size_alone(self):
        # The S8+ at WQHD+: no size override, density 560 over a physical 420, and a size setting
        # left by an earlier `wm size`.
        device, _, calls = self.device(samsung_density="560", physical_size="1440x2960",
                                       samsung_settings={"secure.default_display_size_forced": "1080,2220"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["before"]["device_defaults"], {"display.density": "560"})
        self.assertEqual(record["reset"], [])
        self.assertEqual(self.display_writes(calls), [])
        self.assertEqual(record["status"], "awaiting_app")

    def test_a_display_override_that_stays_stops_preparation(self):
        device, _, _ = self.device(overrides={"density": "240"})
        adb = device.adb
        device.adb = lambda *args, **kwargs: "" if args[-1] == "reset" else adb(*args, **kwargs)
        with patch.object(settings.time, "monotonic", side_effect=[0, 11]):
            with self.assertRaisesRegex(RuntimeError, "did not return"):
                device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["status"], "failed")
        self.assertEqual(record["after"]["values"]["display.density"], "240")

    def test_default_and_absent_values_do_not_get_written(self):
        for value in ("", "null", "1", "1.0", "1.00"):
            with self.subTest(value=value):
                device, _, calls = self.device({f"{ns}.{key}": value for ns, key in settings.SETTINGS})
                device.prepare()
                self.assertFalse(any(args[2] == "put" for args in calls))

    def test_failed_write_stops_preparation_and_preserves_before_values(self):
        device, _, _ = self.device({f"{ns}.{key}": "10" for ns, key in settings.SETTINGS})
        adb = device.adb

        def failing(*args, **kwargs):
            if args[2] == "put":
                raise subprocess.CalledProcessError(1, "adb")
            return adb(*args, **kwargs)

        device.adb = failing
        with self.assertRaises(subprocess.CalledProcessError):
            device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["status"], "failed")
        self.assertEqual(record["before"]["values"]["system.font_scale"], "10")

    def test_unapplied_settings_stop_preparation(self):
        device, _, _ = self.device({f"{ns}.{key}": "10" for ns, key in settings.SETTINGS})
        adb = device.adb
        device.adb = lambda *args, **kwargs: "" if args[2] == "put" else adb(*args, **kwargs)
        with patch.object(settings.time, "monotonic", side_effect=[0, 11]):
            with self.assertRaisesRegex(RuntimeError, "did not return"):
                device.prepare()
        self.assertEqual(json.loads(device.path.read_text())["status"], "failed")

    def test_zero_exit_without_app_confirmation_is_a_failure(self):
        for output in ("INSTRUMENTATION_CODE: -1", "DEVICE_SETTINGS_READY\nINSTRUMENTATION_CODE: 0", "INSTRUMENTATION_FAILED"):
            with self.subTest(output=output):
                device, _, _ = self.device()
                device.prepare()
                device.adb = lambda *args, **kwargs: output
                with self.assertRaisesRegex(RuntimeError, "did not confirm"):
                    device.verify()
                self.assertEqual(json.loads(device.path.read_text())["status"], "failed")
                self.assertEqual((device.directory / "device-settings-app.txt").read_text(), output + "\n")

    def test_end_read_failure_is_recorded_and_raised(self):
        device, _, _ = self.device()
        device.prepare()
        device.adb = lambda *args, **kwargs: (_ for _ in ()).throw(subprocess.TimeoutExpired("adb", 30))
        with self.assertRaises(subprocess.TimeoutExpired):
            device.finish()
        self.assertIn("final_error", json.loads(device.path.read_text()))

    def test_natural_rotation_lock_is_kept_and_restored_after_instrumentation(self):
        device, values, calls = self.device()
        device.prepare()
        self.assertEqual(values["system.user_rotation"], "0")
        self.assertFalse(any(args[2] == "put" for args in calls))
        values["system.user_rotation"] = "3"
        device.finish()
        self.assertEqual(values["system.user_rotation"], "0")
        record = json.loads(device.path.read_text())
        self.assertNotIn("rotation_prepared", record)
        self.assertEqual(record["rotation_before_restore"]["user_rotation"], "3")
        self.assertEqual(record["rotation_restore_status"], "restored")

    def test_other_rotation_lock_runs_at_the_natural_rotation_and_is_restored_after_instrumentation(self):
        # A phone left locked in reverse landscape: below Android 13 the display tests refuse that
        # lock, and the landscape checks could not turn the display from it.
        device, values, calls = self.device()
        values["system.user_rotation"] = "3"
        device.prepare()
        self.assertEqual((values["system.accelerometer_rotation"], values["system.user_rotation"]), ("0", "0"))
        record = json.loads(device.path.read_text())
        self.assertEqual(record["rotation_before"], {"accelerometer_rotation": "0", "user_rotation": "3"})
        self.assertEqual(record["rotation_prepared"], {"accelerometer_rotation": "0", "user_rotation": "0"})
        self.assertIn("rotation_prepared=0 ", (device.directory / "device-settings-summary.txt").read_text())
        self.assertNotIn(("shell", "settings", "put", "system", "accelerometer_rotation", "1"), calls)
        values["system.user_rotation"] = "1"
        device.finish()
        self.assertEqual((values["system.accelerometer_rotation"], values["system.user_rotation"]), ("0", "3"))
        self.assertEqual(json.loads(device.path.read_text())["rotation_restore_status"], "restored")

    def test_rotation_lock_that_does_not_move_fails_preparation_and_is_still_restored(self):
        device, values, _ = self.device()
        values["system.user_rotation"] = "2"
        real_adb = device.adb

        def adb(*args, **kwargs):
            if args == ("shell", "settings", "put", "system", "user_rotation", "0"):
                return ""  # The phone ignores the write.
            return real_adb(*args, **kwargs)
        device.adb = adb
        with self.assertRaisesRegex(RuntimeError, "stayed locked to 2"):
            device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["status"], "failed")
        self.assertEqual(record["rotation_prepared"]["user_rotation"], "2")
        device.finish()
        self.assertEqual(values["system.user_rotation"], "2")
        self.assertEqual(json.loads(device.path.read_text())["rotation_restore_status"], "restored")

    def test_unreadable_resolution_changes_no_rotation(self):
        device, values, calls = self.device(samsung_density="abc")
        values["system.user_rotation"] = "3"
        with self.assertRaises(RuntimeError):
            device.prepare()
        self.assertEqual(values["system.user_rotation"], "3")
        self.assertFalse(any(args[:3] == ("shell", "settings", "put") for args in calls))

    def test_enabled_auto_rotation_keeps_its_saved_angle_too(self):
        device, values, _ = self.device()
        values.update({"system.accelerometer_rotation": "1", "system.user_rotation": "2"})
        device.prepare()
        values.update({"system.accelerometer_rotation": "0", "system.user_rotation": "3"})
        device.finish()
        self.assertEqual((values["system.accelerometer_rotation"], values["system.user_rotation"]), ("1", "2"))

    def test_absent_rotation_settings_are_deleted_after_instrumentation(self):
        device, values, calls = self.device()
        values.pop("system.accelerometer_rotation")
        values.pop("system.user_rotation")
        device.prepare()
        values.update({"system.accelerometer_rotation": "0", "system.user_rotation": "3"})
        device.finish()
        self.assertNotIn("system.accelerometer_rotation", values)
        self.assertNotIn("system.user_rotation", values)
        self.assertIn(("shell", "settings", "delete", "system", "user_rotation"), calls)

    def test_one_failed_rotation_write_does_not_skip_the_other_restore(self):
        device, values, _ = self.device()
        device.prepare()
        values.update({"system.accelerometer_rotation": "1", "system.user_rotation": "3"})
        adb = device.adb

        def failing(*args, **kwargs):
            if args[:5] == ("shell", "settings", "put", "system", "accelerometer_rotation"):
                raise subprocess.CalledProcessError(1, "adb")
            return adb(*args, **kwargs)

        device.adb = failing
        with self.assertRaises(subprocess.CalledProcessError):
            device.finish()
        self.assertEqual(values["system.user_rotation"], "0")
        record = json.loads(device.path.read_text())
        self.assertEqual(record["rotation_restore_status"], "failed")
        self.assertTrue(record["rotation_restore_errors"])

    def test_a_rotation_write_that_does_not_apply_fails_the_run(self):
        device, values, _ = self.device()
        device.prepare()
        values["system.user_rotation"] = "3"
        adb = device.adb
        device.adb = lambda *args, **kwargs: "" if args[:3] == ("shell", "settings", "put") else adb(*args, **kwargs)
        with self.assertRaisesRegex(RuntimeError, "Rotation settings were not restored"):
            device.finish()

    def test_stop_force_stops_orchestrator_first_then_waits_for_every_test_process(self):
        device, _, calls = self.device()
        device.prepare()
        self.running = ["4321\n4400", "4400"]
        device.stop()
        stops = [args[3] for args in calls if args[:3] == ("shell", "am", "force-stop")]
        self.assertEqual(stops, list(settings.TEST_PACKAGES))
        self.assertEqual(stops[0], "androidx.test.orchestrator")
        looks = [i for i, args in enumerate(calls) if args[0] == "shell" and args[1].startswith("pgrep -f ")]
        self.assertEqual(len(looks), 3)
        self.assertGreater(looks[0], max(i for i, args in enumerate(calls) if args[2:3] == ("force-stop",)))
        record = json.loads(device.path.read_text())
        self.assertEqual(record["test_apps_stop"]["status"], "stopped")
        self.assertEqual(record["test_apps_stop"]["remaining"], [])
        self.assertIn(" test_apps=stopped", (device.directory / "device-settings-summary.txt").read_text())

    def test_one_failed_force_stop_does_not_skip_the_others_and_fails(self):
        device, _, calls = self.device()
        device.prepare()
        adb = device.adb

        def failing(*args, **kwargs):
            if args[:4] == ("shell", "am", "force-stop", "androidx.test.orchestrator"):
                raise subprocess.CalledProcessError(1, "adb")
            return adb(*args, **kwargs)

        device.adb = failing
        with self.assertRaisesRegex(RuntimeError, "Could not force-stop every test package"):
            device.stop()
        self.assertEqual([args[3] for args in calls if args[:3] == ("shell", "am", "force-stop")],
                         list(settings.TEST_PACKAGES[1:]))
        record = json.loads(device.path.read_text())
        self.assertEqual(record["test_apps_stop"]["status"], "failed")
        self.assertIn(" test_apps=failed", (device.directory / "device-settings-summary.txt").read_text())

    def test_test_processes_that_outlive_the_wait_fail_the_stop(self):
        device, _, _ = self.device()
        device.prepare()
        self.running = ["4321"] * 3
        with patch.object(settings.time, "monotonic", side_effect=[0, 1, 11]), \
                patch.object(settings.time, "sleep"):
            with self.assertRaisesRegex(RuntimeError, "still running after force-stop: \\['4321'\\]"):
                device.stop()
        self.assertEqual(json.loads(device.path.read_text())["test_apps_stop"]["status"], "failed")

    def test_the_test_process_pattern_matches_test_processes_and_not_the_shell_that_runs_it(self):
        pattern = re.compile(settings.TEST_PROCESSES)
        for command_line in ("com.kimjisub.launchpad.dev", "com.kimjisub.launchpad.dev:leakcanary",
                             "com.kimjisub.launchpad.dev.test", "com.kimjisub.design.test",
                             "androidx.test.orchestrator",
                             "app_process /system/bin com.android.commands.am.Am instrument -w -r -e "
                             "targetInstrumentation com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad."
                             "BrowserTestRunner androidx.test.orchestrator/androidx.test.orchestrator."
                             "AndroidTestOrchestrator",
                             "app_process /system/bin com.android.commands.am.Am instrument -w "
                             "com.kimjisub.design.test/androidx.test.runner.AndroidJUnitRunner"):
            with self.subTest(command_line=command_line):
                self.assertTrue(pattern.search(command_line))
        for command_line in (f"sh -c pgrep -f '{settings.TEST_PROCESSES}'; true",
                             "com.kimjisub.launchpad", "com.android.systemui",
                             "app_process /system/bin com.android.commands.am.Am instrument -w "
                             "io.appium.uiautomator2.server.test/androidx.test.runner.AndroidJUnitRunner"):
            with self.subTest(command_line=command_line):
                self.assertFalse(pattern.search(command_line))

    def test_navigation_mode_left_by_a_stopped_test_is_put_back_preference_first(self):
        # A Samsung Android 12 phone in button mode; the gesture test was stopped inside its switch.
        device, values, calls = self.device(values={f"{ns}.{key}": "1.0" for ns, key in settings.SETTINGS}
                                            | {"global.navigation_bar_gesture_while_hidden": "0"})
        device.prepare()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["navigation_before"],
                         {"samsung_gestures": "0", "overlay": settings.NAVIGATION_OVERLAY + "threebutton"})
        values["global.navigation_bar_gesture_while_hidden"] = "1"
        device.adb("shell", "cmd", "overlay", "enable-exclusive", "--category", settings.NAVIGATION_OVERLAY + "gestural")
        start = len(calls)
        device.finish()
        self.assertEqual(values["global.navigation_bar_gesture_while_hidden"], "0")
        self.assertEqual([name for name, on in self.overlays.items() if on], [settings.NAVIGATION_OVERLAY + "threebutton"])
        writes = [args for args in calls[start:] if args[2] in ("put", "enable-exclusive", "disable")
                  or args[3:4] == ("enable-exclusive",)]
        self.assertEqual(writes[0], ("shell", "settings", "put", "global", "navigation_bar_gesture_while_hidden", "0"))
        self.assertEqual(writes[1][:4], ("shell", "cmd", "overlay", "enable-exclusive"))
        record = json.loads(device.path.read_text())
        self.assertEqual(record["navigation_restore"]["status"], "restored")
        self.assertEqual(record["navigation_restore"]["found"]["samsung_gestures"], "1")
        self.assertIn(" navigation_restore=restored rotation_restore=",
                      (device.directory / "device-settings-summary.txt").read_text())

    def test_font_size_and_animations_left_by_a_stopped_run_are_put_back(self):
        # The largest font size a stopped test left, and the animations Gradle turned off for the run.
        device, values, calls = self.device()
        device.prepare()
        values.update({"system.font_scale": "2.0", "global.window_animation_scale": "0",
                       "global.transition_animation_scale": "0", "global.animator_duration_scale": "0"})
        device.finish()
        self.assertTrue(all(values[f"{ns}.{key}"] == "1.0" for ns, key in settings.SETTINGS))
        record = json.loads(device.path.read_text())
        self.assertEqual(record["settings_restore"]["status"], "restored")
        self.assertEqual(record["settings_restore"]["found"]["system.font_scale"], "2.0")
        self.assertIn(" settings_restore=restored navigation_restore=",
                      (device.directory / "device-settings-summary.txt").read_text())

    def test_settings_a_run_left_at_their_defaults_are_not_written(self):
        device, values, calls = self.device()
        values.pop("system.font_scale")  # absent on a fresh phone, which is the default
        device.prepare()
        start = len(calls)
        device.finish()
        self.assertFalse([args for args in calls[start:] if args[2] in ("put", "delete")])
        self.assertNotIn("system.font_scale", values)
        self.assertEqual(json.loads(device.path.read_text())["settings_restore"], {"status": "unchanged", "found": {}})

    def test_a_setting_that_does_not_go_back_fails_the_run_after_the_other_restores(self):
        device, values, _ = self.device()
        device.prepare()
        values.update({"system.font_scale": "2.0", "system.user_rotation": "3"})
        adb = device.adb
        device.adb = lambda *args, **kwargs: "" if args[2:5] == ("put", "system", "font_scale") else adb(*args, **kwargs)
        with self.assertRaisesRegex(RuntimeError, "Font and animation settings were not restored"):
            device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["settings_restore"]["status"], "failed")
        self.assertEqual(record["rotation_restore_status"], "restored")

    def test_navigation_mode_the_tests_put_back_is_left_alone(self):
        device, _, calls = self.device()
        device.prepare()
        start = len(calls)
        device.finish()
        self.assertFalse([args for args in calls[start:] if args[2] in ("put", "delete")
                          or args[2:4] in (("overlay", "enable-exclusive"), ("overlay", "disable"))])
        record = json.loads(device.path.read_text())
        self.assertEqual(record["navigation_before"]["samsung_gestures"], "null")
        self.assertEqual(record["navigation_restore"]["status"], "unchanged")

    def test_a_navigation_preference_the_phone_did_not_have_is_deleted_and_an_overlay_disabled(self):
        device, values, calls = self.device()
        for name in self.overlays:
            self.overlays[name] = False
        device.prepare()
        self.assertIsNone(json.loads(device.path.read_text())["navigation_before"]["overlay"])
        values["global.navigation_bar_gesture_while_hidden"] = "1"
        self.overlays[settings.NAVIGATION_OVERLAY + "gestural"] = True
        device.finish()
        self.assertNotIn("global.navigation_bar_gesture_while_hidden", values)
        self.assertFalse(any(self.overlays.values()))
        self.assertIn(("shell", "cmd", "overlay", "disable", settings.NAVIGATION_OVERLAY + "gestural"), calls)

    def test_a_navigation_restore_that_does_not_apply_fails_the_run_after_the_rotation_restore(self):
        device, values, _ = self.device()
        device.prepare()
        self.overlays[settings.NAVIGATION_OVERLAY + "threebutton"] = False
        self.overlays[settings.NAVIGATION_OVERLAY + "gestural"] = True
        values["system.user_rotation"] = "3"
        adb = device.adb
        device.adb = lambda *args, **kwargs: "" if args[2:4] == ("overlay", "enable-exclusive") else adb(*args, **kwargs)
        with self.assertRaisesRegex(RuntimeError, "Navigation settings were not restored"):
            device.finish()
        record = json.loads(device.path.read_text())
        self.assertEqual(record["navigation_restore"]["status"], "failed")
        self.assertEqual(values["system.user_rotation"], "0")
        self.assertEqual(record["rotation_restore_status"], "restored")

    def test_navigation_without_cmd_overlay_is_recorded_as_no_overlay(self):
        device, _, _ = self.device()
        adb = device.adb
        device.adb = lambda *args, **kwargs: ("cmd: Can't find service: overlay"
                                              if args[1:3] == ("cmd", "overlay") else adb(*args, **kwargs))
        device.prepare()
        device.finish()
        record = json.loads(device.path.read_text())
        self.assertIsNone(record["navigation_before"]["overlay"])
        self.assertEqual(record["navigation_restore"]["status"], "unchanged")

    def test_finish_after_preparation_stopped_before_reading_rotation_says_nothing_was_saved(self):
        device, _, _ = self.device()
        device.save({"started_at": settings.now(), "status": "failed", "reset": []})
        device.finish()
        self.assertEqual(json.loads(device.path.read_text())["rotation_restore_status"], "not_saved")
        self.assertEqual(json.loads(device.path.read_text())["navigation_restore"]["status"], "not_saved")
        self.assertEqual(json.loads(device.path.read_text())["settings_restore"]["status"], "not_saved")
        self.assertIn(" rotation_restore=not_saved ",
                      (device.directory / "device-settings-summary.txt").read_text())


if __name__ == "__main__":
    unittest.main()
