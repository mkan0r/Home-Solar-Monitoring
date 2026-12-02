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

Every push to `main` builds a new APK automatically (see the Actions tab). New builds install over the old one and keep your settings.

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

## Billing periods and reminders

Under **Settings › PELCO II account and bill**, enter the meter reading day (for example 13) and the due day (for example 22) from your bill, and optionally the account name and number.

- **This bill** and **Last bill** add up energy, savings and kWh bought over PELCO II's period (13th to 12th) instead of the calendar month. The app also projects what the current period's bill is heading for.
- The app keeps a day-by-day record on the phone. When it's first set up, it fetches past days from SEMS+ and tries to read SolisCloud's month chart. Days it couldn't get are flagged, and from the second billing period on everything is covered.
- Bill reminders come a set number of days before the due date, on the due date and on the day after, until you tap **Mark as paid**. Bills due before the app was installed are not tracked.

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
