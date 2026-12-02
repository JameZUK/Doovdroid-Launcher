#!/usr/bin/env python3
"""Make app/src/main/res/raw/british_ring.ogg: an old British telephone bell, "ring-ring ... ring-ring".

Synthesised from scratch (so it's ours to publish), loosely modelled on a GPO bell telephone:
two small domed gongs tuned a little apart, struck alternately by a clapper driven by the 25 Hz
ringing current, in the UK cadence of 0.4 s on, 0.2 s off, 0.4 s on, 2 s off. Each gong is a
handful of decaying, slightly inharmonic partials; each strike damps what's ringing and adds a new
excitation, which gives the buzzy "brrring". One cadence is one file; the phone loops it.

It ships inside the app, and setup points the phone's ringtone at it as
android.resource://uk.me.jamez.doovdroid/raw/british_ring: Android plays ringtones from system_server,
which isn't allowed to read files on the phone's shared storage.

Needs numpy and ffmpeg (with libvorbis). Run from anywhere:  scripts/make-ringtone.py
"""
import os
import subprocess
import tempfile
import wave

import numpy as np

RATE = 44100
CADENCE = [(0.0, 0.4), (0.6, 0.4)]  # (start, length) of each ring, seconds
CYCLE = 3.0  # the whole pattern, then it repeats
RINGING_HZ = 25.0  # UK ringing current: the clapper swings once per cycle
STRIKE_DAMPING = 0.2  # how much of the old vibration survives each strike

# Two gongs: partial frequencies (Hz), relative loudness, decay time (s).
GONGS = [
    ([960.0, 2230.0, 3870.0, 5590.0], [1.0, 0.75, 0.45, 0.22], [0.12, 0.08, 0.05, 0.03]),
    ([1085.0, 2525.0, 4310.0, 6120.0], [0.95, 0.70, 0.42, 0.20], [0.11, 0.075, 0.045, 0.028]),
]

rng = np.random.default_rng(3210)
n = int(CYCLE * RATE)
t = np.arange(n) / RATE


def strike_times(gong):
    """The clapper hits gong 0 on one half of each ringing cycle and gong 1 on the other."""
    times = []
    for start, length in CADENCE:
        k = 0
        while True:
            at = start + (k + 0.5 * gong) / RINGING_HZ
            if at >= start + length:
                break
            times.append(max(0.0, at + rng.normal(0, 0.0004)))  # a mechanical bell is never quite regular
            k += 1
    return times


def gong_sound(gong):
    freqs, amps, decays = GONGS[gong]
    out = np.zeros(n)
    for i, at in enumerate(strike_times(gong)):
        s = int(at * RATE)
        out[s:] *= STRIKE_DAMPING
        hit = rng.uniform(0.85, 1.0) * (0.6 if i == 0 else 1.0)  # the first swing is the weakest
        tt = t[: n - s]
        for f, a, d in zip(freqs, amps, decays):
            out[s:] += hit * a * np.exp(-tt / d) * np.sin(2 * np.pi * f * tt)
        # The clapper's tick: a few milliseconds of bright noise.
        click = rng.normal(0, 1, int(0.004 * RATE)) * np.exp(-np.arange(int(0.004 * RATE)) / (0.001 * RATE))
        click = np.diff(click, prepend=0.0) * 0.25
        out[s : s + len(click)] += click[: n - s]
    return out


sound = gong_sound(0) + gong_sound(1)
sound = np.tanh(1.6 * sound / np.max(np.abs(sound)))  # gentle limiting: loud but not harsh clipping
sound *= 0.89 / np.max(np.abs(sound))  # about -1 dBFS
fade = int(0.01 * RATE)
sound[-fade:] *= np.linspace(1, 0, fade)  # the tail is silent anyway; make the loop point clean

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
out_path = os.path.join(root, "app", "src", "main", "res", "raw", "british_ring.ogg")
os.makedirs(os.path.dirname(out_path), exist_ok=True)
with tempfile.TemporaryDirectory() as tmp:
    wav = os.path.join(tmp, "ring.wav")
    with wave.open(wav, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes((sound * 32767).astype("<i2").tobytes())
    subprocess.run(
        ["ffmpeg", "-loglevel", "error", "-y", "-i", wav, "-c:a", "libvorbis", "-q:a", "6",
         "-metadata", "title=British ring", "-metadata", "artist=Doovdroid", out_path],
        check=True,
    )
print(out_path)
