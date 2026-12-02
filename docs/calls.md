# Calls

[← Back to the README](../README.md)

<p>
  <img src="images/call-incoming.png" width="240" alt="An incoming call: Alice and her number in large type, Green to answer, Red to reject, and Reject above the right soft key">
  &nbsp;
  <img src="images/call-active.png" width="240" alt="In a call: Alice, her number and the time so far, Red to hang up, and Hang up above the right soft key">
</p>

Doovdroid is also the phone app: every phone call, in or out, gets its own very simple call screen,
in the same style as the home screen. It's there so that hanging up always works.

## What's on the screen

- **What's happening:** *Incoming call*, *Calling*, *In call*, *Call ended*.
- **Who:** the contact's name, large, with the number underneath. For someone not in Contacts, the
  number. *Withheld number* or *Unknown caller* when there's no number.
- **How long** the call has lasted, once it's answered.
- **The keys that work**, at the bottom, and above the right soft key what it does (*Reject* or
  *Hang up*).

## Ringtone

Setup sets a classic British "ring-ring" telephone bell. It's synthesised by
[`scripts/make-ringtone.py`](../scripts/make-ringtone.py), modelled on an old GPO bell phone: two
gongs, a 25 Hz clapper and the UK ring cadence (0.4 s on, 0.2 s off, 0.4 s on, 2 s off).

The sound lives inside the launcher, not in the phone's Ringtones folder: Android plays ringtones
from its core system process, which isn't allowed to read that folder (it silently plays a fallback
tone instead). The launcher serves it as `content://uk.me.jamez.doovdroid.ringtone/british_ring.ogg`.
Choosing another ringtone in Settings › Sound still works.

### Your own ringtones

To use a clip of a song you own, cut it with [`scripts/make-clip.sh`](../scripts/make-clip.sh). It
goes into `personal/` in your checkout, which git ignores, so it's never published. The next
`scripts/deploy.sh` builds it into the launcher, and then:

```sh
scripts/make-clip.sh ~/Music/some-song.mp3 1:02 some-song      # start at 1:02, 25 s long
scripts/deploy.sh
scripts/adb.sh shell settings put system ringtone content://uk.me.jamez.doovdroid.ringtone/some-song.ogg
```

Setup leaves a ringtone chosen like this alone. To go back to the British ring, set
`.../british_ring.ogg` the same way.

## Saying who's calling (optional)

With **Announce callers** on (in the [admin menu](admin-menu.md), or `announce=on` in the
[settings file](settings-file.md)), the phone says who's calling in the pause after each ring-ring,
the first three times: *ring-ring, "Alice calling", ring-ring, "Alice calling", ...* Then it just
rings.

- The name is the one in Contacts (or Speed dial). Anyone else is *"Unknown number"*, and a hidden
  number *"Withheld number"*.
- It speaks at the ring volume, and not at all when the phone is on silent, vibrate or Do Not
  Disturb. It stops as soon as the call is answered or rejected, or red silences the ringing.
- The voice is one of Google's offline British English voices (this phone has six), chosen with
  **Voice** in the admin menu. The phone's own default speech engine is Chinese, so Doovdroid asks
  for Google's by name.
- Android still plays the ringtone: the voice is only added on top, so if speech ever fails the
  phone still rings. The words are timed to the pauses in the British ring, so **it only speaks
  while the British ring is the ringtone**; with any other it stays quiet.
- Not for a second call during a call (that's a quiet beep, not the ringtone).

## Keys

| When | Key | Does |
|------|-----|------|
| Ringing | **Green** | Answers |
| Ringing | **Red** or the **right soft key** | Rejects the call |
| Calling or in a call | **Red** or the **right soft key** | Hangs up |

**Every other key does nothing on this screen**: OK, the left soft key, the digits, `*`, `#` and
the volume keys. So does touch, swipes included. Pressing the wrong key can't hang up, put the call on
hold, open another app or leave the call screen.

That also means **no menu choices** ("press 1 for…") and **no volume changes** during a call.

After a call the screen shows *Call ended* for two seconds, then goes back to what was there before.

## Why it helps

Red is really the power key on this phone. Android only lets it end a call while the screen is on.
With the screen off, red just wakes the phone up, which feels like "red didn't work". The call
screen keeps the screen on for the whole call, and if anything else turns it off, it's switched
straight back on. So red always hangs up.

While a call is ringing, Android's own handling of red only silences the ringtone (and then, on
this phone, sends it to the home screen). Doovdroid turns that into rejecting the call, like a
Nokia. The volume keys also silence the ringtone, but they don't reject the call.

The right soft key, just above red, is an ordinary key, so it rejects and hangs up directly.

**Lift to wake must be off** (setup does this). On this phone it isn't just lift-to-wake: during
calls the same Settings service uses the motion sensor as a pretend proximity sensor, blanking the
screen whenever the phone is held upright. That's what used to make red fail, and at some angles it
flickers the screen on and off many times a second.

## Calling out

Calls from the [home screen](home-screen.md), from Contacts and from Recent calls all use this call
screen. Emergency numbers (999, 112) call straight away like any other number.

When another app asks to dial a number (a number tapped in WhatsApp, say), the home screen opens
with the number typed in. Press **green** to call it.

## Not covered

- **WhatsApp calls** keep WhatsApp's own call screen.
- **Recent calls** is still Android's own dialler's call log.
- A second call while already in a call shows as *Incoming call*. **Green** answers it (the first is
  put on hold) and **red** rejects it, leaving the first call going.

## Turning it off

Setup makes Doovdroid the phone app. To go back to Android's own dialler (and its call screen)
without undoing anything else:

```sh
scripts/adb.sh shell cmd role add-role-holder android.app.role.DIALER com.android.dialer
```

`scripts/setup-phone.sh --restore` does this along with everything else. See
[Installing](installing.md).
