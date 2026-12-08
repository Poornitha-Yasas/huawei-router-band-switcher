# Router Band Switcher

[![CI](https://github.com/l4km47/huawei-router-band-switcher/actions/workflows/ci.yml/badge.svg)](https://github.com/l4km47/huawei-router-band-switcher/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/l4km47/huawei-router-band-switcher)](https://github.com/l4km47/huawei-router-band-switcher/releases)

My Huawei router keeps hopping onto a congested band. The router can lock bands, but only
behind the web login, and every change means logging in and digging through menus. Tools
like HuaCtrl Pro help, but they still aren't friendly for quick switching. So this app talks
to the LTE modem directly and pins it to the bands I want in one tap.
The same panel runs on Windows and Android, and both have a small always-on widget.

## What it does

The router exposes an ADB shell on the LAN. The app connects to it, runs a short busybox
script that speaks AT commands to the modem on `/dev/appvcom1`, and parses whatever comes
back. Nothing is installed on the router, and the router login is never used.

Pages are in a side menu (a drawer on phones, a collapsible panel on wide screens and desktop),
grouped as Monitor, Control and App, so new pages don't crowd a bottom bar.

**Signal**

- An overall rating that mixes strength (RSRP) and quality (SINR). Quality counts more because it
  decides speed. RSRP sits about 30 dB under RSSI on a 20 MHz carrier, so judging by RSRP alone made
  good links look Fair. Cut-offs: strength Excellent ≥ −85, Good ≥ −95, Fair ≥ −105 dBm; quality
  Excellent ≥ 15, Good ≥ 8, Fair ≥ 0 dB
- The tower you're on and roughly how far away it is
- RSRP with a 24-segment meter and a scale, plus SINR, RSRQ and RSSI
- 5-minute rolling charts for RSRP and SINR
- MIMO rank, CQI, receive antenna count, RSRP/SINR per antenna
- Serving cell: PCI, eNB and sector (decoded from the cell ID), EARFCN, frequencies, bandwidth, TAC, PLMN
- Carrier aggregation entries, if the modem reports them

**Towers**

- Every tower the app has seen: the one you're on, neighbours the router reports, and any found by a band check or deep scan
- Each card reads like "B3 · 1800 MHz · Tower 12345/2 · ≈ 1.2 km · Good". Tap it for PCI, EARFCN, cell ID, eNB/sector, TAC, signal, timing advance and when it was last seen
- Sort by best, nearest or band. The best one is marked Recommended
- **Lock to this tower** asks once in plain words, then checks that the router really moved
- Routers that can't lock a single tower get a band lock instead, which sticks when the tower is alone on its band
- **Check every band** works on any router that can lock bands. It tries each band for a few seconds, notes the tower, and puts your bands back, even if something fails
- **Deep scan** (Huawei ADB) detaches the modem for about a minute, because most HiSilicon firmware refuses `AT^NETSCAN` while connected

Distance comes from timing advance when the router reports it (×78 m). Otherwise it's estimated from
signal strength and shown with ≈. You can switch on tower lookup in Setup (beaconDB, no key; or
OpenCellID with your key) and enter the router's location to get real distance and direction. That
sends the cell ID to the service you pick. It's off by default.

**Failover**

Pick a main tower and up to three backups. The app switches when there's no service for 20 s, a minute
of Poor signal, or three failed internet checks in a row. If every backup fails, it uses the best tower
in range. It waits at least 90 s between switches and caps switches per hour. To switch back, it watches
the main tower in the neighbour list and returns once it has been clearly better for two minutes. On
routers without a neighbour list it tries the main tower after 2, 5, 15 and 30 minutes. On Android this
runs in a foreground service, so it keeps going with the app closed. A log shows each switch and why.

**Bands**

- The bands the firmware says it supports, read from `AT^SYSCFGEX=?`
- A band picker with the serving band marked, and an Apply button that shows the exact AT command before it sends anything
- Network mode: auto, 4G only, 3G only, 2G only
- Presets (bands 1, 3, 5, 38 and 40 by default) that also appear on the widgets and in the Windows tray menu

**Aim**

An antenna-aiming view. It refreshes about every 0.7 seconds while open and shows a large live RSRP with the
distance from your best reading, SINR and RSRQ, a best-so-far marker on the scale, and a trend line. Turn the
router a little at a time and stop where the marker and SINR peak.

**Setup**

Router IP, connection type, ports, logins, refresh interval (1-60 seconds), tower lookup, appearance,
and the model, firmware and LTE category the modem reports. Invalid settings are flagged inline and
can't be saved.

**Advanced access (ZTE and ZLT, Beta)**

On ZTE and ZLT routers you're logged in to, Setup can switch on ADB inside the router (`USB_MODE_SWITCH`,
and `TZ_CMD_SECURE_LOGIN` on ZLT S10 firmware older than 1.13). With ADB the app can send AT commands for
tower lock and neighbour cells. You have to confirm that you own the router first. It only talks to
addresses on your home network and uses nothing that works without a login. **Turn off** restarts the
router to close access again. Many provider builds have this switched off. Nothing is offered for Huawei
HiLink, because there's no reliable method for current firmware.

**Desktop**

Denser layout, Ctrl+1…8 to jump between pages, Alt+Left to go back, F5 to re-read the router, and the
window's size and position are remembered.

**Windows extras**

The window closes to the tray. The tray icon is a live signal meter, the tooltip shows band,
RSRP, SINR and RSRQ, and there is an optional 330x236 always-on-top floating panel with the
preset buttons.

**Android extras**

A home-screen widget (Glance) with the same presets. It refreshes every 3 seconds while the
screen is on and falls back to 15 minutes once it goes off. The live mode uses a foreground
service with a quiet notification, because Android will not keep a 3-second poll alive otherwise.

## Supported devices

The app works with a router that has all three of these:

| Requirement | Why |
|---|---|
| LAN access to the router | Connects over ADB (port `5555`) or the router's local Web HTTP API (port `80`). |
| Supported router family | Huawei HiLink routers (via ADB or Web HTTP API without ADB) and Tozed/ZLT routers (`ZLT S10`, `S10G`, `S12`, `S50`) via Web HTTP API. |
| Optional web credentials | Non-ADB web APIs use the router's web login (usually `admin` or `superadmin`) when required by the firmware. |

In practice this covers:

| Model / Series | Backend | Notes |
|---|---|---|
| **Huawei `B525s-65a`** (`p722`) | Huawei ADB | Probes `busybox-armv7l`, `busyboxx` (`timeout -t`), `busybox`, `toybox`, and `/dev/appvcom*` / `/dev/ttyUSB*` / `/dev/smd7`. |
| **Huawei `B535-836`** | Huawei Web (Beta) | No ADB; uses SCRAM-SHA-256 (`/api/user/challenge_login`) + XML Web API. |
| **Huawei `E6888` 5G** (`H112`, `H122`, `B818`) | Huawei 5G Web (Beta) | No ADB; SCRAM-SHA-256 auth, 5G NR signal metrics (`nrrsrp`/`nrsinr`/`nrrsrq`), and experimental NR/LTE band locking. |
| **Huawei `B310` / `B311` / `B312` / `B315` / `B525` / `B535` / `B612` / `B618`** | Huawei ADB or Web (Beta) | Supports both ADB-enabled modded firmware and stock HiLink Web HTTP (`password_type=4` & SCRAM). |
| **ZTE pocket / dongle** (`MF920`, `MF910`, `MF971`, `MF79`, `MF833`, `MU5001`) and ZTE-based 4G UFI sticks | ZTE Web (Beta, untested) | Uses `/goform/` with Referer and an `AD` token on every settings request. Login is Base64, SHA256(Base64) or SHA256 with the `LD` token, depending on firmware. Band lock uses `BAND_SELECT` (`lte_band_mask`), falling back to `SET_LTE_BAND_LOCK`. Mode uses `SET_BEARER_PREFERENCE`. Several wrong passwords can lock the login for a few minutes. |
| **Huawei pocket Wi-Fi** (`E5576`, `E5577`, `E5783`, `E5785`, `E5787`, `E5788`) | Huawei Web (Beta) | Same HiLink API as the home routers. Some pocket firmware ignores `LTEBand`, in which case the lock is accepted but has no effect. |
| **Huawei `B2368-22` / `B2368-66`** (two-part outdoor eCPE), **`B2338`** | Huawei B2368 (Beta, untested) | Older non-HiLink web UI over HTTPS (`192.168.1.1:443`). Logs in with RSA + one-time password on `/cgi-bin/sysconf.cgi` and reads signal from `status_modem_status.asp`. The band-lock call is a best guess because no public documentation exists. Please send **Copy diagnostics** output so it can be confirmed. |
| **ZTE `MF286` / `MF289` / `MC801A` / `MC888`** | ZTE Web (Beta) | Tower lock through `LTE_LOCK_CELL_SET` (the router restarts to apply it), 5G band lock through `WAN_PERFORM_NR5G_BAND_LOCK`, neighbours from `ngbr_cell_info` when the firmware has it. |
| **Quectel-based CPEs** (RM500/RM520, EM/EG series) with ADB or Telnet | ADB / Telnet (AT, Beta) | Detected from `AT+CGMI`/`AT+CGMM`. Reads `AT+QENG`, locks bands with `AT+QNWPREFCFG` and towers with `AT+QNWLOCK` (5G tower lock is SA only). Locks are lost on power-off, so the app sets them again when the router comes back. |
| **Tozed / ZLT `S10`** (Dialog `p21k`), **`S10G`**, **`S12`**, **`S12 Pro`**, **`S20`**, **`X21`**, **`S50`** | ZLT Web (Beta) | No ADB; uses `POST /goform/goform_get_cmd_process` / `/reqproc/`, `CSRFToken` + MD5/Base64 login, and `TZ_GET_LOCK_BAND` / `TZ_SET_LOCK_BAND`. Some ISP builds require `tech`/`superadmin` login. |

If you have run it on a model that works (or want to report a firmware variant), open an issue with the model, firmware version, and Setup **Copy diagnostics** output so it can be listed or added here.

## What you need

- A Huawei HiLink router (with ADB or via its local Web HTTP API) or a ZLT/Tozed (`S10`, `S12`, `S50`) router on your LAN. In **Auto** mode the app checks ADB first and falls back to Huawei Web HTTP and ZLT Web HTTP automatically, or you can pick **Detect router** in Setup.
- Android 8.0 or newer, or 64-bit Windows 10/11.
- Phone or PC on the same trusted private network as the router. The app rejects public and loopback addresses. There is no remote access, no port forwarding and no cloud. Because router ADB is unauthenticated, keep it disabled when not needed and never expose management ports beyond your private LAN.

Note: non-ADB web backends (**Huawei Web**, **E6888 5G**, **ZLT Web**) and non-`busybox-armv7l` ADB fallbacks are marked **Beta**. ZTE-branded web APIs or Teltonika/TP-Link routers without Huawei/Tozed protocols are not supported yet.

**Band schedule:** the Schedule tab switches bands automatically: daily at set times (optionally only on chosen weekdays), once at a date and time, or rotating through band sets every N minutes. On Android it runs in the background through exact alarms plus WorkManager, even when the app is closed, and survives a reboot. On Windows it runs while the app is open or in the tray.

## Install

Grab the latest files from [Releases](https://github.com/kavishkashyamal/huawei-router-band-switcher/releases):

| File | What it is |
| --- | --- |
| `RouterBandSwitcher-<version>.msi` | Windows installer, adds a Start menu shortcut and a tray app |
| `RouterBandSwitcher-<version>.exe` | Same app as a plain jpackage installer, no MSI step |
| `RouterBandSwitcher-<version>.apk` | Android APK, sideload it |
| `SHA256SUMS.txt` | Hashes for the files above |

Neither the EXE nor the MSI is code-signed, so Windows SmartScreen will complain the first time.
On Android you have to allow installs from whatever app you downloaded with.

If the APK name ends in `-unsigned.apk`, the release was built without the signing secrets
(see [Signing](#signing)). Android will refuse to install it until it gets a signature.

## First run

1. Open the app. The status LED in the header goes from red to green when the router answers.
2. Open Setup if your router is not on `192.168.9.1` (for example `192.168.8.1` or `192.168.1.1`), or tap **Detect router**. For non-ADB Huawei (`B535-836`, `E6888`, etc.) or `ZLT S10`/`S12`/`S50` routers, enter your router web username and password and tap **Save**.
3. Watch the Signal tab until values show up. If the modem is in service, RSRP and the serving band appear within a second or two.
4. Go to Bands, pick what you want, press Apply, and read the confirmation. The connection drops for a few seconds while the modem re-registers.

On Android, add the widget yourself: long-press the home screen, pick Widgets, find Band Switcher.

Typical starting points for a congested area: lock to the band that gives you the best RSRP/SINR
at that hour, or keep two presets and switch between them from the widget.

## How the router side works

There are a few moving parts worth knowing about if you want to modify it:

- `AdbClient` speaks the ADB wire protocol over a TCP socket. No `adb` binary, no server, no USB.
- ADB replies are capped at 1 MiB and have a whole-command deadline, so a faulty or hostile endpoint cannot keep the app buffering output indefinitely.
- `AtScript` probes the router's BusyBox binary and `timeout` syntax on connect, then builds a single `sh -c` line. Each AT command is quoted, sent with CR, and read until the modem says `OK`, `ERROR`, `CME ERROR`, `CMS ERROR` or `COMMAND NOT SUPPORT`.
- A `flock` around `/dev/appvcom1` plus per-command and total timeouts keeps two hung polls from stacking up. Printed markers separate the command from its reply, which is how `AtParser` maps answers back to the commands that produced them.
- Reads happen on a timer. Writes (`AT^SYSCFGEX=...`) only happen after the confirmation dialog, so the app never changes bands just for looking.

The polling set is small: `AT^HCSQ?` (signal), `AT^HFREQINFO?` (frequency and band),
`AT^CECELLID?` (cell), `AT^SYSINFOEX` (service state), `AT^LCACELL?` (CA) and `AT^CERSSI?`
(radio detail). Slow values like the operator and current config are fetched less often.

## Build it yourself

You need JDK 21. The Compose plugin uses `jpackage` from it for the Windows installers, while
the Kotlin bytecode still targets JVM 17. You also need the Android SDK for the APK.

```bash
# Android debug build -> composeApp/build/outputs/apk/debug/
./gradlew :composeApp:assembleDebug

# Shared tests (JVM only, no router needed)
./gradlew :composeApp:desktopTest

# Windows installers -> composeApp/build/compose/binaries/main-release/
./gradlew :composeApp:packageReleaseMsi :composeApp:packageReleaseExe
```

On Windows use `gradlew.bat`, or `./gradlew` from Git Bash/WSL. The first MSI build downloads
WiX 3.11 into `build/wix311`; after that it is offline.

The version comes from the `APP_VERSION` environment variable, then `-PappVersion` on the
command line, then the `1.0.0` default. CI exports the release tag as `APP_VERSION`, so
`APP_VERSION=1.2.3 ./gradlew :composeApp:packageReleaseMsi` reproduces a release locally.

The Android SDK is found through `ANDROID_HOME`, `ANDROID_SDK_ROOT`, or `sdk.dir` in `local.properties`
(which is git-ignored). On Windows the project also sniffs for a JDK 21 in `Program Files` if
`JAVA_HOME` points somewhere older.

Source layout:

```text
composeApp/src/commonMain   UI, models, AT commands and parsing
        androidMain         activity, Glance widget, foreground service, quick-switch activity
        desktopMain         tray, floating widget, preferences, entry point
        jvmShared           ADB client and transport (shared by Android and desktop)
        commonTest          parser tests
.github/workflows           ci.yml (PR checks) and release.yml (tag -> release)
```

## CI, versioning and releases

`.github/workflows/ci.yml` runs on every push to `main` and every pull request. It builds the
debug APK on Ubuntu and, on Windows, runs the desktop tests and builds an unpacked app image.
Both jobs cache Gradle between runs. Artifacts from a CI run are kept for 14 days.

`.github/workflows/release.yml` turns a version into a GitHub Release with installers, an APK
and checksums. There are three ways to start it:

**Push to `main`**

Every push to `main` that changes more than Markdown files bumps the patch number of the latest
tag (starting from `v0.0.1`) and publishes that release.

**Push a tag**

```bash
git tag v1.2.3
git push origin v1.2.3
```

**Or run it by hand**

Actions -> Release -> Run workflow. Leave the version field empty and pick `patch`, `minor` or
`major`; the workflow reads the latest tag, bumps it, and tags the commit it just built. If you
fill the version field, that exact version is used instead. A manual run tags the commit you ran
it against, so run it from `main` if that is what you mean.

One version drives everything:

| Where | Example for `v1.2.3` |
| --- | --- |
| `versionName` | `1.2.3` |
| Android `versionCode` | `1020300` (`major*1,000,000 + minor*10,000 + patch*100`) |
| Windows `packageVersion` | `1.2.3` (installers only accept three numbers) |
| GitHub release | `v1.2.3`, marked prerelease if the version has a suffix like `-rc.1` |

Keep minor and patch below 100; the versionCode formula needs that gap to stay unique, and the
build fails with a clear message if you cross it.

Each release body gets the commit list since the previous tag, the file sizes, install notes and
the SHA-256 hashes. To check a download:

```bash
sha256sum -c SHA256SUMS.txt
```

Older releases are never overwritten by CI. Re-running the same tag rebuilds the artifacts and
updates that release instead of creating a second one.

## Signing

Without signing secrets the release APK is still built, but named `...-unsigned.apk` and not
installable. For releases that update cleanly over each other, create one keystore and keep it
forever:

```bash
keytool -genkeypair -v -keystore release.jks -alias rbs \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then add four repository secrets (Settings -> Secrets and variables -> Actions):

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | The whole `release.jks`, base64 encoded, one line |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | `rbs` in the example above |
| `ANDROID_KEY_PASSWORD` | Key password (same as the keystore password unless you changed it) |

Base64 on Windows:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) | Set-Clipboard
```

On Linux/macOS: `base64 -w0 release.jks`. Back the keystore up somewhere that is not the repo.
Losing it means future updates cannot install over the ones people already have.

Locally you can point the build at a keystore instead of using secrets: set
`ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
`ANDROID_KEY_PASSWORD`, then run `assembleRelease`.

## Things that will bite you

- **The app says Online but there is no internet.** That is usually correct: the modem is registered but the band is bad. Check RSRP/SINR, then try another band or preset.
- **A band lock survives uninstalling the app.** The setting lives in the router, not on your phone. Reinstall, or set the modem back to auto from Setup/AT commands.
- **Locking to a band with no coverage cuts the data connection.** The app still works over LAN, so you can change it back, but do not do this while you are relying on the router for a call.
- **A scan drops the connection for up to ~90 seconds.** It re-registers afterwards by itself.
- **The Android widget stops at night.** That is the 15-minute fallback after the screen turns off. The live mode needs battery optimization exceptions on aggressive ROMs.
- **The Windows tray icon is missing.** Windows hides new tray icons by default; drag it out of the overflow menu.
- **Connection refused or "Router refused shell".** Check the IP and port first, then that ADB is actually enabled. Some firmware hides the toggle in the web UI, and a factory reset can turn it back off.

Note: this talks LTE and Huawei AT commands. There is no 5G NR band locking here, and no
vendor other than Huawei is supported.

## License

There is no LICENSE file yet, which means all rights reserved. If you want to reuse a piece,
open an issue and we will sort something out.
