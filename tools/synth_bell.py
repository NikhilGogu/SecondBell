#!/usr/bin/env python3
"""Synthesises the exchange bell heard when the paused stand reopens.

Two quick strikes of a small brass bell, written as mono 16-bit PCM at 48 kHz, the format the
PICO spatial audio engine plays from an ObjectAudioComponent. The output is deterministic, so the
asset can be rebuilt byte for byte. Run from the project root:

    python3 tools/synth_bell.py
"""
import math
import wave
from array import array
from pathlib import Path

RATE_HZ = 48_000
DURATION_S = 1.6
PRIME_HZ = 659.25  # E5
STRIKES = ((0.0, 1.0), (0.30, 0.85))  # (start in seconds, loudness)
ATTACK_S = 0.002
FADE_OUT_S = 0.08
PEAK = 0.7  # about -3 dBFS, leaving headroom for the spatializer

# (frequency ratio to the prime, amplitude, decay time constant in seconds). Bells have
# inharmonic partials; the hum and prime ring longest and the upper partials give the strike.
PARTIALS = (
    (0.50, 0.35, 1.60),
    (1.00, 1.00, 1.10),
    (1.003, 0.40, 1.10),  # slightly detuned twin of the prime, for the slow beat of real metal
    (1.19, 0.50, 0.80),
    (1.50, 0.35, 0.60),
    (2.00, 0.60, 0.50),
    (2.51, 0.25, 0.30),
    (3.00, 0.20, 0.22),
    (4.07, 0.12, 0.14),
)

OUTPUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/audio/exchange_bell.wav"


def strike(t: float) -> float:
    """One strike, t seconds after the clapper hits."""
    attack = min(t / ATTACK_S, 1.0)
    return attack * sum(
        amplitude * math.exp(-t / decay) * math.sin(2 * math.pi * PRIME_HZ * ratio * t)
        for ratio, amplitude, decay in PARTIALS
    )


def bell() -> list[float]:
    samples = []
    count = int(DURATION_S * RATE_HZ)
    for n in range(count):
        t = n / RATE_HZ
        value = sum(loudness * strike(t - start) for start, loudness in STRIKES if t >= start)
        fade = min((DURATION_S - t) / FADE_OUT_S, 1.0)
        samples.append(value * fade)
    return samples


def write_wav(samples: list[float], path: Path) -> None:
    scale = PEAK / max(abs(s) for s in samples)
    pcm = array("h", (round(s * scale * 32767) for s in samples))
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(RATE_HZ)
        out.writeframes(pcm.tobytes())


if __name__ == "__main__":
    write_wav(bell(), OUTPUT)
    print(f"Wrote {OUTPUT}")
