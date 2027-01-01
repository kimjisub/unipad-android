#!/usr/bin/env python3
"""Check debug collection is off, release collection waits for the app, and neither uses advertising IDs.

Both arguments are merged manifests (Gradle's merged output, or `apkanalyzer manifest print` of an APK).
"""
import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ANDROID = '{http://schemas.android.com/apk/res/android}'
INTERNET = 'android.permission.INTERNET'
AD_ID_COLLECTION = 'google_analytics_adid_collection_enabled'
AD_PERMISSIONS = {
    'com.google.android.gms.permission.AD_ID',
    'android.permission.ACCESS_ADSERVICES_AD_ID',
    'android.permission.ACCESS_ADSERVICES_ATTRIBUTION',
}
# Both builds: each SDK starts off and RecordingSwitch turns it on. A missing value would start it on.
STARTS_OFF = (
    'firebase_analytics_collection_enabled',
    'firebase_performance_collection_enabled',
    'firebase_crashlytics_collection_enabled',
    'firebase_messaging_auto_init_enabled',
)
# What keeps RecordingSwitch from turning a debug build on. In a release these would end all records for good.
DEBUG_COLLECTION_OFF = {
    'firebase_analytics_collection_deactivated': 'true',
    'firebase_performance_collection_deactivated': 'true',
    'unipad_debug_crash_reports': 'false',
}


def metadata(root: ET.Element) -> dict[str, str | None]:
    return {e.get(ANDROID + 'name'): e.get(ANDROID + 'value') for e in root.findall('application/meta-data')}


def permission_names(root: ET.Element) -> list[str]:
    return [e.get(ANDROID + 'name') for e in root if e.tag in ('uses-permission', 'uses-permission-sdk-23')]


def advertising_id_problems(values: dict[str, str | None], permissions) -> list[str]:
    """Advertising ID collection must be off and no advertising permission requested."""
    found = [] if values.get(AD_ID_COLLECTION) == 'false' else \
        [f'{AD_ID_COLLECTION} is {values.get(AD_ID_COLLECTION)!r}, must be false']
    return found + [f'advertising permission {name} is present' for name in sorted(AD_PERMISSIONS & set(permissions))]


def has_internet(root: ET.Element) -> bool:
    return INTERNET in permission_names(root)


def problems(debug: Path, release: Path) -> list[str]:
    found = []
    debug_values = metadata(ET.parse(debug).getroot())
    for name, value in DEBUG_COLLECTION_OFF.items():
        if debug_values.get(name) != value:
            found.append(f'debug: {name} is {debug_values.get(name)!r}, expected {value!r}')
    public = ET.parse(release).getroot()
    for build, values in (('debug', debug_values), ('release', metadata(public))):
        found += [f'{build}: {name} is {values.get(name)!r}, expected \'false\''
                  for name in STARTS_OFF if values.get(name) != 'false']
    if not has_internet(public):
        found.append(f'release: {INTERNET} is missing')
    found += [f'release: debug-only {name} is present' for name in DEBUG_COLLECTION_OFF if name in metadata(public)]
    found += [f'release: {problem}' for problem in advertising_id_problems(metadata(public), permission_names(public))]
    return found


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('debug', type=Path)
    parser.add_argument('release', type=Path)
    args = parser.parse_args()
    errors = problems(args.debug, args.release)
    for error in errors:
        print(f'FAIL: {error}')
    if errors:
        sys.exit(1)
    print('PASS: debug collection off; release collection waits for the app, without advertising IDs or permissions')
