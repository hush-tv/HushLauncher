# Changelog

## 1.55

- **Icon packs look even.** Pack authors leave very different space round their logos, so one
  tile could look twice the size of the next. For packs of logos on a see-through background,
  Hush now finds each logo and centres it, bringing any that are much bigger or smaller than
  the pack's usual size back into line. Packs that were already consistent are left as drawn,
  and no logo reaches the edge of its tile.
- **Apps a pack doesn't cover now match it.** With a pack of logos (or an installed icon pack),
  an app the pack has no picture for shows its icon and name in white on the plain tile, instead
  of its own bright banner in the middle of the row. Packs made of full coloured tiles still
  use the app's own banner. To keep an app's own banner anyway: hold OK on it → Tile picture →
  its own banner.

## 1.54

Ten independent reviews of the whole app, and the fixes that came out of them.

- **A new home row no longer loses its tiles.** On a fresh install, the first Move, Remove or Add
  made most of the row disappear. The row you see is now the row that is saved, and it starts
  with apps made for a TV that you installed yourself.
- **Lighter when idle.** Drifting cloud and fog are drawn about 20 times a second, not 60, and
  the sky stops altogether behind All apps. The layers no longer jump sideways every so often.
- **Updates are more dependable.** The signature check now works on Android 9 boxes, where it
  could refuse every update. A failed check waits an hour before trying again and no longer
  forgets an update it already knew about. Downloads have a size limit.
- **The remote behaves more predictably.** Home from inside an app keeps your place on the row.
  While moving a tile, Back puts it back where it was. Removing a tile selects its neighbour.
  Leaving settings returns you to the same app in All apps. Closing a tile's menu always leaves
  a tile selected. A question left open is closed when you press Home.
- **Easier to read.** Setting descriptions, corner button names, the All apps hints and the
  questions Hush asks are larger and brighter, and follow Text size. Setting values wrap rather
  than being cut off at Large. High contrast always shows the outline and full-strength names.
- **Setup guide.** It refreshes when you come back from the TV's settings, Privacy returns to
  it, and after Finish it stays in Settings as "Setup guide".
- **Clearer settings.** Rows that Lite mode switches off say so. Reset says what it resets (the
  options, not your home row, pictures or names). Several rows gained a one-line explanation.
  The screensaver's "Pictures" is now "Shows", and it can no longer be set to a blank screen.
  Its weather refreshes through the night.
- **Changing pictures by itself** no longer replaces a built-in scene you chose by hand.
- **Backups.** A backup restored on another TV still shows the setup guide there. The backup
  and restore scripts include icon pack folders, and restore reports a failure.
- Hush no longer restarts itself to save memory on a TV that uses the Hush Home button.

## 1.53

- The corner buttons (VPN, network, all apps, settings) grow with Settings → Easier to see →
  Text size. At Normal they are as they were; at Large and Extra large they are about a quarter
  to a third bigger, for reading from across the room.

## 1.52

- No changes to how Hush looks or works. A small release to check the hint on Android's install
  question on a real TV.

## 1.51

- No changes to how Hush looks or works. A small release so a TV already on 1.50 can show the
  new hint on Android's install question.

## 1.50

- When Android asks "install this update?", Hush shows a hint above it: "choose INSTALL (press
  Right, then OK)" on a Shield, "choose Update, not Cancel" where the box is laid out
  differently. Android's question opens with Cancel selected, so OK alone turned the update
  down. The hint stays until the question is answered.
- An automatic update is only handed to Android while the home screen is up with nothing open;
  otherwise it waits for the next time. If it can't be fetched or installed, Hush says so.
- Hush only installs a file that is newer than the copy on the TV.
- If you choose Cancel, Hush says the update wasn't installed and, with Automatic updates on
  Install, that it will offer it again tomorrow.
- The Updates row says "1.50 ready" in place of "Version 1.50 ready", which was cut off.

## 1.49

- No changes to how Hush looks or works. A small release to check that 1.48 installs an update
  by itself.

## 1.48

- Automatic updates can install by themselves. Settings → System → Automatic updates is now
  Off, Tell me or **Install**. With Install, Hush checks once a day, downloads a new version and
  hands it to Android while the home screen is showing. Android 11 and older ask you to confirm
  with one press; Android 12 and newer install it without asking once Hush has installed one
  update itself. If you say no, it waits a day before offering again.
- If you had chosen "Once a day" it is now "Tell me", which does what it did before. If you never
  changed it, it starts on Install.

## 1.47

- No changes to how Hush looks or works. A small release to check that updating from inside Hush
  keeps its permission to install updates.

## 1.46

Fixes from a 15-person walkthrough of every screen.

- Selected app: while its page is open, a tile on the home row is drawn as selected, so zoom,
  outline and highlight changes can be seen as you make them.
- Clock and Weather are one page, **Clock and weather**. Settings has nine pages, not eleven.
- Kids mode is removed. A TV that had it on shows all its apps again.
- Lite mode moved to System. Easier to see is just Text size and High contrast.
- Clearer names: "Clock shows" (was "Show"), "Show weather", screensaver "Pictures" (was
  "Shows"), Corner buttons On / Off, "Fine-tune" (was "More") on Selected app, Bright tiles
  "Leave / Soften / Dark". The screensaver is listed as "Hush" in the TV's screensaver list.
- One-line explanations on Down opens all apps, Group by type, Sky effects, Change with the time of
  day, High contrast and Bright tiles.
- Privacy says how blocking works (a filtering DNS service) in a shorter heading, so the first
  choice is no longer cut off.
- System: About sits above Reset, Reset says it asks first, and the backup time follows the
  12 or 24-hour clock.
- Home screen: the town and high / low line is larger and brighter. Settings hints are larger.
- Wallpaper names cut to five words no longer end on "at", "and" or "its".

## 1.45

- Wallpaper gallery: thumbnails are saved on the TV, so after the first visit they show at once.
  Saved ones for pictures that have gone are tidied away.
- Sky effects is only on the Wallpaper page now. The Weather page is just town and units.
- Updates is two rows on System: **Updates** (shows "Up to date", a new version, or your version,
  and when it last checked; OK checks now or installs) and **Automatic updates** (Off or Once a
  day). No more pressing Left or Right on the Updates row.
- Privacy opens on the choice you are using, not on "Don't block". Other lists of choices do the
  same.
- Corner buttons: while you are on them, all four show their names underneath, the one you are on
  brighter. On the home screen they show no names.
- Kids mode: if it isn't set up, the row says "Off — set up", and OK walks you through choosing the
  apps, then the PIN, then turns it on. It can't be turned on with no apps.
- Plainer words: "Use another blocking service (advanced)", Mullvad is "from a privacy company",
  "Hush Home button" on System, Lite mode "Turns off moving effects for slower TVs", and Bright
  tiles' last choice is just "Dark".

## 1.44

- Settings are easier to find your way around:
  - New **Easier to see** page near the top, with Text size, High contrast and Lite mode.
  - New **Weather** page, after Clock, with Weather, Temperature, Weather town and Sky effects.
  - "Selection" is now **Selected app**. Glow, Colour glow and Shine are one **Highlight** row
    (Off, Soft, Strong); the three separate controls are still there under More.
  - On the Tiles page, Dark tile style and Soften bright tiles are one **Bright tiles** row (Keep
    as they are, Soften, Dark style), and Tile finish is now **Tile look**. Your tiles look the
    same as before.
  - **Corner buttons** is the same name everywhere. On the Clock page the Clock row is now **Show**.
  - **Updates** is one row: it shows your version or the new one, OK checks or installs, and Left
    or Right turns the daily check on or off.
  - **About** at the bottom of System shows the version and where the source code lives.
  - Kids mode has its own picture in Settings.
  - Every row that opens another page or list shows "›".
- The settings title stays put while the list scrolls, the last row is no longer cut off, and a
  soft fade shows when there is more below.
- The Privacy page has a one-line introduction.
- When typing (for example the weather town), the settings behind are hidden instead of showing
  half-words.
- Wallpaper gallery: pictures show a soft placeholder until they load, and the chosen wallpaper
  loads first, so it no longer looks blank. Names can use two lines. Downloaded pictures keep
  their full title; older ones with lost letters show a tidier name.

## 1.43

- Blue hour is now a living scene too: the same calm blue hills, redrawn more smoothly, with dawn, day, dusk and night versions. The original stays in the gallery.

## 1.42

- The wallpaper gallery shows short names for your downloaded pictures too, without "Wikimedia" or "NASA" in front.
- Downloaded pictures keep letters like ü and é in their names.

## 1.41

- Wallpaper settings simplified from nine rows to five: Choose wallpaper, Change with the time
  of day, Sky effects, Brightness and More.
- Sky effects now include stars: they show on clear nights whenever Sky effects is not Off. If
  you had weather effects off but stars on, it is set to Subtle.
- One Brightness setting (Normal, Softer, Dim, Dark, Darker at night) replaces Wallpaper dimming
  and Darker at night; your current choice carries over.
- Extras under More: Wallpaper blur, Online wallpapers, and a new Reset wallpaper settings,
  which leaves your pictures alone.
- Rotating your own pictures has moved into the wallpaper gallery as "Change your pictures".
- Choose wallpaper shows a short name for downloaded pictures.

## 1.40

- Fixed: with a downloaded picture that has a long name as the wallpaper, the Wallpaper settings page showed one large empty box. Long values in settings are now cut short with "…".

## 1.39

- Six new living scenes, drawn in 4K: Alpine lake, Lighthouse coast, Tropical bay, Winter
  village, Autumn valley and Misty forest. Each changes with the time of day (dawn, day, dusk
  and night) on its own, and they are calmer and richer than the old pictures. They come first
  under Choose wallpaper, "Follow the time of day" uses them, and the screensaver shows them too.
- The four plain gradients (Aurora, Carbon, Ember and Mist) are gone. If one of them was your
  wallpaper, Hush switches to Alpine lake.

## 1.38

- New built-in wallpaper, Cosy Christmas: a snowy cabin with warm windows, a tree in fairy lights and falling snow. It joins the screensaver's night scenes too.

## 1.37

- Online wallpapers (Settings → Wallpaper → Choose wallpaper → Online wallpapers): large landscape
  photos from Wikimedia Commons' featured pictures and public-domain NASA pictures, fetched only
  when you open them. OK downloads one into your wallpapers and sets it. Photos keep their
  creators' credit and licence, shown under the picture and under Choose wallpaper.
  Hush asks once before going online, Settings → Wallpaper → Online wallpapers can hide it, and
  it is hidden in kids mode.

## 1.36

- Tracker blocking with your own service (Settings → Privacy): type a DNS-over-TLS address such
  as dns.nextdns.io. It is checked and switched back if it can't be reached, like the others.
- Text size (Settings → System): Normal, Large or Extra large, for the clock, weather, settings,
  messages and app names.
- High contrast (Settings → System): settings and messages on solid black, white text, and a
  thicker yellow outline on the selected tile or row.
- On the home screen, the Previous track, Last channel or red button reopens the last app you
  started from Hush. In kids mode, only if it is a kids' app.
- The guides now say clearly that the Hush Home button works on Google TV devices and the Shield
  as well as Fire TV, and explain setting up several TVs from a computer.

## 1.35

- Kids mode (Settings → Kids mode): the home row shows only the apps you choose, all apps and tile
  options are locked, and Settings need a 4-number PIN. The PIN is never saved in backups.
- Rename any app from its tile options, and hide apps from all apps. Settings → All apps → Hidden
  apps brings them back.
- Lite mode (Settings → System): turns off the costly effects and animations for slower TVs. On by
  default on low-memory TVs.

## 1.34

Stability release, from stress tests on Android TV 12, Google TV 14 (720p, 1 GB), Nvidia Shield
and Fire TV.

- A damaged or hand-edited backup can no longer stop Hush from starting; values of the wrong type
  are skipped and fall back to defaults.
- Backups move between TVs: picture and wallpaper paths are adjusted to the new device.
- A failed import keeps the previous backup.
- Changing the TV's resolution, dark mode or language while Hush is open no longer leaves the
  layout or wallpaper the wrong size, or crashes it.
- Weather comes back as soon as the network does, and a slow weather server can't hold it up.
- Very large wallpapers and tile pictures are scaled down safely instead of failing; on low-memory
  TVs app pictures use less memory.
- Adding pictures with the same or a non-Latin name no longer overwrites earlier ones.
- An icon pack with a broken entry still works; apps with no name show their package name.
- The screensaver and background tasks can't crash Hush when they finish late.

## 1.33

- Fire TV: "Set as screensaver" now works. Fire TV has no screensaver picker for other apps, so
  Hush sets itself directly (needs the same one-time permission as tracker blocking).
- Restoring a backup from a computer no longer switches off the Home button service on Fire TV.
- New import from a computer, for copying one TV's Hush setup to another (Fire OS doesn't let a
  computer write into Hush's folder directly).

## 1.32

- All apps groups the apps that aren't on your home row under Watch, Listen, Play, and Apps and
  tools. Turn it off in Settings → All apps → Group by type.
- Group titles are easier to tell apart from app names: larger, with a bar in your outline colour
  and the number of apps beside them. App names show on the selected app only.
- Better sorting into groups: fewer apps land in the wrong place because of a short word in their
  name (for example "tv" or "file"), and more well-known apps are recognised.
- Up and Down in all apps go to the tile directly above or below, even when the next row is
  shorter, and the group's title comes into view as you reach its first row.
- Privacy page: clearer titles for the computer and router steps, and a note that tracker blocking
  is for privacy and can't remove ads inside videos.
- Get started: before opening Accessibility, explains Android's screen warning and what Hush does
  with it. On TVs whose home-screen setting doesn't work, it goes straight to the Home button step.
- Fog and other weather without rain or snow no longer redraw the wallpaper effect needlessly.
- After a failed weather update, Hush waits 15 minutes before trying again.
- Uses less memory while another app is open, and skips some preloading on low-memory TVs.

## 1.31

- Rain on the wallpaper now matches the forecast: drizzle is a few light drops, heavy rain is
  the full shower. Light and moderate snow are gentler too.
- Tracker blocking: AdGuard is marked as recommended, and each choice says when you'd pick it.
- Without the one-time computer step, the Privacy page now suggests setting AdGuard's DNS on your
  router instead.

## 1.30

- Updates are only downloaded from the project's GitHub releases, and the file is checked before
  installing: it must be complete and signed with the same key as the installed copy.
- Saying no on Android's install screen no longer shows an error; a real install failure now
  shows a notice.
- Restoring a backup no longer brings back the old update check or the start-up app, and a
  damaged backup file leaves the current settings untouched.
- Tracker blocking: switching services quickly no longer lets an earlier check undo a later
  choice, the check now confirms the chosen service is the one in use, and "Don't block" always
  puts back a valid setting.
- The commands for testing from a computer only work in debug builds, so other apps on the TV
  can't use them.
- Android's own cloud backup of Hush's settings is turned off.

## 1.29

Fixes from testing setup as a new user on an Nvidia Shield.

- **Home screen step:** detects correctly which app the Home button opens (it could wrongly
  show as done). On TVs that accept Hush in their home-screen setting but keep opening their
  own home screen (Nvidia Shield, Android TV 11), the guide notices and switches to the
  Hush Home button, with the exact menu path for that TV.
- The guide reopens when Hush is opened again and isn't the home screen yet, and starts on the
  first unfinished step.
- Back from "Choose your apps" or "Pick a wallpaper" returns to the guide.
- The weather step ticks itself once a town is set.
- "Usage and diagnostics" falls back to the TV's Settings with the menu path on TVs that don't
  link to it directly.

## 1.28

- **In-app updates.** Settings → System → Updates checks GitHub and installs new versions with
  Android's own installer. A daily check (can be switched off) shows a notice when one is ready.
- **New logo:** a quiet TV screen with one row of apps and a privacy shield.
- The installer's **Open** button now works straight after installing.

## 1.27

Easier setup.

- **Get started guide** opens the first time Hush runs: home screen, apps, wallpaper, weather
  and privacy, each one step away.
- A new home row starts with the apps already on the TV instead of a fixed list, so it is never
  empty.
- **Hush Home button** now works on Google TV devices that have no home-screen setting, as well
  as Fire TV, and can be switched on from the TV's Accessibility settings.
- New guide for setting up with an AI assistant that finds the TV on your network.

## 1.26

First public release.

- One-row home screen with no ads, sponsored rows or recommendations.
- Privacy settings: tracker blocking for the whole TV through AdGuard, Mullvad or Quad9 encrypted
  DNS (Android 9 or newer), with an automatic return to the previous setting if the service
  can't be reached; shortcuts to the TV's ad and usage-data settings.
- Live wallpaper: time of day, weather effects (rain, storm, snow, cloud, fog), stars on clear nights.
- Tile, selection, clock, wallpaper and screensaver settings with live preview.
- Icon packs and custom tile pictures.
- Screensaver with a drifting clock.
- Backup and restore; open an app at start-up.
- Fire TV Home button support (optional, enabled over adb).
