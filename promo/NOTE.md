# Batter promo, v4 (Remotion)

**Idea.** The film argues one thing: your battery number tells you nothing, Batter tells you why. It opens on a number that lies (40%) and a phone that dies, then proves the claim with the app's own screens, voiced line by line.

**How it is built.** `tools/timeline.py` turns each narration line (Kokoro, local) into a clip and a start time snapped to a 0.5 s grid. `public/timeline.json` is the only clock: `src/` reads it for every cut and caption word, and `tools/audio.py` reads it for the voice, the music (tech-house-123 slowed to 120 BPM so beats sit on the grid) and the sound effects. Voice-led, so cuts sit on the beat grid, not on music hits.

**What is real.** Every app screen is the real `MainActivity` rendered on the JVM (Robolectric, `ShotTest`) with a seeded month of demo data, then cropped into windows. The hook battery, the comparison table and the wordmark are drawn in code.
**What is not.** Not a phone recording. No notification, widget or home-screen footage. Competitor cells (Built-in / AccuBattery / Battery Guru) come from public descriptions and are not tested. The comparison states Batter cannot cap charging or stop apps.

**Measured (look.py on the final render).** G0 pass (duration, audio present). G2 pass (no run of more than 3 flat frames). G3 pass (ends mid-motion, final shot 4% of film). Loudness about -14.8 LUFS, true peak about -1 dBFS. G1 and G4 judged by eye on `out/look/sheet.jpg`. G5 (`lint.mjs`) is for the HTML runtime and was not run on this Remotion project.
**Known weak spots.** Mean frame-to-frame change is far below the human band (the film is calm: slow camera drifts on held screens). The comparison table is idle for about 3.6 s while the last sentence plays. Nobody has watched or listened to it.

**Skills used.** motionmaxxing (judgment rules, gates), saas-product-demo-video (voice-led film, self-check stills), remotion-motion-graphics (theme, springs, grade, grain, vignette), ai-product-video (bundled sound effects), business-motion-film (truth rules: no invented claims; its independent critic loop was not run), free-av-kit (voice, music).
