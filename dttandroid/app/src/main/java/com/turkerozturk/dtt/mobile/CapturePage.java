package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.os.*;
import android.widget.*;
import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static com.turkerozturk.dtt.mobile.Screen.*;

/** A lightning tap captures the time first. The note stays editable while a fix is pending. */
final class CapturePage {
    static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static final int MIC = 827;
    private final MainActivity a;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable write = this::flush;
    private String id;
    private EditText note;
    private LinearLayout files;
    private Button record;
    private boolean dirty, fresh, showAfterSave;
    private int saving;
    private MediaRecorder recorder;
    private MediaPlayer player;
    private RandomAccessFile audio;

    CapturePage(MainActivity activity) { a = activity; }
    private Captures store() { return new Captures(a.journal); }
    private String s(int key) { return a.getString(key); }

    void restore(Bundle state) {
        if (state == null || !a.journal.profile.equals(state.getString("captureProfile"))) return;
        id = state.getString("captureId");
        if (id != null) {
            try { store().get(id); }
            catch (IllegalStateException gone) { id = null; }
        }
    }

    void save(Bundle out) {
        flush();
        if (id != null) {
            out.putString("captureProfile", a.journal.profile);
            out.putString("captureId", id);
        }
    }

    void create() {
        long now = System.currentTimeMillis();
        leave();
        id = store().create(now);
        fresh = true;
        a.show(MainActivity.CAPTURE);
    }

    void list() {
        if (!ready()) return;
        leave();
        id = null;
        a.show(MainActivity.CAPTURE);
    }

    boolean back() {
        if (id == null) return false;
        list();
        return true;
    }

    void pause() {
        flush();
        stop();
        release();
    }

    void leave() {
        toolbar = null;
        selected.clear();
        if (note == null) return;
        pause();
        showAfterSave = false;
        a.gps.stop(false);
        if (fresh && saving == 0 && note.length() == 0) {
            var draft = store().get(id);
            if (draft.optJSONObject("files").length() == 0) store().remove(id, null);
        }
        fresh = false;
        note = null;
        files = null;
        id = null;
    }

    private void flush() {
        handler.removeCallbacks(write);
        if (dirty && note != null) {
            store().update(id, "text", note.getText().toString());
            dirty = false;
        }
    }

    private boolean ready() {
        pause();
        if (saving == 0) return true;
        a.toast(s(R.string.cap_wait));
        return false;
    }

    private final Set<String> selected = new LinkedHashSet<>();
    private LinearLayout toolbar;

    boolean onList() { return id == null; }

    void toolbar() {
        toolbar = null;
        if (id != null) return;
        toolbar = a.inset(6);
        toolbar.setBackgroundColor(PAPER);
        a.root.addView(toolbar);
    }

    private void drafts() {
        a.pair(a.content, a.primary(s(R.string.cap_new), this::create),
                a.soft(s(R.string.comm_title), a.communications::open));
        if (a.chatFiles.enabled())
            a.content.addView(a.soft(s(R.string.chat_open), a.chatFiles::pick), -1, -2);
        var rows = store().list();
        a.info(a.content, s(rows.isEmpty() ? R.string.cap_empty : R.string.cap_private));
        Map<String,CheckBox> boxes = new LinkedHashMap<>();
        Map<String,List<CheckBox>> days = new LinkedHashMap<>();
        Button all = a.soft(s(R.string.cap_all), () -> {});
        Button move = a.primary("", () -> transfer(new ArrayList<>(selected)));
        Runnable refreshSelection = () -> {
            all.setText(selected.isEmpty() ? R.string.cap_all : R.string.cap_clear);
            move.setText(a.getString(R.string.cap_move, selected.size()));
            move.setEnabled(!selected.isEmpty());
            move.setAlpha(selected.isEmpty() ? .5f : 1);
        };
        all.setOnClickListener(v -> {
            boolean on = selected.isEmpty();
            for (CheckBox check : boxes.values()) check.setChecked(on);
        });
        if (rows.isEmpty()) toolbar.setVisibility(android.view.View.GONE);
        else a.pair(toolbar, all, move);
        for (var row : rows) {
            String key = row.optString("id"), stamp = row.optString("stamp"), date = stamp.substring(0,10);
            if (!days.containsKey(date)) {
                List<CheckBox> day = new ArrayList<>();
                days.put(date, day);
                Button group = a.soft(date + " · " + s(R.string.cap_by_day), () -> {
                    boolean on = day.stream().anyMatch(check -> !check.isChecked());
                    for (CheckBox check : day) check.setChecked(on);
                });
                a.content.addView(group, -1, -2);
                a.gap(a.content, 6);
            }
            var panel = a.card(a.content);
            var line = a.row();
            panel.addView(line);
            CheckBox box = a.check(line,"",selected.contains(key));
            box.setContentDescription(s(R.string.select) + " " + stamp);
            box.setMinWidth(a.dp(48));
            boxes.put(key,box);
            days.get(date).add(box);
            box.setOnCheckedChangeListener((v,on) -> {
                if (on) selected.add(key); else selected.remove(key);
                refreshSelection.run();
            });
            String title = stamp + "   📎 " + row.optJSONObject("files").length();
            Button open = a.soft(title, () -> {
                if (!selected.isEmpty()) { box.toggle(); return; }
                id = key;
                a.show(MainActivity.CAPTURE);
            });
            a.grow(line, open);
            a.info(panel, row.optString("text")).setMaxLines(3);
            panel.setOnClickListener(v -> open.performClick());
        }
        selected.retainAll(boxes.keySet());
        refreshSelection.run();
    }

    private void transfer(List<String> ids) {
        if (ids.isEmpty() || !ready()) return;
        Journal j = a.journal;
        Captures drafts = new Captures(j);
        Set<String> dates = new LinkedHashSet<>();
        boolean messageText = false;
        for (String key : ids) {
            var row = drafts.get(key);
            dates.add(row.optString("stamp").substring(0,10));
            messageText |= row.optBoolean("messageText");
        }
        boolean warn = messageText && j.config().optBoolean("http");
        java.util.function.BiConsumer<String,String> confirm = (topic,name) -> {
            String label = topic == null ? name : a.editor.name(topic);
            String message = ids.size() == 1
                    ? a.getString(R.string.cap_confirm,label,dates.iterator().next())
                    : a.getString(R.string.cap_summary,ids.size(),label,dates.size());
            if (topic == null) message = a.getString(R.string.create_question,name) + "\n\n" + message;
            if (warn) message += "\n\n" + s(R.string.chat_http);
            a.confirm(message, () -> {
                if (a.journal != j) return;
                try {
                    drafts.assign(ids,topic,name);
                } catch (RuntimeException e) {
                    a.toast(a.message(e));
                    return;
                }
                fresh = false;
                selected.clear();
                if (name != null) a.catalog = new Catalog(j.catalog());
                a.toast(a.getString(R.string.cap_moved, ids.size()));
                a.changed();
            });
        };
        a.editor.chooseTopic(topic -> confirm.accept(topic,null), name -> confirm.accept(null,name));
    }

    void render() {
        if (id == null) { drafts(); return; }
        var c = store().get(id);
        var panel = a.card(a.content);
        a.pair(panel, a.soft(s(R.string.cap_list), this::list), a.primary(s(R.string.save), () -> {
            fresh = false;
            pause();
            if (saving > 0) showAfterSave = true;
            else list();
        }));
        a.title(panel, c.optString("stamp"));
        LinearLayout actions = a.row();
        panel.addView(actions);
        a.grow(actions, a.soft(s(R.string.te_camera), () -> pick(true)));
        record = a.button(s(R.string.cap_record), LIGHT, RED, this::microphone);
        a.grow(actions, record);
        a.grow(actions, a.soft(s(R.string.add_file), () -> pick(false)));
        note = a.input(panel, s(R.string.note_field), c.optString("text"), true);
        note.setSelection(note.length());
        note.requestFocus();
        a.watch(note, value -> {
            dirty = true;
            handler.removeCallbacks(write);
            handler.postDelayed(write, 350);
        });
        var location = a.row();
        panel.addView(location);
        TextView point = a.text(c.optString("gps", s(R.string.cap_location)), 13, SUB, false);
        a.grow(location, point);
        location.addView(a.soft(s(R.string.gps_add), () -> locate(point, false)));
        a.gps.cancelOnDetach(note);
        if (fresh) locate(point, true);
        files = a.column();
        panel.addView(files);
        refresh();
        a.info(panel, s(R.string.cap_private));
        panel.addView(a.primary(s(R.string.cap_assign), () -> transfer(Collections.singletonList(id))), -1, -2);
        panel.addView(a.button(s(R.string.transfer_remove), PAPER, RED, () -> {
            if (ready()) a.confirm(s(R.string.cap_delete), () -> {
                store().remove(id, null);
                fresh = false;
                list();
            });
        }), -1, -2);
    }

    private void locate(TextView point, boolean automatic) {
        a.gps.capture(note, fix -> {
            var time = Instant.ofEpochMilli(fix.getTime() > 0 ? fix.getTime() : System.currentTimeMillis()).atZone(a.journal.zone()).toLocalDateTime();
            String gps = GpsNote.append("", time, fix.getLatitude(), fix.getLongitude());
            store().update(id, "gps", gps);
            if (!automatic) fresh = false;
            point.setText(gps);
        }, automatic);
    }

    private void pick(boolean camera) {
        pause();
        a.topicFiles.pick("capture:" + id, null, camera);
    }

    private void refresh() {
        if (files == null) return;
        files.removeAllViews();
        if (saving > 0) a.info(files, s(R.string.cap_wait));
        var items = store().get(id).optJSONObject("files");
        for (String key : Journal.keys(items)) {
            var item = items.optJSONObject(key);
            String name = item.optString("name");
            var line = a.row();
            files.addView(line);
            a.grow(line, a.text(name + " · " + (item.optInt("size")+1023)/1024 + " KiB", 13, SUB, false));
            if (name.endsWith(".m4a")) {
                Button play = a.soft("▶", () -> play(key));
                play.setContentDescription(s(R.string.cap_play));
                line.addView(play);
            } else if (name.matches("(?i).+\\.(jpg|jpeg|png|gif|webp|heic|heif)")) {
                line.addView(a.soft(s(R.string.pic_apply), () -> preview(key, name)));
            }
            Button remove = a.button("×", PAPER, RED, () -> a.confirm(s(R.string.cap_remove), () -> {
                release();
                store().remove(id, key);
                refresh();
            }));
            remove.setContentDescription(s(R.string.te_discard));
            line.addView(remove);
        }
    }

    void beginFile() {
        saving++;
        refresh();
    }

    void add(Journal j, String target, String name, byte[] data) {
        beginFile();
        io.execute(() -> {
            boolean success = false;
            try {
                new Captures(j).add(target, name, data);
                success = true;
            } catch (RuntimeException | OutOfMemoryError ignored) { }
            finishFile(j,target,success,true);
        });
    }

    void finishFile(Journal j, String target, boolean saved, boolean reportFailure) {
        a.runOnUiThread(() -> {
            saving--;
            if (a.isDestroyed() || j != a.journal) return;
            if (!saved) {
                showAfterSave = false;
                if (reportFailure) a.toast(s(R.string.file_failed));
            }
            refresh();
            if (saving == 0 && showAfterSave && target.equals(id)) list();
        });
    }

    private void preview(String key, String name) {
        String target = id;
        Journal j = a.journal;
        io.execute(() -> {
            try {
                byte[] bytes = j.vault.read("file/" + key);
                var bitmap = PhotoEditor.decode(bytes, 2048);
                if (bitmap == null) throw new IOException();
                a.runOnUiThread(() -> {
                    if (a.isDestroyed() || !target.equals(id) || j != a.journal) return;
                    var picture = new ImageView(a);
                    picture.setAdjustViewBounds(true);
                    picture.setImageBitmap(bitmap);
                    a.dialog(name, picture, s(R.string.cap_edit), d -> {
                        d.dismiss();
                        PhotoEditor.open(a, bitmap, edited -> {
                            beginFile();
                            io.execute(() -> {
                                boolean saved = false;
                                try {
                                    var out = new ByteArrayOutputStream();
                                    if (edited.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,out)) {
                                        new Captures(j).add(target,"edited-"+System.currentTimeMillis()+".jpg",out.toByteArray());
                                        saved = true;
                                    }
                                } catch (RuntimeException | OutOfMemoryError ignored) { }
                                finishFile(j,target,saved,true);
                            });
                        });
                    });
                });
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                a.runOnUiThread(() -> a.toast(s(R.string.file_failed)));
            }
        });
    }

    private void microphone() {
        if (recorder != null) { stop(); return; }
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC);
        } else start();
    }

    void permission(int code) {
        if (code != MIC || note == null) return;
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start();
        else a.toast(s(R.string.cap_mic));
    }

    // Keep the descriptor open but unlink the scratch file immediately, even on process death.
    private RandomAccessFile scratch() throws IOException {
        File temp = File.createTempFile("voice-", ".m4a", a.getCacheDir());
        RandomAccessFile descriptor = new RandomAccessFile(temp, "rw");
        if (!temp.delete()) { descriptor.close(); throw new IOException(); }
        return descriptor;
    }

    private void start() {
        release();
        try {
            audio = scratch();
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(96000);
            recorder.setMaxFileSize(store().limit() - 32768L);
            recorder.setOutputFile(audio.getFD());
            recorder.setOnInfoListener((r, what, extra) -> {
                if (r == recorder && what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) stop();
            });
            recorder.setOnErrorListener((r, what, extra) -> { if (r == recorder) stop(); });
            recorder.prepare();
            recorder.start();
            record.setText(R.string.cap_stop);
            record.setBackground(a.shape(RED, 12));
            record.setTextColor(PAPER);
        } catch (IOException | RuntimeException e) {
            cleanup();
            a.toast(s(R.string.cap_mic));
        }
    }

    private void stop() {
        if (recorder == null) return;
        try {
            recorder.stop();
            if (audio.length() <= 0 || audio.length() > store().limit()) throw new IOException();
            byte[] data = new byte[(int) audio.length()];
            audio.seek(0);
            audio.readFully(data);
            add(a.journal, id, "voice-" + System.currentTimeMillis() + ".m4a", data);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            a.toast(s(R.string.cap_mic));
        } finally { cleanup(); }
    }

    private void cleanup() {
        if (recorder != null) recorder.release();
        recorder = null;
        if (audio != null) try { audio.close(); } catch (IOException ignored) { }
        audio = null;
        record.setText(R.string.cap_record);
        record.setBackground(a.shape(LIGHT, 12));
        record.setTextColor(RED);
    }

    private void release() {
        if (player != null) player.release();
        player = null;
    }

    private void play(String key) {
        pause();
        try (RandomAccessFile file = scratch()) {
            file.write(a.vault.read("file/" + key));
            file.seek(0);
            player = new MediaPlayer();
            player.setDataSource(file.getFD());
            player.setOnPreparedListener(p -> { if (player == p) p.start(); });
            player.setOnCompletionListener(p -> { if (player == p) release(); });
            player.prepareAsync();
            var dialog = a.dialog(s(R.string.cap_audio), a.text(s(R.string.cap_play), 16, SUB, true), null, null);
            dialog.setOnDismissListener(d -> release());
        } catch (IOException | RuntimeException e) {
            release();
            a.toast(s(R.string.sound_error));
        }
    }
}
