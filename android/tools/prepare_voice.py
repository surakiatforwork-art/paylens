from pathlib import Path
import av
import numpy as np

root = Path(__file__).resolve().parents[1] / "app/src/main"
out = root / "assets/voice"
out.mkdir(parents=True, exist_ok=True)
for p in sorted((root / "res/raw").glob("th_*.mp3")):
    with av.open(str(p)) as c:
        assert c.streams.audio[0].rate == 24000 and c.streams.audio[0].channels == 1
        samples = np.concatenate([f.to_ndarray().flatten() for f in c.decode(audio=0)])
    # Find active speech in 5 ms frames. Keep consonant attacks and quiet final stops.
    block = 120
    rms = np.sqrt(np.mean(samples[:len(samples)//block*block].reshape(-1, block)**2, axis=1))
    active = np.flatnonzero(rms > rms.max() * .013)
    start = max(0, (active[0] - 5) * block)
    end = min(len(samples), (active[-1] + 9) * block)
    clip = samples[start:end].copy()
    fade = np.linspace(0, 1, 120)
    clip[:120] *= fade
    clip[-120:] *= fade[::-1]
    (np.clip(clip, -1, 1) * 32767).astype("<i2").tofile(out / (p.stem + ".pcm"))
    print(p.stem, len(clip)//24)
