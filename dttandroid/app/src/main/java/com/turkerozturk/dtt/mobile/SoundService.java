package com.turkerozturk.dtt.mobile;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.*;

import static com.turkerozturk.dtt.mobile.SoundState.*;

/** The process holds only the playback model. The service owns all OS resources and no Activity. */
public final class SoundService extends Service {
    private static final int NOTICE = 4928;
    private static final String CHANNEL = "dtt.focus", STOP = "dtt.focus.STOP", PREFS = "sound.options";
    private static SoundState current;

    // Only one sink can own an AudioTrack, even during rapid stop/start. Idle worker expires.
    private static final Executor OUTPUT = new ThreadPoolExecutor(0, 1, 2, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), r -> new Thread(r, "DTT audio"));
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SoundState model;
    private Context strings;
    private AudioManager audio;
    private AudioFocusRequest request;
    private PowerManager.WakeLock wake;
    private long renew;
    private boolean listening, hasFocus, started;
    private volatile boolean quit, suspended;
    private volatile float gain = 1;
    private volatile Mix mix;
    private int rendered = -1;
    private String lastLabel;
    private long lastDeadline;

    static SoundState state(Context context) {
        if (current == null) {
            current = new SoundState();
            var prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE);
            for (Key k : Key.values()) {
                int n = prefs.getInt(k.name(), k.initial);
                if (n >= k.min && n <= k.max) current.set(k, n, 0);
            }
        }
        return current;
    }

    static void set(Context c, Key k, int n) {
        state(c).set(k, n, SystemClock.elapsedRealtime());
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(k.name(), n).apply();
    }

    static void toggle(Context c, int layer) {
        SoundState s = state(c);
        long now = SystemClock.elapsedRealtime();
        s.update(now);
        s.toggle(layer, now);
        if (s.plays(layer)) {
            try { c.startForegroundService(new Intent(c, SoundService.class)); }
            catch (RuntimeException denied) {
                s.toggle(layer, now);
                Toast.makeText(c, R.string.sound_error, Toast.LENGTH_LONG).show();
            }
        }
    }

    static String phase(Context c, SoundState s) {
        int title = s.phase == Key.WORK ? R.string.sound_work
                : s.phase == Key.SHORT ? R.string.sound_short : R.string.sound_long;
        return c.getString(title) + "  " + s.round + "/" + s.get(Key.ROUNDS);
    }

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { stopPlayback(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        strings = AppLanguage.wrap(this);
        model = state(this);
        audio = getSystemService(AudioManager.class);
        var channel = new NotificationChannel(CHANNEL, strings.getString(R.string.sound_tools), NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null, null);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes()).setOnAudioFocusChangeListener(this::focus, handler).build();
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DTT:Pomodoro");
        wake.setReferenceCounted(false);
    }

    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    private void focus(int change) {
        if (!hasFocus || quit) return;
        if (change == AudioManager.AUDIOFOCUS_LOSS) { stopPlayback(); return; }
        suspended = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
        gain = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? .18f : 1;
    }

    private void notifyPlayback(long now, boolean starting) {
        StringBuilder text = new StringBuilder();
        if (model.plays(TIMER)) text.append(phase(strings, model));
        for (int layer : new int[]{BEATS, NOISE, METRO}) if (model.plays(layer)) {
            if (text.length() > 0) text.append(" · ");
            text.append(strings.getString(layer == BEATS ? R.string.sound_beats
                    : layer == NOISE ? R.string.sound_noise : R.string.sound_metro));
        }
        long deadline = model.plays(TIMER) ? now + model.left(now) : 0;
        // Dragging a volume slider changes the mix but need not republish the notification.
        if (!starting && lastDeadline == deadline && lastLabel != null && lastLabel.contentEquals(text)) return;
        lastDeadline = deadline;
        lastLabel = text.toString();
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, SoundActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, SoundService.class).setAction(STOP), flags);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_topic)
                .setContentTitle(strings.getString(R.string.sound_tools)).setContentText(lastLabel)
                .setCategory(Notification.CATEGORY_TRANSPORT).setContentIntent(open).setOngoing(true)
                .setOnlyAlertOnce(true).setShowWhen(false)
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,
                        android.R.drawable.ic_media_pause), strings.getString(R.string.sound_stop_all), stop).build());
        if (model.plays(TIMER)) builder.setWhen(System.currentTimeMillis() + model.left(now)).setShowWhen(true)
                .setUsesChronometer(true).setChronometerCountDown(true);
        startForeground(NOTICE, builder.build());
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && STOP.equals(intent.getAction())) { stopPlayback(); return START_NOT_STICKY; }
        try {
            notifyPlayback(SystemClock.elapsedRealtime(), true);
            if (!listening) {
                var filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, filter, Context.RECEIVER_NOT_EXPORTED);
                else registerReceiver(noisy, filter);
                listening = true;
            }
            handler.removeCallbacks(pulse);
            pulse.run();
        } catch (RuntimeException problem) { failed(); }
        return START_NOT_STICKY;
    }

    private void releaseFocus() {
        if (hasFocus) {
            hasFocus = false;
            audio.abandonAudioFocusRequest(request);
        }
        gain = 1;
        suspended = false;
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (quit) return;
            try { refreshPlayback(SystemClock.elapsedRealtime()); }
            catch (RuntimeException problem) { failed(); }
        }

        private void refreshPlayback(long now) {
            model.update(now);
            if (!model.active(now)) { stopSelf(); return; }
            if (model.plays(TIMER)) {
                // Also keep a muted timer on schedule without streaming silent PCM.
                if (!wake.isHeld() || now >= renew) {
                    wake.acquire(600000);
                    renew = now + 480000;
                }
            } else if (wake.isHeld()) wake.release();
            if (rendered != model.revision || (mix != null && mix.bell != 0 && model.snapshot(now).bell == 0)) {
                Mix next = model.snapshot(now);
                if (next.audible() && !hasFocus) {
                    hasFocus = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
                    if (!hasFocus) { failed(); return; }
                }
                mix = next;
                if (next.audible() && !started) {
                    started = true;
                    OUTPUT.execute(SoundService.this::play);
                }
                if (!next.audible()) releaseFocus();
                notifyPlayback(now, false);
                rendered = model.revision;
            }
            handler.postDelayed(this, 100);
        }
    };

    private void failed() {
        if (quit) return;
        Toast.makeText(strings, R.string.sound_error, Toast.LENGTH_LONG).show();
        stopPlayback();
    }

    private void stopPlayback() {
        model.stopAll(SystemClock.elapsedRealtime());
        mix = null;
        handler.removeCallbacks(pulse);
        stopSelf();
    }

    private static AudioTrack open() {
        int min = AudioTrack.getMinBufferSize(SoundMixer.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        return new AudioTrack.Builder().setAudioAttributes(attributes())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(SoundMixer.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(8820, min)).build();
    }

    private void play() {
        AudioTrack track = null;
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            short[] buffer = new short[882]; // 10 ms of stereo 16-bit PCM
            var mixer = new SoundMixer(System.nanoTime());
            ClockSample wave = null;
            int selected = -1;
            while (!quit) {
                Mix block = mix;
                if (suspended || block == null || !block.audible()) {
                    if (track != null) { track.release(); track = null; }
                    SystemClock.sleep(50);
                    continue;
                }
                if (block.ticks() && selected != block.get(Key.CLOCK)) {
                    selected = block.get(Key.CLOCK);
                    try (InputStream in = getAssets().open("ticks/" + selected + ".wav")) {
                        wave = ClockSample.load(in);
                    }
                }
                if (track == null) { track = open(); track.play(); }
                mixer.render(buffer, block, wave, gain);
                for (int at = 0; !quit && at < buffer.length; ) {
                    int written = track.write(buffer, at, buffer.length - at, AudioTrack.WRITE_BLOCKING);
                    if (written <= 0) throw new IOException("AudioTrack write");
                    at += written;
                }
            }
        } catch (RuntimeException | IOException failure) {
            handler.post(this::failed);
        } finally {
            if (track != null) track.release();
        }
    }

    @Override public void onDestroy() {
        quit = true;
        handler.removeCallbacksAndMessages(null);
        if (listening) unregisterReceiver(noisy);
        releaseFocus();
        if (wake.isHeld()) wake.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
