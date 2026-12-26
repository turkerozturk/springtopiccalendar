package com.turkerozturk.dtt.mobile;

import android.graphics.Typeface;
import android.os.*;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.turkerozturk.dtt.mobile.SoundState.*;
import static com.turkerozturk.dtt.mobile.SoundState.Key.*;

public final class SoundActivity extends Screen {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<Integer, Button> play = new LinkedHashMap<>();
    private final Map<Key, Runnable> labels = new LinkedHashMap<>();
    private SoundState s;
    private TextView phase, clock, channels;
    private Button stop;
    private long lastTap, tapStart;
    private int taps, revision = -1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        s = SoundService.state(this);
        LinearLayout bar = row();
        bar.setPadding(dp(5), dp(6), dp(9), dp(6));
        Button back = button("←", DEEP, PAPER, this::finish);
        back.setContentDescription(getString(R.string.close));
        back.setTextSize(24);
        bar.addView(back, dp(48), dp(48));
        grow(bar, text(getString(R.string.sound_tools), 19, PAPER, true));
        stop = button(getString(R.string.sound_stop_all), AMBER, INK, () -> {
            s.stopAll(now());
            refresh();
        });
        bar.addView(stop);
        root.addView(bar);
        LinearLayout content = inset(12);
        ScrollView scroll = scroll(content);
        scroll.setBackgroundColor(CANVAS);
        grow(root, scroll);
        pomodoro(content);
        LinearLayout binaural = layer(content, BEATS, R.string.sound_beats);
        channels = info(binaural, "");
        channels.setTextSize(17);
        info(binaural, getString(R.string.sound_stereo));
        volume(binaural, BEAT_LEVEL, R.string.sound_level);
        LinearLayout tones = options(binaural);
        pair(tones, number(BASE, R.string.sound_base), number(DIFFERENCE, R.string.sound_difference));
        LinearLayout noise = layer(content, NOISE, R.string.sound_noise);
        choice(noise, COLOR, R.string.sound_color, getResources().getStringArray(R.array.noise_names));
        volume(noise, NOISE_LEVEL, R.string.sound_level);
        LinearLayout metro = layer(content, METRO, R.string.sound_metro);
        LinearLayout bpm = row();
        bpm.addView(soft("−", () -> adjust(-1)), dp(48), -2);
        gap(bpm, 4);
        grow(bpm, number(BPM, R.string.sound_bpm));
        gap(bpm, 4);
        bpm.addView(soft("＋", () -> adjust(1)), dp(48), -2);
        metro.addView(bpm);
        gap(metro, 6);
        pair(metro, soft(getString(R.string.sound_tap), this::tap), number(ACCENT, R.string.sound_accent));
        info(metro, getString(R.string.sound_meter));
        volume(metro, METRO_LEVEL, R.string.sound_level);
        info(content, getString(R.string.sound_independent));
        content.addView(soft(getString(R.string.sound_credits), this::credits), -1, -2);
        refresh();
    }

    private void pomodoro(LinearLayout content) {
        LinearLayout timer = layer(content, TIMER, R.string.sound_pomodoro);
        phase = text("", 16, GREEN, true);
        phase.setGravity(Gravity.CENTER);
        timer.addView(phase);
        clock = text("", 36, DEEP, true);
        clock.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        clock.setGravity(Gravity.CENTER);
        timer.addView(clock, -1, -2);
        gap(timer, 6);
        pair(timer, soft(getString(R.string.sound_reset), () -> { s.reset(); refresh(); }),
                soft(getString(R.string.sound_next), () -> { s.next(now()); refresh(); }));
        volume(timer, TICK_LEVEL, R.string.sound_tick_level);
        LinearLayout opts = options(timer);
        pair(opts, number(WORK, R.string.sound_work), number(ROUNDS, R.string.sound_rounds));
        gap(opts, 6);
        pair(opts, number(SHORT, R.string.sound_short), number(LONG, R.string.sound_long));
        info(opts, getString(R.string.sound_minutes));
        toggle(opts, AUTO, R.string.sound_auto);
        toggle(opts, TICKS, R.string.sound_ticks);
        choice(opts, CLOCK, R.string.sound_recording, getResources().getStringArray(R.array.clock_names));
        gap(opts, 6);
        opts.addView(number(INTERVAL, R.string.sound_interval), -1, -2);
        toggle(opts, RANDOM, R.string.sound_random);
        pair(opts, number(SOUND_RUN, R.string.sound_run), number(QUIET_RUN, R.string.sound_quiet));
        info(opts, getString(R.string.sound_random_tip));
        toggle(opts, BELL, R.string.sound_bell);
        volume(opts, BELL_LEVEL, R.string.sound_level);
    }

    private LinearLayout layer(LinearLayout content, int layer, int name) {
        LinearLayout panel = card(content);
        LinearLayout top = row();
        grow(top, text(getString(name), 20, INK, true));
        Button button = primary("", () -> {
            SoundService.toggle(this, layer);
            refresh();
            if (s.plays(layer) && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    && !getSharedPreferences("sound.options", 0).getBoolean("asked", false)) {
                getSharedPreferences("sound.options", 0).edit().putBoolean("asked", true).apply();
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 91);
            }
        });
        button.setMinimumWidth(dp(98));
        play.put(layer, button);
        top.addView(button);
        panel.addView(top);
        gap(panel, 6);
        return panel;
    }

    private LinearLayout options(LinearLayout panel) {
        LinearLayout body = column();
        body.setVisibility(View.GONE);
        Button gear = soft(getString(R.string.sound_options), () -> {});
        gear.setOnClickListener(v -> {
            boolean open = body.getVisibility() == View.GONE;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            gear.setText(open ? R.string.sound_hide : R.string.sound_options);
        });
        panel.addView(gear, -1, -2);
        panel.addView(body, -1, -2);
        gap(body, 8);
        return body;
    }

    private void toggle(LinearLayout panel, Key key, int caption) {
        check(panel, getString(caption), s.on(key)).setOnCheckedChangeListener((v, on) -> set(key, on ? 1 : 0));
    }

    private void choice(LinearLayout panel, Key k, int caption, String[] items) {
        String name = getString(caption);
        Button b = soft("", () -> showDialog(new android.app.AlertDialog.Builder(this).setTitle(name)
                .setSingleChoiceItems(items, s.get(k), (dialog, index) -> {
                    set(k, index);
                    dialog.dismiss();
                }).setNegativeButton(R.string.close, null).create()));
        labels.put(k, () -> b.setText(getString(R.string.sound_value, name, items[s.get(k)])));
        panel.addView(b, -1, -2);
    }

    private Button number(Key key, int caption) {
        String name = getString(caption);
        Button b = soft("", () -> {
            LinearLayout panel = inset(16);
            EditText field = input(panel, getString(R.string.sound_range, key.min, key.max), String.valueOf(s.get(key)), false);
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            field.setSelectAllOnFocus(true);
            dialog(name, panel, getString(R.string.save), d -> {
                int n;
                try { n = Integer.parseInt(field.getText().toString()); }
                catch (NumberFormatException invalid) { n = -1; }
                if (n < key.min || n > key.max) { field.setError(getString(R.string.sound_range, key.min, key.max)); return; }
                set(key, n);
                d.dismiss();
            });
        });
        labels.put(key, () -> b.setText(getString(R.string.sound_value, name, String.valueOf(s.get(key)))));
        return b;
    }

    private void adjust(int delta) { set(BPM, Math.max(BPM.min, Math.min(BPM.max, s.get(BPM) + delta))); }

    private void tap() {
        long t = now();
        if (taps == 0 || t - lastTap > 2100 || taps > 10) {
            tapStart = lastTap = t;
            taps = 1;
            return;
        }
        if (t - lastTap < 180) return;
        int bpm = Math.round(taps++ * 60000f / (t - tapStart));
        lastTap = t;
        set(BPM, Math.max(BPM.min, Math.min(BPM.max, bpm)));
    }

    private void volume(LinearLayout panel, Key key, int caption) {
        TextView value = info(panel, "");
        labels.put(key, () -> value.setText(getString(R.string.sound_volume, getString(caption), s.get(key))));
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription(getString(caption));
        slider.setMax(100);
        slider.setProgress(s.get(key));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar v, int n, boolean user) { if (user) set(key, n); }
            public void onStartTrackingTouch(SeekBar v) {}
            public void onStopTrackingTouch(SeekBar v) {}
        });
        panel.addView(slider, -1, dp(48));
    }

    private void credits() {
        try (InputStream in = getAssets().open("ticks/credits.txt")) {
            LinearLayout body = inset(14);
            info(body, new String(MobileApi.read(in, 65536), StandardCharsets.UTF_8)).setTextIsSelectable(true);
            dialog(getString(R.string.sound_credits), body, null, null);
        } catch (java.io.IOException e) { toast(getString(R.string.sound_error)); }
    }

    private void set(Key key, int n) {
        SoundService.set(this, key, n);
        refresh();
    }

    private static long now() { return SystemClock.elapsedRealtime(); }

    private void refresh() {
        long time = now();
        s.update(time);
        String value = Times.hms((s.left(time) + 999) / 1000);
        if (!value.contentEquals(clock.getText())) clock.setText(value);
        stop.setEnabled(s.active(time));
        if (revision == s.revision) return;
        revision = s.revision;
        for (var e : play.entrySet()) {
            boolean active = s.plays(e.getKey());
            e.getValue().setText(active ? e.getKey() == TIMER ? R.string.sound_pause : R.string.sound_stop
                    : R.string.sound_start);
            e.getValue().setBackgroundTintList(android.content.res.ColorStateList.valueOf(active ? RED : GREEN));
        }
        phase.setText(SoundService.phase(this, s));
        channels.setText(getString(R.string.sound_channels, s.get(BASE), s.get(BASE) + s.get(DIFFERENCE)));
        for (Runnable label : labels.values()) label.run();
    }

    private final Runnable update = new Runnable() {
        @Override public void run() { refresh(); ui.postDelayed(this, 250); }
    };
    @Override protected void onResume() { super.onResume(); ui.post(update); }
    @Override protected void onPause() { ui.removeCallbacks(update); super.onPause(); }
}
