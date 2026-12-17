# MidnightBeam privacy policy

MidnightBeam does not collect, store or send any personal data.

- **No accounts, no analytics, no ads, no tracking.** The app contains no third-party SDKs.
- **One internet request: the update check.** At start (at most every 6 hours) the app asks the GitHub API
  (`api.github.com`, the releases of this project) for the newest version: a normal HTTPS request, nothing about you or
  your device is sent besides what any HTTP request carries (your IP address). If you accept an update, the APK is
  downloaded from `github.com`. It can be turned off with *Check for updates at start* in the settings (TV and phone),
  and it never runs on F-Droid installs.
- **Sleep timer webhook (optional, off by default).** If you type a URL in the sleep timer settings, the app sends
  one HTTP POST to it when the timer ends, with the event name and the device name (e.g. to tell a Home Assistant
  on your network to turn off the TV). Nothing is sent without that URL, and only to the address you chose.
- **Otherwise no internet connections.** The network is used only on your local network:
  - on a TV, by the optional *Phone remote* (a small web server on port 8765, protected by a random pairing code
    shown on the TV screen);
  - on a phone, to reach the TVs you paired, and by the app's own screen on `127.0.0.1` (the phone itself).
- **Local network announcement:** while *Phone remote* is on, a TV announces itself on the local network (mDNS,
  `_midnightbeam._tcp`) with its device name, its type (TV, projector…) and a random id, so phones running the app can
  find it. The pairing code is never announced.
- **RAY launcher (optional):** if the RAY launcher is installed on the same device, the two apps keep the filter
  settings and the schedule in step by calling each other on the device. No network is used and nothing leaves the device.
- **Audio (optional):** the audio controls change the device's own volume and sound effects. If you allow it with adb
  (`DUMP`), the app reads which audio sessions are playing on the device, to apply the effects to them; this
  stays on the device.
- **What stays on the device:** the filter settings, the schedule, saved days and scenes, the pairing code and,
  on a phone, the list of paired TVs (name, address, pairing code). Nothing leaves your local network.
- **Permissions:** *Display over other apps* draws the filter; the optional *Accessibility* service only lends its
  window to the filter, it does not read the screen or your input; *Run at startup* restores the filter after a reboot;
  *Network* is for the local remote described above, the update check and the optional webhook; *Install unknown apps* lets the app install
  the update you accept.
- The **Download the Android app** button and the links in the settings open GitHub pages in your browser only when
  you tap them.

Questions: open an issue on https://github.com/MadeinTaly/midnightbeam/issues

Last updated: 2026-11-19
