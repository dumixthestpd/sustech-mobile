# SUSTech Mobile

A clean Android app for SUSTech campus services. Anywhere, anytime.

## Features

- **Printing** (`pms`) — 联创 cloud print: upload with all five options, queue + delete, scans, usage report, stations
- **Courses & grades** (`tis`) — this week's timetable on its real period grid, enrolled courses, grades + GPA, exams and teaching evaluation drafts
- **Course reviews** (牛娃社区) — search a course, code or teacher and read the community's evaluation ratings
- **Blackboard** (`bb`) — course materials, file previews and sharing, assignments, grades and feedback
- **Campus card** (一卡通) — balance and recent bills, with a recharge handoff to WeChat
- **Library** — how many people are inside each library, book locations, loans and renewal, and discussion room availability
- **Transit** — the campus shuttle: every stop as a *place*, nearest first; pick a direction and see the buses on the way, live
- **Today** — a customizable overview of classes, assignments, exams, campus weather, AQI and the next shuttle
- **Widgets** — one shows the next class, the next bus, campus weather or Blackboard deadlines (you pick); the other provides configurable campus shortcuts
- **Account** — stored school account, per-service session state, network state (campus / off campus / offline). It also tells you when a new release is out.

The Services tab also includes venue booking, exchange programs, language tutoring and an
offline faculty directory. Applications for exchange programs open on the official platform.

Course selection, bidding and formal evaluation submission stay on the school website.

## Install

Grab the APK from [Releases](../../releases) (Android 8.0+), open it, allow "install unknown apps"
once, sign in with your school account.

The APK is a sideload build — not a Play Store app. Release v0.3.23 and later install over your
existing copy, so you will not have to uninstall anything to update.

## Sign-in

Password sign-in keeps your CAS credentials **on your device** for automatic session renewal.

**Forget account** on the Account tab clears credentials and sessions.

Printing needs the campus network (or a VPN back to campus) — PMS answers 403 from outside. You can
check your account state in the Account tab.

See the [user guide](docs/guide.md) for more details.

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
- **Emergency data** — [SUSTech Online](https://sustech.online/emergency/), CC BY-SA 4.0.
  See [sources and attribution](app/src/main/assets/emergency/NOTICE.md) and [data checks](docs/credits.md).

Your courses, grades, print jobs and Blackboard data are fetched with your own school account.

## About the dev

I am [dumixthestpd](https://github.com/dumixthestpd), same maintainer as `sustech_survival` — a
non-CS undergrad at SUSTech. This repo is also Agent-written code, known and accepted. Issues are
welcome. First-time contributors should review the [PR requirements](CONTRIBUTING.md).

## License & funding

[PolyForm Noncommercial License 1.0.0](./LICENSE), inherited from
[`sustech_survival`](https://github.com/dumixthestpd/sustech_survival).
Non-commercial use only.

**The Android app is free** and stays free.

Note for contributors: the license may change in the future since we are trying to solve the budget
problems for iOS publishing — see
[CONTRIBUTING.md](./CONTRIBUTING.md).
