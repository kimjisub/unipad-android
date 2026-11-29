#!/usr/bin/env python3
"""Record a real UniPack's pads at the lent emulator's external output.

The same screen test, clock session and recorder as `run_audio_output.py`, but the screen opens
the given pack archive instead of the pinned fixture, and each case names a pad by its keySound
position. One invocation is one round of one pack archive; the output folder keeps the whole
stream, each case's window, the screen events (with every play request the engine received and the
pack's sound loading result) and the commands. A sound that did not load fails the round (exit 2);
a case the recorder cannot vouch for leaves it unconfirmed (exit 3). Judging the sound itself, such
as comparing two encodings of the same pack, is left to the caller.

Cases file: a JSON list of objects with `name`, `chain`, `x`, `y` (1-based, as in keySound),
`hold_ms` (up to 30 s), `window_s` (recorded from 0.75 s before the press, at least until the
release) and `gap_s` (quiet after the case, at least the rest of its window).
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import subprocess
import uuid
import zipfile

import run_audio_output as runner

PACK_FILE = 'audio-output-pack.zip'
NAME = re.compile(r'[A-Za-z0-9_.-]{1,80}')
# A case's window is written as <name>.wav beside the round's own files.
RESERVED_NAMES = {'stream'}
HOLD_LIMIT_MS = 30_000
# Every case window starts this long before the press.
PRE_ROLL_S = .75
# The screen test's message when not one sound of the pack loaded.
NO_SOUND_LOADED = 'No sound of the pack loaded'
# Recording time kept beyond the planned cases for screen start-up and the final postroll.
RECORD_MARGIN_S = 40
# devices.py record keeps at most this much of one stream.
RECORDER_LIMIT_S = 120


def pack_grid(archive: Path) -> tuple[int, int]:
    """Rows and columns from the pack's `info` (buttonX, buttonY), at the root or in one folder."""
    with zipfile.ZipFile(archive) as pack:
        infos = sorted((n for n in pack.namelist() if n == 'info' or n.endswith('/info')), key=lambda n: n.count('/'))
        if not infos:
            raise ValueError('pack archive has no info file')
        text = pack.read(infos[0]).decode('utf-8-sig', 'replace')
        fields = {key.strip(): value.strip() for key, value in
                  (line.split('=', 1) for line in text.splitlines() if '=' in line)}
    return int(fields['buttonX']), int(fields['buttonY'])


def screen_cases(cases: list[dict], grid: tuple[int, int]) -> list[dict]:
    """Turn keySound positions into the screen test's commands (pads in row-major order)."""
    rows, columns = grid
    names = [case['name'] for case in cases]
    if (len(set(names)) != len(names) or not all(NAME.fullmatch(name) for name in names)
            or RESERVED_NAMES & set(names)):
        raise ValueError(f'case names must be unique file-safe names other than {sorted(RESERVED_NAMES)}')
    result = []
    for case in cases:
        x, y, chain, hold_ms = case['x'], case['y'], case['chain'], int(case['hold_ms'])
        window_s, gap_s = float(case['window_s']), float(case['gap_s'])
        if not (1 <= x <= rows and 1 <= y <= columns and chain >= 1):
            raise ValueError(f"{case['name']}: pad {x},{y} is outside the {rows}x{columns} pack")
        if not 0 <= hold_ms <= HOLD_LIMIT_MS:
            raise ValueError(f"{case['name']}: hold_ms must be within 0..{HOLD_LIMIT_MS}")
        after_release = window_s - PRE_ROLL_S - hold_ms / 1000
        if after_release < 0:
            raise ValueError(f"{case['name']}: the window ends before the pad is released")
        # The quiet after a case must outlast its window, or the next case sounds inside it.
        if gap_s + 1e-9 < after_release:
            raise ValueError(f"{case['name']}: gap_s {gap_s} is shorter than the {after_release:.3f} s left of its window")
        command = {'pads': [(x - 1) * columns + (y - 1)], 'hold_ms': hold_ms, 'chain': chain}
        result.append({'name': case['name'], 'rule': 'pack', 'pack_case': case, 'command': command,
                       'window_s': window_s, 'gap_s': gap_s})
    return result


def sound_load_result(recordings: list[dict], instrument_text: str) -> dict:
    """The pack's sound loading as the screen reported it with each event."""
    if NO_SOUND_LOADED in instrument_text:
        return {'name': 'soundLoad', 'status': 'failed', 'error': 'no sound of the pack loaded'}
    reports = [r['event']['sound_load'] for r in recordings if (r.get('event') or {}).get('sound_load')]
    if not reports:
        return {'name': 'soundLoad', 'status': 'environment_unconfirmed', 'error': 'no event reported the sound loading'}
    report = reports[0]
    return {'name': 'soundLoad', 'status': 'failed' if report['failures'] else 'passed', 'sound_load': report}


def planned_seconds(cases: list[dict]) -> int:
    seconds = int(sum(case['window_s'] + case['gap_s'] + 2 for case in cases)) + RECORD_MARGIN_S
    if seconds > RECORDER_LIMIT_S:
        raise ValueError(f'cases need {seconds} s of recording; the recorder stops at {RECORDER_LIMIT_S} s, split them')
    return seconds


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--devices-tool', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--apk', required=True, type=Path)
    parser.add_argument('--test-apk', required=True, type=Path)
    parser.add_argument('--pack', required=True, type=Path, help='UniPack archive the screen opens')
    parser.add_argument('--cases', required=True, type=Path, help='JSON list of pad cases')
    args = parser.parse_args()
    args.block_playback = False
    args.loading_order = False
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=True)
    if any(out.iterdir()):
        parser.error('output folder must be empty; preserve and attach the previous round first')
    cases = screen_cases(json.loads(args.cases.read_text()), pack_grid(args.pack))
    pack_sha = runner.sha(args.pack)

    def prepare(adb):
        staged = f'/data/local/tmp/{uuid.uuid4().hex}.zip'
        adb('push', str(args.pack), staged, timeout=120)
        try:
            # A freshly installed app has no files folder until it first runs.
            adb('shell', 'run-as', runner.PACKAGE, 'mkdir', '-p', 'files')
            adb('shell', 'run-as', runner.PACKAGE, 'cp', staged, f'files/{PACK_FILE}')
        finally:
            adb('shell', 'rm', '-f', staged, check=False)

    try:
        recordings, failure, instrument_exit = runner.collect_round(
            args, out, cases, validate=lambda: None,
            metadata_extra={'pack': str(args.pack), 'pack_sha256': pack_sha, 'cases': cases},
            instrument_extra=('-e', 'audioPack', PACK_FILE), prepare=prepare,
            record_seconds=planned_seconds(cases))
    except Exception as error:
        recordings, failure, instrument_exit = [], f'{type(error).__name__}: {error}', None
    finally:
        # The staged copy is not part of any later round.
        subprocess.run(['adb', '-s', args.serial, 'shell', 'run-as', runner.PACKAGE, 'rm', '-f', f'files/{PACK_FILE}'],
                       capture_output=True, timeout=30)
    results = []
    for record in recordings:
        played = (record.get('event') or {}).get('plays') or []
        error = record.get('environment_error') or (None if played else 'the press started no sound')
        results.append({'name': record['name'], 'status': 'environment_unconfirmed' if error else 'captured',
                        **({'environment_error': error} if error else {}), 'plays': played,
                        'capture': record.get('capture', {})})
    collected = {r['name'] for r in results}
    results += [{'name': c['name'], 'status': 'environment_unconfirmed',
                 'environment_error': 'case was not collected: ' + (failure or 'screen run stopped')}
                for c in cases if c['name'] not in collected]
    instrument_text = (out/'instrumentation.txt').read_text() if (out/'instrumentation.txt').exists() else ''
    if failure or instrument_exit != 0 or 'OK (1 test)' not in instrument_text:
        results.append({'name': 'screenAndRecorderComplete', 'status': 'environment_unconfirmed',
                        'error': failure or 'screen run did not finish all requested cases'})
    results.append(sound_load_result(recordings, instrument_text))
    # A sound that did not load is a finding about the pack, never an unconfirmed round to retry.
    exit_code = (2 if any(r['status'] == 'failed' for r in results) else
                 3 if any(r['status'] == 'environment_unconfirmed' for r in results) else 0)
    (out/'results.json').write_text(json.dumps({'pack_sha256': pack_sha, 'exit_code': exit_code,
                                                'results': results}, indent=2) + '\n')
    for result in results:
        print(result['name'] + ': ' + result['status'])
    print('exit', exit_code)
    return exit_code


if __name__ == '__main__':
    raise SystemExit(main())
