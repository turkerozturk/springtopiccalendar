package com.turkerozturk.dtt.mobile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Decoder for the packaged 16-bit PCM WAVs only. Skip metadata including odd-length RIFF chunks. */
final class ClockSample {
    final int channels, frames;
    final double step;
    final float[] pcm;

    private ClockSample(ByteBuffer data, int bytes, int rate, int channels) {
        this.channels = channels;
        step = rate / (double) SoundMixer.RATE;
        frames = bytes / (2 * channels);
        pcm = new float[frames * channels];
        int peak = 0;
        for (int i = 0; i < pcm.length; i++) {
            short s = data.getShort();
            peak = Math.max(peak, Math.abs((int) s));
            pcm[i] = s;
        }
        float scale = 1f / Math.max(peak, 1);
        for (int i = 0; i < pcm.length; i++) pcm[i] *= scale;
    }

    static ClockSample load(InputStream input) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(MobileApi.read(input, 512 * 1024)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.remaining() < 12 || b.getInt() != 0x46464952 || b.getInt(8) != 0x45564157) throw new IOException();
        b.position(12);
        int channels = 0, rate = 0;
        while (b.remaining() >= 8) {
            int type = b.getInt(), bytes = b.getInt(), offset = b.position();
            if (bytes < 0 || bytes > b.remaining()) break;
            if (type == 0x20746d66 && bytes >= 16) {
                if (b.getShort() != 1 || b.getShort(offset + 14) != 16) break;
                channels = b.getShort();
                rate = b.getInt();
            } else if (type == 0x61746164 && (channels == 1 || channels == 2)
                    && rate >= 8000 && rate <= SoundMixer.RATE && bytes >= 4 && bytes % (2 * channels) == 0) {
                return new ClockSample(b, bytes, rate, channels);
            }
            int next = offset + bytes + (bytes & 1);
            if (next > b.limit()) break;
            b.position(next);
        }
        throw new IOException("Invalid clock sample");
    }
}
