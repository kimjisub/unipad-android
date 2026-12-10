# Upgrade over the published build

`upgrade_check.py` checks that installing a release candidate over the published
build keeps what users saved: pack folders, bookmarks and play history in
`UniPad.db`, and the settings in `shared_prefs/data.xml`. It uses an emulator
that is already running and does not start or stop one.

```sh
python3 scripts/upgrade_check.py --serial "$ANDROID_SERIAL" \
  --old app-release-<published>.aab --new app-release-<candidate>.aab \
  --out "$EVIDENCE_DIRECTORY/upgrade"
```

`--old` and `--new` take bundles, universal `.apks` sets or APKs of the same
package. Bundles are converted with `bundletool build-apks --mode=universal` and
bundletool's debug key, so two release bundles install over each other; this
checks the app's own upgrade code, not a Play-signed update. The run refuses
builds of different packages, different signers or a version code that is not
higher.

The emulator must run Android 11 (API 30) or newer and allow `adb root` (an image
without Play Store): release builds cannot be read with `run-as`, and airplane
mode is switched with `cmd connectivity airplane-mode`. For the run the script
turns on airplane mode and `debug.firebase.analytics.app`. It uninstalls the
package before each scenario, and at the end, however the run ends, uninstalls it
before restoring the network, the analytics flag and the root state.

There are five scenarios, run in this order unless `--scenario` names some: one for
each saved state of the tap-order setting (`trace-absent`, `trace-on`, `trace-off`:
`TraceLogClassic` absent, `true`, `false`), `legacy-theme`, which has no tap-order
setting saved and adds the bundled theme step below, and `real-autofit-store`, which has
no tap-order setting saved and lets the older build make its own autofit result and hold a
Store pack (below). Each scenario:

1. Install `--old`, open it, add three packs to its pack folder and wait until it
   has made their database rows.
2. In the formats the old build wrote, set a bookmark on one pack, three plays and
   a last-opened time on another, and the list sort (`SortMethod`, `SortOrder`),
   `SlideMode` and the tap-order state. Open the old build again; it must still
   hold those rows and settings, list the three packs and not have crashed.
   Pack A keeps its original `autoPlay`. Packs B and C contain a changed
   `autoPlay` plus the original saved as `autoPlay_2026_11_11-15_32_39` (the
   dated backup used by older builds) and `autoPlay_previous`, respectively.
   These are seeded file layouts equivalent to completed automatic mapping;
   the check does not run the mapper or test restoring a backup. Before the
   upgrade, all five autoplay and backup files must match their seeded hashes.
3. `adb install -r` the new build and open it twice.
4. Fail if the new build does not install, does not reach its pack list or stops
   soon after opening; on any lost, changed or added pack file, any changed, lost
   or added database row, a database that cannot be read, a lower database
   version, any changed or lost setting, a `TraceLogClassic` written when none was
   saved, a pack missing from the list on screen, or a crash or ANR of the package
   in the crash and event logs since the upgrade.

## Autofit and Store pack made by the older build

Step 2 above writes the autofit layout as files. `real-autofit-store` checks what the older
build itself leaves:

- **Store pack.** Before the older build is installed, the run reads the Store list
  (`https://unipad-e41ab.firebaseio.com/store.json`, the node the Store screen lists), sizes
  every entry that has a file address of its own with a HEAD request, and fetches the
  smallest one on this computer from that address, as the older build does (it prefers the
  entry's own address and falls back to `downloadUniPackLegacy` only without one). It unpacks
  the archive like the older build's Store download (`FileManager.removeDoubleFolder`) and, in
  step 1, puts it in the app's pack folder under the Store code (characters
  `|\?*<":>/` removed), the folder a Store download is saved in; the older build makes its
  database row when it lists the packs. Neither build keeps a separate Store marker in its
  database or settings: the Store screen shows a pack as downloaded when its folder name is
  the Store code. So the folder name, its files and its row are what is compared.
- **No download is counted.** A GET to `downloadUniPackLegacy` or `increaseDownloadCount`
  (`us-central1-unipad-e41ab.cloudfunctions.net`) counts a download; the request helper refuses
  such a GET before it is sent, also as a redirect target, and follows redirects one at a time so
  each address is checked. The emulator stays in airplane mode, so the older build sends nothing
  either. Every request (method, address, status, time) is in `store-pack/requests.json`, with
  `counting_gets_sent`, which must read 0; `store-pack/store-pack.json` names the pack, its
  address, size and archive hash. The pack is fetched once per run.
- **Autofit.** After the older build has made the rows, the run opens the first pack's play
  screen, presses Menu, Auto Mapping and Fit (English or Korean labels, read from
  `uiautomator dump`), and waits up to 60 seconds until the pack folder holds
  `autoPlay_previous` and no `.autoPlay.*` save folder. `autofit/` keeps each screen's dump and
  screenshot, the folder listing and both files as saved. The play screen raises the pack's play
  count; step 2 then seeds the rows and settings as in every scenario.
- **Before the upgrade** the run requires that `autoPlay` differs from the original, that
  `autoPlay_previous` holds the original, that no save is left unfinished, that the Store
  pack's folder and row (no bookmark, no plays) exist, and that the list shows the Store pack's
  title beside the three others. Packs B and C keep their seeded layouts and checks.
- **After the upgrade**, besides the checks in step 4, each change to the autofit files is
  named as `the real autofit result changed after the upgrade: <file> <before> -> <after>`, and
  a Store pack whose files or row changed as `Store pack <code>: …`. `result.json` records the
  autofit file hashes before and after, whether the older build's result equals the layout the
  other scenarios seed (`same_as_seeded_layout`), and the Store pack with its row before and
  after.

Exit status 2 (with the reason in `setup-error.txt`) when the Store list, the HEAD sizes, the
download or the archive fails (`see store-pack/requests.json`), when a label is not on the
play screen within 30 seconds (`real autofit: no Menu / 메뉴 …; see autofit/menu.xml`), when
the mapped file is not saved in time, or when the baseline above does not hold; exit status 1
when the newer build changes the autofit result or the Store pack. The mapping depends on the
older build: the run was written against 4.3.0 (123), whose play menu has these labels.

## Bundled theme from older builds

In `legacy-theme`, after step 2 and with the older build stopped, the run leaves what
builds before 4.3.0 left for a user who chose the bundled S skin: `SelectedTheme` set to
`zip://sskin` in `data.xml`, and the theme's files (copied from
`app/src/main/assets/themes/sskin`) in `themes/sskin` of the app's external files folder
(`Android/data/<package>/files`, where the older builds extracted it). This state is
written directly, so it does not depend on which build `--old` is. After the upgrade,
besides the checks above, the scenario fails unless `SelectedTheme` reads
`asset://sskin`, the `themes/sskin` folder is gone, and the play screen is drawn in the
S skin. For the play screen it opens the first pack's play screen three times and
screenshots it once it stops changing: as the upgrade left it, then with no theme
selected (the default theme), then with `asset://sskin` selected directly. The first
must differ from the default theme's by at least 8 grey levels (mean over a 16x9 grid,
0–255) and by at least four times more than it differs from the S skin chosen directly;
the 4.2.2 → 4.3.0 run measured 98.9 and 0.0. These are in
`legacy-theme/after/theme-screen.json`, with `play-migrated.png`, `play-default.png` and
`play-sskin.png`; `legacy-theme/legacy-theme/` keeps the settings and folder listing
left before the upgrade. The theme checks are skipped when the newer build already
failed to install or open. A play screen that does not open and come to rest within 30
seconds (the app crashed drawing the theme, or hangs) fails the scenario like any other
check: its crash and ANR lines and `result.json` are kept, the remaining screenshots are
not taken, and the run exits 1.

The pack file comparison includes every `autoPlay` and both backup formats:
rewriting or deleting any of them fails the upgrade with its relative path in
`problems`. The original and mapped contents differ, so replacing a mapped
autoplay with its backup also fails. Every tap-order scenario covers both
backup formats, regardless of the version supplied with `--old`.

Exit status 0 means every scenario passed, 1 that a check failed (the problems are
printed and in `report.json`), 2 that the run could not reach the upgrade or
stopped on an unexpected error (`setup-error.txt`, with the traceback when there
is one). When a scenario has already failed, a later scenario that cannot start
does not hide it: the run exits 1 and `report.json` lists that scenario under
`not_run`. Each scenario folder keeps `before/` and `after/` with the database,
`data.xml`, pack file hashes, the screen dump and a screenshot, and `result.json`.
Give every run a new, empty output folder. On a busy Mac all four earlier scenarios took
eight minutes (4.2.2 → 4.3.0, 2026-11-24) and `legacy-theme` alone three; a new build
that fails to open adds up to two minutes per scenario. A shell or tool that ends
commands after ten minutes can run the scenarios in two calls with `--scenario`, each
with its own output folder.

The screen is read with `uiautomator dump`. The device rental's snapshot helper
(`com.callstack.agentdevice.snapshothelper`) holds the accessibility connection while it
runs and the dump then comes back empty, so the run stops that helper before the first
scenario (the rental's next screen command starts it again). If the dump is still empty
after three tries before the upgrade, the run stops with exit status 2 and says so, rather
than reporting the packs as missing from the list. After the upgrade the older build's
screens have already been read, so an empty dump there is the newer build's problem: the
scenario fails with `screen after the upgrade: …`, its crash lines and `result.json`, and
the run ends with exit status 1.

To check the fixtures and failure verdicts without an emulator:

```sh
python3 -m unittest discover -s scripts/tests -p test_upgrade_check.py -v
```

These tests change and delete each of the five temporary autoplay/backup files,
then require a failed scenario report naming that file. They also reject a
missing backup before the upgrade begins. For `real-autofit-store` they drive the autofit
presses and the Store pack preparation against a fake device and a fake web server: a missing
label, a mapping never saved and each Store pack failure must stop the run with exit status 2
and their reason, a redirect to a counting function must be refused unsent, and a changed
autofit file or Store pack after the upgrade must fail with exit status 1 naming it. App launch
and installation are simulated in these tests; use the emulator command above to check a real
update.
