# Static checks of a release candidate

`check_release_bundle.py` compares a release candidate with the last published build
without a device:

```sh
python3 scripts/check_release_bundle.py \
  --previous app-release-<published>.aab --candidate app-release-<candidate>.aab \
  [--feature-on COMPUTER_PAD_ENTRY] --out "$EVIDENCE_DIRECTORY/static"
```

Both builds may be bundles, universal `.apks` sets or APKs. A bundle is turned into a
universal APK with `bundletool build-apks --mode=universal` (bundletool on `PATH`); the
bytecode is read with the newest `dexdump` in `$ANDROID_HOME/build-tools` and the merged
manifest with `$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer` (Homebrew's
apkanalyzer cannot find the SDK's build tools and is not used).

What fails the check:

- **Diagnostic keys**: each system exit key the app writes to crash reports
  (`exit_foreground_screen`, `exit_foreground_pack_open`, `exit_foreground_ms`,
  `exit_process_ms`, `exit_last_screen`, and since 4.4.0 `exit_background_binders`,
  `exit_background_process_ms`, `exit_transfer_done`, `exit_transfer_total`,
  `exit_start_reason`, `exit_start_state`, `exit_start_component`, `exit_start_age_ms`,
  from `SystemExitReporter`) must still be loaded by a `const-string` in the candidate's
  bytecode. R8 removing or renaming one would drop that field from every report.
- **Download count requests**: the names of the two store download count functions,
  `issueDownloadReceipt` and `completeDownload` (`DownloadAccountingHttp`), must each be
  loaded in exactly one method, and the request map built in that method must hold only
  `code`, and only `code` and `receipt`, respectively. A key is read as the string passed
  first to a two-`Object` call (`kotlin.Pair`'s constructor behind `mapOf(a to b)`,
  `Collections.singletonMap`, `Map.put`). An added key such as an install or device id
  fails; so does R8 removing a name or inlining it into a second method, which then needs
  a look by hand.
- **Feature flags the release notes name**: release builds drop `BuildConfig`, so the
  value of each user-visible flag is read from the code it leaves behind
  (`FEATURE_FLAGS`): `COMPUTER_PAD_ENTRY` is on when the bytecode loads
  `ComputerPadActivity` with `const-class` (the Settings entry; 4.4.0 (124), built with
  the flag off, has none). Every value is written in the summary; pass
  `--feature-on NAME` for each feature the release notes announce and `--feature-off NAME`
  for one they must not, and a different value fails. A new boolean `buildConfigField`
  in the release build fails the unit tests until it is named in `FEATURE_FLAGS` or
  `NOT_FEATURES`.
- **Forbidden calls**: no reference to `Landroid/media/MediaPlayer;.<init>` or
  `Landroid/media/MediaPlayer;.create:` in the candidate. The system media player crashed
  in vendor implementations; 4.2.2 constructs it once, 4.3.0 neither constructs nor
  creates it.
- **Permissions**: the set of `uses-permission` names must equal the published build's.
  A planned change is named with `--permission-added NAME` or `--permission-removed NAME`
  (repeat for each), once the store declarations match; a named change that is not in the
  candidate also fails.
- **Device reach**: a `uses-feature` that is required in the candidate but was absent or
  optional before, since devices without it could no longer install the app.
- **Advertising ID**: `google_analytics_adid_collection_enabled` must be `false` and no
  advertising permission may be present (`advertising_id_problems`, shared with
  `check_debug_telemetry_manifest.py`).
- The candidate's version code must be higher than the published build's; a manifest
  whose `versionCode` cannot be read fails.

Other manifest changes are listed, not judged: features added as optional or no longer
required, removed features, `queries` entries and broadcast receivers added or removed,
and changed attributes, such as `maxSdkVersion`, of a permission both builds request.

Exit status: `0` every check passed, `1` a check failed, `2` the check could not run (a
missing file or tool, an unreadable build); `setup-error.txt` then holds the reason.

`--out` must be a new or empty folder. It receives `summary.txt` (the counts per build,
feature flag values, the keys of each download count request, permissions, manifest
changes and the verdict, also printed), `report.json` (everything
read from both builds and the verdict), `manifest-previous.xml`, `manifest-candidate.xml`
and `manifest.diff`. Comparing 4.2.2 with 4.3.0 took about 35 seconds, 4.3.0 with 4.4.0
(124) about a minute on a busy Mac.

To check the verdicts without builds:

```sh
python3 -m unittest discover -s scripts/tests -p test_check_release_bundle.py -v
```
