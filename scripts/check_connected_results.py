"""Judge a connected-test run from its JUnit XML, not from Gradle's exit code.

Gradle can finish successfully although the app APK never installed and no app test ran.
A run passes only when every module reports exactly as many tests as its sources declare,
none failed or errored, every skip is explicitly allowed for the device API, and Gradle
printed no install failure. Without --device-api (or CONNECTED_TEST_DEVICE_API), all skips fail.

The expected count is the number of `@Test` annotations under `<module>/src/androidTest`.
Counting the sources means the number can never fall behind newly added tests.
Tests filtered by `@SdkSuppress` on an older device, or inherited from an abstract class,
make the counts differ; the run then fails with both numbers instead of passing silently.

A run of selected tests (`--test CLASS[#METHOD]`, repeated) is judged per selection instead:
every test the selected class declares (or the selected method) must be in the JUnit XML,
and no other test may be. `--plan` prints the modules holding the selection and the
`tests_regex` runner argument and aggregate suites to exclude during discovery.
With no selections, `--plan` prints all modules and the same suite exclusions.

`--suite FILE` prints how many tests the JUnit `@Suite.SuiteClasses` in FILE runs, counted
the same way from the listed classes' sources; a listed class without tests is an error.

Usage: check_connected_results.py [--expected-only | --plan | --suite FILE] [--gradle-output FILE]
                                  [--test CLASS[#METHOD]]... MODULE...
Prints `key=value` lines and exits 1 when the run must not count as a success.
"""
import argparse
import os
from collections import Counter, namedtuple
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

TEST_ANNOTATION = re.compile(r"^\s*@(?:org\.junit\.)?Test\b", re.MULTILINE)
TEST_NAME = re.compile(r"^\s*@(?:org\.junit\.)?Test\b(?:\([^)]*\))?\s*(?:@[\w.]+(?:\([^)]*\))?\s*)*"
                       r"(?:(?:public|override|open|internal|suspend|final)\s+)*(?:fun|void)\s+(`[^`]+`|\w+)",
                       re.MULTILINE)
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)", re.MULTILINE)
SDK_SUPPRESS = re.compile(r"@SdkSuppress\([^)]*\)")
SUITE_CLASSES = re.compile(r"@(?:Suite\.)?SuiteClasses\((.*?)\)\s*\n", re.DOTALL)
CLASS_LITERAL = re.compile(r"([\w.]+)::class")
INSTALL_FAILURE = re.compile(r"Failed to install APK|INSTALL_FAILED")
RESULTS = Path("build/outputs/androidTest-results/connected")
OUTCOMES = ("failure", "error", "skipped")
SUITE_RUNNER = re.compile(r"@(?:org\.junit\.runner\.)?RunWith\(\s*(?:org\.junit\.runners\.)?Suite(?:::class|\.class)\s*\)")
LOG_PROCESS = re.compile(r"^\S+\s+\S+\s+(\d+)\s+\d+\s+[A-Z]\s+")
RUN_START = re.compile(r"\bTestRunner\s*: run started: (\d+) tests")
TEST_START = re.compile(r"\bTestRunner\s*: started: (.+)\(([^()]+)\)\s*$")
TEST_IGNORED = re.compile(r"\bTestRunner\s*: ignored: (.+)\(([^()]+)\)\s*$")


# Keep this list narrow: an assumption is allowed only for the named platform-language checks.
LOCALE_API_REASON = "Requires API 33: LocaleManager.applicationLocales"
API_SKIPS = {
    "com.kimjisub.launchpad.basefeatures.AppearanceAndInsetsTest#languageAndSkinSelectionPersistAndPlayLoadsSelectedSkin": (33, LOCALE_API_REASON),
    **{f"com.kimjisub.launchpad.basefeatures.AudioOutputFailureTest#{name}": (33, LOCALE_API_REASON)
       for name in ("outputStartupFailureShowsEnglishNoticeAndClosesPlayback",
                    "outputStartupFailureShowsKoreanNoticeAndClosesPlayback",
                    "decodingFailureShowsEnglishReasonsAndKeepsRetry",
                    "decodingFailureShowsKoreanReasonsAndKeepsRetry")},
}


def judge_outcomes(label, cases, device_api, lines, reasons):
    outcomes = count_outcomes(cases)
    lines += [f"{label}_{outcome}={count}" for outcome, count in outcomes.items()]
    lines += [f"{label}_executed={len(cases) - outcomes['skipped']}",
              f"{label}_passed={len(cases) - sum(outcomes.values())}"]
    reasons += [f"{label}: {outcomes[outcome]} {outcome}" for outcome in ("failure", "error") if outcomes[outcome]]
    unexpected = 0
    for case in cases:
        if case.outcome != "skipped":
            continue
        name = f"{case.classname}#{case.name}"
        policy = API_SKIPS.get(name)
        if policy and device_api is not None and device_api < policy[0]:
            lines.append(f"allowed_skip={name}: {policy[1]} (device API {device_api})")
        else:
            unexpected += 1
            lines.append(f"unexpected_skip={name}")
    if unexpected:
        reasons.append(f"{label}: {unexpected} skipped")


SourceClass = namedtuple("SourceClass", "module path names unnamed suppressions")
Case = namedtuple("Case", "classname name outcome xml_assumption_failure", defaults=[False])


def platform_locale_assumption(element):
    failures = element.findall('failure')
    if len(failures) != 1 or element.find('error') is not None or element.find('skipped') is not None:
        return False
    trace = (failures[0].text or '').splitlines()
    return bool(trace and trace[0] == 'org.junit.AssumptionViolatedException: ' + LOCALE_API_REASON
                and all(not line.strip() or line.startswith('\tat ') for line in trace[1:]))


def device_cases(cases, device_api):
    """Preserve ordinary failures; only the exact older-API assumption becomes a skip."""
    result = []
    for case in cases:
        policy = API_SKIPS.get(f'{case.classname}#{case.name}')
        if case.xml_assumption_failure and policy and device_api is not None and device_api < policy[0]:
            case = case._replace(outcome='skipped')
        result.append(case)
    return result


def source_files(module):
    sources = Path(module, "src/androidTest")
    return (path for pattern in ("*.kt", "*.java") for path in sources.rglob(pattern))


def expected_tests(module):
    return sum(len(TEST_ANNOTATION.findall(path.read_text(encoding="utf-8")))
               for path in source_files(module))


def source_classes(modules):
    """Map each class with tests, named by its package and file name, to its declared tests."""
    classes = {}
    for module in modules:
        for path in source_files(module):
            text = path.read_text(encoding="utf-8")
            annotations = len(TEST_ANNOTATION.findall(text))
            if not annotations:
                continue
            names = [name.strip("`") for name in TEST_NAME.findall(text)]
            package = PACKAGE.search(text)
            class_name = f"{package.group(1)}.{path.stem}" if package else path.stem
            classes[class_name] = SourceClass(module, path, names, annotations - len(names),
                                              SDK_SUPPRESS.findall(text))
    return classes


def reported_cases(module):
    """Return (test cases in the module's JUnit XML, unreadable report errors)."""
    cases, unreadable = [], []
    for report in sorted(Path(module, RESULTS).rglob("TEST-*.xml")):
        try:
            elements = list(ET.parse(report).getroot().iter("testcase"))
        except ET.ParseError as error:
            unreadable.append(f"{module}: unreadable report {report}: {error}")
            continue
        for element in elements:
            outcome = next((name for name in OUTCOMES if element.find(name) is not None), None)
            cases.append(Case(element.get("classname"), element.get("name"), outcome,
                              platform_locale_assumption(element)))
    return cases, unreadable


def count_outcomes(cases):
    outcomes = dict.fromkeys(OUTCOMES, 0)
    for case in cases:
        if case.outcome:
            outcomes[case.outcome] += 1
    return outcomes


def duplicate_cases(cases):
    counts = Counter((case.classname, case.name) for case in cases)
    return [f"duplicate test {classname}#{name}: {count} reports"
            for (classname, name), count in sorted(counts.items()) if count > 1]


def judge_module(module, lines, reasons, device_api=None):
    expected = expected_tests(module)
    cases, unreadable = reported_cases(module)
    cases = device_cases(cases, device_api)
    discovered = len(cases)
    lines += [f"{module}_expected={expected}", f"{module}_discovered={discovered}"]
    reasons += unreadable + duplicate_cases(cases)
    classes = source_classes([module])
    expected_names = {(classname, name) for classname, source in classes.items() for name in source.names}
    reported_names = {(case.classname, case.name) for case in cases}
    for classname, name in sorted(expected_names - reported_names):
        reasons.append(f"{module}: missing {name} in {classname}")
    for classname, name in sorted(reported_names - expected_names):
        reasons.append(f"{module}: unexpected test {classname}#{name}")
    if discovered == 0:
        reasons.append(f"{module}: no JUnit results (sources have {expected})")
    elif discovered != expected:
        reasons.append(f"{module}: discovered {discovered} tests, sources have {expected}")
    judge_outcomes(module, cases, device_api, lines, reasons)


def resolve_selection(selectors, classes):
    """Return ({selector: (class name, expected test names)}, reasons a selector names no test)."""
    selection, reasons = {}, []
    for selector in selectors:
        class_name, _, method = selector.partition("#")
        source = classes.get(class_name)
        if source is None:
            reasons.append(f"{selector}: no class with @Test methods has this name")
            continue
        if source.unnamed:
            reasons.append(f"{selector}: {source.unnamed} @Test methods in {source.path} have unreadable names")
        if method and method not in source.names:
            reasons.append(f"{selector}: {class_name} declares no @Test {method}")
            continue
        selection[selector] = (class_name, [method] if method else source.names)
    return selection, reasons


def tests_regex(selection):
    """AndroidJUnitRunner matches tests_regex against `class#method`."""
    alternatives = (re.escape(class_name) + "#" + (".*" if selector == class_name else re.escape(names[0]))
                    for selector, (class_name, names) in selection.items())
    return "^(?:" + "|".join(alternatives) + ")$"


def aggregate_suites(modules):
    suites = []
    for module in modules:
        for path in source_files(module):
            text = path.read_text(encoding="utf-8")
            if SUITE_RUNNER.search(text):
                package = PACKAGE.search(text)
                suites.append(f"{package.group(1)}.{path.stem}" if package else path.stem)
    return sorted(suites)


def plan_selection(selectors, modules):
    classes = source_classes(modules)
    selection, reasons = resolve_selection(selectors, classes)
    if reasons:
        print("\n".join(["verdict=fail"] + [f"reason={reason}" for reason in reasons]))
        return 1
    holding = {classes[class_name].module for class_name, _ in selection.values()} if selectors else set(modules)
    planned_modules = [module for module in modules if module in holding]
    print("modules=" + " ".join(planned_modules))
    print("not_class=" + ",".join(aggregate_suites(planned_modules)))
    if selectors:
        print("tests_regex=" + tests_regex(selection))
    return 0


def suite_expected(suite, modules):
    """Print the suite's test count; listed classes resolve like Kotlin names in the suite's package."""
    text = Path(suite).read_text(encoding="utf-8")
    listed = SUITE_CLASSES.search(text)
    names = CLASS_LITERAL.findall(listed.group(1)) if listed else []
    package = PACKAGE.search(text)
    classes = source_classes(modules)
    reasons = [] if names else [f"{suite}: no @Suite.SuiteClasses with ::class entries"]
    expected = 0
    for name in names:
        class_name = name if "." in name or not package else f"{package.group(1)}.{name}"
        source = classes.get(class_name)
        if source is None:
            reasons.append(f"{suite}: {class_name} declares no @Test in {' '.join(modules)}")
        else:
            expected += len(source.names) + source.unnamed
    if reasons:
        print("\n".join(["verdict=fail"] + [f"reason={reason}" for reason in reasons]))
        return 1
    print(f"suite_expected={expected}")
    return 0


def judge_selection(selectors, modules, lines, reasons, device_api=None):
    classes = source_classes(modules)
    selection, unresolved = resolve_selection(selectors, classes)
    reasons += unresolved
    cases = []
    for module in modules:
        module_cases, unreadable = reported_cases(module)
        module_cases = device_cases(module_cases, device_api)
        cases += module_cases
        reasons += unreadable
    reasons += duplicate_cases(cases)
    for module in modules:
        expected = {(class_name, name) for class_name, names in selection.values()
                    if classes[class_name].module == module for name in names}
        discovered = len(reported_cases(module)[0])
        lines += [f"{module}_expected={len(expected)}", f"{module}_discovered={discovered}"]
    claimed = set()
    for selector, (class_name, expected) in selection.items():
        ran = [case for case in cases if case.classname == class_name
               and (selector == class_name or case.name == expected[0])]
        claimed.update(ran)
        lines += [f"{selector}_expected={len(expected)}", f"{selector}_discovered={len(ran)}"]
        missing = [name for name in expected if name not in {case.name for case in ran}]
        if missing or len(ran) != len(expected):
            reason = f"{selector}: discovered {len(ran)} tests, sources have {len(expected)}"
            if missing:
                reason += "; missing " + ", ".join(missing)
            suppressions = classes[class_name].suppressions
            if suppressions:
                reason += "; the class has " + ", ".join(suppressions) + ", which skips it on older devices"
            reasons.append(reason)
        judge_outcomes(selector, ran, device_api, lines, reasons)
    unselected = [f"{case.classname}#{case.name}" for case in cases if case not in claimed]
    if unselected:
        reasons.append(f"{len(unselected)} tests ran outside the selection: " + ", ".join(unselected))


def start_records(text):
    """Separate Orchestrator's dry collection run using its explicit lifecycle marker.

    Collection also emits TestRunner starts. The next runner process after the
    collection marker is its dry run; real executions start after that run ends.
    Never infer collection from test count or speed: even a single method is collected.
    """
    executed, collected, reasons = [], [], []
    pending, collector = False, None
    declared, offset = 0, 0
    for line in text.splitlines():
        if "AndroidTestOrchestrator:" in line and "starting test collection" in line:
            if pending or collector:
                reasons.append("overlapping test collection markers")
            pending = True
        process = LOG_PROCESS.match(line)
        run = RUN_START.search(line)
        start = TEST_START.search(line) or TEST_IGNORED.search(line)
        if pending and run:
            if not process:
                reasons.append("collection runner has no process id")
                continue
            collector = process.group(1)
            declared, offset = int(run.group(1)), len(collected)
            pending = False
        if start:
            if not process:
                reasons.append("test start has no process id: " + line)
            elif process.group(1) == collector:
                collected.append(line)
            else:
                executed.append(line)
        if collector and process and process.group(1) == collector and re.search(r"\bTestRunner\s*: run finished:", line):
            if len(collected) - offset != declared:
                reasons.append("incomplete test collection starts")
            collector = None
    if pending or collector:
        reasons.append("incomplete test collection lifecycle")
    return executed, collected, reasons


def judge_starts(path, modules, lines, reasons):
    """The streaming runner log retains starts even when XML merges repeated names."""
    try:
        text = Path(path).read_text(encoding="utf-8", errors="replace")
    except OSError as error:
        reasons.append(f"test starts unreadable: {error}")
        return
    executed, collected, errors = start_records(text)
    reasons += errors
    starts = Counter((match.group(2), match.group(1))
                     for line in executed if (match := TEST_START.search(line)))
    ignored = Counter((match.group(2), match.group(1))
                      for line in executed if (match := TEST_IGNORED.search(line)))
    collection = Counter((match.group(2), match.group(1))
                         for line in collected if (match := TEST_START.search(line) or TEST_IGNORED.search(line)))
    lines += [f"collection_starts={sum(collection.values())}", f"collection_starts_unique={len(collection)}"]
    for (classname, name), count in sorted(collection.items()):
        if count > 1:
            reasons.append(f"duplicate collection test {classname}#{name}: {count} starts")
    cases = [case for module in modules for case in reported_cases(module)[0]]
    reported = {(case.classname, case.name) for case in cases}
    skipped = {(case.classname, case.name) for case in cases if case.outcome == 'skipped'}
    lines += [f"test_starts={sum(starts.values())}", f"test_starts_unique={len(starts)}"]
    lines.append(f"test_ignored={sum(ignored.values())}")
    for classname, name in sorted(ignored.keys() - skipped):
        reasons.append(f"ignored test without skipped JUnit result {classname}#{name}")
    events = starts + ignored
    for (classname, name), count in sorted(events.items()):
        if count > 1:
            reasons.append(f"duplicate test start {classname}#{name}: {count} starts")
        if (classname, name) not in reported:
            reasons.append(f"test start without JUnit result {classname}#{name}")
    for classname, name in sorted(reported - events.keys()):
        reasons.append(f"missing test start {classname}#{name}")


def install_failures(gradle_output):
    try:
        text = Path(gradle_output).read_text(encoding="utf-8", errors="replace")
    except OSError as error:
        return [f"gradle output unreadable: {error}"]
    return [f"install failure: {line.strip()}" for line in text.splitlines()
            if INSTALL_FAILURE.search(line)]


def xml_counters_match(modules):
    """Do not excuse Gradle when XML metadata reports failures missing from its cases."""
    seen = False
    for module in modules:
        for report in Path(module, RESULTS).rglob('TEST-*.xml'):
            seen = True
            try:
                root = ET.parse(report).getroot()
                suites = [root] if root.tag == 'testsuite' else root.findall('testsuite')
                if not suites:
                    return False
                cases = list(root.iter('testcase'))
                for counter, tag in (('tests', None), ('failures', 'failure'),
                                     ('errors', 'error'), ('skipped', 'skipped')):
                    declared = sum(int(suite.attrib[counter]) for suite in suites)
                    actual = len(cases) if tag is None else sum(case.find(tag) is not None for case in cases)
                    if declared != actual:
                        return False
            except (ET.ParseError, OSError, KeyError, ValueError):
                return False
    return seen


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--expected-only", action="store_true",
                        help="print the source test counts and exit")
    parser.add_argument("--plan", action="store_true",
                        help="print modules, suite exclusions and an optional selection regex, then exit")
    parser.add_argument("--suite", metavar="FILE",
                        help="print the number of tests the JUnit suite in FILE runs, then exit")
    parser.add_argument("--device-api", type=int, default=os.environ.get("CONNECTED_TEST_DEVICE_API"),
                        help="device SDK level; permits only named API-specific assumptions (also CONNECTED_TEST_DEVICE_API)")
    parser.add_argument("--test-starts", help="streamed TestRunner log to check for repeated or missing starts")
    parser.add_argument("--gradle-output", help="Gradle console output to scan for install failures")
    parser.add_argument("--test", action="append", default=[], metavar="CLASS[#METHOD]",
                        help="judge only this selected class or method (repeatable)")
    parser.add_argument("modules", nargs="+")
    args = parser.parse_args()
    if args.expected_only:
        for module in args.modules:
            print(f"{module}_expected={expected_tests(module)}")
        return 0
    if args.suite:
        return suite_expected(args.suite, args.modules)
    if args.plan:
        return plan_selection(args.test, args.modules)
    lines, reasons = [], []
    if args.device_api is not None:
        if args.device_api < 24:
            parser.error("--device-api must be at least the app minimum (24)")
        lines.append(f"device_api={args.device_api}")
    if args.test:
        judge_selection(args.test, args.modules, lines, reasons, args.device_api)
    else:
        for module in args.modules:
            judge_module(module, lines, reasons, args.device_api)
    cases = device_cases([case for module in args.modules for case in reported_cases(module)[0]], args.device_api)
    outcomes = count_outcomes(cases)
    assumptions = sum(case.outcome == 'skipped' and case.xml_assumption_failure for case in cases)
    raw_failures = sum(case.outcome == 'failure' or case.xml_assumption_failure for case in cases)
    lines += [f'raw_xml_failures={raw_failures}', f'xml_assumption_failures={assumptions}']
    lines += [f"total_discovered={len(cases)}", f"total_executed={len(cases) - outcomes['skipped']}",
              f"total_passed={len(cases) - sum(outcomes.values())}"]
    lines += [f"total_{outcome}={count}" for outcome, count in outcomes.items()]
    if args.test_starts:
        judge_starts(args.test_starts, args.modules, lines, reasons)
    if args.gradle_output:
        reasons += install_failures(args.gradle_output)
    reporter_failure = False
    if assumptions and not reasons and args.gradle_output:
        try:
            gradle = Path(args.gradle_output).read_text(encoding='utf-8', errors='replace')
        except OSError:
            gradle = ''
        unrelated = re.search(r'unknown platform error|platformexception|device.*disconnected|'
                              r'instrumentation.*failed|process crashed', gradle, re.IGNORECASE)
        counters_match = xml_counters_match(args.modules)
        if not counters_match:
            reasons.append('JUnit XML totals are missing or do not match cases; '
                           'Gradle failure cannot be explained by API assumptions')
        reporter_failure = ('FAILURE: Build failed with an exception.' in gradle
                            and 'There were failing tests.' in gradle and not unrelated
                            and raw_failures == assumptions and counters_match)
    lines.append(f'gradle_assumption_reporter_failure={int(reporter_failure)}')
    lines.append("verdict=" + ("fail" if reasons else "pass"))
    lines += [f"reason={reason}" for reason in reasons]
    print("\n".join(lines))
    return 1 if reasons else 0


if __name__ == "__main__":
    sys.exit(main())
