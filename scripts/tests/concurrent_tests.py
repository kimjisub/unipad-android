"""Run a module's independent tests side by side and report them in their usual order.

The fake device runs spend nearly all their time starting processes: each run starts several
Python helpers and dozens of fake adb shells, one after another, and waits for each. One test's
waits do not depend on another's, so a few tests at a time finish the module sooner. Every test
still runs once, with its own result, and the results reach the runner in the order the tests
would have run one by one, so its output, counts and verdict stay the same.

Use it from a test module with

    from concurrent_tests import load_tests_side_by_side as load_tests

and mark with `run_alone` any test that changes state the others share (for example by patching
`subprocess.run` for the whole process): it runs with no other test running. Set
SCRIPT_TESTS_WORKERS=1 to run every test one by one.
"""
from concurrent.futures import ThreadPoolExecutor
import os
import sys
import unittest

WORKERS_ENV = "SCRIPT_TESTS_WORKERS"
DEFAULT_WORKERS = 4


def run_alone(test_method):
    """Run this test only while no other test of its module is running."""
    test_method.run_alone = True
    return test_method


def workers():
    """How many tests run at once: SCRIPT_TESTS_WORKERS, or DEFAULT_WORKERS when it is unset."""
    value = os.environ.get(WORKERS_ENV, "").strip()
    if not value:
        return max(1, min(DEFAULT_WORKERS, os.cpu_count() or 1))
    try:
        count = int(value)
    except ValueError:
        raise ValueError(f"{WORKERS_ENV} must be a whole number of tests, not {value!r}") from None
    if count < 1:
        raise ValueError(f"{WORKERS_ENV} must be at least 1, not {count}")
    return count


class _Recorder(unittest.TestResult):
    """Keeps what one test reported so it can be handed to the real result later, unchanged."""

    def __init__(self):
        super().__init__()
        self.reports = []

    def startTest(self, test):
        pass

    def stopTest(self, test):
        pass

    def addSuccess(self, test):
        self.reports.append(("addSuccess", (test,)))

    def addFailure(self, test, err):
        self.reports.append(("addFailure", (test, err)))

    def addError(self, test, err):
        self.reports.append(("addError", (test, err)))

    def addSkip(self, test, reason):
        self.reports.append(("addSkip", (test, reason)))

    def addExpectedFailure(self, test, err):
        self.reports.append(("addExpectedFailure", (test, err)))

    def addUnexpectedSuccess(self, test):
        self.reports.append(("addUnexpectedSuccess", (test,)))

    def addSubTest(self, test, subtest, err):
        self.reports.append(("addSubTest", (test, subtest, err)))

    def addDuration(self, test, elapsed):
        self.reports.append(("addDuration", (test, elapsed)))


def _flatten(suite):
    for test in suite:
        if isinstance(test, unittest.TestSuite):
            yield from _flatten(test)
        else:
            yield test


def _has_shared_fixtures(tests):
    """True when a class or module fixture exists; those need TestSuite's own ordering."""
    for test in tests:
        cls = type(test)
        if not isinstance(test, unittest.TestCase):
            return True
        if cls.setUpClass.__func__ is not unittest.TestCase.setUpClass.__func__:
            return True
        if cls.tearDownClass.__func__ is not unittest.TestCase.tearDownClass.__func__:
            return True
        module = sys.modules.get(cls.__module__)
        if hasattr(module, "setUpModule") or hasattr(module, "tearDownModule"):
            return True
    return False


def _is_alone(test):
    return getattr(getattr(test, test._testMethodName, None), "run_alone", False)


def _run_recorded(test):
    recorder = _Recorder()
    test(recorder)
    return recorder


def _replay(test, recorder, result):
    result.startTest(test)
    try:
        for name, args in recorder.reports:
            report = getattr(result, name, None)
            if report is not None:
                report(*args)
    finally:
        result.stopTest(test)


class ConcurrentSuite(unittest.TestSuite):
    """A suite whose tests run a few at a time; see the module docstring."""

    def run(self, result, debug=False):
        tests = list(_flatten(self))
        count = workers()
        if count == 1 or debug or not tests or _has_shared_fixtures(tests):
            return unittest.TestSuite(tests).run(result, debug)
        # What TestSuite.run does when a module's first test starts: end the previous module's
        # class and module fixtures. This module has none of its own (checked above).
        self._tearDownPreviousClass(tests[0], result)
        self._handleModuleFixture(tests[0], result)
        result._previousTestClass = type(tests[-1])
        # Tests between two run_alone tests run side by side; a run_alone test waits for them.
        with ThreadPoolExecutor(max_workers=count, thread_name_prefix="script-test") as pool:
            pending = []
            try:
                for test in tests:
                    if _is_alone(test):
                        if not self._report(pending, result):
                            return result
                        if result.shouldStop:
                            return result
                        test(result)
                    else:
                        pending.append((test, pool.submit(_run_recorded, test)))
                self._report(pending, result)
            finally:
                pool.shutdown(cancel_futures=True)
        return result

    @staticmethod
    def _report(pending, result):
        """Hand the finished tests to `result` in order; False once the runner asked to stop."""
        try:
            for test, future in pending:
                if result.shouldStop:
                    return False
                _replay(test, future.result(), result)
            return True
        finally:
            pending.clear()


def load_tests_side_by_side(loader, standard_tests, pattern):
    """The `load_tests` protocol: run this module's tests with ConcurrentSuite."""
    return ConcurrentSuite([standard_tests])
