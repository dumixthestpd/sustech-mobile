# Contributing

Issues and PRs are welcome — a bug report with what you saw and what you expected is worth more
than anything.

## Ground rules

- Keep code, docs, commit messages and baseline `values/strings.xml` in English. Localize UI
  strings in Chinese and Russian alongside the baseline. Server data keeps its supplied language.
- API clients never follow redirects; a write is confirmed by reading the list back, not by trusting
  the response body.
- Wire layers speak raw codes, never UI copy.
- Tests run without the campus network — see [Testing](#testing) below.

## Build

JDK 17+ and Android SDK (platform 34):

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
export ANDROID_HOME=$HOME/Library/Android/sdk
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Testing

Use `-e suite emergency` with the native runner for five categories, all29 situations/88 reading pages,
exact decision/back history and observation-aware reports, automatic location attempt, intercepted
dial/map/share actions, readable address/floor-only sharing, enlarged script recreation, search
restoration and offline maps. The native map check samples the painted old-phone mask and verifies
one-thumb zoom. It never
connects calls or sends messages. Inspect and remove `files/emergency-check` captures afterwards.
Exercise actual Android location permission denial/retry, disabled system location and a controlled
test-provider fix separately, restoring original state. Inspect the compact Services grid and the
Emergency screens at phone width in light/dark themes and font1.3. The required platform permission
dialog is the only initial consent step; no app explanation or network request may gate guidance.
Check shared asset parity with `tools/sync_emergency.py --source <survival-checkout> --check`.

No campus network needed — print flows run against a local mock that speaks the same wire format
(including the RSA login):

```bash
python3 tools/mock_pms.py --port 8080
python3 tools/inject_session.py --base-url http://10.0.2.2:8080 --creds
python3 tools/drive_ui.py --scenario pms-smoke    # also: shell, pms-upload, tis-live, theme
```

`tis-live` runs against the real TIS with your stored account.

The release-only device check uses synthetic attachments and the real Mobile content provider:

```bash
./gradlew testDebugUnitTest assembleRelease assembleReleaseAndroidTest
adb install -r app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb shell am instrument -w edu.sustech.mobile.test/edu.sustech.mobile.ShareFlowCheck
```

It requires the small local `edu.sustech.sink` ShareSink receiver and `edu.sustech.probe` ShareProbe
sender installed on the device. Their
source and build tools are at `D:/dumix/projects/wsa-share-probe` on the development machine.
The check covers PDF, DOCX and image previews, reads the Mobile provider, shares through Android's
chooser to the external receiver (including SHA-256 and seek checks), and chooses **Upload to PMS**
with the same BB file, an external-provider share, a missing-file reset, and ClipData-only receipt.
It never logs in or uploads. It writes screenshots under the app's external
`files/share-check` directory: inspect them, then delete them after review. The instrumentation APK
is a test companion and must never be attached to a public release.

The same runner has a dashboard suite, without the share-helper apps:

```bash
adb shell am instrument -w -e suite dashboard edu.sustech.mobile.test/edu.sustech.mobile.ShareFlowCheck
```

Use `-e suite layout` for the Account home editor: actual pointer drags of cards and shortcuts,
visibility/launch controls and their effect on the actual home/day view. It restores the original local
preferences. Also check return-to-home application and process-restart persistence through the
real UI; inspect phone and wide layouts, confirm reset and verify the BB/bus launch destinations.
Home has only a compact date followed by content: no layout entry, large title or caption.
The editor's list is the preview; there are no separate first-card/preset/up/down controls.
Inspect and remove external `files/drag-check` captures after the suite.

Use `-e suite surface` for the presentation regressions found on a phone: sample the resting
hero button from an actual screen capture, verify the check rejects an injected rectangular band,
check a collapsed empty day and a populated morning/evening day, and scroll
the catalog through its heading to its final service. The heading belongs inside the catalog;
there is no fixed explanatory strip below it. Inspect 360/390dp widths at normal and enlarged
font scales, including mid-scroll and bottom positions. Remove `files/surface-check` captures.
Use `-e suite appearance` for the bus direction/stop regression in both light and dark modes.
It drives chooser and direction taps, verifies saved choices across recreation, checks checked
and unchecked label contrast on neutral/emphasized cards, and rejects stale positions. With
location permission it expects a temporary platform test provider at 22.604,113.998; without
permission it checks that automatic selection requests permission while manual selection works.
Restore permissions and remove the test provider/captures after review. A synthetic position
does not prove that a physical phone can obtain GPS. Check Account theme selection, process
restart and Follow system with both device themes through the actual UI as well.
For permission changes, also test the explanation's Cancel before Continue, platform denial,
retry after dismissing a platform prompt, return from Settings, coarse-only location and the
device location switch being off. Visit Home/Account/transit repeatedly to cover launcher
registration after reused fragments are removed. Cancel must not request the platform permission.
Notification permission alone must not be presented as an enabled BB reminder schedule.
Use `-e suite reminders` on a test device with an existing saved account, notification access
and Alarms & reminders access. It seeds local synthetic deadlines and verifies four distinct
alarms, a real timed OS notification, duplicate suppression, due edits/removal and cancellation.
It never submits coursework. Reminder preferences/snapshot are restored; use the isolated WSA
development device because previously posted deadline notices may be cleared during the fixture.
The runner suspends reminder updates for all other synthetic Today fixtures to protect the real
deadline snapshot. Unit tests freeze the clock and cover multiple offsets, delayed pending alarms,
missed times, deduplication and timezone-independent instants. Review the settings page in both
themes and verify permission cancellation, process restart and actual notification-to-task routing.
Home previews three hours around the current-time marker; an empty period shows the next class
briefly and a confirmed empty day has only a compact status line. Test the complete day, later
hours and weekday navigation separately in the full Courses day/week browser.

Home shows the current day's compact preview; the full scrollable day/week browser remains in
Courses. Use `-e suite refine` for paginated own-attempt
records (including grade zero and teacher feedback), changing the emphasized card, an injected
horizontal assignment swipe, and the compact day/current-time view. Check live submitted work
and feedback separately, using GETs only. A draft is not a submission; unreadable status is unknown.

Use `-e suite account-settings` to drive all seven Account destinations through their real rows,
check that controls remain reachable, and return to the directory without changing Home preferences.
Review the directory and desktop category at 390dp, in both themes and with enlarged text.
Account is a directory; keep its switches, forms, diagnostics and permission requests in category pages.

Use `-e suite phone-regression` for the six installed widget providers, bitmap decoding, narrow/wide
production RemoteViews at font scales 1.0/1.3, complete deadline clocks, course names/room suffixes,
configuration/cache migration and the persisted job's network requirements. Inspect the native boards
under external `files/widget-check`; then remove temporary captures. A native board supplements actual
launcher search, placement, resizing, gear/editor, per-instance management and cold service launches.
Keep the two original provider identities stable. Existing widgets retain their cell spans; resize them
or add a new size. Verify a natural background refresh on a working network lacking VALIDATED as well
as the usual connection. Do not use a forced job run to conceal a strict network constraint failure.
WSA/Neo acceptance does not prove a vivo Android 16 launcher will index or honor pin requests.

Use `-e suite search` with that runner for the WS and future-room search controls. It uses a
synthetic catalog and room calendars, checking combined filters, reset, unknown calendars and
future availability that deliberately differs from current occupancy. It never submits an
application or reservation. Review and remove external `files/search-check` screenshots afterwards.

The dashboard suite exercises the native day/week grid with overlapping synthetic classes and exams,
a bounded 20-announcement summary, deadline-to-content navigation, and the home deadline intents
for a specific content item or the full deadline list. It does not sign in or submit data.
Inspect and remove screenshots from external `files/dashboard-check` after review. This fixture
check does not prove that a signed-in account has published exams; verify live TIS separately.

For changes to the native presentation, also inspect Today, Services, WS and future-room search
in a phone-width window (390dp) and a wide window. Verify that selector labels remain readable,
that occupied/unconfirmed room badges differ from available rooms, and that the service catalog
still scrolls to every registered module. Check actual BB deadline navigation after restarting
the app to clear the instrumentation's synthetic in-memory cache. Remove temporary screenshots
after visual review; keep the build log and signed APK for identification.

**Before publishing a release, install it and exercise the screens you changed on a device or on
Windows Subsystem for Android.** Unit tests and a green `assembleDebug` do not prove the app runs:
v0.3.22 shipped with the entire Loans tab dead — every fetch failed — because that code had never
executed on a device. Read back state transitions with `uiautomator` and visually inspect captures
for clipping, contrast and completeness before claiming a UI change works.

## Release signing

Published APKs are signed with a release key so that releases install over each other. That key is
**not in this repo** — this repo is public, and a leaked signing key lets anyone sign an update that
Android installs silently over the official app. It lives in the private repo
[`sustech-mobile-signing`](https://github.com/dumixthestpd/sustech-mobile-signing) together with
`keystore.properties`.

A checkout reaches it through the gitignored `local.properties`:

```
signing.properties=<path to>/keystore.properties
```

```bash
export JAVA_HOME="<jdk-17>"
./gradlew assembleRelease
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Without `signing.properties` the release build is simply unsigned, so a fresh clone still builds.
Losing the key and leaking it cost the same thing: the next release carries a new key, and every
existing user has to uninstall and reinstall once. A signing key cannot be rotated without that.

## License

The project is under the PolyForm Noncommercial License 1.0.0. **The license may change in the
future** — we are trying to solve the budget problems for iOS publishing. By contributing you accept
that your contribution may be carried into such a future license.
