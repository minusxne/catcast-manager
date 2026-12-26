<p align="center"><img src="assets/logo.svg" width="140" alt="A red cat asleep on a pastel red ball"></p>

# catcast manager

Set up and manage a Chromecast from Android, without Google Home and without a Google account.

One of a pair: this one sets the Chromecast up, and [catcast](https://github.com/minusxne/catcast), the blue one, plays things on it.

<p align="center">
  <img src="assets/screenshots/home.png" width="260" alt="The Chromecasts on this network">
  <img src="assets/screenshots/device.png" width="260" alt="A Chromecast's page: volume, language, clock, switches">
  <img src="assets/screenshots/setup.png" width="260" alt="Setup: name, Wi-Fi network and password">
</p>

- **Set up** a new or reset Chromecast: joins its own Wi-Fi, sends it yours, finds it again on your network.
- **Set up again** after a reset: name, network, password, language, clock and switches are filled in the way they were.
- **Manage**: rename, language, time zone, clock, guest mode, usage data, 50 Hz, saved networks, restart, factory reset.
- **On the TV**: what's running, volume, mute, stop.

It talks to the Chromecast and nothing else. Wi-Fi passwords are kept encrypted with a key held by the phone's keystore.

## Install

Download the APK from [Releases](https://github.com/minusxne/catcast-manager/releases) and open it on the phone.
Android 10 or newer.

## What works on which Chromecast

Written for the first generation (2013, H2G2-42), firmware 1.36.159268, which accepts changes from anyone on the network.
Later models use the same setup API over HTTPS, which the app switches to by itself, but their newer firmware
may only take changes from Google Home once set up. The app says so when that happens.

First-generation ones only join 2.4 GHz networks with WPA2 or no password.

## How setup works

A Chromecast in setup mode opens a Wi-Fi network named like `Chromecast1234.b` and answers at `192.168.255.249`.
That network has no internet, so every call has to be tied to it explicitly (`network.openConnection`);
Android would send it elsewhere otherwise.

| Step | Request, under `/setup/` on port 8008 |
|---|---|
| Info and key | `GET eureka_info?options=detail` |
| Scan, wait 4 s, read | `POST scan_wifi`, `GET scan_results` |
| Name and settings | `POST set_eureka_info` `{"name", "settings": {"locale", "timezone", "time_format"}, "opt_in": {…}}` |
| Join | `POST connect_wifi` `{"ssid", "wpa_auth", "wpa_cipher", "enc_passwd"}` |
| Commit | `POST save_wifi` `{"keep_hotspot_until_connected": true}`, on 8008 even if the rest is on 8443 |

- `wpa_auth` is 7 for WPA2 and 0 for open. It and `wpa_cipher` go back exactly as the scan gave them.
- `enc_passwd` is the password in RSA PKCS#1 v1.5 with the device's `public_key`, in base64. Empty for open networks.
- `public_key` is a **bare PKCS#1 key**, not X.509. Java and Android can't load that as it is, so
  [`WifiPassword.kt`](app/src/main/java/dev/minusone/catcast/manager/device/WifiPassword.kt) wraps it first.
- `set_eureka_info` answers 200 even to fields it ignores, so the app reads the values back.
- Afterwards: `configured_networks`, `forget_wifi` `{"wpa_id"}`, and `reboot` `{"params": "now"}`, or `"fdr"` for a factory reset.

## Build

Put the Android SDK's path in `local.properties` (`sdk.dir=...`) or `ANDROID_HOME`. Needs a JDK 17 or newer.

```
./gradlew assembleRelease                  # the APK
./gradlew testDebugUnitTest                # tests
python3 tools/fake_chromecast.py --fresh   # a pretend Chromecast to try it on
```

It is signed with `~/.android/debug.keystore`, unless `local.properties` names another key
(`keystore`, `keystore.password`, `key.alias`). An update only installs over a build signed with the same key.

## License

GPL-3.0. Not affiliated with Google.
