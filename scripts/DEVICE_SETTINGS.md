# UI test device preparation

Both `ci-connected-tests.sh` and `run-base-features.sh` record the borrowed device's
`system.font_scale`, `global.window_animation_scale`,
`global.transition_animation_scale` and `global.animator_duration_scale` before
building or starting tests. Values other than an absent setting or numeric `1`
are set to `1.0`. They also record the display size and density overrides `wm size`
and `wm density` report, and reset any override (`wm size reset`, `wm density reset`).
A density override equal to Samsung's `secure default_display_density_forced` is the
density the phone's screen resolution setting chose (a Galaxy S8+ at WQHD+ reports
`Override density: 560` over a physical 420), so it counts as no override.
That setting's lower resolutions (FHD+, HD+) also override the size: the whole panel scaled
down, kept in `secure default_display_size_forced`, at the setting's density. When that density
is the panel's physical one, `wm density` reports no override (a Galaxy S8+ at FHD+:
`Override size: 1080x2220`, `Physical density: 420`, settings `1080,2220` and `420`). Size and
density go together: `wm size reset` clears the size and leaves the whole panel at the lower
resolution's density, a screen the setting never offers. So on a phone set to a lower resolution
that size is the phone's own: it stays, and any other size (a test's, or none at all after a size
reset alone) goes back with `wm size <that resolution>`. A size override that looks like a lower
resolution the setting does not name, at the setting's density, stops preparation before anything
is changed, as neither reset brings that pair back. A density left by a test goes back with
`wm density <the setting's density>`: `wm density reset` returns to `persist.sys.display_density`,
which need not be the setting's. Samsung copies every `wm size` into its size setting and keeps the
copy after `wm size reset` (after a test's `wm size 1600x2560` it reads `1600,2560`), and the tests end
with `wm size reset`, so `finish` writes the lower resolution the run found back (`display_restore`
on the summary line). A run killed without its exit handler on such a phone loses that record: the
next preparation can only reset the size, leaving the whole panel at the lower resolution's density.
Tests that turn the display into a tablet or a larger screen put these back when
they end, but a run stopped inside one leaves them on the emulator: a later run then
starts on a 720 dp-wide display, where the navigation bar is the taskbar and the
navigation overlay wait never sees the phone bar height it expects. Navigation and
cutout overlays and the user rotation are not reset here; the tests that change them
restore what they found. A failed read, write or confirmation stops the run.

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
  holds Samsung's default density, and its lower resolution's size when the phone is set to one;
  `physical_size`, `physical_density` and `samsung_size_setting` are what that check read), the keys
  reset, app verification time, `display_restore` (what `finish` found and wrote back on a phone at
  a lower resolution),
  and any preparation/read error.
- `device-settings-app.txt`: raw app-process confirmation output.
- `ui-status.txt`: its first line says whether preparation completed, when it ran,
  and each reset's old/new values; the following lines retain exit code and elapsed
  time, plus the connected runner's existing test verdict.
- `gradle-ui.txt` and (for the base suite) `instrumentation.txt`: raw test output.
  Connected tests also retain `preflight-build.txt`, `logcat.txt` and
  `test-starts.txt`.

The exit handler records all six values again after success or failure; it
does not rewrite them or conceal test failures. Termination signals use that same
handler. Before it reads anything, the handler force-stops Orchestrator, the app and the test
packages and waits up to 10 seconds until none of their processes, nor an `am instrument` that
started one, is left on the device: a run stopped by a time limit or a signal ends on the computer,
but the tests it started keep running on the device and could change settings after the handler
restored them. `test_apps=stopped` or `test_apps=failed` on the summary line records the outcome,
and a failure fails the run. A forced kill or a disconnected device can prevent the final read; the
next invocation always records and prepares the device afresh. This preparation
belongs to the repository runners and does not change external device lending tools.
