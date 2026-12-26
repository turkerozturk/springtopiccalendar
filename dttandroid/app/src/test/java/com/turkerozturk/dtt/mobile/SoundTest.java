package com.turkerozturk.dtt.mobile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import org.junit.Test;
import static com.turkerozturk.dtt.mobile.SoundState.*;
import static com.turkerozturk.dtt.mobile.SoundState.Key.*;
import static org.junit.Assert.*;

public class SoundTest {
    private static final int RATE = SoundMixer.RATE;
    private final SoundState s = new SoundState();

    @Test public void phasesDoNotLoseTheFirstSecondOrDriftWhenCallbacksAreLate() {
        s.set(ROUNDS, 2, 0);
        s.toggle(TIMER, 0);
        assertEquals(25 * 60000, s.left(0));
        s.toggle(TIMER, 1000);
        s.toggle(TIMER, 51000);
        s.update(50000 + 55 * 60000 + 450);
        assertEquals(LONG,s.phase);
        assertEquals(2,s.round);
        assertEquals(20 * 60000 - 450,s.left(50000 + 55 * 60000 + 450));
        s.update(50000 + 75 * 60000);
        assertEquals(WORK,s.phase);
        assertEquals(1,s.round);
        s.set(AUTO,0,50000 + 75 * 60000);
        s.update(50000 + 100 * 60000);
        assertFalse(s.plays(TIMER));
        assertEquals(SHORT,s.phase);
        assertTrue(s.active(50000 + 100 * 60000));
        assertFalse(s.active(52000 + 100 * 60000));
    }

    @Test public void randomGateAlternatesAudibleAndQuietWithinIndependentBounds() {
        var gate = new SoundMixer.Gate();
        Random random = new Random(42);
        boolean previous = true;
        int length = 0, transitions = 0;
        for (int i = 0; i < 2000; i++) {
            boolean current = gate.next(random,true,5,3);
            if (current != previous) {
                assertTrue(length >= 1 && length <= (previous ? 5 : 3));
                previous = current;
                length = 0;
                transitions++;
            }
            length++;
        }
        assertTrue(transitions > 100);
        for (int i = 0; i < 100; i++) assertTrue(gate.next(random,false,1,1));
    }

    @Test public void allBundledClocksDecodeAndAllLayersCanStopSeparately() throws Exception {
        var mixer = new SoundMixer(12);
        for (int layer : new int[]{TIMER,BEATS,NOISE,METRO}) s.toggle(layer,0);
        for (int i = 0; i <= CLOCK.max; i++) {
            try (InputStream file = Files.newInputStream(Path.of("src/main/assets/ticks/" + i + ".wav"))) {
                var wav = ClockSample.load(file);
                assertTrue(wav.frames >= 16000);
                short[] pcm = new short[2 * RATE * 3];
                mixer.render(pcm,s.snapshot(0),wav,1);
                long energy = 0;
                for (short sample : pcm) energy += Math.abs(sample);
                assertTrue(energy > pcm.length * 300L);
            }
        }
        s.reset();
        assertTrue(s.plays(METRO) && s.plays(NOISE) && s.plays(BEATS));
        s.stopAll(500);
        assertFalse(s.snapshot(500).audible());
        assertFalse(s.active(500));
        assertThrows(IOException.class, () -> ClockSample.load(new ByteArrayInputStream(new byte[0])));
    }

    @Test public void binauralOutputUsesTheSpecifiedTwoFrequencies() {
        s.toggle(BEATS,0);
        short[] pcm = new short[RATE*2];
        new SoundMixer(1).render(pcm,s.snapshot(0),null,1);
        for (int c = 0; c < 2; c++) {
            int n = 0;
            for (int i=2+c;i<pcm.length;i+=2) if (pcm[i-2] <= 0 && pcm[i] > 0) n++;
            assertEquals(c == 0 ? 528 : 533,n);
        }
    }

    @Test public void noiseColorsHaveSuccessivelyLessHighFrequencyEnergyAndNoRunaway() {
        double previous = 3;
        for (int color = 0; color <= 2; color++) {
            var noise = new SoundMixer.Noise(8);
            double last = 0, power = 0, change = 0, sum = 0;
            for (int i = 0; i < 200000; i++) {
                double v = noise.sample(color);
                assertTrue(Math.abs(v) <= 1);
                sum += v;
                power += v * v;
                change += (v-last)*(v-last);
                last = v;
            }
            assertTrue(power > 1000);
            assertTrue(Math.abs(sum/200000) < .08);
            assertTrue(change / power < previous);
            previous = change / power;
        }
    }

    @Test public void metronomeUsesSampleTimeAtFractionalFramePeriods() {
        s.set(BPM,137,0);
        s.toggle(METRO,0);
        short[] pcm = new short[RATE * 2 * 30];
        new SoundMixer(2).render(pcm,s.snapshot(0),null,1);
        int hits = 0, last = -5000;
        for (int i = 0; i < pcm.length; i += 2) if (Math.abs(pcm[i]) > 5 && i/2-last > 2000) {
            last = i/2;
            assertEquals(hits * 60.0 * RATE / 137, last, 4);
            hits++;
        }
        assertEquals(69,hits);
    }
}
