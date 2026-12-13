# Data and credits

## Related projects

- **[sustech_survival](https://github.com/dumixthestpd/sustech_survival)** — the Python client this app's TIS wire semantics come from
- **[sustech-cli](https://github.com/wormforce/sustech-cli)** — the TypeScript client the print wire semantics come from

## Service and data sources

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
  See the [calendar snapshot](../app/src/main/assets/calendar/README.md) for the pin.
- **Weather** — `api.sustech.online/weather`. **Air quality** —
  [Open-Meteo](https://open-meteo.com) (CC BY 4.0).

## Emergency data

Emergency data is owned by this Android project. Validate short cards, the eight-choice limit,
phone actions, official call-guide sources, campus points and historical map masks with
`python tools/check_emergency.py` and `python tools/test_emergency_data.py`.
Original map attribution and CC BY-SA4.0 data licensing remain in
[`app/src/main/assets/emergency/NOTICE.md`](../app/src/main/assets/emergency/NOTICE.md).
