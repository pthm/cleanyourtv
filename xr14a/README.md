# XGIMI XR14A projector

Google TV 14 (`kasol`, build `UKN6.260116.134`), cleaned up on 2026-12-04. Same board and firmware as the
Horizon 20 in [`docs/devices/xgimi-xr13a.md`](../docs/devices/xgimi-xr13a.md), whose findings held here.

| File | What it is |
|---|---|
| `debloat.txt` | The 19 packages switched off, with what was left on and why |
| `theme/config.json` | The look: onyx, 6 columns, no dock row, and the dock order |
| `install.sh` | Build the launcher in Docker and install it as Home, then push the theme |
| `restore.sh` | Undo everything: packages, Private DNS, the Home helper, the launcher |

Every script takes the projector's address: `TV_HOST=<projector ip> xr14a/install.sh`. On a Mac where the
`adb` binary reaches the projector, add `TV_ADB_BINARY=adb` to reuse its authorisation; without it,
`tools/tv.py` uses its own key and the projector asks to allow it once.

## What is different from stock

- **Debloat**: telemetry and the store demo, the calendar/contacts/dictionary providers, and the apps not
  used (Channel 4, My5, ITVX, Tubi, NOW, Spotify, AirScreen, YouTube Music, Play Games). Disabled, never
  uninstalled.
- **Home** is this repo's launcher (`com.gathin.tvhome`) with the Continue watching row. Google's home
  (`launcherx`) stays enabled, because Netflix and Disney+ will not start an episode without it;
  `HomeKeyService` (an accessibility helper) sends Home back to the new launcher whenever Google's comes up.
  `key_filter` is off, so holding volume keeps ramping.
- **Private DNS** is `dns.adguard-dns.com`, which blocks ads and trackers for every app. It does not block
  YouTube ads.
- **Kept on**: voice search, Chromecast, firmware updates, the setup wizard (it owns the Wi-Fi network and
  casting), and all `com.xgimi.*` hardware packages (keystone, focus, remote).

## Continue watching

The row reads the Watch Next list apps publish on the projector (`TvContract.WatchNextPrograms`), newest
first. It leaves out watchlist entries, anything 95 % watched, and anything not touched for 60 days
(`continue_watching_days` in `launcher/app/src/main/res/values/config.xml`; `continue_watching` false turns
the row off). OK on a card opens that episode in its app; a cold start may ask for the profile first.

Only apps that publish readable rows can appear. On this build that is **Max and Disney+**. Netflix, Prime
Video, Apple TV, Hulu and YouTube publish none a sideloaded launcher can read; Google's own row gets them from
your Google account in the cloud. Google is moving apps off Watch Next to its cloud-only Engage SDK in the
second half of 2027, so the row may get thinner after that.

Posters are downloaded once and cached for a month; the halo behind the page is the focused poster, blurred.

## Re-enable an app

One app:

```bash
TV_HOST=<projector ip> tools/venv/bin/python -I tools/tv.py 'pm enable com.spotify.tv.android'
```

Then delete its line from `debloat.txt`, so a later run does not switch it off again. Everything at once:
`xr14a/restore.sh`.

## Change the dock order or columns

Edit `theme/config.json`: `dock_apps` is the order of the first tiles (package names; list them with
`tools/tv.py 'pm list packages -3'`), `columns` is tiles per row (1 to 8). Push it, no rebuild needed:

```bash
TV_HOST=<projector ip> tools/theme.sh xr14a/theme
```

`"dock_row": true` brings back the separate dock band. Every theme key is in `themes/README.md`.

## Wallpaper

Put a `wallpaper.jpg` (1920×1080) in `theme/`, set `"wallpaper": true` in `theme/config.json`, and push the
theme as above. While the Continue watching row has entries, its halo covers most of the wallpaper; set
`continue_watching` false in `config.xml` (and run `install.sh`) to see the wallpaper alone.
`tools/theme.sh --reset` drops the theme and goes back to `config.xml`.

## Undo the ad-blocking DNS only

```bash
TV_HOST=<projector ip> tools/venv/bin/python -I tools/tv.py 'settings put global private_dns_mode opportunistic'
```

## After a launcher change or a reinstall

Run `xr14a/install.sh` again. Android drops the Home helper on every reinstall, and `install.sh` puts it back
along with the READ_TV_LISTINGS grant the row needs. Debugging has to be on for that; see below.

## Debugging is off

Network debugging was switched off at the end so nothing on the network can get a shell. To work on the
projector again: Settings → Device Preferences → Developer options → USB debugging on, accept the prompt
when you connect, and switch it off again afterwards.

## Keeping the fork current

`main` tracks upstream (`Gathin23/cleanyourtv`); the changes live on `home`, as two commits (the Continue
watching feature, then this projector's `config.xml`). To update: `jj git fetch --remote origin`, then
`jj rebase -b home -d main@origin`, rebuild and `install.sh`.
