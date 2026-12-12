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
    l = L[id_]; ws = l['text'].split(); wt = [len(w) + (6 if re.search(r'[.,:?]$', w) else 0) for w in ws]; return l['vo'] + sum(wt[:i]) / sum(wt) * l['dur']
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
sec = [(0, .9), (L['N0']['start'], .95), (L['H0']['start'] - .3, 1.15), (L['I0']['start'] - .3, .7), (L['M0']['start'] - .3, 1.8), (L['C0']['start'] - .3, .65), (L['E0']['start'] - .3, 1.0), (L['E1']['start'] - .05, 1.5), (T['total'], 1.5)]
sg = np.interp(t, [a for a, _ in sec for _ in (0, 1)][1:] + [T['total']], [b for _, b in sec for _ in (0, 1)][:-1] + [1.5]) if False else np.interp(t, [a for a, _ in sec], [b for _, b in sec])
m = m * g * sg; m *= 0.088 / (np.sqrt((m[:, int(20 * SR):int(70 * SR)] ** 2).mean()) + 1e-9)
tail = np.interp(t, [T['total'] - 1.4, T['total'] - 0.1], [1, 0]); m = m * np.where(t > L['E1']['start'], tail, 1)
# ---- sfx (sparing: two hero hits, soft cues elsewhere)
s = np.zeros((2, N))
from importlib import import_module
def synth_powerdown():
    n = int(1.0 * SR); tt = np.arange(n) / SR; f = 900 * np.exp(-tt * 3.6) + 50; saw = 2 * ((np.cumsum(f) / SR) % 1) - 1
    y = 0.32 * saw * np.exp(-tt * 1.6); y = np.convolve(y, np.ones(24) / 24, 'same'); return np.stack([y, y])
place(s, synth_powerdown(), die - 0.05, 0.9)
for hb in (die + 0.55, die + 1.15, die + 1.7): place(s, sfx('crowd/heartbeat-single.mp3'), hb, 0.55)
r = sfx('riser/riser-cine.mp3'); d = int(2.0 * SR); r = r[:, -d:] * np.linspace(0.2, 1, min(d, r.shape[1])) ** 1.5; place(s, r, intro - r.shape[1] / SR, 0.7)
place(s, sfx('impact/bass-hit-short.mp3'), intro, 1.0)                          # hero hit 1: "This is Batter"
place(s, sfx('light/sparkle.mp3'), L['L2']['vo'] + 1.05, 0.35)
for k in ('H0', 'I0', 'M0', 'C0', 'E0'): place(s, sfx('transition/whoosh-fast.mp3')[:, :int(SR * 0.9)], L[k]['start'] - 0.2, 1.0)  # section changes
for k in ('N1', 'N2', 'N3', 'H1', 'H2', 'H3', 'I2', 'I3'): place(s, sfx('transition/swoosh-quick.mp3')[:, :int(SR * 0.5)], L[k]['start'] - 0.1, 0.7)
for k in ('M1', 'M2', 'M3', 'M4', 'M5'): place(s, sfx('ui/ui-select-click.mp3'), L[k]['start'], 1.0)
rows = [L['C1']['vo'], word_t('C2', 4), word_t('C2', 6), word_t('C3', 2), word_t('C3', 4), word_t('C3', 6), word_t('C4', 2)]
for i, tr in enumerate(rows): place(s, sfx('ui/ui-popup-dry.mp3'), tr, 0.8)
place(s, sfx('ui/ui-success-soft.mp3'), word_t('C3', 6) + 0.1, 0.8)
place(s, sfx('impact/impact-epic-trailer.mp3'), L['E1']['start'] - 0.05, 0.9); place(s, sfx('light/shimmer-sparkle-sweep.mp3'), L['E1']['start'], 0.55)               # hero hit 2: the wordmark
place(s, sfx('light/sparkle.mp3'), L['E1']['start'] + 1.4, 0.3)
# ---- mix: bed ducks about 9 dB under the voice (whole band), voice sits about +10 dB over it
env = np.abs(vo).max(0); k = int(0.12 * SR); env = np.convolve(env, np.ones(k) / k, 'same'); duck = 1 - 0.65 * np.clip(env / 0.03, 0, 1)
duck = np.convolve(duck, np.ones(int(0.15 * SR)) / int(0.15 * SR), 'same')
out = (vo + m * duck + s * 1.1).T
np.save('out/pre.npy', out.astype('float32'))
def wav(path, a):
    with wave.open(path, 'wb') as w: w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes((np.clip(a, -1, 1) * 32767).astype('<i2').tobytes())
wav('out/pre.wav', out / np.abs(out).max() * 0.5)
# normalise to about -14 LUFS, then a real limiter at -1.5 dBFS (not tanh)
m_ = subprocess.run(['ffmpeg', '-hide_banner', '-nostats', '-i', 'out/pre.wav', '-af', 'ebur128', '-f', 'null', '-'], capture_output=True, text=True).stderr
lufs = float(re.findall(r'I:\s+(-?[\d.]+) LUFS', m_)[-1]); gain = 10 ** ((-14.0 - lufs) / 20) * 0.5
subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', 'out/pre.wav', '-af', f'volume={gain / 0.5:.4f},alimiter=limit=0.72:attack=3:release=80:level=disabled', 'out/audio.wav'])
sp = np.abs(vo).max(0) > 0.02; print('speech: voice rms', round(float(np.sqrt((vo[:, sp] ** 2).mean())), 3), ' bed rms', round(float(np.sqrt(((m * duck)[:, sp] ** 2).mean())), 3), ' => voice over bed', round(20 * np.log10(np.sqrt((vo[:, sp] ** 2).mean()) / np.sqrt(((m * duck)[:, sp] ** 2).mean())), 1), 'dB')
print('audio', round(N / SR, 1), 's  pre-limit LUFS', lufs, ' rows', [round(x, 2) for x in rows])
