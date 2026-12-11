#!/usr/bin/env python3
"""Mix from public/timeline.json: narration clips, beat-locked music, bundled sfx. Same file drives the picture, so sound and picture share one clock."""
import json, subprocess, sys, wave, numpy as np, os, re
SR = 44100; SK = os.path.expanduser('~/.claude/skills/ai-product-video/assets/audio/sfx/'); T = json.load(open('public/timeline.json')); N = int(T['total'] * SR)
L = {l['id']: l for l in T['lines']}
def decode(p, ss=None):
    c = ['ffmpeg', '-v', 'error', '-i', p, '-f', 'f32le', '-ac', '2', '-ar', str(SR), '-']
    return np.frombuffer(subprocess.run(c, capture_output=True).stdout, '<f4').reshape(-1, 2).T.copy()
def place(b, x, t, g=1.0):
    i = int(t * SR)
    if i < 0 or i >= b.shape[1]: return
    m = min(x.shape[1], b.shape[1] - i); b[:, i:i + m] += x[:, :m] * g
def word_t(id_, i):  # same char-proportional rule as src/time.ts
    l = L[id_]; ws = l['text'].split(); wt = [len(w) + (3 if re.search(r'[.,:?]$', w) else 0) for w in ws]; return l['vo'] + sum(wt[:i]) / sum(wt) * l['dur']
cache = {}
def sfx(p, peak=0.5):
    if p not in cache: x = decode(SK + p); cache[p] = x * (peak / (np.abs(x).max() + 1e-9))
    return cache[p]
# ---- voice
vo = np.zeros((2, N))
for l in T['lines']: place(vo, decode(f"public/vo/{l['id']}.wav"), l['vo'])
vo *= 0.13 / np.sqrt((vo ** 2).mean() + 1e-12) * np.sqrt(0.3)
# ---- music: 123 -> 120 BPM so every beat sits on a half-second; the cuts sit on that grid
subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', '/root/free-av/music/tech-house-123.mp3', '-af', f'atempo={120 / 123.0:.5f},atrim=start=0.07,asetpts=N/SR/TB', '-ar', str(SR), 'out/music.wav'])
m = decode('out/music.wav')[:, :N]; m = np.pad(m, ((0, 0), (0, N - m.shape[1])))
die = 4.5; intro = L['L2']['start']; t = np.arange(N) / SR
g = np.interp(t, [0, die - 0.8, die - 0.05, die, intro - 0.9, intro - 0.05, intro + 0.05, T['total'] - 3.5, T['total'] - 0.3], [0.4, 0.4, 0.4, 0, 0, 0.5, 1, 1, 0])
m = m * g; m *= 0.10 / (np.sqrt((m[:, int(20 * SR):int(70 * SR)] ** 2).mean()) + 1e-9)
# ---- sfx (sparing: two hero hits, soft cues elsewhere)
s = np.zeros((2, N))
from importlib import import_module
def synth_powerdown():
    n = int(1.0 * SR); tt = np.arange(n) / SR; f = 900 * np.exp(-tt * 3.6) + 50; saw = 2 * ((np.cumsum(f) / SR) % 1) - 1
    y = 0.32 * saw * np.exp(-tt * 1.6); y = np.convolve(y, np.ones(24) / 24, 'same'); return np.stack([y, y])
place(s, synth_powerdown(), die - 0.05, 0.9)
r = sfx('riser/riser-cine.mp3'); d = int(1.5 * SR); r = r[:, -d:] * np.linspace(0.2, 1, min(d, r.shape[1])) ** 1.5; place(s, r, intro - r.shape[1] / SR, 0.7)
place(s, sfx('impact/bass-hit-short.mp3'), intro, 0.95)                          # hero hit 1: "This is Batter"
place(s, sfx('light/sparkle.mp3'), L['L2']['vo'] + 1.05, 0.35)
for k in ('H0', 'I0', 'M0', 'C0', 'E0'): place(s, sfx('transition/whoosh-fast.mp3')[:, :int(SR * 0.9)], L[k]['start'] - 0.12, 0.5)  # section changes
for k in ('N1', 'N2', 'N3', 'H1', 'H2', 'H3', 'I2', 'I3'): place(s, sfx('transition/swoosh-quick.mp3')[:, :int(SR * 0.5)], L[k]['start'] - 0.05, 0.28)
for k in ('M1', 'M2', 'M3', 'M4', 'M5'): place(s, sfx('ui/ui-select-click.mp3'), L[k]['start'], 0.5)
rows = [L['C1']['vo'], word_t('C2', 4), word_t('C2', 6), word_t('C3', 2), word_t('C3', 4), word_t('C3', 6), word_t('C4', 2)]
for i, tr in enumerate(rows): place(s, sfx('ui/ui-popup-dry.mp3'), tr, 0.4)
place(s, sfx('ui/ui-success-soft.mp3'), word_t('C3', 6) + 0.1, 0.45)
place(s, sfx('impact/impact-cine-big.mp3'), L['E1']['start'], 0.85)               # hero hit 2: the wordmark
place(s, sfx('light/sparkle.mp3'), L['E1']['start'] + 1.2, 0.3)
# ---- mix: music ducks under the voice
env = np.abs(vo).max(0); k = int(0.25 * SR); env = np.convolve(env, np.ones(k) / k, 'same'); duck = 1 - 0.62 * np.clip(env / 0.05, 0, 1)
out = vo + m * duck + s * 0.8; out = np.tanh(out * 1.6) / np.tanh(1.6); out = (out / np.abs(out).max() * 0.89).T
with wave.open('out/audio.wav', 'wb') as w: w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes((np.clip(out, -1, 1) * 32767).astype('<i2').tobytes())
print('audio', round(N / SR, 1), 's  peak', round(float(np.abs(out).max()), 2), ' rows', [round(x, 2) for x in rows])
