"""Renders app/src/main/res/raw/startup.wav: the five-second startup sound that goes with the logo animation.

Same notes and timing as startupSound() in docs/ui-sketch.html: a warm pad, three chimes as the logo pieces land,
five rising notes as the chevron locks, and a resolving chord with the halo, with a soft echo and room.
Run: python3 tools/make_startup_wav.py  (needs numpy)
"""
import math, wave, sys
import numpy as np

RATE = 44100
LEN = 6.6
N = int(RATE * LEN)
t = np.arange(N) / RATE


def env(start, peak, attack, decay_end, stop):
    """Linear rise to peak, then exponential fall to 0.0001 at decay_end, silent after stop (as the Web Audio ramps)."""
    e = np.zeros(N)
    a0, a1 = int(start * RATE), int((start + attack) * RATE)
    e[a0:a1] = np.linspace(0.0001, peak, a1 - a0)
    d1 = int(decay_end * RATE)
    k = np.arange(d1 - a1) / max(1, d1 - a1)
    e[a1:d1] = peak * (0.0001 / peak) ** k
    e[d1:int(stop * RATE)] = 0.0001
    return e


def osc(kind, f, detune_cents=0.0):
    f = f * 2 ** (detune_cents / 1200)
    ph = 2 * math.pi * f * t
    if kind == 'sine':
        return np.sin(ph)
    return 2 / math.pi * np.arcsin(np.sin(ph))  # triangle


def lowpass(x, cutoff):
    """One-pole low pass with a cutoff that can change per sample, run twice for a softer slope."""
    for _ in range(2):
        y = np.empty_like(x); s = 0.0
        a = 1 - np.exp(-2 * math.pi * cutoff / RATE)
        for i in range(len(x)):
            s += a[i] * (x[i] - s); y[i] = s
        x = y
    return x


dry = np.zeros(N); echo_in = np.zeros(N)

# warm pad: D3 A3 C#4 E4 F#4, slightly detuned pairs, filter opening then closing
pad = sum(osc('triangle' if i % 2 else 'sine', f, d) for i, f in enumerate([146.83, 220, 277.18, 329.63, 369.99]) for d in (-4, 4))
cut = np.where(t < 2.5, 180 * (1180 / 180) ** (t / 2.5), 1180 * (640 / 1180) ** ((t - 2.5) / 2.7))
pad = lowpass(pad, np.minimum(cut, 1180))
pe = np.zeros(N)
i1, i2, i3 = int(1.15 * RATE), int(3.7 * RATE), int(5.35 * RATE)
pe[:i1] = np.linspace(0.0001, 0.15, i1)
pe[i1:i2] = 0.15 * (0.11 / 0.15) ** (np.arange(i2 - i1) / (i2 - i1))
pe[i2:i3] = 0.11 * (0.0001 / 0.11) ** (np.arange(i3 - i2) / (i3 - i2))
pad *= pe; pad[int(5.45 * RATE):] = 0
dry += pad

# three chimes with a soft octave partial
for st, f in [(.62, 1174.66), (.94, 1479.98), (1.24, 1760)]:
    c = osc('sine', f) * env(st, .062, .014, st + 1.35, st + 1.45) + osc('sine', f * 2.003) * env(st, .018 * .062 / .062 * .3, .005, st + .75, st + 1.45)
    dry += c; echo_in += c

# rising notes as the chevron locks
for st, f in [(1.45, 587.33), (1.72, 739.99), (1.98, 880), (2.24, 1108.73), (2.52, 1318.51)]:
    n = lowpass(osc('triangle', f), np.full(N, 1600.0)) * env(st, .048, .02, st + .72, st + .8)
    dry += n; echo_in += n

# resolving chord with the halo
for f, g in [(587.33, .095), (880, .072), (1174.66, .048), (1479.98, .036), (1760, .028)]:
    dry += osc('sine', f) * env(3.98, g, .022, 3.98 + 2.15, 3.98 + 2.25)

# soft echo: 0.28 s, feedback 0.26, darkened
D = int(.28 * RATE); echo = np.zeros(N)
for i in range(D, N):
    echo[i] = echo_in[i - D] + 0.26 * echo[i - D]
echo = lowpass(echo, np.full(N, 2600.0)) * 0.22

# small room: four combs and two all-passes (Schroeder)
src = dry + echo
room = np.zeros(N)
for ms, fb in [(29.7, .80), (37.1, .79), (41.1, .78), (43.7, .77)]:
    d = int(ms / 1000 * RATE); c = np.zeros(N)
    for i in range(N):
        c[i] = src[i] + (fb * c[i - d] if i >= d else 0)
    room += c
for ms, g in [(5.0, .7), (1.7, .7)]:
    d = int(ms / 1000 * RATE); y = np.zeros(N)
    for i in range(N):
        xd = room[i - d] if i >= d else 0; yd = y[i - d] if i >= d else 0
        y[i] = -g * room[i] + xd + g * yd
    room = y
room = lowpass(room, np.full(N, 3500.0))

mix = dry + echo + room * (0.44 / 4)
fade = int(.3 * RATE); mix[-fade:] *= np.linspace(1, 0, fade)
mix = mix / np.max(np.abs(mix)) * 0.89
out = sys.argv[1] if len(sys.argv) > 1 else 'app/src/main/res/raw/startup.wav'
with wave.open(out, 'wb') as w:
    w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
    w.writeframes((mix * 32767).astype('<i2').tobytes())
print('wrote', out, round(LEN, 2), 's')
