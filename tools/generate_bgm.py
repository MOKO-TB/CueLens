"""生成 3 首原创无版权、精确 BPM 节拍的轻量化 PCM WAV 背景音乐。"""

import math
import os
import struct
import wave


SAMPLE_RATE = 22050
DURATION_SEC = 24.0


def _soft_envelope(t_in_note: float, note_dur: float, attack: float = 0.02, release: float = 0.12) -> float:
    if t_in_note < 0.0 or t_in_note >= note_dur:
        return 0.0
    if t_in_note < attack:
        return t_in_note / max(attack, 1e-4)
    remain = note_dur - t_in_note
    if remain < release:
        return max(0.0, remain / max(release, 1e-4))
    return 1.0


def _warm_tone(freq: float, t: float) -> float:
    return (
        0.65 * math.sin(2.0 * math.pi * freq * t)
        + 0.25 * math.sin(2.0 * math.pi * freq * 2.0 * t)
        + 0.10 * math.sin(2.0 * math.pi * freq * 3.0 * t)
    )


def _kick_drum(t_since_beat: float) -> float:
    if t_since_beat < 0.0 or t_since_beat > 0.18:
        return 0.0
    pitch = 120.0 * math.exp(-t_since_beat * 26.0) + 48.0
    amp = math.exp(-t_since_beat * 18.0)
    return 0.38 * amp * math.sin(2.0 * math.pi * pitch * t_since_beat)


def _hihat_tick(t_since_half: float, sample_idx: int) -> float:
    if t_since_half < 0.0 or t_since_half > 0.045:
        return 0.0
    # 确定性高频伪随机质感，避免依赖 random 全局状态
    pseudo = math.sin(sample_idx * 12.9898) * 43758.5453
    noise = (pseudo - math.floor(pseudo)) * 2.0 - 1.0
    amp = math.exp(-t_since_half * 65.0)
    return 0.09 * amp * noise


def generate_track(
    out_path: str,
    bpm: float,
    chords: list[list[float]],
    bass_notes: list[float],
    arp_brightness: float,
) -> None:
    total_samples = int(SAMPLE_RATE * DURATION_SEC)
    beat_sec = 60.0 / bpm
    bar_sec = beat_sec * 4.0

    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with wave.open(out_path, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SAMPLE_RATE)

        frames = bytearray()
        for i in range(total_samples):
            t = i / SAMPLE_RATE
            bar_idx = int(t / bar_sec) % len(chords)
            t_in_bar = t % bar_sec
            beat_idx = int(t / beat_sec)
            t_in_beat = t % beat_sec
            t_in_half = t % (beat_sec * 0.5)

            # 1) 柔和电钢和弦铺底
            chord = chords[bar_idx]
            pad_env = _soft_envelope(t_in_bar, bar_sec, attack=0.06, release=0.25)
            pad_val = sum(_warm_tone(f, t) for f in chord) / len(chord)
            pad_val *= 0.30 * pad_env

            # 2) 温暖低音
            bass_freq = bass_notes[bar_idx]
            bass_env = _soft_envelope(t_in_beat, beat_sec, attack=0.01, release=0.18)
            bass_val = 0.24 * bass_env * math.sin(2.0 * math.pi * bass_freq * t)

            # 3) 轻盈琶音点缀（跟随半拍）
            arp_idx = (beat_idx * 2 + (1 if t_in_half < beat_sec * 0.25 else 0)) % len(chord)
            arp_freq = chord[arp_idx] * 2.0
            arp_env = _soft_envelope(t_in_half, beat_sec * 0.5, attack=0.008, release=0.14)
            arp_val = arp_brightness * arp_env * math.sin(2.0 * math.pi * arp_freq * t)

            # 4) 精准节拍轻鼓点（第1/3拍底鼓 + 半拍轻沙锤）
            kick = _kick_drum(t_in_beat) if (beat_idx % 2 == 0) else 0.0
            hat = _hihat_tick(t_in_half, i)

            # 首尾 0.3s 淡入淡出确保循环接缝平滑
            fade = 1.0
            if t < 0.25:
                fade = t / 0.25
            elif DURATION_SEC - t < 0.30:
                fade = max(0.0, (DURATION_SEC - t) / 0.30)

            mix = (pad_val + bass_val + arp_val + kick + hat) * fade
            mix = max(-0.92, min(0.92, mix))
            frames.extend(struct.pack("<h", int(mix * 32767.0)))

        wf.writeframes(bytes(frames))


def main() -> None:
    raw_dir = os.path.join("d:\\bisai", "android", "app", "src", "main", "res", "raw")

    # 1) 探店 Lo-Fi (100 BPM -> 4拍=2400ms)
    generate_track(
        out_path=os.path.join(raw_dir, "bgm_cafe_lofi.wav"),
        bpm=100.0,
        chords=[
            [261.63, 329.63, 392.00, 493.88],  # Cmaj7
            [220.00, 261.63, 329.63, 392.00],  # Am7
            [174.61, 220.00, 261.63, 329.63],  # Fmaj7
            [196.00, 246.94, 293.66, 349.23],  # G7
        ],
        bass_notes=[130.81, 110.00, 87.31, 98.00],
        arp_brightness=0.14,
    )

    # 2) 城市 Chill (80 BPM -> 4拍=3000ms)
    generate_track(
        out_path=os.path.join(raw_dir, "bgm_city_chill.wav"),
        bpm=80.0,
        chords=[
            [293.66, 349.23, 440.00, 523.25],  # Dm7
            [196.00, 246.94, 293.66, 349.23],  # G7
            [261.63, 329.63, 392.00, 493.88],  # Cmaj7
            [220.00, 261.63, 329.63, 440.00],  # Am(add9)
        ],
        bass_notes=[146.83, 98.00, 130.81, 110.00],
        arp_brightness=0.10,
    )

    # 3) 校园 Upbeat (120 BPM -> 4拍=2000ms)
    generate_track(
        out_path=os.path.join(raw_dir, "bgm_campus_upbeat.wav"),
        bpm=120.0,
        chords=[
            [261.63, 329.63, 392.00],          # C
            [196.00, 246.94, 293.66],          # G
            [220.00, 261.63, 329.63],          # Am
            [174.61, 220.00, 261.63],          # F
        ],
        bass_notes=[130.81, 98.00, 110.00, 87.31],
        arp_brightness=0.20,
    )

    for fname in ("bgm_cafe_lofi.wav", "bgm_city_chill.wav", "bgm_campus_upbeat.wav"):
        full = os.path.join(raw_dir, fname)
        print(f"Generated {full} ({os.path.getsize(full)} bytes)")


if __name__ == "__main__":
    main()
