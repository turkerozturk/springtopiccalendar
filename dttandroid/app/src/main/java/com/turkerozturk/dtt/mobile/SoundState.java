package com.turkerozturk.dtt.mobile;

/** Owned by the main thread. No Activity, server, journal, or wall-clock timestamps. */
final class SoundState {
    enum Key {
        WORK(1,1440,25), SHORT(1,1440,5), LONG(1,1440,20), ROUNDS(1,100,4), AUTO(0,1,1),
        TICKS(0,1,1), TICK_LEVEL(0,100,55), CLOCK(0,15,0), INTERVAL(1,60,1),
        RANDOM(0,1,0), SOUND_RUN(1,600,5), QUIET_RUN(1,600,4), BELL(0,1,1), BELL_LEVEL(0,100,45),
        BASE(20,18000,528), DIFFERENCE(0,2000,5), BEAT_LEVEL(0,100,20),
        COLOR(0,2,0), NOISE_LEVEL(0,100,25), BPM(30,300,80), ACCENT(0,12,0), METRO_LEVEL(0,100,45);

        final int min, max, initial;
        Key(int min, int max, int initial) { this.min = min; this.max = max; this.initial = initial; }
    }
    static final int TIMER = 1, BEATS = 2, NOISE = 4, METRO = 8;
    private int[] values = new int[Key.values().length];
    private int playing;
    private long remaining, deadline, bellUntil;
    int round = 1, revision, bellId;
    Key phase = Key.WORK;

    SoundState() {
        for (Key k : Key.values()) values[k.ordinal()] = k.initial;
        remaining = length();
    }

    int get(Key k) { return values[k.ordinal()]; }
    boolean on(Key k) { return get(k) != 0; }
    boolean plays(int layer) { return (playing & layer) != 0; }
    boolean active(long now) { return playing != 0 || bellUntil > now; }
    private long length() { return get(phase) * 60000L; }
    long left(long now) { return plays(TIMER) ? Math.max(0, deadline - now) : remaining; }

    void set(Key k, int value, long now) {
        if (value < k.min || value > k.max) throw new IllegalArgumentException(k.name());
        if (get(k) == value) return;
        long elapsed = length() - left(now);
        values = values.clone(); // Old arrays are retained only by the audio callback.
        values[k.ordinal()] = value;
        if (k == phase) {
            remaining = Math.max(1000L, length() - elapsed);
            if (plays(TIMER)) deadline = now + remaining;
        }
        round = Math.min(round, get(Key.ROUNDS));
        revision++;
    }

    void toggle(int layer, long now) {
        if (layer == TIMER) {
            if (plays(TIMER)) remaining = left(now);
            else deadline = now + remaining;
            bellUntil = 0;
        }
        playing ^= layer;
        revision++;
    }

    void stopAll(long now) {
        if (plays(TIMER)) remaining = left(now);
        playing = 0;
        bellUntil = 0;
        revision++;
    }

    void reset() {
        playing &= ~TIMER;
        remaining = length();
        bellUntil = 0;
        revision++;
    }

    private void advance() {
        if (phase == Key.WORK) phase = round >= get(Key.ROUNDS) ? Key.LONG : Key.SHORT;
        else {
            round = phase == Key.LONG ? 1 : Math.min(round + 1, get(Key.ROUNDS));
            phase = Key.WORK;
        }
        remaining = length();
    }

    void next(long now) {
        advance();
        deadline = now + remaining;
        bellUntil = 0;
        revision++;
    }

    void update(long now) {
        if (!plays(TIMER) || now < deadline) return;
        // Carry elapsed time across delayed callbacks. Only the latest boundary gets a chime.
        do {
            advance();
            deadline += remaining;
            if (!on(Key.AUTO)) playing &= ~TIMER;
        } while (plays(TIMER) && now >= deadline);
        if (on(Key.BELL) && get(Key.BELL_LEVEL) > 0) {
            bellId++;
            bellUntil = now + 1100L;
        }
        revision++;
    }

    Mix snapshot(long now) { return new Mix(values, playing, bellUntil > now ? bellId : 0); }

    static final class Mix {
        private final int[] values;
        final int playing, bell;
        Mix(int[] values, int playing, int bell) {
            this.values = values;
            this.playing = playing;
            this.bell = bell;
        }
        int get(Key k) { return values[k.ordinal()]; }
        boolean plays(int layer) { return (playing & layer) != 0; }
        boolean ticks() { return plays(TIMER) && get(Key.TICKS) != 0 && get(Key.TICK_LEVEL) > 0; }
        boolean audible() {
            return ticks() || bell != 0 || (plays(BEATS) && get(Key.BEAT_LEVEL) > 0)
                    || (plays(NOISE) && get(Key.NOISE_LEVEL) > 0) || (plays(METRO) && get(Key.METRO_LEVEL) > 0);
        }
    }
}
