#!/usr/bin/env python3
"""Gera res/raw/menu_theme.mp3 — trilha macabra do menu (0.5.2).

Som 100% sintetizado localmente (nenhum asset de terceiros):
drone grave em Ré menor desafinado, caixa de música desafinada tocando
notas esparsas com eco, sussurros de ruído filtrado, trovão distante e
um rangido. Loop de 36 s com crossfade nas pontas, volume moderado
(o jogo ainda aplica o volume das configurações por cima).
"""
import subprocess
import wave

import numpy as np

SR = 44100
DUR = 36.0
N = int(SR * DUR)
t = np.arange(N) / SR
rng = np.random.default_rng(20261224)
left = np.zeros(N)
right = np.zeros(N)


def add(sig, pan=0.0):
    left[:] += sig * (1.0 - max(pan, 0.0) * 0.6)
    right[:] += sig * (1.0 + min(pan, 0.0) * 0.6)


def env_attack_release(n, attack, release):
    e = np.ones(n)
    a = int(attack * SR)
    r = int(release * SR)
    if a > 0:
        e[:a] = np.linspace(0, 1, a) ** 2
    if r > 0:
        e[-r:] = np.linspace(1, 0, r) ** 2
    return e


# --- drone grave: Ré1/Ré2/Lá1 com batimento desafinado e respiração lenta
swell = 0.72 + 0.28 * np.sin(2 * np.pi * 0.045 * t + 0.7)
for freq, amp, pan in [(36.7, 0.34, 0.0), (73.4, 0.26, -0.25),
                       (73.9, 0.20, 0.25), (55.0, 0.16, 0.1),
                       (110.0, 0.07, -0.15), (116.5, 0.05, 0.2)]:
    add(amp * np.sin(2 * np.pi * freq * t + rng.uniform(0, 6.28)) * swell, pan)
# quinta fantasma que entra e sai (tensão)
ghost = np.maximum(0, np.sin(2 * np.pi * 0.03 * t)) ** 3
add(0.05 * np.sin(2 * np.pi * 220.0 * t) * ghost, 0.35)
add(0.04 * np.sin(2 * np.pi * 233.1 * t) * ghost, -0.35)

# --- caixa de música desafinada: Ré menor esparso, com eco
notes = [(2.0, 587.33), (3.4, 698.46), (5.2, 880.0), (8.6, 698.46),
         (11.0, 587.33), (14.8, 523.25), (17.2, 587.33), (20.6, 466.16),
         (23.0, 587.33), (26.8, 698.46), (29.2, 880.0), (32.6, 698.46)]
for start, freq in notes:
    for delay, gain, pan in [(0.0, 0.20, rng.uniform(-0.4, 0.4)),
                             (0.42, 0.07, rng.uniform(-0.6, 0.6)),
                             (0.84, 0.03, rng.uniform(-0.6, 0.6))]:
        i0 = int((start + delay) * SR)
        length = int(2.4 * SR)
        if i0 + length > N:
            length = N - i0
        tt = np.arange(length) / SR
        detune = 0.994  # desafinada de propósito
        tone = (np.sin(2 * np.pi * freq * detune * tt)
                + 0.45 * np.sin(2 * np.pi * freq * 2.76 * detune * tt)
                + 0.18 * np.sin(2 * np.pi * freq * 5.4 * detune * tt))
        tone *= np.exp(-tt * 2.6) * gain
        seg = np.zeros(N)
        seg[i0:i0 + length] = tone
        add(seg, pan)

# --- sussurros: ruído filtrado com sílabas falsas (envelope tremido)
noise = rng.standard_normal(N)
kernel = np.ones(24) / 24
soft = np.convolve(noise, kernel, mode="same")
soft = soft - np.convolve(soft, np.ones(400) / 400, mode="same")
for start, dur, pan in [(6.5, 2.6, -0.55), (15.5, 3.2, 0.55),
                        (24.5, 2.4, -0.4), (31.5, 3.0, 0.45)]:
    i0, length = int(start * SR), int(dur * SR)
    tt = np.arange(length) / SR
    syll = (0.35 + 0.65 * np.abs(np.sin(2 * np.pi * 3.7 * tt
                                        + np.sin(2 * np.pi * 0.9 * tt) * 2)))
    seg = np.zeros(N)
    seg[i0:i0 + length] = (soft[i0:i0 + length] * syll
                           * env_attack_release(length, 0.5, 0.7) * 0.55)
    add(seg, pan)

# --- trovão distante: ruído marrom com ataque lento
brown = np.cumsum(rng.standard_normal(N))
brown = brown - np.convolve(brown, np.ones(8000) / 8000, mode="same")
brown /= np.max(np.abs(brown)) + 1e-9
for start, dur, gain in [(9.5, 5.0, 0.30), (27.5, 6.0, 0.24)]:
    i0, length = int(start * SR), int(dur * SR)
    seg = np.zeros(N)
    seg[i0:i0 + length] = (brown[i0:i0 + length]
                           * env_attack_release(length, 1.4, 3.0) * gain)
    add(seg, 0.0)

# --- rangido de madeira no meio
i0, length = int(19.0 * SR), int(1.6 * SR)
tt = np.arange(length) / SR
creak_freq = 320 + 140 * np.sin(2 * np.pi * 0.8 * tt)
phase = np.cumsum(creak_freq) / SR * 2 * np.pi
seg = np.zeros(N)
seg[i0:i0 + length] = (np.sin(phase) * 0.045
                       * env_attack_release(length, 0.35, 0.6)
                       * (0.6 + 0.4 * np.sin(2 * np.pi * 11 * tt)))
add(seg, -0.3)

# --- loop perfeito: crossfade de 2 s entre fim e começo
fade = int(2.0 * SR)
ramp = np.linspace(0, 1, fade)
for ch in (left, right):
    ch[:fade] = ch[:fade] * ramp + ch[-fade:] * (1 - ramp)
    ch[-fade:] = ch[:fade]  # fecha o ciclo sem clique

stereo = np.stack([left, right], axis=1)
peak = np.max(np.abs(stereo))
stereo *= 0.72 / peak
pcm = (stereo * 32767).astype("<i2")

with wave.open("/tmp/menu_theme.wav", "wb") as w:
    w.setnchannels(2)
    w.setsampwidth(2)
    w.setframerate(SR)
    w.writeframes(pcm.tobytes())

subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", "/tmp/menu_theme.wav",
                "-codec:a", "libmp3lame", "-b:a", "72k",
                "res/raw/menu_theme.mp3"], check=True)
print("res/raw/menu_theme.mp3 gerado (36s, loop, sintetizado localmente)")
