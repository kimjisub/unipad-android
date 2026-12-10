"""Verify the upgrade check's seeding and its verdict on before/after snapshots."""
import contextlib
import copy
import hashlib
import io
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest import mock
import wave

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import upgrade_check as uc  # noqa: E402

PREFS_419 = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <int name="SortMethod" value="0" />
    <boolean name="SortOrder" value="false" />
    <boolean name="SlideMode" value="true" />
    <long name="PrevStoreCount" value="78" />
    <string name="SelectedTheme">com.kimjisub.launchpad</string>
</map>
"""
SCHEMA = ('CREATE TABLE `Unipack` (`id` TEXT NOT NULL, `bookmark` INTEGER NOT NULL, `openCount` INTEGER NOT NULL, '
          '`lastOpenedAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))')


def snapshot(trace=None):
    created = {p['id']: 1_792_979_540_000 + i for i, p in enumerate(uc.PACKS)}
    prefs = uc.seeded_prefs(uc.parse_prefs(PREFS_419), trace)
    return dict(db=dict(user_version=2, rows=uc.expected_rows(created)), prefs=prefs,
                files={f'{p["id"]}/info': 'aa' for p in uc.PACKS} | {'upgrade_check_a/sounds/silence.wav': 'bb'},
                titles=sorted(p['title'] for p in uc.PACKS))


class PrefsTest(unittest.TestCase):
    def test_round_trip_keeps_every_type(self):
        prefs = uc.parse_prefs(PREFS_419)
        self.assertEqual(prefs['SortMethod'], ('int', 0))
        self.assertEqual(prefs['SortOrder'], ('boolean', False))
        self.assertEqual(prefs['PrevStoreCount'], ('long', 78))
        self.assertEqual(prefs['SelectedTheme'], ('string', 'com.kimjisub.launchpad'))
        self.assertEqual(uc.parse_prefs(uc.render_prefs(prefs)), prefs)

    def test_missing_file_is_empty(self):
        self.assertEqual(uc.parse_prefs(None), {})
        self.assertEqual(uc.parse_prefs(''), {})

    def test_seed_sets_each_trace_state_and_keeps_other_keys(self):
        existing = uc.parse_prefs(PREFS_419) | {uc.TRACE_KEY: ('boolean', True)}
        self.assertNotIn(uc.TRACE_KEY, uc.seeded_prefs(existing, None))
        self.assertEqual(uc.seeded_prefs(existing, False)[uc.TRACE_KEY], ('boolean', False))
        self.assertEqual(uc.seeded_prefs({}, True)[uc.TRACE_KEY], ('boolean', True))
        self.assertEqual(uc.seeded_prefs(existing, None)['PrevStoreCount'], ('long', 78))
        for key, value in uc.SEEDED_PREFS.items():
            self.assertEqual(uc.seeded_prefs({}, None)[key], value)

    def test_seeded_settings_must_be_read_back_by_the_older_build(self):
        for trace in uc.SCENARIOS.values():
            self.assertEqual(uc.seed_mismatches(uc.seeded_prefs(uc.parse_prefs(PREFS_419), trace), trace), [])
        rewritten = uc.seeded_prefs({}, False) | {'SlideMode': ('boolean', False)}
        self.assertEqual(len(uc.seed_mismatches(rewritten, False)), 1)
        self.assertIn('SlideMode', uc.seed_mismatches(rewritten, False)[0])
        self.assertIn(uc.TRACE_KEY, uc.seed_mismatches(uc.seeded_prefs({}, None), False)[0])
        self.assertIn('seeded absent', uc.seed_mismatches(uc.seeded_prefs({}, True), None)[0])


class DatabaseTest(unittest.TestCase):
    def test_seeded_rows_read_back_as_expected(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / uc.DB_NAME
            conn = sqlite3.connect(path)
            conn.execute(SCHEMA)
            conn.execute('PRAGMA user_version = 2')
            created = {}
            for i, pack in enumerate(uc.PACKS):
                created[pack['id']] = 1000 + i
                conn.execute('INSERT INTO Unipack VALUES (?, 0, 0, NULL, ?)', (pack['id'], 1000 + i))
            uc.seed_rows(conn)
            conn.close()
            db = uc.read_db(path)
        self.assertEqual(db['user_version'], 2)
        self.assertEqual(db['rows'], uc.expected_rows(created))
        self.assertEqual(sum(r['bookmark'] for r in db['rows'].values()), 1)
        self.assertEqual(sum(r['openCount'] for r in db['rows'].values()), 3)


class CompareTest(unittest.TestCase):
    def test_identical_snapshots_pass_for_every_trace_state(self):
        for trace in uc.SCENARIOS.values():
            self.assertEqual(uc.compare(snapshot(trace), snapshot(trace), trace), [])

    def test_new_settings_keys_and_higher_database_version_are_allowed(self):
        after = snapshot(True)
        after['prefs']['Watermark'] = ('boolean', True)
        after['db']['user_version'] = 3
        self.assertEqual(uc.compare(snapshot(True), after, True), [])

    def assert_one_problem(self, after, trace, text):
        problems = uc.compare(snapshot(trace), after, trace)
        self.assertEqual(len(problems), 1, problems)
        self.assertIn(text, problems[0])

    def test_each_loss_is_reported(self):
        cases = []
        lost_file = snapshot(); del lost_file['files']['upgrade_check_a/info']; cases.append((lost_file, 'pack files differ'))
        changed = snapshot(); changed['files']['upgrade_check_a/info'] = 'cc'; cases.append((changed, "changed ['upgrade_check_a/info']"))
        bookmark = snapshot(); bookmark['db']['rows']['upgrade_check_a']['bookmark'] = 0; cases.append((bookmark, 'row upgrade_check_a'))
        count = snapshot(); count['db']['rows']['upgrade_check_b']['openCount'] = 0; cases.append((count, 'row upgrade_check_b'))
        row = snapshot(); del row['db']['rows']['upgrade_check_c']; cases.append((row, 'after None'))
        wiped = snapshot(); wiped['db']['user_version'] = 1; cases.append((wiped, 'version went down'))
        sort = snapshot(); sort['prefs']['SortMethod'] = ('int', 4); cases.append((sort, 'setting SortMethod'))
        slide = snapshot(); del slide['prefs']['SlideMode']; cases.append((slide, 'setting SlideMode'))
        listed = snapshot(); listed['titles'] = listed['titles'][:2]; cases.append((listed, 'not listed on screen'))
        for after, text in cases:
            with self.subTest(text):
                self.assert_one_problem(after, None, text)

    def test_trace_setting_changes_are_reported(self):
        flipped = snapshot(False)
        flipped['prefs'][uc.TRACE_KEY] = ('boolean', True)
        self.assert_one_problem(flipped, False, f'setting {uc.TRACE_KEY}')
        written = snapshot(None)
        written['prefs'][uc.TRACE_KEY] = ('boolean', True)
        self.assert_one_problem(written, None, 'written by opening the app')

    def test_unreadable_database_and_failed_start_are_reported(self):
        after = snapshot()
        after['db'] = dict(error='UniPad.db cannot be read: no such column: openCount')
        self.assert_one_problem(after, None, 'no such column')
        problems = uc.compare(snapshot(), snapshot(), None, ['after the upgrade, app stopped right after opening'])
        self.assertEqual(problems, ['after the upgrade, app stopped right after opening'])

    def test_a_row_that_appears_is_reported(self):
        after = snapshot()
        after['db']['rows']['other'] = copy.deepcopy(after['db']['rows']['upgrade_check_c'])
        self.assert_one_problem(after, None, 'row other appeared')


class DeviceOutputTest(unittest.TestCase):
    def test_file_hashes_are_relative_to_the_pack_folder(self):
        listing = ('ab12  /data/media/0/Android/data/p/files/UniPack/upgrade_check_a/keyLED/1 1 1 1\n'
                   'cd34  /data/media/0/Android/data/p/files/UniPack/upgrade_check_a/info\n')
        self.assertEqual(uc.file_hashes(listing, '/data/media/0/Android/data/p/files/UniPack'),
                         {'upgrade_check_a/keyLED/1 1 1 1': 'ab12', 'upgrade_check_a/info': 'cd34'})

    def test_app_events_match_only_the_package(self):
        package = 'com.kimjisub.launchpad'
        lines = '\n'.join([
            'E AndroidRuntime: Process: com.kimjisub.launchpad, PID: 5136',
            'E AndroidRuntime: Process: com.kimjisub.launchpad.dev, PID: 7000',
            'F DEBUG   : pid: 5136, tid: 5150, name: RenderThread  >>> com.kimjisub.launchpad <<<',
            'I am_crash: [5136,0,com.kimjisub.launchpad,948452932,java.lang.IllegalStateException]',
            'I am_anr  : [0,5136,com.kimjisub.launchpad,953695812,Input dispatching timed out]',
            'I am_anr  : [0,7000,com.kimjisub.launchpad.dev,953695812,Input dispatching timed out]',
            'I am_proc_start: [0,5136,10208,com.kimjisub.launchpad,next-top-activity]',
            'I am_crash: [0,7100,com.android.systemui,1,java.lang.RuntimeException,com.kimjisub.launchpad gone]',
            'I am_crash: [0,5136,com.kimjisub.launchpad,948452932,java.lang.IllegalStateException]',
        ])
        self.assertEqual(len(uc.app_events(lines, package)), 5)
        self.assertEqual(uc.app_events('I am_proc_start: [0,5136,10208,com.kimjisub.launchpad,x]', package), [])

    def test_screen_texts_read_node_text(self):
        xml = ('<hierarchy><node text="Upgrade Check A"><node text="" /><node text="Upgrade Check B" /></node>'
               '</hierarchy>')
        self.assertEqual(uc.screen_texts(xml), {'Upgrade Check A', 'Upgrade Check B'})
        self.assertEqual(uc.screen_texts('ERROR: could not get idle state.'), set())


class BuildToolsTest(unittest.TestCase):
    def test_a_release_sorts_after_its_preview(self):
        names = ['37.0.0', '36.1.0', '37.0.0-rc1', '9.0.0', '37.0.0-rc2']
        self.assertEqual(sorted(names, key=uc.build_tools_order), ['9.0.0', '36.1.0', '37.0.0-rc1', '37.0.0-rc2', '37.0.0'])


class FakeDevice:
    """Records adb calls; answers the questions main() asks before the scenarios."""
    answers = {'getprop ro.build.version.sdk': '35', 'id -u': '0', 'settings get global airplane_mode_on': '0'}

    def __init__(self, serial=None):
        self.calls = []

    def __call__(self, *args, check=True, timeout=600):
        self.calls.append(args)
        return ''

    def sh(self, command, check=True):
        self.calls.append(('shell', command))
        return self.answers.get(command, '')

    def device_time(self):
        return '10-26 12:00:00.000'


class ScenarioTest(unittest.TestCase):
    def test_missing_seeded_backup_cannot_become_the_upgrade_baseline(self):
        before = snapshot()
        before['files'] = {f'{pack["id"]}/{name}': hashlib.sha256(content).hexdigest()
                           for pack in uc.PACKS
                           for name, content in uc.autoplay_files(pack.get('autoplay_backup')).items()}
        del before['files']['upgrade_check_b/autoPlay_2026_11_11-15_32_39']
        created = {key: row['createdAt'] for key, row in before['db']['rows'].items()}
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            with mock.patch.object(run, 'launch'), mock.patch.object(run, 'wait_for_rows', return_value=created), \
                    mock.patch.object(run, 'seed'), mock.patch.object(run, 'snapshot', return_value=before), \
                    mock.patch.object(run, 'events', return_value=[]):
                with self.assertRaisesRegex(uc.SetupError, 'seeded autoplay files: upgrade_check_b/autoPlay_'):
                    run.prepare(Path(tmp) / 'trace-absent', None)

    def test_a_newer_build_that_crashes_at_start_fails_the_check(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'com.kimjisub.launchpad', Path(tmp))
            after = snapshot(True)
            after['titles'] = []
            crash = 'E AndroidRuntime: Process: com.kimjisub.launchpad, PID: 5136'
            with mock.patch.object(run, 'prepare', return_value=snapshot(True)), \
                    mock.patch.object(run, 'launch', side_effect=uc.AppNotReady('com.kimjisub.launchpad stopped right after opening')), \
                    mock.patch.object(run, 'snapshot', return_value=after), \
                    mock.patch.object(run, 'events', return_value=[crash]) as events:
                result = run.scenario('trace-on', True)
            saved = json.loads((Path(tmp) / 'trace-on/result.json').read_text())
        self.assertFalse(result['passed'])
        self.assertEqual(saved['problems'], result['problems'])
        self.assertIn('after the upgrade, com.kimjisub.launchpad stopped right after opening', result['problems'][0])
        self.assertIn(f'crash or ANR: {crash}', result['problems'])
        events.assert_called_once_with('10-26 12:00:00.000')

    def test_an_empty_screen_dump_after_the_upgrade_fails_the_scenario_with_its_crash_lines(self):
        class EmptyAfterDevice(FakeDevice):
            def sh(self, command, check=True):
                self.calls.append(('shell', command))
                return '' if 'uiautomator dump' in command else self.answers.get(command, '')

        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(EmptyAfterDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            crash = '10-26 12:00:05.000  E ActivityManager: ANR in p'
            with mock.patch.object(run, 'prepare', return_value=snapshot()), \
                    mock.patch.object(run, 'upgrade', return_value=[]), mock.patch.object(run, 'screenshot'), \
                    mock.patch.object(run, 'read', return_value=PREFS_419), \
                    mock.patch.object(run, 'pull_db', return_value=snapshot()['db']), \
                    mock.patch.object(uc, 'file_hashes', return_value=snapshot()['files']), \
                    mock.patch.object(run, 'stop'), mock.patch.object(uc.time, 'sleep'), \
                    mock.patch.object(run, 'events', return_value=[crash]):
                result = run.scenario('trace-absent', None)
            written = json.loads((Path(tmp) / 'trace-absent' / 'result.json').read_text())
            with mock.patch.object(uc.time, 'sleep'), self.assertRaises(uc.EmptyScreenDump):
                run.snapshot(Path(tmp) / 'before-again')
        self.assertFalse(result['passed'])
        self.assertTrue(any(p.startswith('screen after the upgrade: uiautomator dump gave no screen hierarchy')
                            for p in result['problems']), result['problems'])
        self.assertIn(f'crash or ANR: {crash}', result['problems'])
        self.assertEqual(written['problems'], result['problems'])

    def test_a_newer_build_that_does_not_install_fails_the_check(self):
        class RefusingDevice(FakeDevice):
            def __call__(self, *args, check=True, timeout=600):
                raise uc.SetupError('INSTALL_FAILED_INVALID_APK')

        run = uc.UpgradeRun(RefusingDevice(), Path('old.apk'), Path('new.apk'), 'p', Path('.'))
        with mock.patch.object(run, 'launch') as launch:
            problems = run.upgrade()
        self.assertIn('did not install over the older one: INSTALL_FAILED_INVALID_APK', problems[0])
        launch.assert_not_called()


class MainTest(unittest.TestCase):
    def run_main(self, scenario, scenarios=('trace-on',)):
        identity = dict(package='com.kimjisub.launchpad', signers=['ab'], version_name='4.2.1')
        devices = []

        def make_device(serial):
            devices.append(FakeDevice())
            return devices[-1]

        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        out = Path(tmp.name) / 'out'
        with mock.patch.object(uc, 'universal_apk', side_effect=lambda source, work: source), \
                mock.patch.object(uc, 'apk_identity', side_effect=lambda apk: identity | dict(version_code=int(apk.stem))), \
                mock.patch.object(uc, 'Device', side_effect=make_device), \
                mock.patch.object(uc.UpgradeRun, 'scenario', side_effect=scenario), \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            code = uc.main(['--serial', 'emulator-5554', '--old', '118.apk', '--new', '120.apk', '--out', str(out),
                            *[arg for name in scenarios for arg in ('--scenario', name)]])
        return code, out, devices[0].calls

    def test_a_failed_scenario_exits_1_with_a_report(self):
        failed = dict(scenario='trace-on', passed=False, problems=['after the upgrade, app stopped'],
                      after=dict(db=dict(error='UniPad.db is missing'), prefs={}), pack_files=0)
        code, out, _ = self.run_main(lambda name, trace: failed)
        self.assertEqual(code, 1)
        self.assertFalse(json.loads((out / 'report.json').read_text())['passed'])

    def test_a_later_scenario_that_cannot_start_keeps_the_earlier_failure(self):
        failed = dict(scenario='trace-off', passed=False, problems=['crash or ANR: Process: com.kimjisub.launchpad'],
                      after=dict(db=dict(rows={}), prefs={}), pack_files=16)

        def run(name, trace):
            if name == 'trace-on':
                raise uc.SetupError('trace-on: the older build: did not reach its pack list within 90 s')
            return failed
        code, out, calls = self.run_main(run, scenarios=('trace-off', 'trace-on'))
        self.assertEqual(code, 1)
        report = json.loads((out / 'report.json').read_text())
        self.assertFalse(report['passed'])
        self.assertEqual([r['scenario'] for r in report['results']], ['trace-off'])
        self.assertIn('did not reach its pack list', report['not_run']['trace-on'])
        self.assertFalse((out / 'setup-error.txt').exists())
        self.assertIn(('uninstall', 'com.kimjisub.launchpad'), calls)

    def test_a_first_scenario_that_cannot_start_exits_2(self):
        def run(name, trace):
            raise uc.SetupError('the older build: did not reach its pack list within 90 s')
        code, out, _ = self.run_main(run, scenarios=('trace-off', 'trace-on'))
        self.assertEqual(code, 2)
        self.assertFalse((out / 'report.json').exists())

    def test_an_unexpected_error_exits_2_and_uninstalls_before_restoring_the_network(self):
        def broken(name, trace):
            raise sqlite3.OperationalError('database is locked')
        code, out, calls = self.run_main(broken)
        self.assertEqual(code, 2)
        self.assertIn('database is locked', (out / 'setup-error.txt').read_text())
        self.assertFalse((out / 'report.json').exists())
        uninstall = calls.index(('uninstall', 'com.kimjisub.launchpad'))
        self.assertGreater(calls.index(('shell', 'cmd connectivity airplane-mode disable')), uninstall)


class PackTest(unittest.TestCase):
    def test_device_seeding_includes_and_validates_every_autoplay_file(self):
        files = {}

        def put(local, remote, owner_of):
            files.update({f'{local.name}/{p.name}': hashlib.sha256(p.read_bytes()).hexdigest()
                          for p in local.iterdir() if p.is_file()})

        device = FakeDevice()
        device.put = put
        run = uc.UpgradeRun(device, Path('old.apk'), Path('new.apk'), 'p', Path('.'))
        with mock.patch.object(run, 'launch'), mock.patch.object(run, 'pull_db', return_value=snapshot()['db']):
            run.wait_for_rows(Path('.'))
        self.assertEqual(uc.autoplay_seed_mismatches(files), [])
        paths = sorted(p for p in files if Path(p).name.startswith('autoPlay'))
        self.assertEqual(len(paths), 5)
        for path in paths:
            for digest in (None, 'changed'):
                with self.subTest(file=path, digest=digest):
                    damaged = dict(files)
                    if digest is None:
                        del damaged[path]
                    else:
                        damaged[path] = digest
                    wrong = uc.autoplay_seed_mismatches(damaged)
                    self.assertEqual(len(wrong), 1, wrong)
                    self.assertIn(path, wrong[0])

    def test_mapping_fixtures_keep_the_original_in_both_backup_formats(self):
        with tempfile.TemporaryDirectory() as tmp:
            original = Path(tmp) / 'original'
            uc.write_pack(original, 'Original')
            original_bytes = (original / 'autoPlay').read_bytes()
            backups = set()
            for pack in uc.PACKS:
                root = Path(tmp) / pack['id']
                if backup := pack.get('autoplay_backup'):
                    uc.write_pack(root, pack['title'], backup)
                else:
                    uc.write_pack(root, pack['title'])
                if backup := pack.get('autoplay_backup'):
                    backups.add(backup)
                    self.assertEqual((root / backup).read_bytes(), original_bytes)
                    self.assertNotEqual((root / 'autoPlay').read_bytes(), original_bytes)
            self.assertEqual(backups, {'autoPlay_2026_11_11-15_32_39', 'autoPlay_previous'})

    def test_real_autoplay_file_changes_and_deletions_fail_the_upgrade(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / 'packs'
            for pack in uc.PACKS:
                if backup := pack.get('autoplay_backup'):
                    uc.write_pack(root / pack['id'], pack['title'], backup)
                else:
                    uc.write_pack(root / pack['id'], pack['title'])

            def files():
                return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
                        for p in root.rglob('*') if p.is_file()}

            before = snapshot()
            before['files'] = files()
            targets = sorted(p for p in before['files'] if Path(p).name.startswith('autoPlay'))
            self.assertEqual(len(targets), 5)
            self.assertEqual(uc.compare(before, copy.deepcopy(before), None), [])
            for target in targets:
                path = root / target
                saved = path.read_bytes()
                for action in ('changed', 'lost'):
                    with self.subTest(file=target, action=action):
                        if action == 'changed':
                            path.write_bytes(b'c 2\no 8 8\n')
                        else:
                            path.unlink()
                        after = copy.deepcopy(before)
                        after['files'] = files()
                        problems = uc.compare(before, after, None)
                        self.assertEqual(len(problems), 1, problems)
                        self.assertIn(f"{action} ['{target}']", problems[0])
                        run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp) / 'results')
                        name = f'{action}-{target.replace("/", "-")}'
                        with mock.patch.object(run, 'prepare', return_value=before), \
                                mock.patch.object(run, 'upgrade', return_value=[]), \
                                mock.patch.object(run, 'snapshot', return_value=after), \
                                mock.patch.object(run, 'events', return_value=[]):
                            result = run.scenario(name, None)
                        report = json.loads((run.out / name / 'result.json').read_text())
                        self.assertFalse(result['passed'])
                        self.assertEqual(report['problems'], problems)
                        path.write_bytes(saved)

    def test_pack_has_the_files_a_pack_needs(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / 'pack'
            uc.write_pack(root, 'Upgrade Check A')
            self.assertIn('title=Upgrade Check A\n', (root / 'info').read_text())
            self.assertEqual(len((root / 'keySound').read_text().splitlines()), 128)
            with wave.open(str(root / 'sounds/silence.wav')) as sound:
                self.assertEqual((sound.getnchannels(), sound.getframerate(), sound.getnframes()), (1, 44100, 441))
            self.assertTrue((root / 'keyLED/1 1 1 1').is_file())
            self.assertTrue((root / 'autoPlay').is_file())



def raw_halves(left, right, width=64, height=36, header=16):
    """`screencap` raw output: left half one grey level, right half another."""
    import struct
    row = bytes([left, left, left, 255]) * (width // 2) + bytes([right, right, right, 255]) * (width - width // 2)
    return struct.pack('<III', width, height, 1) + b'\0' * (header - 12) + row * height


class LegacyThemeTest(unittest.TestCase):
    def test_raw_screenshots_with_either_header_are_read(self):
        for header in (12, 16):
            width, height, pixels = uc.raw_screen(raw_halves(0, 200, header=header))
            self.assertEqual((width, height, len(pixels)), (64, 36, 64 * 36 * 4))
        with self.assertRaises(ValueError):
            uc.raw_screen(raw_halves(0, 200)[:-2])

    def test_signature_is_the_grey_level_of_each_block(self):
        signature = uc.screen_signature(raw_halves(0, 200), step=1)
        self.assertEqual(len(signature), 16 * 9)
        self.assertEqual(signature[:8], [0.0] * 8)
        self.assertEqual([round(v, 6) for v in signature[8:16]], [200.0] * 8)
        self.assertEqual(uc.screen_signature(raw_halves(0, 200), step=4)[:16], signature[:16])

    def test_the_migrated_screen_must_look_like_the_theme_and_not_the_default(self):
        skin, default = uc.screen_signature(raw_halves(30, 120)), uc.screen_signature(raw_halves(10, 10))
        nearly_skin = [value + 1 for value in skin]
        self.assertEqual(uc.theme_screen_problems(nearly_skin, default, skin, 'sskin'), [])
        problems = uc.theme_screen_problems(default, default, skin, 'sskin')
        self.assertIn('does not look like sskin', problems[0])
        between = [(a + b) / 2 for a, b in zip(skin, default)]
        self.assertTrue(uc.theme_screen_problems(between, default, skin, 'sskin'))

    def test_the_setting_must_become_the_bundled_id_and_the_folder_must_go(self):
        migrated = {uc.THEME_KEY: ('string', 'asset://sskin'), 'SortMethod': ('int', 0)}
        self.assertEqual(uc.legacy_theme_problems(migrated, False, 'sskin'), [])
        kept = uc.legacy_theme_problems({uc.THEME_KEY: ('string', 'zip://sskin')}, True, 'sskin')
        self.assertEqual(len(kept), 2)
        self.assertIn('expected asset://sskin', kept[0])
        self.assertIn('files/themes/sskin was not deleted', kept[1])
        self.assertIn('read None', uc.legacy_theme_problems({}, False, 'sskin')[0])

    def test_the_seeded_theme_folder_is_the_bundled_theme(self):
        self.assertTrue((uc.THEME_ASSETS / 'sskin' / 'theme.json').is_file())
        self.assertEqual(uc.LEGACY_THEMES, {'legacy-theme': 'sskin'})
        self.assertIn('legacy-theme', uc.SCENARIOS)

    def test_the_legacy_state_is_left_after_the_older_build_and_judged_after_the_upgrade(self):
        class ThemeDevice(FakeDevice):
            folder_left = False

            def exists(self, remote):
                return self.folder_left

        with tempfile.TemporaryDirectory() as tmp:
            device = ThemeDevice()
            run = uc.UpgradeRun(device, Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            order = []
            after = snapshot()
            after['prefs'] = {**after['prefs'], uc.THEME_KEY: ('string', 'asset://sskin')}
            with mock.patch.object(run, 'prepare', return_value=snapshot()), \
                    mock.patch.object(run, 'leave_legacy_theme', side_effect=lambda f, t: order.append(('leave', t))), \
                    mock.patch.object(run, 'upgrade', side_effect=lambda: order.append('upgrade') or []), \
                    mock.patch.object(run, 'snapshot', return_value=after), \
                    mock.patch.object(run, 'theme_screen', return_value=[]) as screen, \
                    mock.patch.object(run, 'events', return_value=[]):
                passed = run.scenario('legacy-theme', None)
                device.folder_left = True
                after['prefs'] = snapshot()['prefs']
                failed = run.scenario('legacy-theme', None)
                skipped = run.scenario('trace-absent', None)
        self.assertEqual(order[:2], [('leave', 'sskin'), 'upgrade'])
        self.assertTrue(passed['passed'], passed['problems'])
        self.assertFalse(failed['passed'])
        self.assertEqual(len(failed['problems']), 2)
        self.assertTrue(skipped['passed'])
        self.assertEqual(screen.call_count, 2)
        self.assertNotIn(('leave', 'sskin'), order[4:])

    def test_theme_checks_wait_for_a_newer_build_that_opened(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            with mock.patch.object(run, 'prepare', return_value=snapshot()), mock.patch.object(run, 'leave_legacy_theme'), \
                    mock.patch.object(run, 'upgrade', return_value=['after the upgrade, p stopped right after opening']), \
                    mock.patch.object(run, 'snapshot', return_value=snapshot()), \
                    mock.patch.object(run, 'theme_screen') as screen, mock.patch.object(run, 'events', return_value=[]):
                result = run.scenario('legacy-theme', None)
        self.assertEqual(result['problems'], ['after the upgrade, p stopped right after opening'])
        screen.assert_not_called()

    def test_play_screens_are_taken_migrated_then_default_then_chosen(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            settings = []
            shots = iter([uc.screen_signature(raw_halves(30, 120)), uc.screen_signature(raw_halves(10, 10)),
                          uc.screen_signature(raw_halves(31, 121))])
            with mock.patch.object(run, 'write_theme_setting', side_effect=lambda f, v: settings.append(v)), \
                    mock.patch.object(run, 'open_play', side_effect=lambda pack, png: next(shots)) as open_play:
                problems = run.theme_screen(Path(tmp), 'sskin')
        self.assertEqual(problems, [])
        self.assertEqual(settings, [None, 'asset://sskin'])
        self.assertEqual([c.args for c in open_play.call_args_list],
                         [('upgrade_check_a', Path(tmp) / f'play-{n}.png') for n in ('migrated', 'default', 'sskin')])

    def test_a_play_screen_that_does_not_open_fails_the_scenario_with_its_crash_lines(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            run.d.exists = lambda remote: False
            after = snapshot()
            after['prefs'] = {**after['prefs'], uc.THEME_KEY: ('string', 'asset://sskin')}
            crash = '10-26 12:00:05.000  E AndroidRuntime: Process: p, PID: 1234'
            stopped = uc.PlayNotReady('the play screen of upgrade_check_a did not open and come to rest within 30 s')
            with mock.patch.object(run, 'prepare', return_value=snapshot()), mock.patch.object(run, 'leave_legacy_theme'), \
                    mock.patch.object(run, 'upgrade', return_value=[]), mock.patch.object(run, 'snapshot', return_value=after), \
                    mock.patch.object(run, 'write_theme_setting') as setting, \
                    mock.patch.object(run, 'open_play', side_effect=stopped) as open_play, \
                    mock.patch.object(run, 'events', return_value=[crash]):
                result = run.scenario('legacy-theme', None)
                written = json.loads((Path(tmp) / 'legacy-theme' / 'result.json').read_text())
        self.assertFalse(result['passed'])
        self.assertEqual(result['problems'], [f'play screen with the migrated theme: {stopped}', f'crash or ANR: {crash}'])
        self.assertEqual(written['problems'], result['problems'])
        self.assertEqual(open_play.call_count, 1)
        setting.assert_not_called()

    def test_a_cut_off_capture_is_retried_until_the_screen_rests(self):
        class PlayDevice(FakeDevice):
            adb = ['adb']

            def sh(self, command, check=True):
                self.calls.append(('shell', command))
                return 'topResumedActivity=ActivityRecord{p/.activity.PlayActivity}' if 'dumpsys' in command else ''

        captures = iter([mock.Mock(returncode=0, stdout=raw_halves(0, 200)[:-2]), mock.Mock(returncode=1, stdout=b''),
                         mock.Mock(returncode=0, stdout=raw_halves(0, 200)),
                         mock.Mock(returncode=0, stdout=raw_halves(0, 200))])
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(PlayDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            with mock.patch.object(uc.time, 'sleep'), mock.patch.object(run, 'screenshot'), \
                    mock.patch.object(uc.subprocess, 'run', side_effect=lambda *a, **k: next(captures)):
                signature = run.open_play('upgrade_check_a', Path(tmp) / 'play.png')
        self.assertEqual(signature, uc.screen_signature(raw_halves(0, 200)))

    def test_a_play_screen_that_never_rests_is_an_app_failure(self):
        class PlayDevice(FakeDevice):
            adb = ['adb']

        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(PlayDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            clock = iter(range(0, 1000, 10))
            with mock.patch.object(uc.time, 'sleep'), mock.patch.object(uc.time, 'monotonic', side_effect=lambda: next(clock)), \
                    mock.patch.object(run, 'screenshot'), self.assertRaises(uc.PlayNotReady) as raised:
                run.open_play('upgrade_check_a', Path(tmp) / 'play.png')
        self.assertNotIsInstance(raised.exception, uc.SetupError)
        self.assertIn('did not open and come to rest', str(raised.exception))

    def test_the_theme_setting_is_written_beside_the_other_settings_and_read_back(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            written = {}

            def put(local, remote, owner_of):
                written['xml'] = local.read_text()
            run.d.put = put
            with mock.patch.object(run, 'read', side_effect=lambda remote: written.get('xml', PREFS_419)):
                run.write_theme_setting(Path(tmp) / 'w', 'zip://sskin')
                prefs = uc.parse_prefs(written['xml'])
                self.assertEqual(prefs[uc.THEME_KEY], ('string', 'zip://sskin'))
                self.assertEqual(prefs['PrevStoreCount'], ('long', 78))
                run.write_theme_setting(Path(tmp) / 'w', None)
                self.assertNotIn(uc.THEME_KEY, uc.parse_prefs(written['xml']))
            with mock.patch.object(run, 'read', return_value=PREFS_419), self.assertRaisesRegex(uc.SetupError, 'could not set'):
                run.write_theme_setting(Path(tmp) / 'w', 'zip://sskin')

    def test_an_empty_screen_dump_is_reported_as_such(self):
        run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path('.'))
        with mock.patch.object(uc.time, 'sleep'), self.assertRaisesRegex(uc.EmptyScreenDump, uc.SNAPSHOT_HELPER):
            run.screen()
        self.assertTrue(issubclass(uc.EmptyScreenDump, uc.SetupError))

    def test_the_snapshot_helper_is_stopped_before_the_scenarios(self):
        devices = []

        def make(serial):
            devices.append(FakeDevice())
            return devices[-1]
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(uc, 'Device', side_effect=make), \
                mock.patch.object(uc, 'universal_apk', side_effect=lambda source, work: source), \
                mock.patch.object(uc, 'apk_identity', side_effect=[dict(package='p', signers=['k'], version_code=1, version_name='a'),
                                                                   dict(package='p', signers=['k'], version_code=2, version_name='b')]), \
                mock.patch.object(uc.UpgradeRun, 'scenario', side_effect=uc.SetupError('stop here')), \
                contextlib.redirect_stderr(io.StringIO()):
            uc.main(['--serial', 's', '--old', 'o.apk', '--new', 'n.apk', '--out', f'{tmp}/out', '--scenario', 'legacy-theme'])
        self.assertIn(('shell', f'am force-stop {uc.SNAPSHOT_HELPER}'), devices[0].calls)


ORIGINAL_HASH = hashlib.sha256(uc.ORIGINAL_AUTOPLAY.encode()).hexdigest()
MAPPED_HASH = hashlib.sha256(uc.MAPPED_AUTOPLAY.encode()).hexdigest()
STORE = dict(code='_Small', folder='_Small', title='Small Store Pack', url='https://files.example/store/_Small.zip',
             size=10, archive_sha256='ff', local='/nonexistent')


def real_snapshot():
    """A snapshot of the real scenario before the upgrade: pack A mapped by the app, a Store pack and its row."""
    before = snapshot()
    before['files'] = {f'{p["id"]}/{name}': hashlib.sha256(content).hexdigest()
                       for p in uc.PACKS for name, content in uc.autoplay_files(p.get('autoplay_backup')).items()}
    before['files'] |= {'upgrade_check_a/autoPlay': MAPPED_HASH, 'upgrade_check_a/autoPlay_previous': ORIGINAL_HASH,
                        '_Small/info': 'a1', '_Small/Sounds/a.mp3': 'b2'}
    before['db']['rows']['_Small'] = dict(bookmark=0, openCount=0, lastOpenedAt=None, createdAt=1_792_979_540_009)
    before['titles'] = sorted(before['titles'] + [STORE['title']])
    return before


class RealAutofitTest(unittest.TestCase):
    def test_a_finished_mapping_by_the_app_is_accepted(self):
        self.assertEqual(uc.autofit_problems(real_snapshot()['files']), [])
        self.assertEqual(uc.autoplay_seed_mismatches(real_snapshot()['files'], uc.AUTOFIT_PACK), [])
        # Without naming the pack the app mapped, its changed autoPlay reads as a rewritten seed.
        self.assertIn('upgrade_check_a/autoPlay', uc.autoplay_seed_mismatches(real_snapshot()['files'])[0])

    def test_an_unmapped_or_half_saved_result_is_named(self):
        unchanged = real_snapshot()['files'] | {'upgrade_check_a/autoPlay': ORIGINAL_HASH}
        self.assertIn('was not changed by Auto Mapping', uc.autofit_problems(unchanged)[0])
        no_backup = real_snapshot()['files']
        del no_backup['upgrade_check_a/autoPlay_previous']
        self.assertIn('does not hold the original autoplay', uc.autofit_problems(no_backup)[0])
        unfinished = real_snapshot()['files'] | {'upgrade_check_a/.autoPlay.transaction/original': ORIGINAL_HASH}
        self.assertIn('left its save unfinished', uc.autofit_problems(unfinished)[0])

    def test_labels_are_found_by_text_or_description_and_pressed_at_their_centre(self):
        ui = ('<hierarchy><node text="" content-desc="Menu" enabled="true" bounds="[10,20][30,60]" />'
              '<node text="Auto Mapping…" enabled="true" bounds="[0,0][5,5]" />'
              '<node text="자동 맞춤" enabled="true" bounds="[100,200][300,220]" />'
              '<node text="Fit" enabled="false" bounds="[0,0][10,10]" /></hierarchy>')
        self.assertEqual(uc.find_label(ui, uc.AUTOFIT_LABELS['menu']), (20, 40))
        self.assertEqual(uc.find_label(ui, uc.AUTOFIT_LABELS['auto-mapping']), (200, 210))
        self.assertIsNone(uc.find_label(ui, uc.AUTOFIT_LABELS['fit']))
        self.assertIsNone(uc.find_label('ERROR: could not get idle state.', ('Menu',)))

    def test_the_autofit_screen_not_found_stops_the_run_with_exit_2_and_its_dump(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            clock = iter(range(0, 1000, 5))
            with mock.patch.object(uc.time, 'sleep'), mock.patch.object(uc.time, 'monotonic', side_effect=lambda: next(clock)), \
                    mock.patch.object(run, 'screenshot'), self.assertRaises(uc.SetupError) as raised:
                run.real_autofit(Path(tmp) / 'autofit')
            self.assertTrue((Path(tmp) / 'autofit' / 'menu.xml').exists())
        self.assertIn('no Menu / 메뉴 on the older build\'s play screen', str(raised.exception))
        self.assertIn('autofit/menu.xml', str(raised.exception))
        self.assert_exit(raised.exception, 2)

    def test_the_autofit_is_pressed_through_the_menu_and_waits_for_the_saved_backup(self):
        screens = iter([
            '<hierarchy><node content-desc="Menu" bounds="[0,0][10,10]" /></hierarchy>',
            '<hierarchy><node text="Auto Mapping" bounds="[0,20][100,40]" /></hierarchy>',
            '<hierarchy><node text="Cancel" bounds="[0,0][2,2]" /><node text="Fit" bounds="[50,50][70,60]" /></hierarchy>',
        ])
        listings = iter(['.autoPlay.transaction\nautoPlay\ninfo', 'autoPlay\nautoPlay_previous\ninfo'])

        class AutofitDevice(FakeDevice):
            def sh(self, command, check=True):
                self.calls.append(('shell', command))
                if 'uiautomator dump' in command:
                    return next(screens)
                return next(listings) if command.startswith('ls -a') else ''

        with tempfile.TemporaryDirectory() as tmp:
            device = AutofitDevice()
            device.pull = mock.Mock(return_value=True)
            run = uc.UpgradeRun(device, Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            with mock.patch.object(uc.time, 'sleep'), mock.patch.object(run, 'screenshot'):
                run.real_autofit(Path(tmp) / 'autofit')
        taps = [c[1] for c in device.calls if c[0] == 'shell' and c[1].startswith('input tap')]
        self.assertEqual(taps, ['input tap 5 5', 'input tap 50 30', 'input tap 60 55'])
        self.assertIn('am start -n p/.activity.PlayActivity', device.calls[0][1])
        self.assertEqual([c.args[0].rsplit('/', 1)[1] for c in device.pull.call_args_list], ['autoPlay', 'autoPlay_previous'])

    def test_a_mapping_that_is_never_saved_stops_the_run(self):
        class NeverSaved(FakeDevice):
            def sh(self, command, check=True):
                self.calls.append(('shell', command))
                if 'uiautomator dump' in command:
                    return ('<hierarchy><node content-desc="Menu" bounds="[0,0][10,10]" /><node text="Auto Mapping" '
                            'bounds="[0,0][10,10]" /><node text="Fit" bounds="[0,0][10,10]" /></hierarchy>')
                return 'autoPlay\ninfo' if command.startswith('ls -a') else ''

        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(NeverSaved(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            clock = iter(range(0, 1000, 5))
            with mock.patch.object(uc.time, 'sleep'), mock.patch.object(uc.time, 'monotonic', side_effect=lambda: next(clock)), \
                    mock.patch.object(run, 'screenshot'), self.assertRaisesRegex(uc.SetupError, 'did not save autoPlay_previous'):
                run.real_autofit(Path(tmp) / 'autofit')

    def assert_exit(self, error, code):
        """main() turns this error, raised by the first scenario, into `code`."""
        identity = dict(package='p', signers=['k'], version_name='a')
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(uc, 'Device', side_effect=lambda serial: FakeDevice()), \
                mock.patch.object(uc, 'universal_apk', side_effect=lambda source, work: source), \
                mock.patch.object(uc, 'apk_identity', side_effect=lambda apk: identity | dict(version_code=int(apk.stem))), \
                mock.patch.object(uc.UpgradeRun, 'scenario', side_effect=error), \
                contextlib.redirect_stderr(io.StringIO()), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(uc.main(['--serial', 's', '--old', '1.apk', '--new', '2.apk', '--out', f'{tmp}/out',
                                      '--scenario', 'real-autofit-store']), code)
            if code == 2:
                self.assertIn(str(error), (Path(tmp) / 'out' / 'setup-error.txt').read_text())

    def prepared(self, tmp, before, store_error=None):
        """prepare() of the real scenario with the device steps replaced; returns the run and the calls made."""
        run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
        created = {key: row['createdAt'] for key, row in before['db']['rows'].items()}
        order = []
        patches = [mock.patch.object(run, 'launch'),
                   mock.patch.object(run, 'store_pack', side_effect=store_error, return_value=STORE),
                   mock.patch.object(run, 'wait_for_rows', side_effect=lambda f, s: order.append(('rows', s['code'])) or created),
                   mock.patch.object(run, 'real_autofit', side_effect=lambda f: order.append('autofit')),
                   mock.patch.object(run, 'seed', side_effect=lambda f, t: order.append('seed')),
                   mock.patch.object(run, 'snapshot', return_value=before),
                   mock.patch.object(run, 'events', return_value=[])]
        with contextlib.ExitStack() as stack:
            for patch in patches:
                stack.enter_context(patch)
            result = run.prepare(Path(tmp) / 'real-autofit-store', None, real=True)
        return run, order, result

    def test_the_app_maps_and_holds_the_store_pack_before_the_settings_are_seeded(self):
        with tempfile.TemporaryDirectory() as tmp:
            run, order, before = self.prepared(tmp, real_snapshot())
        self.assertEqual(order, [('rows', '_Small'), 'autofit', 'seed'])
        self.assertIn(STORE['title'], run.titles)

    def test_a_store_pack_that_cannot_be_prepared_stops_the_run_with_exit_2(self):
        with tempfile.TemporaryDirectory() as tmp, self.assertRaises(uc.SetupError) as raised:
            self.prepared(tmp, real_snapshot(), store_error=uc.StorePackError('the Store list answered HTTP 503'))
        self.assertIn('real-autofit-store: the Store list answered HTTP 503; see store-pack/requests.json', str(raised.exception))
        self.assert_exit(raised.exception, 2)

    def test_a_baseline_without_the_apps_mapping_or_store_pack_is_refused(self):
        unmapped = real_snapshot()
        unmapped['files']['upgrade_check_a/autoPlay'] = ORIGINAL_HASH
        no_store = real_snapshot()
        no_store['files'] = {k: v for k, v in no_store['files'].items() if not k.startswith('_Small/')}
        unlisted = real_snapshot()
        unlisted['titles'].remove(STORE['title'])
        for before, text in ((unmapped, "older build's Auto Mapping"), (no_store, 'Store pack folder _Small'),
                             (unlisted, 'does not list the packs')):
            with self.subTest(text), tempfile.TemporaryDirectory() as tmp, self.assertRaisesRegex(uc.SetupError, text):
                self.prepared(tmp, before)

    def scenario(self, after):
        with tempfile.TemporaryDirectory() as tmp:
            run = uc.UpgradeRun(FakeDevice(), Path('old.apk'), Path('new.apk'), 'p', Path(tmp))
            run.store = STORE
            with mock.patch.object(run, 'prepare', return_value=real_snapshot()), \
                    mock.patch.object(run, 'upgrade', return_value=[]), mock.patch.object(run, 'snapshot', return_value=after), \
                    mock.patch.object(run, 'events', return_value=[]):
                result = run.scenario('real-autofit-store', None)
            written = json.loads((Path(tmp) / 'real-autofit-store' / 'result.json').read_text())
        self.assertEqual(written['problems'], result['problems'])
        return result

    def test_an_unchanged_upgrade_passes_and_records_the_autofit_and_store_pack(self):
        result = self.scenario(real_snapshot())
        self.assertTrue(result['passed'], result['problems'])
        self.assertEqual(result['real_autofit']['files']['upgrade_check_a/autoPlay'], dict(before=MAPPED_HASH, after=MAPPED_HASH))
        self.assertTrue(result['real_autofit']['same_as_seeded_layout'])
        self.assertEqual(result['store_pack']['row_after']['openCount'], 0)
        self.assertNotIn('local', result['store_pack'])

    def test_a_changed_autofit_result_after_the_upgrade_fails_with_exit_1(self):
        for path, value in (('upgrade_check_a/autoPlay', ORIGINAL_HASH), ('upgrade_check_a/autoPlay_previous', None)):
            with self.subTest(path):
                after = real_snapshot()
                if value is None:
                    del after['files'][path]
                else:
                    after['files'][path] = value
                result = self.scenario(after)
                self.assertFalse(result['passed'])
                self.assertIn(f'the real autofit result changed after the upgrade: {path}',
                              '\n'.join(result['problems']))
                self.assertTrue(any('pack files differ' in p for p in result['problems']))
        failed = dict(scenario='real-autofit-store', passed=False, problems=result['problems'],
                      after=dict(db=dict(rows={}), prefs={}), pack_files=0)
        self.assert_exit_of_result(failed, 1)

    def test_a_store_pack_the_upgrade_moves_or_forgets_fails(self):
        renamed = real_snapshot()
        renamed['files'] = {k.replace('_Small/', '_Small (2)/'): v for k, v in renamed['files'].items()}
        forgotten = real_snapshot()
        del forgotten['db']['rows']['_Small']
        for after, text in ((renamed, 'Store pack _Small: files in _Small/ differ'),
                            (forgotten, 'Store pack _Small: database row _Small')):
            with self.subTest(text):
                result = self.scenario(after)
                self.assertFalse(result['passed'])
                self.assertIn(text, '\n'.join(result['problems']))

    def assert_exit_of_result(self, result, code):
        identity = dict(package='p', signers=['k'], version_name='a')
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(uc, 'Device', side_effect=lambda serial: FakeDevice()), \
                mock.patch.object(uc, 'universal_apk', side_effect=lambda source, work: source), \
                mock.patch.object(uc, 'apk_identity', side_effect=lambda apk: identity | dict(version_code=int(apk.stem))), \
                mock.patch.object(uc.UpgradeRun, 'scenario', return_value=result), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(uc.main(['--serial', 's', '--old', '1.apk', '--new', '2.apk', '--out', f'{tmp}/out',
                                      '--scenario', 'real-autofit-store']), code)
            report = json.loads((Path(tmp) / 'out' / 'report.json').read_text())
        self.assertEqual(report['results'][0]['problems'], result['problems'])


class FakeResponse(io.BytesIO):
    def __init__(self, status, headers=None, body=b''):
        super().__init__(body)
        self.status, self.headers = status, FakeHeaders(headers or {})


class FakeHeaders(dict):
    def items(self):
        return list(super().items())


class FakeOpener:
    """Answers by (method, url); records what was sent."""
    def __init__(self, answers):
        self.answers, self.sent = answers, []

    def open(self, request, timeout):
        self.sent.append((request.get_method(), request.full_url))
        return self.answers[(request.get_method(), request.full_url)]()


def store_zip(files):
    buffer = io.BytesIO()
    import zipfile
    with zipfile.ZipFile(buffer, 'w') as archive:
        for name, data in files.items():
            archive.writestr(name, data)
    return buffer.getvalue()


class StorePackTest(unittest.TestCase):
    LIST = {'-a': dict(code='_Big', title='Big', URL='https://files.example/store/_Big.zip'),
            '-b': dict(code='_Small', title='Small', URL='https://files.example/store/_Small.zip'),
            '-c': dict(code='_NoFile', title='No file'), '-d': 'not an entry', '-e': dict(title='no code')}

    def answers(self, archive):
        return {('GET', uc.STORE_LIST_URL): lambda: FakeResponse(200, body=json.dumps(self.LIST).encode()),
                ('HEAD', 'https://files.example/store/_Big.zip'): lambda: FakeResponse(200, {'Content-Length': '900'}),
                ('HEAD', 'https://files.example/store/_Small.zip'): lambda: FakeResponse(200, {'Content-Length': '100'}),
                ('GET', 'https://files.example/store/_Small.zip'): lambda: FakeResponse(200, body=archive)}

    def test_the_smallest_pack_is_fetched_from_its_own_file_and_unpacked_like_a_store_download(self):
        archive = store_zip({'Small Pack/info': 'title=Small Pack Title\nbuttonX=8\n', 'Small Pack/keySound': '',
                             '__MACOSX/._info': 'x', 'readme.txt': 'r'})
        opener = FakeOpener(self.answers(archive))
        with tempfile.TemporaryDirectory() as tmp:
            store = uc.prepare_store_pack(Path(tmp) / 'store-pack', uc.Http(opener))
            root = Path(store['local'])
            self.assertEqual(sorted(p.name for p in root.iterdir()), ['info', 'keySound'])
            log = json.loads((Path(tmp) / 'store-pack' / 'requests.json').read_text())
            saved = json.loads((Path(tmp) / 'store-pack' / 'store-pack.json').read_text())
        self.assertEqual((store['code'], store['folder'], store['title'], store['size']),
                         ('_Small', '_Small', 'Small Pack Title', 100))
        self.assertEqual(saved['code'], '_Small')
        self.assertEqual(log['counting_gets_sent'], 0)
        self.assertEqual([(r['method'], r['url']) for r in log['requests']], [
            ('GET', uc.STORE_LIST_URL), ('HEAD', 'https://files.example/store/_Big.zip'),
            ('HEAD', 'https://files.example/store/_Small.zip'), ('GET', 'https://files.example/store/_Small.zip')])
        self.assertFalse(any(uc.counting_request(m, u) for m, u in opener.sent))

    def test_a_redirect_to_a_counting_function_is_refused_before_it_is_sent(self):
        answers = self.answers(b'')
        answers[('GET', 'https://files.example/store/_Small.zip')] = lambda: FakeResponse(
            302, {'Location': f'{uc.LEGACY_DOWNLOAD_URL}?code=_Small'})
        opener = FakeOpener(answers)
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaisesRegex(uc.StorePackError, 'would count a download'):
                uc.prepare_store_pack(Path(tmp) / 'store-pack', uc.Http(opener))
            log = json.loads((Path(tmp) / 'store-pack' / 'requests.json').read_text())
        self.assertEqual(log['counting_gets_sent'], 0)
        self.assertEqual(log['requests'][-1]['refused'], 'would count a download')
        self.assertNotIn(('GET', f'{uc.LEGACY_DOWNLOAD_URL}?code=_Small'), opener.sent)

    def test_store_pack_failures_are_store_pack_errors(self):
        cases = {
            'answered HTTP 503': {('GET', uc.STORE_LIST_URL): lambda: FakeResponse(503)},
            'not JSON': {('GET', uc.STORE_LIST_URL): lambda: FakeResponse(200, body=b'<html>')},
            'answered a HEAD request': {('GET', uc.STORE_LIST_URL): lambda: FakeResponse(200, body=json.dumps(self.LIST).encode()),
                                         ('HEAD', 'https://files.example/store/_Big.zip'): lambda: FakeResponse(404),
                                         ('HEAD', 'https://files.example/store/_Small.zip'): lambda: FakeResponse(200)},
            'not a ZIP archive': self.answers(b'not a zip'),
            'holds no pack info': self.answers(store_zip({'a/readme.txt': 'r', 'b/readme.txt': 'r'})),
            'has no title': self.answers(store_zip({'info': 'buttonX=8\n'})),
        }
        for text, answers in cases.items():
            with self.subTest(text), tempfile.TemporaryDirectory() as tmp:
                with self.assertRaisesRegex(uc.StorePackError, text):
                    uc.prepare_store_pack(Path(tmp) / 'store-pack', uc.Http(FakeOpener(answers)))
                self.assertTrue((Path(tmp) / 'store-pack' / 'requests.json').exists())
        with tempfile.TemporaryDirectory() as tmp, self.assertRaisesRegex(uc.StorePackError, 'could not be prepared'):
            def offline():
                raise OSError('network is unreachable')
            uc.prepare_store_pack(Path(tmp) / 'store-pack', uc.Http(FakeOpener({('GET', uc.STORE_LIST_URL): offline})))

    def test_counting_requests_are_the_counting_functions_by_get(self):
        self.assertTrue(uc.counting_request('GET', f'{uc.LEGACY_DOWNLOAD_URL}?code=x'))
        self.assertTrue(uc.counting_request('GET', f'https://{uc.COUNTING_HOST}/increaseDownloadCount'))
        self.assertFalse(uc.counting_request('HEAD', f'{uc.LEGACY_DOWNLOAD_URL}?code=x'))
        self.assertFalse(uc.counting_request('GET', 'https://unipack.unipad.io/store/downloadUniPackLegacy.zip'))
        self.assertFalse(uc.counting_request('GET', uc.STORE_LIST_URL))

    def test_folder_names_and_titles_are_read_as_the_older_build_does(self):
        self.assertEqual(uc.store_folder_name('a:b?c'), 'abc')
        self.assertEqual(uc.pack_title('﻿title= 노래 \nproducerName=x\n'.encode()), '노래')
        self.assertEqual(uc.pack_title('title=가나\n'.encode('cp949')), '가나')
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / 'p'
            (root / 'Outer' / 'Inner').mkdir(parents=True)
            (root / 'Outer' / 'Inner' / 'Info').write_text('title=x')
            (root / '.hidden').write_text('h')
            uc.unwrap_pack(root)
            self.assertEqual(sorted(p.name for p in root.iterdir()), ['.hidden', 'Info'])

if __name__ == '__main__':
    unittest.main()
