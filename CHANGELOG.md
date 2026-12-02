# Changelog

## Unreleased

- **Personal ringtones:** `scripts/make-clip.sh` cuts a clip of a song you own into git-ignored
  `personal/`, which is built into your copy of the launcher and can be made the ringtone. Setup
  keeps it.
- Caller announcements only happen while the British ring is the ringtone (they're timed to it).
- Screenshots of the call screen in the docs, from a made-up caller that only adb can open
  (`.CallScreenDemo`).

## 0.4 — 2026-12-02

- **Announce callers** (optional, in the admin menu): says "Alice calling" in the pause after each
  ring-ring, the first three times, in Google's offline British voice. "Unknown number" for anyone
  not in Contacts. Off by default; `announce=` in the settings file.
- **Voice picker** in the admin menu: steps through the phone's six British voices, saying a sample
  in each. `voice=` in the settings file.
- The speech engine is kept running while announcements are on, so the name is ready for the first
  pause (started from cold it took 1.7 s and missed it).
- Red while ringing now also rejects when the home screen had been closed (after an update).

- **British ring.** Setup sets a classic "ring-ring" telephone bell as the ringtone, made by
  `scripts/make-ringtone.py`. It's served from inside the launcher: Android can't play ringtones
  from the phone's shared storage. Restore puts the maker's ringtone back.

## 0.3 — 2026-12-02

- **A simple call screen.** Doovdroid is now also the phone app. Calls show who it is and how long
  it's been, in large type. Green answers and red rejects while ringing; in a call only red works,
  and it always hangs up (the screen stays on, so red can't just wake it). Every other key and touch
  does nothing. The right soft key also rejects and hangs up. See [Calls](docs/calls.md).
- Setup turns off **Lift to wake**: during calls it blanked the screen whenever the phone was held
  upright (so red couldn't hang up) and could flicker it on and off.
- Setup turns on the **keypad backlight** (it was switched off).
- Emergency numbers call straight away from the home screen.
- "Dial this number" from other apps opens the home screen with the number typed in.

- **Dragging on the home screen no longer opens anything.** Before, a drag up from the bottom opened
  Android's recent-apps screen and a drag down opened the notifications, until the guard threw them
  back. Touch is now switched off completely on the home screen.
- **The guard stands aside when another launcher is the home app.** With the Doov launcher chosen as
  home, the screen used to flick between the two launchers.

## 0.2 — 2026-11-11

- **Speed-dial editor** in the admin menu: add people from Contacts, move them up and down, remove
  them. Saves straight to the settings file.
- Admin screens share one layout with a soft-key bar.

## 0.1 — 2026-11-11

First version.

- One-screen home: clock, up to 8 people, Messages, WhatsApp, Recent calls, Contacts. Keypad only,
  touch ignored, sized to always fit.
- Dialling by typing digits; hold 0 for +; emergency numbers open the dialler.
- Unread texts, WhatsApp count and missed calls on their rows.
- Soft-key bar naming what the two blank keys do.
- Admin menu behind `0000` + PIN, unlocking Settings for 15 minutes.
- The guard: closes the notification pull-down, keeps hidden apps away, returns to the home screen
  when the screen goes off.
- Phone setup and restore scripts.
- Three screen colour schemes.
