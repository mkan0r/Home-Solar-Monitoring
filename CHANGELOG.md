# Changelog

All changes to Solar Hub, newest first. Each version has a matching release on the
[Releases page](https://github.com/mkan0r/Home-Solar-Monitoring/releases) with the APK attached.
The newest APK is always at
https://github.com/mkan0r/Home-Solar-Monitoring/releases/latest/download/SolarHub.apk

## 1.0.4 — 2026-12-07

### Fixed
- At night, the app kept showing the Solis inverter's last reading (e.g. 0.02 kW from an hour earlier) as live solar. An inverter that is offline or hasn't reported for 20 minutes now counts as **0 kW**. Today's kWh totals are unchanged.
- The source line now says "SolisCloud, inverter off for the night" in place of a green "1 h ago". During daylight a silent inverter shows a warning instead, since it could be a WiFi or inverter problem.
- Inverter-offline alerts now follow the actual sunrise and sunset for Angeles City, not a fixed 7 am – 5 pm window.

### Added
- **Pull to refresh with a sun**: drag the page down from the top and a sun appears above it, gaining its 8 rays one by one as you pull. Let go once all 8 are out to fetch new figures; let go earlier and it slides back without refreshing. The sun animates until the new figures arrive. The Refresh button still works too.
- **SolisCloud paused at night**: after one last check 45 minutes past sunset, automatic checks stop until sunrise and the evening reading is reused. Pull to refresh still checks on demand. Saves battery and data, and cuts automated traffic on the account.
- **Possible power outage alerts**, judged from SEMS+ because the GoodWe meter reports day and night:
  - When SEMS+ has had nothing new from the house for 20 minutes, a notification reads "Possible power outage or home internet down". The two look the same from the portal.
  - While it's ongoing, the home screen and widget show it instead of frozen figures, and the separate "inverter stopped reporting" alerts are held back.
  - "Power or internet is back" when readings resume, with how long it lasted.
  - Each interruption is listed under **Readings & history**, with totals per billing period, and included in backups.
  - Can be turned off in Settings.
- **Settings › Themes**:
  - **Light or dark**: Automatic (follows the phone), Light or Dark. Dark uses true black for AMOLED screens, with dimmer bar colours. The status bar, navigation bar and home-screen widget follow the theme.
  - **Pull-to-refresh sun**, each with a moving preview: Classic (rays grow out clockwise, the sun turns), Chase (rays slide out, a bright ray circles), Petal (pointed rays pop in, the sun turns), Outline (a ring traces round and the 8th ray fills the sun) and Beads (pairs of dots, the sun turns). The choice is kept in backups.
- The app's version line shows the build number, e.g. "1.0.4 (build 9)".
- A warning when the grid figures come from an old meter reading.
- "Saved this bill period" on the Today view now says when the period is incomplete.

## 1.0.3 — 2026-12-02

### Fixed
- Billing periods now run from one PELCO II meter reading to the next, as on the bill: **Oct 13 – Nov 13** (31 days), then **Nov 13 – Dec 13**. Version 1.0.2 showed them as Nov 13 – Dec 12.

### Added
- **Period start / Period end** dates in Settings, for when PELCO II reads the meter on a different day than usual. After a period ends, the next one starts on that end date automatically.
- **Readings & history** screen:
  - Log each bill's reading (date, meter number, kWh used, amount, due date) or your own meter readings on any day.
  - Each reading is compared with the kWh the GoodWe meter recorded over the same days, e.g. "PELCO II: 245 kWh. App: 233.5 kWh (−4.7%)".
  - Shows what each bill works out to per kWh.
  - A logged bill reading also sets the billing period boundaries and that bill's due date.
  - Lists past billing periods: solar, kWh bought, kWh sent out, savings, plus PELCO II's kWh and amount where logged.
- Day-by-day history is kept for **3 years**. Older GoodWe/meter months are fetched from SEMS+ a little at each refresh.
- **Backup**: save settings, readings and history to a file through Android's save screen (choose Google Drive there), optionally updated every day. **Restore from a file** on another phone. Passwords are never included.
- The PELCO II bill section shows the bill amount and the PELCO II vs app kWh comparison when the bill is logged.
- Bills can be marked paid individually; reminders use the due date printed on a logged bill.

## 1.0.2 — 2026-12-02

### Added
- **Settings › PELCO II account and bill**: account name and number, usual meter reading day (13) and due day (22).
- **This bill / Last bill** views in place of the calendar month: solar made, house use, kWh bought, kWh sent out and savings for the billing period.
- PELCO II bill section: kWh bought so far, its cost, and a projection for the whole period ("On pace for ₱2,532").
- Bill reminders a set number of days before the due date, on the due date and the day after, until **Mark as paid** is tapped.
- Day-by-day record kept on the phone. GoodWe history is fetched from SEMS+, and SolisCloud history from its month chart where possible. Missing days are flagged.

## 1.0.1 — 2026-12-02

First release.

- Combines **SolisCloud** (Solis) and **SEMS+** (GoodWe) into one dashboard: total solar, house use, and power bought from or sent to PELCO II, live and for today/this month.
- SEMS+ sign-in with e-mail and password. SolisCloud sign-in through its own page inside the app (the captcha is solved by you; the sign-in lasts 7 days, with a reminder).
- Optional SolisCloud API key, for when Solis grants API access.
- Savings at PELCO II's rate (₱11.437/kWh, November 2026) and net-metering export credit at the generation charge (₱6.0514/kWh), both editable.
- Net metering section, ready for when the application is approved.
- Home-screen widget, background refresh, and alerts for an inverter that stops reporting or high grid draw.
- Diagnostics report with passwords and personal details removed.
