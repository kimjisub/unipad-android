#!/usr/bin/env python3
"""Static checks of a release candidate against the last published build.

Both builds may be bundles (.aab), universal .apks sets or APKs. Each is turned into
one universal APK, then:

1. bytecode (`dexdump -d` of every classes*.dex): each system-exit diagnostic key is
   still a `const-string` after R8, no forbidden call (`MediaPlayer` construction)
   is left in the candidate, and each download-count request is built in one method
   with only its own keys; the release value of each feature flag users see is read
   from what it leaves in the bytecode and, when named with --feature-on or
   --feature-off (as the release notes announce it), must match;
2. merged manifest (`apkanalyzer manifest print`): permissions are the same as in the
   published build unless a change is named with --permission-added or
   --permission-removed, no newly
   required `uses-feature` narrows the devices that can install the app, advertising
   ID collection stays off and no advertising permission is present; other changes
   (features, queries, receivers) are listed, not judged.

Exit status: 0 every check passed, 1 a check failed, 2 the check could not run.
"""
from __future__ import annotations

import argparse
from collections import Counter
import difflib
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
import xml.etree.ElementTree as ET

from check_debug_telemetry_manifest import ANDROID, advertising_id_problems, metadata
from upgrade_check import SetupError, build_tool, universal_apk

# Crash report keys written by SystemExitReporter; R8 must keep them as literal strings.
DIAGNOSTIC_KEYS = ('exit_foreground_screen', 'exit_foreground_pack_open', 'exit_foreground_ms', 'exit_process_ms',
                   'exit_last_screen', 'exit_background_binders', 'exit_background_process_ms', 'exit_transfer_done',
                   'exit_transfer_total', 'exit_start_reason', 'exit_start_state', 'exit_start_component',
                   'exit_start_age_ms')
# Calls the candidate must not contain, with the reason. MediaPlayer crashed in vendor
# players (ColorOS) and every sound now goes through the app's own decoder.
FORBIDDEN_CALLS = {'Landroid/media/MediaPlayer;.<init>': 'constructs the system MediaPlayer',
                   'Landroid/media/MediaPlayer;.create:': 'creates the system MediaPlayer'}
# Store download counting (DownloadAccountingHttp): each server function's name must survive R8 and the
# request built beside it must carry these keys and nothing else (no account, device or install id).
ACCOUNTING_REQUESTS = {'issueDownloadReceipt': ('code',), 'completeDownload': ('code', 'receipt')}
# Release builds drop BuildConfig, so a feature flag is read from the code it keeps or removes:
# flag -> (class the enabled feature loads with const-class, where users meet it).
FEATURE_FLAGS = {'COMPUTER_PAD_ENTRY': ('Lcom/kimjisub/launchpad/activity/ComputerPadActivity;',
                                        'Settings > Devices opens the computer MIDI pad')}
# Boolean BuildConfig fields of the release build that users never see; every other one belongs in FEATURE_FLAGS.
NOT_FEATURES = ('DOWNLOAD_ACCOUNTING_EMULATOR', 'CRASH_REPORTS')
PERMISSION_TAGS = ('uses-permission', 'uses-permission-sdk-23')
# Sign of an expected permission change: (option suffix, what is wrong when the change is not in the candidate).
OPTION = {'+': ('added', 'not in the candidate'), '-': ('removed', 'still in the candidate')}


# --- bytecode -----------------------------------------------------------------------

CONST_STRING = re.compile(r'\|[0-9a-f]+: const-string(?:/jumbo)? (v\d+), "((?:[^"\\]|\\.)*)"')
INSTRUCTION = re.compile(r'\|[0-9a-f]+: ([\w/-]+)(?: \{([^}]*)\}| (v\d+))?')
METHOD = re.compile(r'\|\[[0-9a-f]+\] (\S+)')
# Opcodes whose first register is read, not written.
READS_FIRST = ('invoke', 'if-', 'return', 'throw', 'monitor', 'iput', 'sput', 'aput', 'fill-array', 'packed-switch',
               'sparse-switch', 'goto', 'check-cast', 'nop', 'filled-new-array')
# A key goes into a request map as the first of two Object arguments: kotlin.Pair's constructor (mapOf(a to b)),
# Collections.singletonMap or Map.put.
KEY_VALUE_CALL = ':(Ljava/lang/Object;Ljava/lang/Object;)'


def registers(operand: str) -> list[str]:
    """`v1, v2` or `v0 .. v3` as register names."""
    if '..' in operand:
        first, last = (int(r.strip()[1:]) for r in operand.split('..'))
        return [f'v{n}' for n in range(first, last + 1)]
    return [r.strip() for r in operand.split(',') if r.strip()]


def count_dex(lines, keys=DIAGNOSTIC_KEYS, calls=tuple(FORBIDDEN_CALLS), requests=tuple(ACCOUNTING_REQUESTS),
              features=FEATURE_FLAGS) -> dict:
    """Counts in `dexdump -d` lines: `const-string` loads of each key, references to each call, `const-class`
    loads of each feature's class, and for each request name the methods that load it with the map keys they set."""
    strings = re.compile(r'\bconst-string(?:/jumbo)? v\d+, "(' + '|'.join(map(re.escape, keys)) + r')"')
    found_strings: Counter = Counter()
    found_calls: Counter = Counter()
    found_classes: Counter = Counter()
    found_requests: dict = {name: [] for name in requests}
    method, loaded, map_keys, names = None, {}, set(), set()

    def close_method():
        for name in names:
            found_requests[name].append(dict(method=method, keys=sorted(map_keys)))

    for line in lines:
        if header := METHOD.search(line):
            close_method()
            method, loaded, map_keys, names = header[1], {}, set(), set()
            continue
        if 'const-string' in line and (match := strings.search(line)):
            found_strings[match[1]] += 1
        for call in calls:
            if call in line:
                found_calls[call] += 1
        if 'const-class' in line:
            for name, (target, _) in features.items():
                if line.rstrip().split(' // ')[0].endswith(f', {target}'):
                    found_classes[name] += 1
        if (constant := CONST_STRING.search(line)):
            loaded[constant[1]] = constant[2]
            if constant[2] in found_requests:
                names.add(constant[2])
            continue
        if not (instruction := INSTRUCTION.search(line)):
            continue
        opcode, invoked, first = instruction[1], instruction[2], instruction[3]
        if invoked is not None and KEY_VALUE_CALL in line:
            used = registers(invoked)
            key = used[0] if opcode.startswith('invoke-static') else (used[1] if len(used) > 1 else None)
            if key in loaded:
                map_keys.add(loaded[key])
        elif first and not opcode.startswith(READS_FIRST):
            loaded.pop(first, None)
    close_method()
    return dict(const_strings={key: found_strings[key] for key in keys}, calls={call: found_calls[call] for call in calls},
                features={name: found_classes[name] for name in features}, requests=found_requests)


def dex_counts(apk: Path, work: Path) -> dict:
    dexdump = build_tool('dexdump')
    totals = dict(const_strings=Counter(), calls=Counter(), features=Counter())
    requests: dict = {name: [] for name in ACCOUNTING_REQUESTS}
    with zipfile.ZipFile(apk) as archive:
        names = sorted(n for n in archive.namelist() if re.fullmatch(r'classes\d*\.dex', n))
        if not names:
            raise SetupError(f'{apk} has no classes*.dex')
        for name in names:
            archive.extract(name, work)
            with subprocess.Popen([dexdump, '-d', str(work / name)], stdout=subprocess.PIPE,
                                  stderr=subprocess.DEVNULL, text=True, errors='replace') as process:
                counts = count_dex(process.stdout)
            if process.returncode:
                raise SetupError(f'dexdump failed on {name} of {apk} ({process.returncode})')
            for kind in totals:
                totals[kind].update(counts[kind])
            for request, found in counts['requests'].items():
                requests[request] += found
            (work / name).unlink()
    return dict(dex_files=names, const_strings={k: totals['const_strings'][k] for k in DIAGNOSTIC_KEYS},
                calls={c: totals['calls'][c] for c in FORBIDDEN_CALLS},
                features={f: totals['features'][f] for f in FEATURE_FLAGS}, requests=requests)


def feature_values(dex: dict) -> dict[str, bool]:
    return {name: count > 0 for name, count in dex.get('features', {}).items()}


def dex_problems(candidate: dict, announced: dict[str, bool] | None = None) -> list[str]:
    """Failures of the candidate's bytecode; `announced` is each feature flag's value the release notes need."""
    problems = [f'diagnostic key "{key}" is not a const-string in the candidate (R8 removed or renamed it)'
                for key, count in candidate['const_strings'].items() if count == 0]
    problems += [f'{call} is referenced {count} time(s): {FORBIDDEN_CALLS[call]}'
                 for call, count in candidate['calls'].items() if count]
    for request, expected in ACCOUNTING_REQUESTS.items():
        found = candidate.get('requests', {}).get(request, [])
        if len(found) != 1:
            problems.append(f'download count request "{request}" is loaded in {len(found)} methods, expected 1 '
                            f'({", ".join(f["method"] for f in found) or "R8 removed or renamed it"})')
        elif found[0]['keys'] != sorted(expected):
            problems.append(f'download count request "{request}" sends keys {found[0]["keys"]}, expected '
                            f'{sorted(expected)} ({found[0]["method"]})')
    values = feature_values(candidate)
    for name, wanted in sorted((announced or {}).items()):
        if values.get(name) != wanted:
            target, where = FEATURE_FLAGS[name]
            problems.append(f'feature {name} is {"on" if values.get(name) else "off"} in the candidate but the release '
                            f'notes need it {"on" if wanted else "off"} ({where}; const-class {target})')
    return problems


# --- manifest -----------------------------------------------------------------------

def attr(element: ET.Element, name: str) -> str | None:
    return element.get(ANDROID + name)


def describe(element: ET.Element) -> str:
    """One element as `tag name k=v ...`, attributes sorted, children inlined; stable across builds."""
    attrs = ' '.join(f'{k.removeprefix(ANDROID)}={v}' for k, v in sorted(element.attrib.items()))
    inner = ' '.join(describe(child) for child in element)
    return f'{element.tag}[{attrs}{" " + inner if inner else ""}]'


def manifest_facts(xml_text: str) -> dict:
    root = ET.fromstring(xml_text)
    application = root.find('application')
    components = list(application) if application is not None else []
    code = attr(root, 'versionCode')
    return dict(
        version_code=int(code) if code and code.isdigit() else None,
        version_name=attr(root, 'versionName'),
        permissions=sorted(attr(e, 'name') for e in root if e.tag in PERMISSION_TAGS),
        permission_entries={attr(e, 'name'): sorted(describe(x) for x in root if x.tag in PERMISSION_TAGS
                                                    and attr(x, 'name') == attr(e, 'name'))
                            for e in root if e.tag in PERMISSION_TAGS},
        features={attr(e, 'name') or f'glEsVersion={attr(e, "glEsVersion")}': attr(e, 'required') != 'false'
                  for e in root if e.tag == 'uses-feature'},
        queries=sorted(describe(child) for q in root.findall('queries') for child in q),
        receivers=sorted(describe(e) for e in components if e.tag == 'receiver'),
        metadata=metadata(root),
    )


def manifest_problems(previous: dict, candidate: dict, expected: set[str]) -> tuple[list[str], list[str]]:
    """(failures, other changes). `expected` names permission changes as +NAME (added) or -NAME (removed)."""
    problems, changes = [], []
    added = set(candidate['permissions']) - set(previous['permissions'])
    removed = set(previous['permissions']) - set(candidate['permissions'])
    found = {f'+{p}' for p in added} | {f'-{p}' for p in removed}
    problems += [f'permission {OPTION[c[0]][0]}: {c[1:]} (name it with --permission-{OPTION[c[0]][0]} {c[1:]} '
                 'once the store declarations match)' for c in sorted(found - expected)]
    problems += [f'--permission-{OPTION[c[0]][0]} {c[1:]} is given but the permission is {OPTION[c[0]][1]}'
                 for c in sorted(expected - found)]
    for name in sorted(set(candidate['permission_entries']) & set(previous['permission_entries'])):
        if (before := previous['permission_entries'][name]) != (after := candidate['permission_entries'][name]):
            changes.append(f'permission attributes changed: {name}: {before} -> {after}')
    problems += advertising_id_problems(candidate['metadata'], candidate['permissions'])
    for name, required in sorted(candidate['features'].items()):
        before = previous['features'].get(name)
        if required and not before:
            problems.append(f'uses-feature {name} is now required: devices without it can no longer install the app')
        elif before is None:
            changes.append(f'uses-feature added (not required): {name}')
        elif before and not required:
            changes.append(f'uses-feature no longer required: {name}')
    changes += [f'uses-feature removed: {name}' for name in sorted(set(previous['features']) - set(candidate['features']))]
    for kind in ('queries', 'receivers'):
        changes += [f'{kind} added: {e}' for e in sorted(set(candidate[kind]) - set(previous[kind]))]
        changes += [f'{kind} removed: {e}' for e in sorted(set(previous[kind]) - set(candidate[kind]))]
    return problems, changes


def apkanalyzer() -> str:
    """The SDK's own apkanalyzer: one installed elsewhere (Homebrew) cannot find the SDK's build tools."""
    sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if not sdk:
        raise SetupError('Set ANDROID_HOME to the Android SDK.')
    tool = Path(sdk) / 'cmdline-tools/latest/bin/apkanalyzer'
    if not tool.exists():
        raise SetupError(f'{tool} is missing: install the SDK command-line tools (cmdline-tools;latest)')
    return str(tool)


def manifest_text(apk: Path) -> str:
    result = subprocess.run([apkanalyzer(), 'manifest', 'print', str(apk)], capture_output=True, text=True, timeout=300)
    if result.returncode:
        raise SetupError(f'apkanalyzer could not read the manifest of {apk}: {result.stderr.strip()}')
    return result.stdout


# --- run ------------------------------------------------------------------------------

def read_build(source: Path, work: Path) -> dict:
    work.mkdir(parents=True, exist_ok=True)
    apk = universal_apk(source.resolve(), work)
    (work / 'AndroidManifest.xml').write_text(manifest := manifest_text(apk))
    facts = manifest_facts(manifest)
    return dict(source=str(source), apk_sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
                version_code=facts['version_code'], version_name=facts['version_name'],
                manifest=facts, dex=dex_counts(apk, work))


def check(previous: dict, candidate: dict, expected: set[str], announced: dict[str, bool] | None = None) -> dict:
    problems = dex_problems(candidate['dex'], announced)
    manifest_failures, changes = manifest_problems(previous['manifest'], candidate['manifest'], expected)
    problems += manifest_failures
    unread = [name for name, build in (('previous', previous), ('candidate', candidate)) if build['version_code'] is None]
    if unread:
        problems += [f'the {name} build\'s manifest has no readable versionCode' for name in unread]
    elif candidate['version_code'] <= previous['version_code']:
        problems.append(f'candidate version {candidate["version_code"]} is not newer than {previous["version_code"]}')
    return dict(passed=not problems, problems=problems, manifest_changes=changes)


def summary_lines(name: str, build: dict) -> list[str]:
    lines = [f'{name}: {build["version_name"]} ({build["version_code"]}) {build["source"]}']
    lines += [f'  call {call}: {count}' for call, count in build['dex']['calls'].items()]
    lines += [f'  const-string "{key}": {count}' for key, count in build['dex']['const_strings'].items()]
    for name, count in build['dex'].get('features', {}).items():
        target = FEATURE_FLAGS[name][0].rsplit('/', 1)[-1].rstrip(';')
        lines.append(f'  feature {name}: {"on" if count else "off"} (const-class {target}: {count})')
    for request, found in build['dex'].get('requests', {}).items():
        lines.append(f'  request "{request}": ' + ('; '.join(f'{f["method"]} sends {", ".join(f["keys"]) or "no keys"}'
                                                              for f in found) or 'not found'))
    lines.append(f'  permissions ({len(build["manifest"]["permissions"])}): {", ".join(build["manifest"]["permissions"])}')
    return lines


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--candidate', type=Path, required=True, help='the release candidate: .aab, universal .apks or .apk')
    parser.add_argument('--previous', type=Path, required=True, help='the last published build, same formats')
    parser.add_argument('--out', type=Path, required=True, help='new folder for report.json, manifests and the diff')
    for sign, (kind, _) in OPTION.items():
        parser.add_argument(f'--permission-{kind}', action='append', default=[], metavar='NAME',
                            help=f'a permission the candidate {"adds" if sign == "+" else "removes"} on purpose; '
                                 'repeat for each')
    for value in ('on', 'off'):
        parser.add_argument(f'--feature-{value}', action='append', default=[], metavar='NAME',
                            choices=sorted(FEATURE_FLAGS),
                            help=f'a feature flag the release notes need {value} in the candidate; repeat for each '
                                 f'(one of {", ".join(sorted(FEATURE_FLAGS))})')
    args = parser.parse_args(argv)
    expected = {f'+{name}' for name in args.permission_added} | {f'-{name}' for name in args.permission_removed}
    if both := set(args.feature_on) & set(args.feature_off):
        parser.error(f'{", ".join(sorted(both))} is named both on and off')
    announced = {name: True for name in args.feature_on} | {name: False for name in args.feature_off}
    if args.out.exists() and any(args.out.iterdir()):
        parser.error(f'{args.out} is not empty; give each run its own folder')
    args.out.mkdir(parents=True, exist_ok=True)
    try:
        with tempfile.TemporaryDirectory() as tmp:
            builds = {}
            for name, source in (('previous', args.previous), ('candidate', args.candidate)):
                if not source.is_file():
                    raise SetupError(f'{source} does not exist')
                builds[name] = read_build(source, Path(tmp) / name)
                shutil.copy(Path(tmp) / name / 'AndroidManifest.xml', args.out / f'manifest-{name}.xml')
    except (SetupError, subprocess.SubprocessError, OSError, zipfile.BadZipFile, ET.ParseError) as error:
        print(f'bundle check could not run: {error}', file=sys.stderr)
        (args.out / 'setup-error.txt').write_text(f'{error}\n')
        return 2
    verdict = check(builds['previous'], builds['candidate'], expected, announced)
    (args.out / 'manifest.diff').write_text(''.join(difflib.unified_diff(
        (args.out / 'manifest-previous.xml').read_text().splitlines(True),
        (args.out / 'manifest-candidate.xml').read_text().splitlines(True), 'previous', 'candidate')))
    summary = summary_lines('previous', builds['previous']) + summary_lines('candidate', builds['candidate'])
    summary += [f'manifest change: {c}' for c in verdict['manifest_changes']]
    summary += [f'FAIL {p}' for p in verdict['problems']] or ['PASS']
    (args.out / 'summary.txt').write_text('\n'.join(summary) + '\n')
    (args.out / 'report.json').write_text(json.dumps(dict(builds=builds, **verdict), indent=1, ensure_ascii=False) + '\n')
    print('\n'.join(summary))
    return 0 if verdict['passed'] else 1


if __name__ == '__main__':
    sys.exit(main())
