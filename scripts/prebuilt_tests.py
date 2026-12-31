#!/usr/bin/env python3
"""Build the test APKs on one computer and use them on another, without building again there.

    prebuilt_tests.py build [--native-grammar]   build, then record what was built from which sources
    prebuilt_tests.py check [--unit-tests]       fail unless the APKs here were built from the sources here

`build` runs where the build tools are and needs neither Git nor a device. It writes
app/build/outputs/prebuilt-tests/record.json: the SHA-256 of every source file the build reads and of
every file it made. `check` compares both with this checkout by content, not by time, so an APK built
from other sources, replaced later or only partly copied is refused with the reason.

The device scripts use such a build when PREBUILT_TESTS=1 is set; see PREBUILT_TESTS.md.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

OUTPUT = Path("app/build/outputs/prebuilt-tests")
RECORD = OUTPUT / "record.json"
UTIL = OUTPUT / "util"
UNIT_LOG = OUTPUT / "unit.log"
UNIT_RESULTS = Path("app/build/test-results/testDebugUnitTest")
APP_APK = Path("app/build/outputs/apk/debug/app-debug.apk")
APP_TEST_APK = Path("app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
DESIGN_TEST_APK = Path("design/build/outputs/apk/androidTest/debug/design-debug-androidTest.apk")
APKS = (APP_APK, APP_TEST_APK, DESIGN_TEST_APK)
UTIL_APKS = ("orchestrator-", "test-services-")
GRADLE = ["./gradlew", "--no-daemon", "--console=plain"]
BUILD = [*GRADLE, "--init-script", "scripts/prebuilt-tests.gradle", ":app:assembleDebug",
         ":app:assembleDebugAndroidTest", ":design:assembleDebugAndroidTest", ":app:collectTestUtilApks"]
# What the build reads. Folders are read whole, so a new kind of source file is never forgotten.
SOURCE_FILES = ("build.gradle", "settings.gradle", "gradle.properties")
SOURCE_FOLDERS = ("app", "design", "gradle")
# Outputs, caches and editors' files inside those folders. Hidden files are left out as well.
IGNORED_FOLDERS = {"build", "__pycache__"}
RELEASE_OUTPUT = Path("app/release")
# Signing keys belong to one computer and take no part in a debug build.
IGNORED_SUFFIXES = {".iml", ".log", ".jks", ".keystore"}
# Named in a refusal; the rest are only counted.
NAMED = 5


class PrebuiltError(Exception):
    """This checkout has no build that can be used, and why."""


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as file:
        for block in iter(lambda: file.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def sources():
    """Map every file the build reads to its SHA-256."""
    paths = [Path(name) for name in SOURCE_FILES if Path(name).is_file()]
    for folder in SOURCE_FOLDERS:
        for parent, folders, files in os.walk(folder):
            folders[:] = [name for name in folders if name not in IGNORED_FOLDERS and not name.startswith(".")
                          and Path(parent, name) != RELEASE_OUTPUT]
            paths += [Path(parent, name) for name in files
                      if not name.startswith(".") and Path(name).suffix not in IGNORED_SUFFIXES]
    return {path.as_posix(): sha256(path) for path in sorted(paths)}


def fingerprint(files):
    return hashlib.sha256("".join(f"{digest}  {name}\n" for name, digest in sorted(files.items())).encode()).hexdigest()


def source_changes(built, found):
    """Name the files that differ between two source maps, or return an empty string."""
    changes = ([f"{name} changed" for name in built if name in found and built[name] != found[name]]
               + [f"{name} was added" for name in found if name not in built]
               + [f"{name} is missing" for name in built if name not in found])
    changes.sort()
    if len(changes) > NAMED:
        changes[NAMED:] = [f"and {len(changes) - NAMED} more"]
    return ", ".join(changes)


def util_apks(paths):
    """The Orchestrator helper APKs among these paths, exactly one of each."""
    apks = [Path(path) for path in paths if Path(path).parent == UTIL]
    wrong = [prefix for prefix in UTIL_APKS if sum(apk.name.startswith(prefix) for apk in apks) != 1]
    if wrong:
        raise PrebuiltError(f"the build needs exactly one {UTIL}/" + f"*.apk and one {UTIL}/".join(wrong) + "*.apk")
    return apks


def run_unit_tests(command):
    """Run the unit tests afresh; keep their exit code, so a failure is recorded as what it is."""
    shutil.rmtree(UNIT_RESULTS, ignore_errors=True)
    started = datetime.now(timezone.utc).isoformat()
    with open(UNIT_LOG, "w", encoding="utf-8") as log:
        code = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, check=False).returncode
    print(f"unit tests exited {code}; output in {UNIT_LOG}")
    files = {path.as_posix(): sha256(path) for path in sorted(UNIT_RESULTS.rglob("*")) if path.is_file()}
    return {"command": command, "exitCode": code, "startedAt": started,
            "finishedAt": datetime.now(timezone.utc).isoformat(), "log": UNIT_LOG.name,
            "files": {**files, UNIT_LOG.as_posix(): sha256(UNIT_LOG)}}


def build(native_grammar=False):
    # Whatever stops the build must leave no record, so an earlier one never vouches for this one.
    shutil.rmtree(OUTPUT, ignore_errors=True)
    before = sources()
    code = subprocess.run(BUILD, check=False).returncode
    if code:
        print(f"The build exited {code}; nothing was recorded.", file=sys.stderr)
        return code
    unit = None
    if native_grammar:
        from native_grammar_results import UNIT_COMMAND
        unit = run_unit_tests(UNIT_COMMAND)
    changed = source_changes(before, sources())
    if changed:
        raise PrebuiltError(f"the sources changed while they were being built ({changed}); build again")
    missing = [str(apk) for apk in APKS if not apk.is_file()]
    if missing:
        raise PrebuiltError("the build made no " + ", ".join(missing))
    record = {"builtAt": datetime.now(timezone.utc).isoformat(), "command": BUILD, "sources": before,
              "apks": {apk.as_posix(): sha256(apk) for apk in (*APKS, *util_apks(sorted(UTIL.glob("*.apk"))))}}
    if unit:
        record["unitTests"] = unit
    RECORD.write_text(json.dumps(record, indent=1) + "\n", encoding="utf-8")
    report(record)
    # The unit tests' own failure is the exit code, but the record stands: it says that they failed.
    return unit["exitCode"] if unit else 0


def check_files(files, what):
    for name, digest in files.items():
        if not Path(name).is_file():
            raise PrebuiltError(f"{name} is missing; copy the build outputs again")
        if sha256(name) != digest:
            raise PrebuiltError(f"{name} is not the {what} recorded in {RECORD}; copy the build outputs again")


def load(unit_tests=False):
    """Return the record of a build that matches this checkout, or raise PrebuiltError."""
    try:
        record = json.loads(RECORD.read_text(encoding="utf-8"))
        built, apks = record["sources"], record["apks"]
    except FileNotFoundError:
        raise PrebuiltError(f"{RECORD} is missing. Run `python3 scripts/prebuilt_tests.py build` where the app is "
                            "built and copy the build outputs here") from None
    except (OSError, ValueError, KeyError, TypeError) as error:
        raise PrebuiltError(f"{RECORD} cannot be read: {type(error).__name__}: {error}") from error
    unrecorded = [str(apk) for apk in APKS if apk.as_posix() not in apks]
    if unrecorded:
        raise PrebuiltError(f"{RECORD} does not name " + ", ".join(unrecorded))
    util_apks(apks)
    changed = source_changes(built, sources())
    if changed:
        raise PrebuiltError(f"the APKs were not built from the sources here ({changed}); build again")
    check_files(apks, "APK")
    if unit_tests:
        if "unitTests" not in record:
            raise PrebuiltError("the build has no unit test results. "
                                "Run `python3 scripts/prebuilt_tests.py build --native-grammar`")
        check_files(record["unitTests"]["files"], "unit test result")
    return record


def report(record):
    print(f"prebuilt_at={record['builtAt']}")
    print(f"prebuilt_sources={len(record['sources'])} files sha256={fingerprint(record['sources'])}")
    for name, digest in record["apks"].items():
        print(f"prebuilt_apk={name} sha256={digest}")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("build").add_argument(
        "--native-grammar", action="store_true",
        help="also run the unit tests native_grammar_results.py needs and record their results")
    commands.add_parser("check").add_argument(
        "--unit-tests", action="store_true", help="require recorded unit test results as well")
    args = parser.parse_args()
    try:
        if args.command == "build":
            return build(args.native_grammar)
        report(load(args.unit_tests))
        return 0
    except PrebuiltError as error:
        print(f"Prebuilt tests cannot be used: {error}.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
