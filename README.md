# Solar Hub

A personal Android app that combines two home solar systems into a single dashboard:

- **SolisCloud** (Solis inverter)
- **SEMS+** (GoodWe inverter)

It shows the combined solar output, the house's current usage, how much power is coming from or going to PELCO II, the kWh sent to the grid (ready for net metering), and the money saved at PELCO II's rate. There is also a home-screen widget and alerts.

## Install on your phone

1. On your phone, open this repository's **Releases** page and tap **SolarHub.apk** under the newest release.
2. Allow your browser to install apps if Android asks ("Install unknown apps").
3. Open **Solar Hub**, tap **Settings** and:
   - enter your SEMS+ e-mail and password, then tap **Save SEMS+ login**;
   - enter your SolisCloud e-mail and password, then tap **Sign in to SolisCloud**. Tick the privacy box, solve the check and tap **Log in**. The screen closes on its own once you're signed in.
4. Long-press the home screen, open **Widgets** and add **Solar Hub**.

The newest APK is always at https://github.com/mkan0r/Home-Solar-Monitoring/releases/latest/download/SolarHub.apk. New versions install over the old one and keep your settings.

## Versions and changes

Every change is listed by version in [CHANGELOG.md](CHANGELOG.md), and the same notes appear on each release on the Releases page. To publish a new version, add a section for it at the top of CHANGELOG.md, put the version number in the `VERSION` file and push to `main`. GitHub Actions then builds the APK and creates the release. Pushes that don't change `VERSION` only refresh the release notes.

## How the numbers are worked out

| Figure | Formula |
|---|---|
| Solar | Solis output + GoodWe output |
| Grid | Reading from one grid meter (+ import / − export). You can choose the meter in Settings or add both. |
| House | Solar + bought from PELCO II − sent to the grid |
| Own solar used | Solar − sent to the grid |
| Saved | Own solar used × PELCO II rate (₱11.437/kWh, November 2026) |
| Export credit | kWh sent to the grid × PELCO II generation charge (₱6.0514/kWh, October 2026). Net-metering exports are credited at the blended generation cost. |

Both rates can be changed in Settings. Copy them from your latest PELCO II bill.

## Billing periods, readings and reminders

Under **Settings › PELCO II account and bill**, enter the usual meter reading day (for example 13), the due day (for example 22) and, if you like, the account name and number.

- A billing period runs from one meter reading to the next, as on the bill: **Oct 13 – Nov 13** (31 days). The reading day counts toward the period it starts.
- If PELCO II reads the meter on a different day, either log that bill's reading under **Readings & history** or set **Period start / Period end** in Settings. A period that has ended rolls over to the next one by itself.
- **This bill** and **Last bill** add up energy, savings and kWh bought for those dates, and the app projects where the current bill is heading.
- **Readings & history**: enter the figures from each bill (reading date, meter number, kWh used, amount, due date) or your own meter readings. The app compares them with the kWh the GoodWe meter recorded over the same days, and shows how much the bill works out to per kWh.
- The app keeps a day-by-day record for **3 years**. It fills in older GoodWe/meter months from SEMS+ a little at each refresh. SolisCloud history only goes back to around the time the app was installed.
- Reminders come a set number of days before the due date, on the due date, and on the day after, until you tap **Mark as paid**.

## Night-time, outages and themes

- SolisCloud is checked one last time after sunset and then paused until sunrise. Pull down from the top of the screen to check anyway: a sun gains its 8 rays one by one, and letting go after the 8th ray refreshes.
- If SEMS+ hears nothing from the house for 20 minutes, the app warns of a **possible power outage or home internet down**, tells you when readings return, and logs the interruption.
- **Settings › Themes**: Automatic, Light or Dark (true black, for AMOLED screens), and the pull-to-refresh sun: Classic, Chase, Petal, Outline or Beads.

## Backup

**Settings › Backup › Back up to a file** saves your settings, readings and history as `SolarHub-backup.json`. Pick Google Drive in the save screen to keep it there. You can also have that same file updated every day. On another phone, install Solar Hub and use **Restore from a file**. Passwords are never put in the file, so enter them again after restoring.

## How the app signs in

- **SEMS+**: the app signs in with your e-mail and password the same way the SEMS+ website does, then reads the power flow and the inverter and meter counters.
- **SolisCloud**: the website has a captcha and signs every request with a key hidden in its scripts, so the app doesn't imitate it. It opens the real SolisCloud page inside the app, and you sign in there once. After that it reads the figures that page receives. SolisCloud keeps a sign-in for 7 days, and the app reminds you when you need to sign in again. If Solis ever gives you an API key, you can paste it in Settings so you no longer have to sign in every week.

Passwords are encrypted with a key in the Android Keystore and never leave the phone, except to go to the two portals.

## If something doesn't work

Open **Settings › Diagnostics › Copy diagnostics report** and send the report to whoever is helping you. Passwords, tokens, e-mail addresses and serial numbers are removed from it.

## Project layout

- `app/src/main/java/com/solarhub/app/core`: portal clients and calculations in plain Java, with no Android code
- `app/src/main/java/com/solarhub/app`: the Android parts (screens, SolisCloud page, widget, background refresh, alerts)
- `app/src/main/assets/ui/index.html`: the dashboard and Settings screens
- `.github/workflows/build.yml`: builds the signed APK and publishes it as a release. If a build fails, the error goes on the `build-log` branch.

The build workflow downloads the fonts (Bitter and DM Sans, both under the SIL Open Font License) from the Google Fonts repository and decodes the signing key from `app/solarhub-release.p12.b64`. To build on a computer, do the same and then run `gradle assembleRelease` with Gradle 8.14 and JDK 17.
