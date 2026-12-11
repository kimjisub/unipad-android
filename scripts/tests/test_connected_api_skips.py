"""Version-specific assumptions remain skips, never passes or missing tests."""
import contextlib
import html
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location('connected_results', Path(__file__).parents[1] / 'check_connected_results.py')
checker = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(checker)
CLASS = 'com.kimjisub.launchpad.basefeatures.AppearanceAndInsetsTest'
METHOD = 'languageAndSkinSelectionPersistAndPlayLoadsSelectedSkin'
ASSUMPTION = 'org.junit.AssumptionViolatedException: Requires API 33: LocaleManager.applicationLocales\n\tat org.junit.Assume.assumeTrue(Assume.java:68)\n'


class ApiSkipTest(unittest.TestCase):
    def judge(self, api, outcome='skipped', name=METHOD, selected=True, missing=False, duplicate=False,
              detail='', extra_error=False):
        with tempfile.TemporaryDirectory() as directory, contextlib.chdir(directory):
            source = Path('app/src/androidTest/AppearanceAndInsetsTest.kt')
            source.parent.mkdir(parents=True)
            source.write_text(f'package {CLASS.rpartition(".")[0]}\nclass AppearanceAndInsetsTest {{\n@Test fun {METHOD}() {{}}\n}}')
            results = Path('app') / checker.RESULTS
            results.mkdir(parents=True)
            child = f'<{outcome}>{html.escape(detail)}</{outcome}>' if outcome else ''
            if extra_error:
                child += '<error>cleanup failed</error>'
            row = f'<testcase classname="{CLASS}" name="{name}">{child}</testcase>'
            (results / 'TEST-test.xml').write_text('<testsuite>' + ('' if missing else row * (2 if duplicate else 1)) + '</testsuite>')
            args = ['check_connected_results.py', '--device-api', str(api), 'app']
            if selected:
                args += ['--test', CLASS]
            with patch('sys.argv', args), contextlib.redirect_stdout(io.StringIO()) as output:
                code = checker.main()
            return code, output.getvalue()

    def test_api_31_language_assumption_is_reported_separately(self):
        for selected in (True, False):
            code, output = self.judge(31, selected=selected)
            self.assertEqual(0, code, output)
            self.assertIn('passed=0', output)
            self.assertIn('skipped=1', output)
            self.assertIn('executed=0', output)
            self.assertIn('allowed_skip=' + CLASS + '#' + METHOD + ': Requires API 33: LocaleManager.applicationLocales', output)

    def test_no_device_api_keeps_skips_as_failures(self):
        with patch.dict('os.environ', {}, clear=True):
            with patch('sys.argv', ['check_connected_results.py', 'app']), contextlib.redirect_stdout(io.StringIO()):
                cases = [checker.Case(CLASS, METHOD, 'skipped')]
                with patch.object(checker, 'reported_cases', return_value=(cases, [])), \
                     patch.object(checker, 'source_classes', return_value={}), \
                     patch.object(checker, 'expected_tests', return_value=1):
                    self.assertEqual(1, checker.main())

    def test_environment_api_is_used_by_the_unchanged_connected_runner(self):
        cases = [checker.Case(CLASS, METHOD, 'skipped')]
        source = checker.SourceClass('app', Path('test.kt'), [METHOD], 0, [])
        with patch.dict('os.environ', {'CONNECTED_TEST_DEVICE_API': '31'}), \
             patch('sys.argv', ['check_connected_results.py', '--test', CLASS, 'app']), \
             patch.object(checker, 'reported_cases', return_value=(cases, [])), \
             patch.object(checker, 'source_classes', return_value={CLASS: source}), \
             contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(0, checker.main())
        self.assertIn('device_api=31', output.getvalue())
        self.assertIn('passed=0', output.getvalue())

    def test_api_37_does_not_allow_the_assumption(self):
        self.assertEqual(1, self.judge(37)[0])

    def test_unknown_skip_and_failures_are_rejected(self):
        self.assertEqual(1, self.judge(31, name='other')[0])
        for outcome in ('failure', 'error'):
            self.assertEqual(1, self.judge(31, outcome=outcome)[0])

    def test_allowed_skip_cannot_replace_missing_or_duplicated_tests(self):
        self.assertEqual(1, self.judge(31, missing=True)[0])
        self.assertEqual(1, self.judge(31, duplicate=True)[0])

    def test_pass_is_counted_once(self):
        code, output = self.judge(37, outcome=None)
        self.assertEqual(0, code, output)
        self.assertIn('passed=1', output)
        self.assertIn('skipped=0', output)

    def test_ignored_event_is_required_and_separate_from_execution(self):
        case = checker.Case(CLASS, METHOD, 'skipped')
        event = f'12-11 21:48:23.939 1234 1235 I TestRunner: ignored: {METHOD}({CLASS})\n'
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'starts.txt'
            for text, fails in ((event, False), ('', True), (event * 2, True)):
                path.write_text(text)
                lines, reasons = [], []
                with patch.object(checker, 'reported_cases', return_value=([case], [])):
                    checker.judge_starts(path, ['app'], lines, reasons)
                self.assertEqual(fails, bool(reasons), reasons)
                if not fails:
                    self.assertIn('test_starts=0', lines)
                    self.assertIn('test_ignored=1', lines)

    def test_ignored_event_cannot_replace_a_real_execution(self):
        case = checker.Case(CLASS, METHOD, None)
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'starts.txt'
            path.write_text(f'12-11 21:48:23.939 1234 1235 I TestRunner: ignored: {METHOD}({CLASS})\n')
            lines, reasons = [], []
            with patch.object(checker, 'reported_cases', return_value=([case], [])):
                checker.judge_starts(path, ['app'], lines, reasons)
            self.assertTrue(reasons)

    def test_connected_xml_assumption_is_a_skip_only_for_the_named_older_api(self):
        code, output = self.judge(31, outcome='failure', detail=ASSUMPTION)
        self.assertEqual(0, code, output)
        self.assertIn('total_passed=0', output)
        self.assertIn('total_skipped=1', output)
        self.assertIn('raw_xml_failures=1', output)
        self.assertIn('xml_assumption_failures=1', output)
        self.assertEqual(1, self.judge(37, outcome='failure', detail=ASSUMPTION)[0])

    def test_xml_assumption_never_masks_another_failure(self):
        for detail in ('', 'java.lang.AssertionError: ' + checker.LOCALE_API_REASON,
                       ASSUMPTION + '\tSuppressed: java.lang.AssertionError: cleanup failed\n'):
            self.assertEqual(1, self.judge(31, outcome='failure', detail=detail)[0])
        self.assertEqual(1, self.judge(31, outcome='failure', detail=ASSUMPTION, extra_error=True)[0])
        self.assertEqual(1, self.judge(31, outcome='failure', name='other', detail=ASSUMPTION)[0])


if __name__ == '__main__':
    unittest.main()
