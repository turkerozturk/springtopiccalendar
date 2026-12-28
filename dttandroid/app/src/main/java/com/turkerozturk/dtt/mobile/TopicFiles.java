package com.turkerozturk.dtt.mobile;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.widget.ImageView;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.UUID;
import static com.turkerozturk.dtt.mobile.Json.obj;

final class TopicFiles {
    private static final int CAMERA = 815, FILE = 816;
    private final MainActivity a;
    private TopicEditor pending;
    private File capture;
    private Uri uri;

    TopicFiles(MainActivity activity) { a = activity; }

    void pick(TopicEditor editor, boolean camera) {
        if (pending != null) return;
        pending = editor;
        try {
            if (!camera) {
                a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true), FILE);
                return;
            }
            File dir = new File(a.getCacheDir(), "topic-camera");
            dir.mkdirs();
            File[] previous = dir.listFiles();
            if (previous != null) for (File file : previous) file.delete();
            capture = File.createTempFile("photo-", ".jpg", dir);
            uri = FileProvider.getUriForFile(a, a.getPackageName()+".camera", capture);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("photo", uri));
            a.startActivityForResult(intent, CAMERA);
        } catch (Exception e) {
            pending = null;
            if (capture != null) capture.delete();
            a.toast(a.getString(R.string.file_failed));
        }
    }

    void result(int code, int result, Intent data) {
        if ((code != CAMERA && code != FILE) || pending == null) return;
        TopicEditor owner = pending;
        pending = null;
        File photo = capture;
        capture = null;
        if (uri != null) a.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        uri = null;
        if (result != Activity.RESULT_OK || owner.journal != a.journal) {
            if (photo != null) photo.delete();
            return;
        }
        Sync.worker.execute(() -> {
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
                    bytes = MobileApi.read(in, Math.min(8, owner.journal.config().optInt("limit",8))*1024*1024);
                    if (bytes.length == 0) throw new IOException();
                }
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                int size = Math.max(options.outWidth, options.outHeight);
                options.inSampleSize = 1;
                while (size / options.inSampleSize > 1600) options.inSampleSize *= 2;
                options.inJustDecodeBounds = false;
                Bitmap image = size > 0 ? BitmapFactory.decodeByteArray(bytes,0,bytes.length,options) : null;
                if (photo != null && image == null) throw new IOException();
                String name = filename;
                a.runOnUiThread(() -> {
                    if (!a.isDestroyed() && a.journal == owner.journal) preview(owner, name, bytes, image);
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> a.toast(a.getString(e instanceof MobileApi.Failure ? R.string.te_size : R.string.file_failed)));
            } finally {
                if (photo != null) photo.delete();
            }
        });
    }

    private void enable(android.app.AlertDialog dialog, boolean enabled) {
        dialog.setCancelable(enabled);
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setEnabled(enabled);
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(enabled);
    }

    private void preview(TopicEditor owner, String name, byte[] bytes, Bitmap image) {
        var body = a.inset(12);
        a.info(body, a.editor.name(owner.id) + " · #" + owner.id + "\n" + name + " · " + ((bytes.length+1023)/1024) + " KiB");
        if (image != null) {
            ImageView view = new ImageView(a);
            view.setAdjustViewBounds(true);
            view.setImageBitmap(image);
            body.addView(view,-1,-2);
        }
        var metadata = obj("operation", UUID.randomUUID().toString(), "id", Long.parseLong(owner.id), "filename", name);
        var dialog = a.dialog(a.getString(R.string.te_file), body, a.getString(R.string.te_send), d -> {
                    enable(d, false);
                    owner.request("upload", metadata, bytes, saved -> {
                        d.dismiss();
                        a.toast(a.getString(R.string.te_sent));
                    }, () -> enable(d, true));
                });
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setText(R.string.te_discard);
    }
}
