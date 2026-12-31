#!/usr/bin/env python3
"""Run a finished build's instrumented tests on one device, as Gradle's connected tests do.

Gradle does more than start the tests: it installs the APKs with their own flags, compiles them ahead
of time, turns animations off, starts every app test in a fresh process through AndroidX Test
Orchestrator, writes JUnit XML and removes the APKs. The steps and flags here are those of the
engine Gradle runs (com.android.tools.androidtest:android-test-engine), so check_connected_results.py
judges both kinds of run by the same files and rules.

`am instrument` exits 0 whatever happened. This exits 1 when an install failed, a test failed, the
app or the runner crashed, or fewer tests ended than the runner announced, and names the first cause
under Gradle's own heading, "* What went wrong:". A module is not started after an earlier one failed.

Usage: connected_instrumentation.py --serial SERIAL [--tests-regex REGEX] [--not-class CLASS,...] MODULE...
"""
import argparse
from collections import namedtuple
from pathlib import Path
import re
import shlex
import signal
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

import prebuilt_tests

RESULTS = Path("build/outputs/androidTest-results/connected/debug")
ORCHESTRATOR = "androidx.test.orchestrator/androidx.test.orchestrator.AndroidTestOrchestrator"
SERVICES = "androidx.test.services"
SHELL_MAIN = "androidx.test.services.shellexecutor.ShellMain"
UTIL_PACKAGES = ("androidx.test.orchestrator", SERVICES)
ANIMATIONS = ("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
VERIFIER = "verifier_verify_adb_installs"
# The modules' own Gradle settings; test_connected_instrumentation.py compares them with build.gradle.
Module = namedtuple("Module", "app_package app_apk test_package test_apk runner orchestrated animations_disabled")
MODULES = {
    "app": Module("com.kimjisub.launchpad.dev", prebuilt_tests.APP_APK,
                  "com.kimjisub.launchpad.dev.test", prebuilt_tests.APP_TEST_APK,
                  "com.kimjisub.launchpad.BrowserTestRunner", True, True),
    # A library's test APK holds the library and tests itself.
    "design": Module(None, None, "com.kimjisub.design.test", prebuilt_tests.DESIGN_TEST_APK,
                     "androidx.test.runner.AndroidJUnitRunner", False, False),
}
START, IN_PROGRESS, PASSED, IGNORED, ASSUMPTION = 1, 2, 0, -3, -4
XML_FORBIDDEN = re.compile("[^\t\n\r\u0020-\ud7ff\ue000-\ufffd\U00010000-\U0010ffff]")
Case = namedtuple("Case", "classname name outcome trace seconds")


class RunFailure(Exception):
    """The tests could not be run."""


class InstrumentationOutput:
    """Reads `am instrument -r` line by line into test cases and the reasons the run is no success."""

    def __init__(self, clock=time.monotonic):
        self.clock = clock
        self.cases = []
        self.announced = None  # The runner's own count of the tests it is about to run.
        self.code = None
        self.errors = []
        self._status, self._result = {}, {}
        self._open = None  # The (values, key) that a following line without a prefix continues.
        self._running = None  # (class, method, start time) of the test that has started but not ended.

    def feed(self, line):
        line = line.rstrip("\r\n")
        if line.startswith("INSTRUMENTATION_STATUS: "):
            self._value(self._status, line)
        elif line.startswith("INSTRUMENTATION_RESULT: "):
            self._value(self._result, line)
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            self._open = None
            self._status_code(line)
        elif line.startswith("INSTRUMENTATION_CODE: "):
            self._open = None
            self.code = line.split(": ", 1)[1].strip()
        elif line.startswith(("INSTRUMENTATION_FAILED: ", "INSTRUMENTATION_ABORTED: ", "onError: ")):
            self._open = None
            self.errors.append(line)
        elif self._open:
            values, key = self._open
            values[key] += "\n" + line

    def _value(self, values, line):
        key, separator, value = line.split(": ", 1)[1].partition("=")
        self._open = (values, key) if separator else None
        if separator:
            values[key] = value

    def _status_code(self, line):
        code = line.split(": ", 1)[1].strip()
        if code == str(IN_PROGRESS):
            return
        status, self._status = self._status, {}
        if "Error" in status:
            self.errors.append(status["Error"])
        if "class" not in status or "test" not in status:
            return  # A test's own Instrumentation.sendStatus(), not a test event.
        if self.announced is None and status.get("numtests", "").strip().isdigit():
            self.announced = int(status["numtests"])
        classname, name = status["class"].strip(), status["test"].strip()
        if code == str(START):
            self._interrupted("another test started before it ended")
            self._running = (classname, name, self.clock())
            return
        started = self.clock()
        if self._running and self._running[:2] == (classname, name):
            started = self._running[2]
            self._running = None
        outcome = {str(PASSED): None, str(IGNORED): "skipped", str(ASSUMPTION): "skipped"}.get(code, "failure")
        trace = status.get("stack") or (f"Test ended with status {code}" if outcome == "failure" else "")
        self.cases.append(Case(classname, name, outcome, trace, self.clock() - started))

    def _interrupted(self, why):
        if self._running:
            classname, name, started = self._running
            self._running = None
            self.cases.append(Case(classname, name, "failure", f"The test did not finish: {why}",
                                   self.clock() - started))

    def finish(self, exit_code):
        """Return why this run is no success, most telling first; empty when every test ended well."""
        ended = len(self.cases)
        crash = self._result.get("shortMsg")
        if crash:
            long = self._result.get("longMsg")
            self.errors.append(f"the instrumentation crashed: {crash}" + (f" ({long})" if long else ""))
        if exit_code:
            self.errors.append(f"adb exited {exit_code} while the tests ran")
        if self.code is None:
            self.errors.append("the instrumentation ended without its final code")
        elif self.code != "-1":
            self.errors.append(f"the instrumentation ended with code {self.code}")
        if self.announced is None:
            stream = " ".join(self._result.get("stream", "").split())
            self.errors.append("no test results" + (f": {stream[:300]}" if stream else ""))
        elif ended < self.announced:
            self.errors.append(f"{ended} of {self.announced} tests ended")
        self._interrupted("; ".join(self.errors) or "the instrumentation ended")
        failed = [case for case in self.cases if case.outcome == "failure"]
        if failed:
            self.errors.append(f"{len(failed)} of {len(self.cases)} tests failed, first "
                               f"{failed[0].classname}#{failed[0].name}")
        return self.errors


def write_xml(path, module, serial, cases):
    """Every reported case keeps its own row, so a test that ran twice shows as a duplicate."""
    suite = ET.Element("testsuite", name=module, tests=str(len(cases)), errors="0",
                       failures=str(sum(case.outcome == "failure" for case in cases)),
                       skipped=str(sum(case.outcome == "skipped" for case in cases)),
                       time=f"{sum(case.seconds for case in cases):.3f}")
    ET.SubElement(ET.SubElement(suite, "properties"), "property", name="device", value=serial)
    for case in cases:
        row = ET.SubElement(suite, "testcase", name=case.name, classname=case.classname, time=f"{case.seconds:.3f}")
        if case.outcome:
            ET.SubElement(row, case.outcome).text = XML_FORBIDDEN.sub("?", case.trace)
    path.parent.mkdir(parents=True, exist_ok=True)
    ET.ElementTree(suite).write(path, encoding="utf-8", xml_declaration=True)


class Device:
    def __init__(self, serial, adb="adb"):
        self.serial = serial
        self.command = [adb, "-s", serial]
        api = self.shell("getprop ro.build.version.sdk")
        if not api.isdigit():
            raise RunFailure(f"the device did not report its Android version: {api!r}")
        self.api = int(api)
        user = self.shell("am get-current-user", check=False)
        self.user = ["--user", user] if user.isdigit() else []

    def adb(self, *args):
        """Run adb; return its exit code, its output and everything it said on one line."""
        done = subprocess.run([*self.command, *args], stdin=subprocess.DEVNULL, capture_output=True,
                              text=True, errors="replace", check=False)
        return done.returncode, done.stdout.strip(), " ".join((done.stdout + " " + done.stderr).split())

    def shell(self, command, check=True):
        code, output, said = self.adb("shell", command)
        if check and code:
            raise RunFailure(f"`{command}` exited {code} on the device: {said}")
        return output

    def install(self, apk, *flags):
        print(f"Installing {apk}", flush=True)
        code, _, said = self.adb("install", *(["--bypass-low-target-sdk-block"] if self.api >= 34 else []),
                                 "-t", *flags, *self.user, str(apk))
        if code:
            raise RunFailure(f"Failed to install APK {apk}: {said}")

    def compile(self, package):
        """Finish code verification before the timed app processes start. As in Gradle, a refusal is no failure."""
        _, _, said = self.adb("shell", f"cmd package compile -m speed -f {package}")
        print(f"Compiled {package} ahead of time: {said}", flush=True)

    def put_global(self, key, value):
        if value in ("", "null"):
            self.shell(f"settings delete global {key}")
        else:
            self.shell(f"settings put global {key} {value}")


def instrument_command(module, arguments):
    """The device shell command; its `$(pm path …)` is for the device's shell to expand."""
    options = " ".join(f"-e {key} {shlex.quote(value)}" for key, value in arguments.items())
    target = f"{module.test_package}/{module.runner}"
    if not module.orchestrated:
        return f"am instrument -r -w {options} {target}".replace("  ", " ")
    return (f"CLASSPATH=$(pm path {SERVICES}) app_process / {SHELL_MAIN} am instrument -r -w {options} "
            f"-e targetInstrumentation {target} {ORCHESTRATOR}").replace("  ", " ")


def run_module(name, device, arguments, util_apks):
    """Install, run and remove one module's tests; return why the run is no success."""
    module = MODULES[name]
    settings = ([VERIFIER] if device.api >= 33 else []) + (list(ANIMATIONS) if module.animations_disabled else [])
    saved = {}
    output = InstrumentationOutput()
    try:
        for key in settings:
            saved[key] = device.shell(f"settings get global {key}")
            device.put_global(key, "0")
        if device.api >= 35:
            device.shell(f"am set-debug-app {module.app_package or module.test_package}", check=False)
        if module.app_apk:
            device.install(module.app_apk)
            device.compile(module.app_package)
        device.install(module.test_apk, "-g")
        device.compile(module.test_package)
        if module.orchestrated:
            for apk in util_apks:
                device.install(apk, "-g", *(["--force-queryable"] if device.api >= 30 else []))
        command = instrument_command(module, arguments)
        print(f"Running {name}: {command}", flush=True)
        with subprocess.Popen([*device.command, "shell", command], stdin=subprocess.DEVNULL,
                              stdout=subprocess.PIPE, text=True, errors="replace") as process:
            try:
                for line in process.stdout:
                    print(line, end="", flush=True)
                    output.feed(line)
            except BaseException:
                process.kill()
                raise
        errors = output.finish(process.returncode)
        file_name = re.sub("[^A-Za-z0-9._-]", "_", device.serial)
        write_xml(Path(name) / RESULTS / f"TEST-{file_name}.xml", name, device.serial, output.cases)
        return errors
    finally:
        # The same clean-up as Gradle's; none of it may hide why the run ended.
        for key, value in saved.items():
            try:
                device.put_global(key, value)
            except RunFailure as error:
                print(f"Could not restore {key}: {error}", file=sys.stderr)
        if device.api >= 35:
            device.shell("am clear-debug-app", check=False)
        packages = [module.app_package, module.test_package, *(UTIL_PACKAGES if module.orchestrated else ())]
        for package in filter(None, packages):
            device.adb("uninstall", package)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--serial", required=True)
    parser.add_argument("--tests-regex", help="run only the tests whose class#method matches")
    parser.add_argument("--not-class", help="comma-separated classes to leave out of discovery")
    parser.add_argument("modules", nargs="+", choices=tuple(MODULES))
    args = parser.parse_args()
    # A stopped run still removes the apps and restores the settings before it ends.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(128 + signal.SIGTERM))
    arguments = {key: value for key, value in (("tests_regex", args.tests_regex), ("notClass", args.not_class)) if value}
    try:
        # Read again right before the install: these exact files are the ones the results name.
        util_apks = prebuilt_tests.util_apks(prebuilt_tests.load()["apks"])
        device = Device(args.serial)
        for name in args.modules:
            errors = run_module(name, device, arguments, util_apks)
            if errors:
                raise RunFailure(f"{name}: " + "; ".join(" ".join(error.split()) for error in errors))
    except (RunFailure, prebuilt_tests.PrebuiltError) as error:
        print(f"\n* What went wrong:\n{error}", flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
