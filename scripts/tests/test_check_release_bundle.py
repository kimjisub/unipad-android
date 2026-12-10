"""Verdicts of the release bundle check on bytecode counts and manifest differences."""
import contextlib
import io
from pathlib import Path
import re
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import check_release_bundle as crb  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
MANIFEST = '''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" android:versionCode="{code}"
    android:versionName="4.x" package="com.kimjisub.launchpad">
    <uses-feature android:name="android.hardware.usb.host" android:required="false"/>
    <uses-feature android:glEsVersion="0x00020000" android:required="true"/>
    {features}
    <uses-permission android:name="android.permission.INTERNET"/>
    <uses-permission android:maxSdkVersion="29" android:name="android.permission.READ_EXTERNAL_STORAGE"/>
    {permissions}
    {queries}
    <application>
        <meta-data android:name="google_analytics_adid_collection_enabled" android:value="{adid}"/>
        <activity android:name=".activity.MainActivity"/>
        <receiver android:exported="true" android:name="com.google.firebase.iid.FirebaseInstanceIdReceiver"/>
        {receivers}
    </application>
</manifest>
'''


def facts(code=122, features='', permissions='', queries='', receivers='', adid='false'):
    return crb.manifest_facts(MANIFEST.format(code=code, features=features, permissions=permissions, queries=queries,
                                              receivers=receivers, adid=adid))


def dex(strings=1, calls=0, features=0, requests=None):
    if requests is None:
        requests = {name: [dict(method='pk.L:()V', keys=sorted(keys))] for name, keys in crb.ACCOUNTING_REQUESTS.items()}
    return dict(const_strings={k: strings for k in crb.DIAGNOSTIC_KEYS}, calls={c: calls for c in crb.FORBIDDEN_CALLS},
                features={f: features for f in crb.FEATURE_FLAGS}, requests=requests)


# Trimmed from `dexdump -d` of the 4.4.0 (124) release APK: HttpDownloadAccountingApi.issue and .complete after R8.
ISSUE_METHOD = """\
166fd4:                                        |[166fd4] pk.L:(Ljava/lang/String;Lvj0;)Ljava/lang/Object;
167016: 1a06 de54                              |002f: const-string v6, "code" // string@54de
16701a: 7120 c94d 5600                         |0031: invoke-static {v6, v5}, Ljava/util/Collections;.singletonMap:(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map; // method@4dc9
167020: 6e10 ca4a 0500                         |0034: invoke-virtual {v5}, Ljava/lang/Object;.getClass:()Ljava/lang/Class; // method@4aca
167058: 1a06 f462                              |003a: const-string v6, "issueDownloadReceipt" // string@62f4
16705c: 6e40 616d 6405                         |003c: invoke-virtual {v4, v6, v5, v0}, Lpk;.P:(Ljava/lang/String;Ljava/util/Map;Lvj0;)Ljava/lang/Object; // method@6d61
167070: 1a05 616b                              |0063: const-string v5, "receipt" // string@6b61
167074: 6e20 7021 5600                         |0065: invoke-virtual {v6, v5}, Lcom/google/gson/JsonObject;.get:(Ljava/lang/String;)Lcom/google/gson/JsonElement; // method@2170
""".splitlines()
COMPLETE_METHOD = """\
166cf4:                                        |[166cf4] pk.q:(Ljava/lang/String;Ljava/lang/String;Lvj0;)Ljava/lang/Object;
166d3a: 1a01 de54                              |0031: const-string v1, "code" // string@54de
166d3e: 7030 c76f 1705                         |0033: invoke-direct {v7, v1, v5}, Lq43;.<init>:(Ljava/lang/Object;Ljava/lang/Object;)V // method@6fc7
166d44: 1a01 616b                              |0038: const-string v1, "receipt" // string@6b61
166d48: 7030 c76f 6501                         |003a: invoke-direct {v5, v1, v6}, Lq43;.<init>:(Ljava/lang/Object;Ljava/lang/Object;)V // method@6fc7
166d4e: 7110 7090 0500                         |0041: invoke-static {v5}, Lxi2;.D:([Lq43;)Ljava/util/Map; // method@9070
166d54: 1a06 e455                              |0047: const-string v6, "completeDownload" // string@55e4
166d58: 6e40 616d 6405                         |0049: invoke-virtual {v4, v6, v5, v0}, Lpk;.P:(Ljava/lang/String;Ljava/util/Map;Lvj0;)Ljava/lang/Object; // method@6d61
""".splitlines()
# SettingsActivity's computer pad entry in a release build with COMPUTER_PAD_ENTRY=true (JIS-7409 head).
ENTRY_ON = ['3b1646: 1c01 a706                              |003d: const-class v1, '
            'Lcom/kimjisub/launchpad/activity/ComputerPadActivity; // type@06a7']


class DexTest(unittest.TestCase):
    def test_counts_const_string_loads_and_forbidden_calls(self):
        lines = [
            '43eb1c: 1a02 8d56   |04be: const-string v2, "exit_last_screen" // string@568d',
            '43eb5a: 1a01 8b56   |04dd: const-string/jumbo v11, "exit_foreground_screen" // string@568b',
            '43eb5b: 1a01 8b56   |04de: const-string v1, "exit_foreground_screen_extra" // string@568c',
            '43eb5c: 1a01 8b56   |04df: sget-object v1, Lexit_process_ms;',
            '2afd6e: 7010 e808   |0005: invoke-direct {v0}, Landroid/media/MediaPlayer;.<init>:()V // method@08e8',
            '2afd70: 7010 e808   |0007: invoke-virtual {v0}, Landroid/media/MediaPlayer;.start:()V // method@08e9',
            '2afd72: 7120 ea08   |0009: invoke-static {v1, v2}, Landroid/media/MediaPlayer;.create:(Landroid/content/'
            'Context;I)Landroid/media/MediaPlayer; // method@08ea',
        ]
        counts = crb.count_dex(lines)
        self.assertEqual(counts['const_strings'], {key: 1 if key in ('exit_foreground_screen', 'exit_last_screen') else 0
                                                   for key in crb.DIAGNOSTIC_KEYS})
        self.assertEqual(counts['calls'], {'Landroid/media/MediaPlayer;.<init>': 1, 'Landroid/media/MediaPlayer;.create:': 1})

    def test_a_removed_key_and_a_forbidden_call_fail(self):
        self.assertEqual(crb.dex_problems(dex()), [])
        candidate = dex(calls=2)
        candidate['const_strings']['exit_process_ms'] = 0
        problems = crb.dex_problems(candidate)
        self.assertEqual(len(problems), 3)
        self.assertIn('exit_process_ms', problems[0])
        self.assertIn('MediaPlayer;.<init>', problems[1])
        self.assertIn('MediaPlayer;.create:', problems[2])

    def test_the_keys_counted_by_hand_for_4_4_0_are_checked(self):
        for key in ('exit_background_binders', 'exit_background_process_ms', 'exit_transfer_done',
                    'exit_transfer_total', 'exit_start_reason', 'exit_start_state', 'exit_start_component',
                    'exit_start_age_ms'):
            self.assertIn(key, crb.DIAGNOSTIC_KEYS)
        candidate = dex()
        candidate['const_strings']['exit_start_age_ms'] = 0
        self.assertEqual(crb.dex_problems(candidate),
                         ['diagnostic key "exit_start_age_ms" is not a const-string in the candidate '
                          '(R8 removed or renamed it)'])

    def test_download_count_requests_are_read_with_their_keys(self):
        counts = crb.count_dex(ISSUE_METHOD + COMPLETE_METHOD)
        self.assertEqual(counts['requests'], {
            'issueDownloadReceipt': [dict(method='pk.L:(Ljava/lang/String;Lvj0;)Ljava/lang/Object;', keys=['code'])],
            'completeDownload': [dict(method='pk.q:(Ljava/lang/String;Ljava/lang/String;Lvj0;)Ljava/lang/Object;',
                                      keys=['code', 'receipt'])]})
        self.assertEqual(crb.dex_problems(counts | dict(const_strings={}, calls={})), [])

    def test_an_added_request_key_fails(self):
        added = COMPLETE_METHOD[:5] + [
            '166d4c: 1a02 0011                              |003c: const-string v2, "installId" // string@1100',
            '166d4d: 7030 c76f 2803                         |003d: invoke-direct/range {v7 .. v9}, '
            'Lq43;.<init>:(Ljava/lang/Object;Ljava/lang/Object;)V // method@6fc7',
            '166d4e: 7030 c76f 2803                         |003e: invoke-direct {v8, v2, v3}, '
            'Lq43;.<init>:(Ljava/lang/Object;Ljava/lang/Object;)V // method@6fc7',
        ] + COMPLETE_METHOD[5:]
        counts = crb.count_dex(ISSUE_METHOD + added)
        self.assertEqual(counts['requests']['completeDownload'][0]['keys'], ['code', 'installId', 'receipt'])
        self.assertEqual(crb.dex_problems(counts | dict(const_strings={}, calls={})),
                         ['download count request "completeDownload" sends keys [\'code\', \'installId\', \'receipt\'], '
                          'expected [\'code\', \'receipt\'] (pk.q:(Ljava/lang/String;Ljava/lang/String;Lvj0;)'
                          'Ljava/lang/Object;)'])

    def test_a_register_written_by_another_instruction_is_not_a_key(self):
        lines = ISSUE_METHOD[:2] + ['167018: 0c06                                   |0030: move-result-object v6'] \
            + ISSUE_METHOD[2:]
        self.assertEqual(crb.count_dex(lines)['requests']['issueDownloadReceipt'][0]['keys'], [])

    def test_a_missing_or_repeated_request_fails(self):
        problems = crb.dex_problems(dex(requests={'issueDownloadReceipt': [], 'completeDownload': [
            dict(method='a.b:()V', keys=['code', 'receipt']), dict(method='c.d:()V', keys=['code', 'receipt'])]}))
        self.assertEqual(problems, [
            'download count request "issueDownloadReceipt" is loaded in 0 methods, expected 1 (R8 removed or renamed it)',
            'download count request "completeDownload" is loaded in 2 methods, expected 1 (a.b:()V, c.d:()V)'])

    def test_the_request_keys_are_the_ones_the_app_sends(self):
        source = (ROOT / 'app/src/main/java/com/kimjisub/launchpad/network/accounting/DownloadAccountingHttp.kt').read_text()
        sent = {name: tuple(re.findall(r'"(\w+)" to', payload))
                for name, payload in re.findall(r'post\("(\w+)", mapOf\(([^)]*)\)\)', source)}
        self.assertEqual(sent, crb.ACCOUNTING_REQUESTS)

    def test_a_feature_flag_is_read_from_the_class_it_loads(self):
        self.assertEqual(crb.count_dex(ENTRY_ON)['features'], {'COMPUTER_PAD_ENTRY': 1})
        self.assertEqual(crb.count_dex(['3b1646: 1c01 a706   |003d: const-class v1, '
                                        'Lcom/kimjisub/launchpad/activity/ComputerPadActivityKt; // type@06a8'])
                         ['features'], {'COMPUTER_PAD_ENTRY': 0})
        self.assertEqual(crb.dex_problems(dex(features=0), {'COMPUTER_PAD_ENTRY': False}), [])
        self.assertEqual(crb.dex_problems(dex(features=0), {'COMPUTER_PAD_ENTRY': True}), [
            'feature COMPUTER_PAD_ENTRY is off in the candidate but the release notes need it on (Settings > Devices '
            'opens the computer MIDI pad; const-class Lcom/kimjisub/launchpad/activity/ComputerPadActivity;)'])
        self.assertEqual(crb.dex_problems(dex(features=1), {'COMPUTER_PAD_ENTRY': True}), [])

    def test_every_release_flag_is_known_and_its_class_loaded_only_behind_it(self):
        gradle = (ROOT / 'app/build.gradle').read_text()
        release = gradle[gradle.index('\t\trelease {'):gradle.index('\t\tdebug {')]
        flags = set(re.findall(r'buildConfigField "boolean", "(\w+)"', release))
        self.assertEqual(flags, set(crb.FEATURE_FLAGS) | set(crb.NOT_FEATURES),
                         'name each new release flag in FEATURE_FLAGS (users see it) or NOT_FEATURES')
        main = ROOT / 'app/src/main/java'
        for name, (target, _) in crb.FEATURE_FLAGS.items():
            cls = target.rsplit('/', 1)[-1].rstrip(';')
            uses = [(path, line) for path in main.rglob('*.kt') if path.stem != cls
                    for line in path.read_text().splitlines()
                    if re.search(rf'\b{cls}\b(::class|>)', line)]
            self.assertEqual(len(uses), 1, uses)
            path, line = uses[0]
            text = path.read_text()
            guard = text.rindex(f'BuildConfig.{name}', 0, text.index(line))
            self.assertLess(text.count('\n', guard, text.index(line)), 3, f'{cls} is loaded away from {name}')

    def test_every_key_is_a_string_literal_the_app_writes(self):
        source = (ROOT / 'app/src/main/java/com/kimjisub/launchpad/diagnostics/SystemExitReporter.kt').read_text()
        for key in crb.DIAGNOSTIC_KEYS:
            self.assertIn(f'"{key}"', source)


class ManifestTest(unittest.TestCase):
    def test_same_manifest_passes(self):
        self.assertEqual(crb.manifest_problems(facts(), facts(123), set()), ([], []))

    def test_the_4_3_0_additions_are_listed_not_failed(self):
        candidate = facts(123, features='<uses-feature android:name="android.software.midi" android:required="false"/>',
                          queries='<queries><intent><action android:name="android.media.midi.MidiDeviceService"/>'
                                  '</intent></queries>',
                          receivers='<receiver android:exported="false" android:name="a.UsbMidiPermissionReceiver"/>')
        problems, changes = crb.manifest_problems(facts(), candidate, set())
        self.assertEqual(problems, [])
        self.assertEqual(changes, [
            'uses-feature added (not required): android.software.midi',
            'queries added: intent[ action[name=android.media.midi.MidiDeviceService]]',
            'receivers added: receiver[exported=false name=a.UsbMidiPermissionReceiver]'])

    def test_a_permission_change_fails_unless_it_is_expected(self):
        camera = '<uses-permission android:name="android.permission.CAMERA"/>'
        problems, _ = crb.manifest_problems(facts(), facts(123, permissions=camera), set())
        self.assertEqual(len(problems), 1)
        self.assertIn('permission added: android.permission.CAMERA (name it with --permission-added '
                      'android.permission.CAMERA', problems[0])
        self.assertEqual(crb.manifest_problems(facts(), facts(123, permissions=camera), {'+android.permission.CAMERA'}),
                         ([], []))
        removed, _ = crb.manifest_problems(facts(permissions=camera), facts(123), set())
        self.assertIn('permission removed: android.permission.CAMERA (name it with --permission-removed', removed[0])
        self.assertEqual(crb.manifest_problems(facts(permissions=camera), facts(123), {'-android.permission.CAMERA'}),
                         ([], []))
        missing, _ = crb.manifest_problems(facts(), facts(123), {'+android.permission.CAMERA'})
        self.assertEqual(missing, ['--permission-added android.permission.CAMERA is given but the permission is not in '
                                   'the candidate'])
        kept, _ = crb.manifest_problems(facts(permissions=camera), facts(123, permissions=camera),
                                        {'-android.permission.CAMERA'})
        self.assertIn('is still in the candidate', kept[0])

    def test_a_changed_permission_limit_is_listed(self):
        previous = facts()
        candidate = crb.manifest_facts(MANIFEST.format(code=123, features='', permissions='', queries='', receivers='',
                                                       adid='false').replace('maxSdkVersion="29"', 'maxSdkVersion="32"'))
        problems, changes = crb.manifest_problems(previous, candidate, set())
        self.assertEqual(problems, [])
        self.assertIn('maxSdkVersion=32', changes[0])
        camera = '<uses-permission android:name="android.permission.CAMERA"/>'
        with_camera = crb.manifest_facts(MANIFEST.format(code=123, features='', permissions=camera, queries='',
                                                         receivers='', adid='false').replace('maxSdkVersion="29"',
                                                                                             'maxSdkVersion="32"'))
        problems, changes = crb.manifest_problems(previous, with_camera, {'+android.permission.CAMERA'})
        self.assertEqual(problems, [])
        self.assertEqual(len(changes), 1)
        self.assertIn('android.permission.READ_EXTERNAL_STORAGE', changes[0])
        self.assertIn('maxSdkVersion=32', changes[0])

    def test_a_newly_required_feature_fails(self):
        for previous_feature in ('', '<uses-feature android:name="android.hardware.camera" android:required="false"/>'):
            with self.subTest(previous=previous_feature):
                candidate = facts(123, features='<uses-feature android:name="android.hardware.camera"/>')
                problems, _ = crb.manifest_problems(facts(features=previous_feature), candidate, set())
                self.assertEqual(len(problems), 1)
                self.assertIn('android.hardware.camera is now required', problems[0])

    def test_advertising_id_collection_and_permission_fail(self):
        candidate = facts(123, adid='true', permissions='<uses-permission android:name="com.google.android.gms.permission.AD_ID"/>')
        problems, _ = crb.manifest_problems(facts(), candidate, {'+com.google.android.gms.permission.AD_ID'})
        self.assertEqual(len(problems), 2)
        self.assertEqual(problems[0], "google_analytics_adid_collection_enabled is 'true', must be false")
        self.assertIn('advertising permission com.google.android.gms.permission.AD_ID', problems[1])


class MainTest(unittest.TestCase):
    def build(self, code, strings=1, calls=0, **manifest):
        return dict(source=f'{code}.aab', apk_sha256='0', version_code=code, version_name=f'4.{code}',
                    manifest=facts(code, **manifest), dex=dex(strings, calls))

    def run_main(self, builds=None, error=None, extra=()):
        def read_build(source, work):
            if error:
                raise error
            work.mkdir(parents=True)
            (work / 'AndroidManifest.xml').write_text(f'<manifest>{source.name}</manifest>\n')
            return builds[source.name]
        with tempfile.TemporaryDirectory() as tmp:
            for name in ('old.aab', 'new.aab'):
                (Path(tmp) / name).write_bytes(b'x')
            out = Path(tmp) / 'out'
            with mock.patch.object(crb, 'read_build', side_effect=read_build), contextlib.redirect_stdout(io.StringIO()), \
                    contextlib.redirect_stderr(io.StringIO()):
                code = crb.main(['--previous', f'{tmp}/old.aab', '--candidate', f'{tmp}/new.aab', '--out', str(out),
                                 *extra])
            files = {p.name: p.read_text() for p in out.iterdir()}
        return code, files

    def test_a_clean_candidate_exits_0_with_report_and_diff(self):
        code, files = self.run_main({'old.aab': self.build(122, strings=0, calls=1), 'new.aab': self.build(123)})
        self.assertEqual(code, 0)
        self.assertIn('"passed": true', files['report.json'])
        self.assertIn('+<manifest>new.aab</manifest>', files['manifest.diff'])
        self.assertTrue(files['summary.txt'].rstrip().endswith('PASS'))

    def test_a_failing_candidate_exits_1(self):
        code, files = self.run_main({'old.aab': self.build(122), 'new.aab': self.build(122, calls=1)})
        self.assertEqual(code, 1)
        self.assertIn('is not newer', files['summary.txt'])
        self.assertIn('MediaPlayer', files['summary.txt'])

    def test_a_tool_that_cannot_run_exits_2(self):
        code, files = self.run_main(error=crb.SetupError('bundletool is needed to turn a bundle into an APK.'))
        self.assertEqual(code, 2)
        self.assertIn('bundletool', files['setup-error.txt'])
        self.assertNotIn('report.json', files)

    def test_a_manifest_that_is_not_xml_exits_2(self):
        code, files = self.run_main(error=crb.ET.ParseError('not well-formed (invalid token): line 1, column 0'))
        self.assertEqual(code, 2)
        self.assertIn('not well-formed', files['setup-error.txt'])

    def test_an_unreadable_version_code_fails(self):
        candidate = self.build(123)
        candidate['version_code'] = None
        verdict = crb.check(self.build(122), candidate, set())
        self.assertEqual(verdict['problems'], ["the candidate build's manifest has no readable versionCode"])
        self.assertIsNone(crb.manifest_facts(MANIFEST.format(code='', features='', permissions='', queries='',
                                                             receivers='', adid='false'))['version_code'])

    def test_expected_permission_changes_are_given_by_name(self):
        camera = '<uses-permission android:name="android.permission.CAMERA"/>'
        builds = {'old.aab': self.build(122, permissions=camera), 'new.aab': self.build(123)}
        self.assertEqual(self.run_main(builds)[0], 1)
        code, files = self.run_main(builds, extra=('--permission-removed', 'android.permission.CAMERA'))
        self.assertEqual(code, 0, files['summary.txt'])

    def test_the_summary_names_each_feature_value_and_request_and_checks_what_the_notes_need(self):
        builds = {'old.aab': self.build(122), 'new.aab': self.build(123)}
        code, files = self.run_main(builds)
        self.assertEqual(code, 0, files['summary.txt'])
        self.assertIn('  feature COMPUTER_PAD_ENTRY: off (const-class ComputerPadActivity: 0)', files['summary.txt'])
        self.assertIn('  request "completeDownload": pk.L:()V sends code, receipt', files['summary.txt'])
        code, files = self.run_main(builds, extra=('--feature-on', 'COMPUTER_PAD_ENTRY'))
        self.assertEqual(code, 1)
        self.assertIn('FAIL feature COMPUTER_PAD_ENTRY is off in the candidate but the release notes need it on',
                      files['summary.txt'])
        self.assertEqual(self.run_main(builds, extra=('--feature-off', 'COMPUTER_PAD_ENTRY'))[0], 0)

    def test_apk_files_are_read_without_a_bundle_tool(self):
        def manifest_text(apk):
            return MANIFEST.format(code=122 if 'old' in apk.name else 123, features='', permissions='', queries='',
                                   receivers='', adid='false')
        with tempfile.TemporaryDirectory() as tmp:
            for name in ('old.apk', 'new.apk'):
                with crb.zipfile.ZipFile(Path(tmp) / name, 'w') as archive:
                    archive.writestr('classes.dex', b'dex')
            out = Path(tmp) / 'out'
            with mock.patch.object(crb, 'manifest_text', side_effect=manifest_text), \
                    mock.patch.object(crb, 'dex_counts', return_value=dex()), \
                    contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                code = crb.main(['--previous', f'{tmp}/old.apk', '--candidate', f'{tmp}/new.apk', '--out', str(out)])
            files = {p.name: p.read_text() for p in out.iterdir()}
        self.assertEqual(code, 0, files.get('setup-error.txt'))
        self.assertIn('android:versionCode="123"', files['manifest-candidate.xml'])
        self.assertIn('"version_code": 122', files['report.json'])


if __name__ == '__main__':
    unittest.main()
