"""Verify that running a module's tests side by side keeps every result, its order and its verdict."""
import io
import os
import re
import threading
import unittest
from unittest.mock import patch

from concurrent_tests import WORKERS_ENV, ConcurrentSuite, run_alone, workers


def outcomes_case():
    """One test of every outcome a test can report, defined here so discovery does not run them."""
    class Outcomes(unittest.TestCase):
        def test_a_passes(self):
            pass

        def test_b_fails(self):
            self.assertEqual(1, 2, "the value is wrong")

        def test_c_errors(self):
            raise RuntimeError("cleanup broke")

        @unittest.skip("not on this device")
        def test_d_skipped(self):
            pass

        def test_e_sub_tests(self):
            for value in (1, 2, 3):
                with self.subTest(value=value):
                    self.assertNotEqual(value, 2)

        @unittest.expectedFailure
        def test_f_expected_failure(self):
            self.fail("known")

        @unittest.expectedFailure
        def test_g_unexpected_success(self):
            pass

        def test_h_cleanup_error_after_a_failure(self):
            def cleanup():
                raise OSError("could not remove the folder")
            self.addCleanup(cleanup)
            self.fail("the app failed first")

    return Outcomes


def run(suite, **runner):
    stream = io.StringIO()
    result = unittest.TextTestRunner(stream=stream, verbosity=2, **runner).run(suite)
    # Only the elapsed time differs between two runs of the same tests.
    return result, re.sub(r"Ran (\d+) tests? in [\d.]+s", r"Ran \1 tests", stream.getvalue())


def names(pairs):
    return [test.id() for test, _ in pairs]


class ConcurrentSuiteTest(unittest.TestCase):
    def test_reports_every_outcome_in_order_as_a_one_by_one_run_does(self):
        loader = unittest.TestLoader()
        case = outcomes_case()
        expected, expected_output = run(loader.loadTestsFromTestCase(case))
        with patch.dict(os.environ, {WORKERS_ENV: "4"}):
            result, output = run(ConcurrentSuite([loader.loadTestsFromTestCase(case)]))
        self.assertEqual(output, expected_output)
        self.assertEqual(result.testsRun, expected.testsRun)
        self.assertEqual(names(result.failures), names(expected.failures))
        self.assertEqual(names(result.errors), names(expected.errors))
        self.assertEqual(names(result.skipped), names(expected.skipped))
        self.assertEqual(names(result.expectedFailures), names(expected.expectedFailures))
        self.assertEqual([test.id() for test in result.unexpectedSuccesses],
                         [test.id() for test in expected.unexpectedSuccesses])
        self.assertFalse(result.wasSuccessful())
        # The cleanup error is reported beside the test's own failure; it does not replace it.
        self.assertIn("the app failed first", output)
        self.assertIn("could not remove the folder", output)

    def test_tests_run_at_the_same_time(self):
        # Each test waits for the other; run one by one, the first would wait out the timeout and fail.
        meeting = threading.Barrier(2, timeout=60)

        class Meet(unittest.TestCase):
            def test_one(self):
                meeting.wait()

            def test_two(self):
                meeting.wait()

        with patch.dict(os.environ, {WORKERS_ENV: "2"}):
            result, output = run(ConcurrentSuite([unittest.TestLoader().loadTestsFromTestCase(Meet)]))
        self.assertTrue(result.wasSuccessful(), output)
        self.assertEqual(result.testsRun, 2)

    def test_run_alone_test_runs_with_no_other_test_running(self):
        lock = threading.Lock()
        running = []
        seen_by_alone = []
        overlap = threading.Barrier(2, timeout=60)

        class Shared(unittest.TestCase):
            def setUp(self):
                with lock:
                    running.append(self.id())
                self.addCleanup(self.leave)

            def leave(self):
                with lock:
                    running.remove(self.id())

            def test_a_before(self):
                overlap.wait()

            def test_b_before(self):
                overlap.wait()

            @run_alone
            def test_c_alone(self):
                with lock:
                    seen_by_alone.append(list(running))

            def test_d_after(self):
                pass

        with patch.dict(os.environ, {WORKERS_ENV: "4"}):
            result, output = run(ConcurrentSuite([unittest.TestLoader().loadTestsFromTestCase(Shared)]))
        self.assertTrue(result.wasSuccessful(), output)
        self.assertEqual(seen_by_alone, [[Shared("test_c_alone").id()]])
        self.assertLess(output.index("test_b_before"), output.index("test_c_alone"))
        self.assertLess(output.index("test_c_alone"), output.index("test_d_after"))

    def test_one_worker_runs_every_test_in_the_runners_own_thread(self):
        threads = []

        class Where(unittest.TestCase):
            def test_one(self):
                threads.append(threading.current_thread())

            def test_two(self):
                threads.append(threading.current_thread())

        with patch.dict(os.environ, {WORKERS_ENV: "1"}):
            result, _ = run(ConcurrentSuite([unittest.TestLoader().loadTestsFromTestCase(Where)]))
        self.assertEqual(result.testsRun, 2)
        self.assertEqual(threads, [threading.main_thread()] * 2)

    def test_failfast_stops_reporting_after_the_first_failure(self):
        loader = unittest.TestLoader()
        case = outcomes_case()
        expected, _ = run(loader.loadTestsFromTestCase(case), failfast=True)
        with patch.dict(os.environ, {WORKERS_ENV: "4"}):
            result, _ = run(ConcurrentSuite([loader.loadTestsFromTestCase(case)]), failfast=True)
        self.assertEqual(result.testsRun, expected.testsRun)
        self.assertEqual(names(result.failures), names(expected.failures))
        self.assertEqual(names(result.errors), names(expected.errors))

    def test_worker_count_must_be_a_positive_whole_number(self):
        for value in ("0", "-2", "two"):
            with self.subTest(value=value), patch.dict(os.environ, {WORKERS_ENV: value}):
                with self.assertRaisesRegex(ValueError, WORKERS_ENV):
                    workers()
        with patch.dict(os.environ, {WORKERS_ENV: "3"}):
            self.assertEqual(workers(), 3)


if __name__ == "__main__":
    unittest.main()
