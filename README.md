# SUSTech Mobile

A clean Android app for SUSTech campus services. Anywhere, anytime.

## Features

- **Emergency (experimental, off by default)** — enable Account → Experimental features for short action cards with at most eight choices, immediate contextual calling and
  a separate official call checklist. Offline campus building/floor/entrance selection uses buttons,
  with nearby places ranked by location; no typing is needed. Includes optional campus-bus help.

- **Printing** (`pms`) — 联创 cloud print: upload with all five options, queue + delete, scans, usage report, stations
- **Courses & grades** (`tis`) — this week's timetable on its real period grid, enrolled courses,
  grades + GPA, exams and **Teaching evaluation**: current tasks, quick ratings, per-question edits
  and verified draft saves; formal evaluation submission stays on TIS
- **Course reviews** (牛娃社区) — search a course, code or teacher and read the community's evaluation ratings
- **Blackboard** (`bb`) — course materials and notices, in-app PDF/image/Word-text previews,
  file sharing to other apps, outstanding assignments, submitted work with grades/feedback and submissions
- **Campus card** (一卡通) — balance and recent bills, with a recharge handoff to WeChat
- **Library** — building occupancy, book locations (floor, shelf, availability), borrowed books with
  due dates and renewal, and **Discussion rooms** with availability calendars and future-time filters
- **Transit** — the campus shuttle: every stop as a *place*, nearest first; pick a direction and see the buses on the way, live
- **Today** — outstanding assignments, today's timetable and current-time marker, campus weather,
  modeled AQI, next exam and an optional bus summary
- **Home layout** — Account settings for drag ordering and visibility of cards/service shortcuts,
  optional first-card emphasis and the launch destination
- **Exchange programs** — searchable WS catalog with combined filters and access to the application platform
- **Widgets** — one shows the next class, the next bus, campus weather or Blackboard deadlines (you pick); the other is a 2×2 grid of four campus shortcuts you configure
- **Account settings** — a compact directory for appearance/language, Home layout, deadline reminders,
  desktop widgets/shortcuts, permissions, account/session state, Experimental features and About/updates.
- **Feedback** — Experimental features opens the official sustech-vibecoding QQ group invitation,
  with a browser fallback and a separate copy action for group 980133038.
- **Updates** — the main toolbar shows an update icon when a newer stable release includes an APK;
  tapping opens that release page. Checks run asynchronously and failures do not interrupt services.

The Services tab uses compact cards and combines native campus-service screens with official pages where needed.
Exchange combines the native project catalog with official application pages. Language tutoring
opens the E-Hall booking system through the existing sign-in handoff. Faculty search uses a
bilingual snapshot of the public roster, so name, title, and
department searches work offline; selecting a person opens their official profile. The tutoring
system loads its schedule through dynamic requests that are not exposed by its public page, so a
native appointment list still needs a verified request/response schema.

Course selection, bidding and formal evaluation submission stay on the school website.

## Teaching evaluation (local development candidate)

Open **Services → Courses & grades → Teaching evaluation**.
Choose a pending task or saved draft. **Quick rating** fills only unanswered rating questions;
check **Replace existing ratings** explicitly to replace ratings already present. Workload choices
and written comments stay yours to fill. Every answer can be changed individually, and Previous /
Next navigate the actual questionnaire pages. Unsaved local edits are private to this account and
device; newer answers from TIS take precedence when edits conflict.

**Save draft** saves all questionnaire pages anonymously, then reads them back. This does not
formally submit an evaluation. If a save cannot be confirmed, edits remain available and another
save requires reloading first. Save the draft before opening **TIS** to review and submit there.
Completed, closed, delegated or unsupported forms open on the official page instead.

## Install

Grab the APK from [Releases](../../releases) (Android 8.0+), open it, allow "install unknown apps"
once, sign in with your school account.

The APK is a sideload build — not a Play Store app. Release v0.3.23 and later install over your
existing copy, so you will not have to uninstall anything to update.

## Sign-in

Password sign-in stores CAS credentials on the device for automatic renewal.

**Web sign-in (experimental)** is available under Account → Experimental features.
You can also try it when CAS asks for interactive verification during password sign-in.
Starting a trial signs out existing pages in the in-app browser. Enter credentials only
on the university CAS page. The trial uses fresh native service sessions and checks
Blackboard, TIS, campus card and exchange separately. Cancel at the result screen to
keep your native account. Choosing **Use this session** removes saved credentials and
disables account reminders. Only verified service sessions are kept on the device.
Return to Account → Account → Sign in again on the web when they expire.
Password-dependent services such as printing and evaluation submission may be unavailable.

[Issue #9](https://github.com/dumixthestpd/sustech-mobile/issues/9) remains open pending
real-device CAPTCHA validation. A normal login or a simulated challenge alone cannot
demonstrate that the university accepts verification in WebView. Share only the device,
app version and which services passed. Never share passwords, cookies or callback URLs.

**Forget account** on the Account tab clears credentials and sessions.

Printing needs the campus network (or a VPN back to campus) — PMS answers 403 from outside. You can
check your account state in the Account tab.

## Share course materials and print files

In Blackboard, open a course's materials and tap **Share** beside an attachment, or share it from
its preview. Choose a receiving app in Android's share sheet. It receives the actual file, with
its name and type, rather than a Blackboard link that would require your account. BB downloads and
previews stay in memory; the receiving app may keep its own copy.

For printing, choose **Upload to PMS** in the share sheet. This also works when sharing a file
from another phone app. SUSTech Mobile opens the print-upload screen with that file selected; choose
the print settings and tap **Upload to print queue** when ready. Sharing alone does not upload it.
The upload screen uses a private temporary copy, limited to 200 MB, and PMS still requires campus
network access. The receiver currently accepts one PDF, Word, Excel, JPEG, PNG or plain-text file
at a time; other attachment types can still be shared to compatible apps.

BB materials and incoming print sharing are included in v0.3.30 and later.

## Arrange the home screen

Open **Account → Home layout**. Drag the right-hand handle to reorder cards or service shortcuts;
switch an item on or off to control whether it appears. The first visible card receives green
emphasis when enabled. Changes save automatically. Home previews a three-hour period around now;
an empty period shows the next class instead of a long empty grid. The complete day/week browser
remains in Courses. Pending assignments emphasize remaining time and show the exact due date.
**Show submitted assignments** controls Home and BB Deadlines;
submitted work shows published grades and feedback without a deadline countdown.

In the local 0.3.32 development candidate, **Account → BB deadline reminders** offers simultaneous
24/6/2/1-hour reminders and custom lead times. Enable reminders and allow notifications to use them;
changes made elsewhere in BB are reflected after the next successful sync.

## Account settings

Account shows a school-account summary and category rows. **Appearance & language** contains the
system/light/dark theme and language choices. **Home layout** contains card/service drag ordering,
visibility, first-card emphasis, submitted-assignment display and the startup page. **Assignment
reminders** opens the existing multi-time reminder editor. **Permissions** owns location and
notification access; opening a category does not request access or enable reminders.

**Account & sign-in** contains saved-account/session/network details and Remove account. **About &
updates** contains the installed version and release history, with an update card when applicable.
Session probes run in the account detail page, rather than every time the settings directory opens.

## Desktop widgets and shortcuts

Open **Account → Widgets & shortcuts**. For widgets, long-press an empty area of the Android home
screen, open its widget list and search for **SUSTech Mobile** (or 南科大 in Chinese). Choose a size
and drag it into place. Use the widget's settings control or **Configure added widgets** in the app
to change content. Information cards and service shortcuts have separate configuration pages.
Information cards offer compact 2×1, standard 2×2 and wide 4×2 choices. Service shortcuts offer
a single-action 1×1, four-action 2×2 and horizontal 4×1 choice. Actual cell geometry depends on the
launcher. Existing widget configurations and occupied cells are retained; resize an old widget or add
one of the new sizes to use less space. BB widgets use the raw deadline feed, which
can include submitted work; Home and reminders use confirmed pending assignments separately.

Long-press the app icon for **Campus card**, **BB deadlines**, **Campus shuttle** and **Timetable**;
drag an entry onto the home screen. The app also offers system pin requests as a secondary route.
These depend on launcher support: a pending request is not proof that an icon/widget was placed.
Campus card opens the native QR page directly; first-use sign-in retains the requested destination.

## Emergency help

Enable **Account → Experimental features** first (off by default). Emergency help then becomes
available from the top-bar shield, the first Services card, the sign-in screen,
and configurable shortcut widgets, without a saved account or campus connection. Entering starts
foreground location immediately; only Android's required permission dialog is shown. Calls and
instructions never wait for GPS. If permissions, the location switch or a current fix are unavailable,
offline building selection and optional floor/entrance buttons remain usable. Dial actions open the system dialer; they never place a call
automatically. Sharing opens Android's chooser and does not send anything until the user chooses.

Emergency data is owned by this Android project. Validate short cards, the eight-choice limit,
phone actions, official call-guide sources, campus points and historical map masks with
`python tools/check_emergency.py` and `python tools/test_emergency_data.py`.
Original map attribution and CC BY-SA4.0 data licensing remain in
[`app/src/main/assets/emergency/NOTICE.md`](app/src/main/assets/emergency/NOTICE.md).

## Build and test

Building, testing and releasing are covered in [CONTRIBUTING.md](./CONTRIBUTING.md).

## iOS

We will consider iOS releases in the future.

## Related projects

- **[sustech_survival](https://github.com/dumixthestpd/sustech_survival)** — the Python client this app's TIS wire semantics come from
- **[sustech-cli](https://github.com/wormforce/sustech-cli)** — the TypeScript client the print wire semantics come from

## Data & credits

The app is a client. These are the services and datasets it talks to, and the terms they come with:

- **Campus shuttle** — [sustech.online](https://sustech.online) (`buseta.sustcra.com`), CC BY-SA 4.0.
  API only; none of its data is redistributed in this repo.
- **Library occupancy and catalogue** — `lib.sustech.edu.cn` and SUSTech's Ex Libris Primo.
- **Faculty directory** — public names, titles, departments, and profile links from the official
  [Chinese roster](https://www.sustech.edu.cn/zh/letter/) and its English alphabet pages. The
  compact snapshot is bundled in the APK for local search; individual profiles open on demand.
  Refresh it with `python3 tools/crawl_faculty_directory.py`.
- **Academic calendar** — mirrored from
  [`dumixthestpd/sustech-calendar`](https://github.com/dumixthestpd/sustech-calendar) at a pinned
  commit and bundled in the APK, so the app can tell a holiday from a teaching day with no network.
  See `app/src/main/assets/calendar/README.md` for the pin.
- **Weather** — `api.sustech.online/weather`. **Air quality** —
  [Open-Meteo](https://open-meteo.com) (CC BY 4.0).

Your courses, grades, print jobs and Blackboard data are your own: fetched with your own credentials
and sent nowhere else.

## About the dev

I am [dumixthestpd](https://github.com/dumixthestpd), same maintainer as `sustech_survival` — a
non-CS undergrad at SUSTech. This repo is also Agent-written code, known and accepted.
Anyone can report issues. First-time PR authors need SUSTech affiliation review
through a clear GitHub statement or private verification; functional changes need
authorized logged-in stability evidence. See [Contributing](CONTRIBUTING.md).

## License & funding

[PolyForm Noncommercial License 1.0.0](./LICENSE), inherited from
[`sustech_survival`](https://github.com/dumixthestpd/sustech_survival).
Non-commercial use only.

**The Android app is free** and stays free.

Note for contributors: the license may change in the future since we are trying to solve the budget
problems for iOS publishing — see
[CONTRIBUTING.md](./CONTRIBUTING.md).
