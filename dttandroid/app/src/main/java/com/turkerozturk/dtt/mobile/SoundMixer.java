package com.turkerozturk.dtt.mobile;

import java.util.Random;
import static com.turkerozturk.dtt.mobile.SoundState.*;
import static com.turkerozturk.dtt.mobile.SoundState.Key.*;

/** All layers share one frame clock. No allocations, platform calls or locks in the sample loop. */
final class SoundMixer {
    static final int RATE = 44100;
    private static final float[] SINE = new float[4097];
    static {
        for (int i = 0; i < SINE.length; i++) SINE[i] = (float) Math.sin(i * Math.PI / 2048);
    }

    private static float tone(double phase) {
        int index = (int) phase;
        float f = (float) (phase - index);
        return SINE[index] + f * (SINE[index + 1] - SINE[index]);
    }

    private static float limit(float v) { return Math.max(-1f, Math.min(1f, v)); }
    private final Random random;
    private final Noise noise;
    private final Gate gate = new Gate();
    private int tickFrame, interval, click, count, bell, bellFrame = RATE;
    private boolean ticking, pulsing, accent;
    private double left, right, position;
    private long pulse;
    private float beatLevel, noiseLevel, metroLevel, clockLevel;
    private ClockSample previous;

    SoundMixer(long seed) {
        random = new Random(seed);
        noise = new Noise(seed + 1);
    }

    /** Runs are measured in tick opportunities, not audio callbacks. Always start audible. */
    static final class Gate {
        private int remaining;
        private boolean audible;
        void reset() { remaining = 0; audible = false; }
        boolean next(Random random, boolean enabled, int sound, int quiet) {
            if (!enabled) { reset(); return true; }
            if (remaining == 0) {
                audible = !audible;
                remaining = 1 + random.nextInt(audible ? sound : quiet);
            }
            remaining--;
            return audible;
        }
    }

    static final class Noise {
        private final Random source;
        private final float[] rows = new float[14];
        private int step;
        private float sum, brown;
        Noise(long seed) { source = new Random(seed); }
        private float white() { return source.nextFloat() * 2 - 1; }

        float sample(int color) {
            if (color == 0) return white() * .44f;
            if (color == 1) {
                // Voss-McCartney: update one octave per sample, plus white to fill the top octave.
                int i = Integer.numberOfTrailingZeros(++step);
                if (i < rows.length) {
                    sum -= rows[i];
                    rows[i] = white();
                    sum += rows[i];
                }
                return limit((sum + white()) * .11f);
            }
            // A leaky integrator avoids unbounded drift and saturation of a plain random walk.
            brown = .997f * brown + .033f * white();
            return limit(brown);
        }
    }

    void render(short[] output, Mix mix, ClockSample wave, float gain) {
        boolean timer = mix.ticks() && wave != null;
        if (timer && (!ticking || previous != wave || interval != mix.get(INTERVAL))) {
            interval = mix.get(INTERVAL);
            tickFrame = 0;
            position = 0;
            gate.reset();
        }
        previous = wave;
        ticking = timer;
        if (mix.plays(METRO) && !pulsing) {
            pulse = RATE * 60L;
            count = 0;
        }
        pulsing = mix.plays(METRO);
        if (mix.bell != 0 && mix.bell != bell) {
            bell = mix.bell;
            bellFrame = 0;
        }
        if (mix.bell == 0) bellFrame = RATE;
        double dl = mix.get(BASE) * 4096.0 / RATE;
        double dr = (mix.get(BASE) + mix.get(DIFFERENCE)) * 4096.0 / RATE;
        int bpm = mix.get(BPM), meter = mix.get(ACCENT), color = mix.get(COLOR);
        float targetB = mix.plays(BEATS) ? gain * mix.get(BEAT_LEVEL) * .003f : 0;
        float targetN = mix.plays(NOISE) ? gain * mix.get(NOISE_LEVEL) * .003f : 0;
        float targetM = pulsing ? gain * mix.get(METRO_LEVEL) * .003f : 0;
        float end = gain * mix.get(BELL_LEVEL) * .0028f;
        for (int i = 0; i < output.length; i += 2) {
            beatLevel += .008f * (targetB - beatLevel);
            noiseLevel += .008f * (targetN - noiseLevel);
            metroLevel += .008f * (targetM - metroLevel);
            float center = noiseLevel > .00001f ? noise.sample(color) * noiseLevel : 0;
            if (pulsing) {
                if (pulse >= RATE * 60L) {
                    pulse -= RATE * 60L;
                    accent = meter > 0 && count % meter == 0;
                    count++;
                    click = 0;
                }
                pulse += bpm;
                if (click < 1400) {
                    float decay = 1 - click / 1400f;
                    center += metroLevel * decay * decay * (accent ? 1 : .74f)
                            * tone((click * (accent ? 158.0 : 100.0)) % 4096);
                    click++;
                }
            }
            if (bellFrame < RATE) {
                float decay = 1 - bellFrame / (float) RATE;
                center += end * decay * decay * tone((bellFrame++ * 82.0) % 4096);
            }
            float l = center, r = center;
            if (timer) {
                if (tickFrame == 0) {
                    boolean play = gate.next(random, mix.get(RANDOM) == 1, mix.get(SOUND_RUN), mix.get(QUIET_RUN));
                    clockLevel = play ? 1 : 0;
                }
                if (tickFrame < RATE) {
                    int frame = (int) position;
                    int p = frame * wave.channels;
                    int next = frame + 1 == wave.frames ? 0 : p + wave.channels;
                    float part = (float) (position - frame);
                    float envelope = Math.min(1, Math.min(tickFrame + 1, RATE - tickFrame) / 80f);
                    float scale = clockLevel * gain * mix.get(TICK_LEVEL) * .0032f * envelope;
                    float a = wave.pcm[p] + part * (wave.pcm[next] - wave.pcm[p]);
                    l += a * scale;
                    r += (wave.channels == 1 ? a : wave.pcm[p + 1] + part * (wave.pcm[next + 1] - wave.pcm[p + 1])) * scale;
                    position += wave.step;
                    if (position >= wave.frames) position -= wave.frames;
                }
                if (++tickFrame == RATE * interval) tickFrame = 0;
            }
            if (beatLevel > .00001f) {
                l += beatLevel * tone(left);
                r += beatLevel * tone(right);
                left += dl;
                right += dr;
                if (left >= 4096) left -= 4096;
                if (right >= 4096) right -= 4096;
            }
            output[i] = (short) (32767 * limit(l));
            output[i + 1] = (short) (32767 * limit(r));
        }
    }
}
