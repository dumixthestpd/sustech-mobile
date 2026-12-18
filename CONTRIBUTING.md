# Contributing

Issues are open to everyone. Pull requests are accepted from SUSTech-related contributors
after first-contribution affiliation review. Unaffiliated issues have lower default priority.

## Trusted dependency automation

GitHub's official Dependabot account is exempt from human campus-affiliation and
login declarations for dependency-only changes. Its immutable account ID, bot type,
same-repository head and Dependabot branch are checked. A maintainer must still review
and record the exact head as dependency-only; normal CI and code review remain required.
Other bots and human contributors do not inherit this exception.

## First contribution: affiliation review

SUSTech-VibeCoding members and contributors explicitly exempted by the owner
can leave the verification reference blank. This includes private memberships
after the next roster sync. The validation checklist still applies.


Before your first PR, identify your relationship to SUSTech. There are two routes:

- **Public GitHub statement:** your profile clearly states your SUSTech identity
  and role. Ask the maintainer to review that statement; a GitHub contributor
  badge or a previous unverified merge does not establish campus affiliation.
- **Private verification:** if you do not want your identity public, contact
  [the maintainer](mailto:dumixthestpd@hotmail.com) with your GitHub handle and
  campus ID or other affiliation evidence. Do not publish your student/staff ID,
  ID card, admission/visit documents, or personal contact details in a PR or issue.

Current students and staff should state their role. Visitors should give their
host/department, visit dates, purpose, and relevant services; alumni should state
their graduation affiliation and current connection to SUSTech. Visitors/alumni
must supply supporting evidence privately or link suitable public evidence.
Being a visitor or alumnus does not itself authorize use of a campus account.

The maintainer records an opaque verification reference after review. Put only
that reference in your PR. Accepted contributors do not repeat identity proof
for each PR; report a change in affiliation or authorized service access. A
maintainer can revoke acceptance if the relationship or account scope changes.
No passwords, cookies, tokens, or account access are ever requested as proof.

## Logged-in stability

For each functional PR, explicitly confirm that the affected behavior stays
stable while signed in to your own authorized SUSTech account. State the tested
commit, date, services, steps, repeated results, and adjacent behavior checked.
Do not describe mocked tests, public-only requests, or an expired session as
logged-in verification. Never perform real bookings, submissions, or other
account mutations solely to satisfy this requirement without authorization.

The maintainer reviews the evidence and records validation against the exact PR
head. A new commit needs renewed behavioral validation, not renewed identity
proof. Documentation/CI-only changes can receive an explicit maintainer-recorded
`not-applicable` validation with a reason; they must not claim a live test.
Owner-authored administrative changes use the owner exception in the gate.
Functional changes still need the appropriate account verification before release.

Unaffiliated PRs are not accepted. Issues remain open to everyone. Verified campus
reports are normally prioritized, followed by unverified reports and unaffiliated
requests. Security, data loss, severity, and reproducibility can override that
default. Authentication bugs should describe the failed state honestly; reporters
are not required to claim successful sign-in to report a broken login.

AI assistance must be disclosed, and the author remains responsible for the
change, its tests, and its evidence. Affiliation review is separate from code
review: both are required. These rules govern future acceptance, not historical
authorship. See [.github/MAINTAINER-REVIEW.md](.github/MAINTAINER-REVIEW.md)
for the gate and private-record procedure.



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

The `login` native suite renders synthetic sign-in outcomes in Chinese at both
font sizes (1.0/1.3) and light/dark appearance. It changes no credentials and sends
no account requests. The JVM CAS fixtures cover cookies/form tokens, existing SSO,
explicit rejection versus incomplete sign-in, challenges, throttling, and relays.
Use `adb shell am instrument -w -e suite login
edu.sustech.mobile.test/edu.sustech.mobile.ShareFlowCheck`, then visually inspect
the captures in the app's external `files/login-check` directory.
`-e suite login-live` separately uses the device's configured authorized account
for native CAS sign-in and two TIS reads. It sends no bookings, submissions or
other account mutations; do not run it with unverified or deliberately wrong credentials.

Use `-e suite emergency` with the native runner. It exercises a lone caller with uncertain
breathing, immediate120, a trapped119 caller, snake bite, tap-only nearest dorm/floor/entrance
selection, official call-source links, sharing, recreation, optional bus help and every reading
transition. It checks the eight-action limit and absence of text inputs, masks old printed map
phones in actual pixels, and checks one-thumb zoom. All calls/messages are intercepted.
Inspect390dp portrait light/dark and font1.3; use actual taps to check reach and the absence of a
keyboard. Test location denial/off separately and restore original permissions/settings.
Emergency is Mobile-only: run `python tools/check_emergency.py` and
`python tools/test_emergency_data.py`; no Survival checkout or synchronization is required.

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


## TIS evaluation verification

The local development entry is `--es service evaluations`. The implementation follows Survival
`ba13f96` and the dated TIS evaluation reference in `sustech-dev`. Unit tests use synthetic account
metadata and captured public question structure, never real cookies or personal answers.

After installing the release-variant test companion, `adb shell am instrument -w -e suite
evaluation-live edu.sustech.mobile.test/edu.sustech.mobile.ShareFlowCheck` runs authorized device
reads only: task list, all pages per category, manual/quick scoring in memory and anonymous draft
previews. It never calls saveDraft or submission. Do not test a real save merely to exercise the
button. JVM transport tests cover sequential receipts, account changes, uncertain writes and
readback mismatch. Visually check phone-width light/dark/enlarged-font lists and editor pages,
Previous/Next, manual overrides, rotation and restored local edits; keep all real evaluations
unchanged. Only sanitized counts and local screenshots belong in verification evidence.


When Windows has no foreground desktop, regular WSA screenshots can be black despite working
API reads. `-e suite evaluation-render` measures and draws the real editor views at360dp,
light/dark/font1.0/1.3, checks page controls and text-field identity, and restores private edits
and the resource configuration. Images are under the target external-files `evaluation-render/`
directory. This is native content rendering, not a claim that real foreground gestures or a
physical-phone IME were exercised. The cloned render form has no account revision, so its save
path cannot write. `-e evaluation-state backup|restore` brackets a separate foreground UI check;
`light|dark` requires that backup and restores the original appearance with the edits afterward.
