# UI test device preparation

Both `ci-connected-tests.sh` and `run-base-features.sh` record the borrowed device's
`system.font_scale`, `global.window_animation_scale`,
`global.transition_animation_scale` and `global.animator_duration_scale` before
building or starting tests. Values other than an absent setting or numeric `1`
are set to `1.0`, and `finish` writes these four back to what preparation left where they differ
(`settings_restore` on the summary line): a run stopped inside a test left its largest font size
(2.0), and the stopped Gradle run left the animations off (0). They also record the display size and density overrides `wm size`
and `wm density` report, and reset any override (`wm size reset`, `wm density reset`).
On a Samsung phone with a screen resolution setting (one that has
`secure default_display_density_forced`) the phone's own display is the resolution chosen there,
not the whole panel. Choosing it writes its density to `persist.sys.display_density`, and
`ro.sf.init.lcd_density` is the whole panel's; `wm` writes neither. A Galaxy S8+ (1440x2960 panel at
560, physical density 420) reads 560 at WQHD+, 420 at FHD+ and 280 at HD+. A lower resolution is the
whole panel scaled by their ratio (FHD+: 1080x2220, HD+: 720x1480) and shows in `wm size` as an
override; `wm density` reports the chosen density as an override unless it is the physical one
(`Override density: 560` at WQHD+, none at FHD+). That size and density count as no override, and a
size or density left by a test goes back with `wm size <that resolution>` (`wm size reset` at the whole
panel) and `wm density <the chosen density>`: `wm density reset` and `wm size reset` return to the whole
panel (560, 1440x2960) whatever resolution is chosen. The secure settings themselves cannot say which
resolution is chosen: Samsung copies every `wm size` and `wm density` into
`default_display_size_forced` and `default_display_density_forced` and keeps the copy after a reset
(after a test's `wm density 266` it reads 266). When those two properties do not name a resolution of
the panel (missing, or not a whole ratio of it), preparation stops before anything is changed. The tests
end with `wm size reset` and `wm density reset`, so on such a phone `finish` writes the chosen
resolution back before it restores the rotation (`display_restore` on the summary line); a run killed
without its exit handler is put back by the next preparation.
Tests that turn the display into a tablet or a larger screen put these back when
they end, but a run stopped inside one leaves them on the emulator: a later run then
starts on a 720 dp-wide display, where the navigation bar is the taskbar and the
navigation overlay wait never sees the phone bar height it expects.
The navigation mode is recorded before the run and written back by `finish` where it differs:
the enabled `com.android.internal.systemui.navbar.*` overlay and, written first as the tests do,
Samsung's `global navigation_bar_gesture_while_hidden`, which One UI on Android 12 reads to choose
the mode (`navigation_restore` on the summary line). The tests that switch them put back what they
found, but a run stopped inside one left the test's mode on the borrowed phone. The cutout overlay
is not recorded; the tests that change it restore what they found.
The user rotation is kept unless it is locked to a rotation other than the natural one, which
is moved to the natural rotation for the run and put back afterwards
([the instrumented test inventory](../app/src/androidTest/README.md)). A failed read, write or confirmation stops the run.

Preparation installs the debug app and test APK and runs `DeviceSettingsProbe`
in the target app process. This is a separate instrumentation component, not a
JUnit test: it does not change test discovery, selection or suite counts. It
checks the app's resource font scale and the three animation settings read by
the app. It does not check the process's internal animator scale: a process
without a window can report the default even when the system setting differs.
Only its explicit success verdict lets the test run start.
The connected runner then uninstalls both preparation APKs before Gradle starts
so tests receive a fresh install, and design-only runs leave neither APK behind.
Preparation failures also attempt to remove both APKs.
Gradle's existing animation-disable behavior during connected tests is unchanged.

Results default to `.ci-results` for connected tests and
`.ci-results/base-features` for the base feature suite. Set `CI_RESULTS_DIR` to a
persistent output folder to keep them elsewhere. Each invocation replaces the
previous invocation's files, so archive a round before reusing that folder.
Each invocation deletes `ui-status.txt` when it starts and writes it again only in
its exit handler: a folder without `ui-status.txt` holds a run that never finished
(killed, disconnected or still running), never a pass.

- `device-settings.json`: timestamped `before`, normalized `after`, and `final`
  snapshots (an empty `display.size` or `display.density` means no override; `device_defaults`
  holds the density of Samsung's chosen resolution, and its size when that is a lower resolution;
  `chosen_density`, `panel_density`, `physical_size` and `physical_density` are what it was worked out
  from, `samsung_density_setting` and `samsung_size_setting` what the secure settings held, and
  `resolution_error` why it could not be), the keys reset, app verification time, `display_restore`
  (what `finish` found and wrote back on such a phone), `settings_restore` (the font and animation
  settings `finish` found changed), `navigation_before` and
  `navigation_restore` (the navigation mode recorded and what `finish` found),
  and any preparation/read error.
- `device-settings-app.txt`: raw app-process confirmation output.
- `ui-status.txt`: its first line says whether preparation completed, when it ran,
  and each reset's old/new values; the following lines retain exit code and elapsed
  time, plus the connected runner's existing test verdict. The connected runner also
  writes `run_verdict`, `test_verdict`, `connected_gradle_exit_code`, `first_failure`
  and any `cleanup_failure` lines between them (see the
  [instrumented test inventory](../app/src/androidTest/README.md)).
- `gradle-ui.txt` and (for the base suite) `instrumentation.txt`: raw test output.
  Connected tests also retain `preflight-build.txt`, `logcat.txt` and
  `test-starts.txt`.

The exit handler records all six values again after success or failure; it
does not rewrite them or conceal test failures. Termination signals use that same
handler; in the connected runner a further signal while the handler runs is recorded as a
`cleanup_failure` and does not cut the handler short. Before it reads anything, the handler force-stops Orchestrator, the app and the test
packages and waits up to 10 seconds until none of their processes, nor an `am instrument` that
started one, is left on the device: a run stopped by a time limit or a signal ends on the computer,
but the tests it started keep running on the device and could change settings after the handler
restored them. `test_apps=stopped` or `test_apps=failed` on the summary line records the outcome,
and a failure fails the run. A forced kill or a disconnected device can prevent the final read; the
next invocation always records and prepares the device afresh. This preparation
belongs to the repository runners and does not change external device lending tools.
