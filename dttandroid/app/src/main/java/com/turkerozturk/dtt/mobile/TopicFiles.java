package com.turkerozturk.dtt.mobile;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Bundle;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.widget.*;
import androidx.core.content.FileProvider;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import java.io.*;

final class TopicFiles {
    private static final int CAMERA = 815, FILE = 816;
    private final MainActivity a;
    private String topic, day, profile;
    private File capture;
    private Uri uri;
    private EditText scanField;
    private boolean barcodeOnly, food;

    TopicFiles(MainActivity activity) { a = activity; }

    void choose(String id, String date) { chooser(id, date, null, false, false); }

    void scan(EditText field, boolean barcode, boolean foodNote) {
        chooser(null, null, field, barcode, foodNote);
    }

    private void chooser(String id, String date, EditText field, boolean barcode, boolean foodNote) {
        var body = a.inset(14);
        if (field != null) a.info(body, a.getString(R.string.scan_tip));
        else a.info(body, a.editor.name(id) + (date == null ? "" : " · " + date));
        int title = field != null ? R.string.scan_code : date == null ? R.string.pic_topic : R.string.pic_entry;
        var dialog = a.dialog(a.getString(title), body, null, null);
        for (boolean camera : new boolean[]{true, false}) {
            body.addView(a.soft(a.getString(camera ? R.string.te_camera : field == null ? R.string.te_file : R.string.scan_image), () -> {
                dialog.dismiss();
                start(id, date, camera, field, barcode, foodNote);
            }));
        }
    }

    void save(Bundle state) {
        if (profile == null) return;
        state.putString("pick.profile", profile);
        state.putString("pick.topic", topic);
        state.putString("pick.day", day);
        if (capture != null) state.putString("pick.camera", capture.getName());
    }

    void restore(Bundle state) {
        if (state == null) return;
        profile = state.getString("pick.profile");
        topic = state.getString("pick.topic");
        day = state.getString("pick.day");
        String file = state.getString("pick.camera");
        if (file != null && file.matches("photo-[a-zA-Z0-9-]+[.]jpg")) {
            capture = new File(new File(a.getCacheDir(), "topic-camera"), file);
            uri = FileProvider.getUriForFile(a, a.getPackageName()+".camera", capture);
        }
    }

    void pick(String id, String date, boolean camera) { start(id, date, camera, null, false, false); }

    private void start(String id, String date, boolean camera, EditText field, boolean barcode, boolean foodNote) {
        if (profile != null) return;
        topic = id;
        day = date;
        profile = a.journal.profile;
        scanField = field;
        barcodeOnly = barcode;
        food = foodNote;
        try {
            if (!camera) {
                a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(field == null ? "*/*" : "image/*")
                        .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true), FILE);
                return;
            }
            File dir = new File(a.getCacheDir(), "topic-camera");
            dir.mkdirs();
            File[] previous = dir.listFiles();
            if (previous != null) for (File file : previous) {
                // A previous result may still be waiting for the sync worker.
                if (System.currentTimeMillis() - file.lastModified() > 86400000L) file.delete();
            }
            capture = File.createTempFile("photo-", ".jpg", dir);
            uri = FileProvider.getUriForFile(a, a.getPackageName()+".camera", capture);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("photo", uri));
            a.startActivityForResult(intent, CAMERA);
        } catch (Exception e) {
            clear();
            a.toast(a.getString(R.string.file_failed));
        }
    }

    private void clear() {
        if (uri != null) a.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (capture != null) capture.delete();
        uri = null;
        capture = null;
        scanField = null;
        profile = null;
    }

    void result(int code, int result, Intent data) {
        if ((code != CAMERA && code != FILE) || profile == null) return;
        Journal j = a.journal;
        if (result != Activity.RESULT_OK || j == null || !profile.equals(j.profile)
                || (topic == null && scanField == null)) {
            clear();
            return;
        }
        String id = topic, date = day;
        EditText field = scanField;
        boolean barcode = barcodeOnly, reserve = food;
        File photo = capture;
        capture = null;
        clear();
        boolean local = id != null && id.startsWith("capture:");
        if (local) a.captures.beginFile();
        (local ? CapturePage.io : Sync.worker).execute(() -> {
            boolean saved = false;
            try {
                String filename = "photo-" + System.currentTimeMillis() + ".jpg";
                Uri source = data == null ? null : data.getData();
                if (photo == null) {
                    if (source == null || !"content".equals(source.getScheme())) throw new IOException();
                    filename = "attachment.bin";
                    try (Cursor c = a.getContentResolver().query(source,
                            new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                        if (c != null && c.moveToFirst() && !c.isNull(0)) filename = c.getString(0);
                    }
                }
                byte[] bytes;
                try (InputStream in = photo == null ? a.getContentResolver().openInputStream(source) : new FileInputStream(photo)) {
                    if (in == null || filename.isEmpty() || filename.length() > 255) throw new IOException();
                    bytes = MobileApi.read(in, 20 * 1024 * 1024);
                    if (bytes.length == 0) throw new IOException();
                }
                if (local && bytes.length <= new Captures(j).limit()) {
                    new Captures(j).add(id.substring(8), filename, bytes);
                    saved = true;
                    return;
                }
                Bitmap image = PhotoEditor.decode(bytes, 2048);
                if (field != null) {
                    if (image == null) throw new IOException();
                    Result value = readCode(image);
                    a.runOnUiThread(() -> {
                        if (live(j) && field.isAttachedToWindow()) insert(field, value, barcode, reserve);
                    });
                    return;
                }
                if (photo != null && image == null) throw new IOException();
                String name = filename;
                a.runOnUiThread(() -> {
                    if (live(j)) preview(j, id, date, name, bytes, image);
                });
            } catch (Exception | OutOfMemoryError e) {
                error(e instanceof MobileApi.Failure ? R.string.pic_read_size : field != null ? R.string.scan_fail : R.string.file_failed);
            } finally {
                if (local) a.captures.finishFile(j, id.substring(8), saved, false);
                if (photo != null) photo.delete();
            }
        });
    }

    private boolean live(Journal j) { return !a.isFinishing() && !a.isDestroyed() && a.journal == j; }
    private void error(int label) { a.runOnUiThread(() -> { if (!a.isDestroyed()) a.toast(a.getString(label)); }); }

    private static Result readCode(Bitmap image) throws NotFoundException {
        int w = image.getWidth(), h = image.getHeight();
        int[] pixels = new int[w*h];
        image.getPixels(pixels,0,w,0,0,w,h);
        try { return Codes.decode(pixels,w,h); }
        catch (NotFoundException noHorizontalCode) {
            Matrix turn = new Matrix();
            turn.setRotate(90);
            Bitmap rotated = Bitmap.createBitmap(image,0,0,w,h,turn,false);
            rotated.getPixels(pixels,0,h,0,0,h,w);
            return Codes.decode(pixels,h,w);
        }
    }

    private void insert(EditText field, Result result, boolean barcode, boolean reserve) {
        var body = a.inset(14);
        EditText value = a.input(body, result.getBarcodeFormat().name(), result.getText(), true);
        a.dialog(a.getString(R.string.scan_code), body, a.getString(R.string.scan_add), d -> {
            String code = value.getText().toString();
            if (code.trim().isEmpty()) return;
            if (barcode && !code.matches("[A-Za-z0-9._+/-]{1,128}")) {
                a.toast(a.getString(R.string.scan_invalid));
                return;
            }
            String updated = barcode ? code : Codes.append(field.getText().toString(), code,
                    result.getBarcodeFormat() == BarcodeFormat.QR_CODE, reserve);
            if (updated.length() > 65536) { a.toast(a.getString(R.string.note_limit)); return; }
            field.setText(updated);
            field.setSelection(field.length());
            d.dismiss();
        });
    }

    private void image(LinearLayout body, Bitmap bitmap) {
        ImageView view = new ImageView(a);
        view.setAdjustViewBounds(true);
        view.setMaxHeight(a.dp(360));
        view.setImageBitmap(bitmap);
        body.addView(view,-1,-2);
    }

    private void preview(Journal j, String id, String date, String name, byte[] bytes, Bitmap bitmap) {
        var body = a.inset(12);
        boolean local = id.startsWith("capture:");
        a.info(body, (local ? a.getString(R.string.cap_title) : a.editor.name(a.catalog.topics.containsKey(id) ? id : j.canonical(id)) + (date == null ? "" : " · " + date))
                + "\n" + name + " · " + ((bytes.length+1023)/1024) + " KiB");
        if (!local && date == null) a.info(body, a.getString(R.string.pic_permission));
        if (bitmap != null) a.info(body, a.getString(R.string.pic_original));
        boolean fits = bytes.length <= Math.min(8, j.config().optInt("limit",8))*1024*1024;
        if (!fits) a.info(body, a.getString(R.string.te_size));
        String label = a.getString(local ? R.string.cap_title : date == null ? R.string.pic_topic : R.string.pic_entry);
        var dialog = a.dialog(label, body, fits ? a.getString(local ? R.string.save : R.string.pic_queue) : null, d -> {
            d.dismiss();
            if (local) {
                a.captures.add(j, id.substring(8), name, bytes);
                return;
            }
            Sync.worker.execute(() -> {
                try {
                    if (date == null) j.photos().add(id, name, bytes);
                    else j.attach(date, id, name, bytes);
                    if (j.config().optBoolean("auto")) SyncJob.schedule(a);
                    a.runOnUiThread(() -> {
                        if (!live(j)) return;
                        a.toast(a.getString(R.string.pic_queued));
                        if (date != null) a.changed();
                    });
                } catch (RuntimeException | OutOfMemoryError e) { error(R.string.file_failed); }
            });
        });
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setText(R.string.te_discard);
        if (bitmap != null) {
            body.addView(a.soft(a.getString(R.string.pic_edit), () -> PhotoEditor.open(a, bitmap, edited -> {
                dialog.dismiss();
                (local ? CapturePage.io : Sync.worker).execute(() -> {
                    try {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        if (!edited.compress(Bitmap.CompressFormat.JPEG, 90, out)) throw new IOException();
                        byte[] copy = out.toByteArray();
                        String filename = "edited-" + System.currentTimeMillis() + ".jpg";
                        a.runOnUiThread(() -> {
                            if (live(j)) preview(j, id, date, filename, copy, edited);
                        });
                    } catch (IOException | RuntimeException | OutOfMemoryError e) { error(R.string.file_failed); }
                });
            })));
            image(body, bitmap);
        }
    }

    void pending() {
        Journal j = a.journal;
        TopicOutbox files = j.photos();
        for (var row : files.list()) {
            String op = row.optString("operation");
            var card = a.card(a.content);
            String name = row.optString("filename");
            a.title(card, a.getString(R.string.pic_topic) + " · " + a.editor.name(row.optString("topic")));
            a.info(card, name + " · " + ((row.optInt("size")+1023)/1024) + " KiB");
            if (row.has("error")) {
                a.info(card, SyncStatus.describe(a, row.optJSONObject("error")));
                a.info(card, a.getString(R.string.pic_permission));
            }
            a.pair(card, a.soft(a.getString(R.string.pic_apply), () -> Sync.worker.execute(() -> {
                try {
                    byte[] bytes = files.bytes(op);
                    if (bytes == null) { error(R.string.pic_missing); return; }
                    Bitmap bitmap = PhotoEditor.decode(bytes, 1024);
                    a.runOnUiThread(() -> {
                        if (!live(j)) return;
                        var panel = a.inset(12);
                        a.info(panel, name);
                        if (bitmap != null) image(panel, bitmap);
                        a.dialog(a.getString(R.string.pic_topic), panel, null, null);
                    });
                } catch (Exception | OutOfMemoryError e) { error(R.string.file_failed); }
            })), a.soft(a.getString(R.string.pic_drop), () ->
                    a.confirm(a.getString(R.string.pic_confirm) + "\n" + name, () -> Sync.worker.execute(() -> {
                        try {
                            if (!files.remove(op)) error(R.string.pic_missing);
                            a.runOnUiThread(() -> { if (live(j)) a.show(MainActivity.QUEUE); });
                        } catch (RuntimeException e) { error(R.string.file_failed); }
                    }))));
        }
    }
}
