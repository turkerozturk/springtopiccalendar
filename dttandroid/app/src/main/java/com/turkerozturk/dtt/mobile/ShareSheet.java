package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.widget.*;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executors;
import static android.content.Intent.*;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;

/** Receiving a share never starts an upload, opens a chat or writes a public file. */
final class ShareSheet {
    private static final int CREATE = 844, TREE = 845;
    static final java.util.concurrent.ExecutorService io = Executors.newSingleThreadExecutor();
    private final MainActivity a;
    private ArrayList<Uri> pending;
    private boolean busy;

    ShareSheet(MainActivity a) { this.a = a; }

    private SharedPreferences prefs() { return a.getSharedPreferences("sharing",0); }
    int limit() { return prefs().getInt("maxMiB",100); }

    void setting(LinearLayout panel) {
        Button change = a.soft(a.getString(R.string.share_limit,limit()), () -> {});
        panel.addView(change,-1,-2);
        change.setOnClickListener(v -> {
            var body = a.inset(16);
            var field = a.input(body,a.getString(R.string.share_range),Integer.toString(limit()),false);
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            a.dialog(a.getString(R.string.share_title),body,a.getString(R.string.save),d -> {
                int value;
                try { value = Integer.parseInt(field.getText().toString()); }
                catch (NumberFormatException invalid) { value = 0; }
                if (value < 1 || value > 1024) { field.setError(a.getString(R.string.share_range)); return; }
                prefs().edit().putInt("maxMiB",value).apply();
                change.setText(a.getString(R.string.share_limit,value));
                d.dismiss();
            });
        });
    }

    private boolean alive() { return !a.isDestroyed() && !a.isFinishing(); }
    private boolean readable(Uri u) {
        return u != null && "content".equals(u.getScheme()) && u.getAuthority()!=null
                && !u.getAuthority().equals(a.getPackageName()+".camera")
                && a.checkUriPermission(u,android.os.Process.myPid(),android.os.Process.myUid(),
                        FLAG_GRANT_READ_URI_PERMISSION)==PERMISSION_GRANTED;
    }

    @SuppressWarnings("deprecation")
    boolean receive(Intent intent) {
        boolean many = ACTION_SEND_MULTIPLE.equals(intent.getAction());
        if (!many && !ACTION_SEND.equals(intent.getAction())) return false;
        intent.setAction(null);
        if (!a.chatFiles.enabled()) { a.toast(a.getString(R.string.chat_setup)); return true; }
        try {
            var files = new LinkedHashSet<Uri>();
            if (many) {
                ArrayList<Uri> streams = intent.getParcelableArrayListExtra(EXTRA_STREAM);
                if (streams!=null) files.addAll(streams);
            } else if (intent.hasExtra(EXTRA_STREAM)) files.add(intent.getParcelableExtra(EXTRA_STREAM));
            ClipData clip = intent.getClipData();
            if (files.isEmpty() && clip!=null) for (int i=0;i<clip.getItemCount();i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri!=null) files.add(uri);
            }
            if (files.size()>100) { a.toast(a.getString(R.string.share_count)); return true; }
            for (Uri uri : files) if (!readable(uri)) throw new SecurityException();
            CharSequence text = files.isEmpty() ? intent.getCharSequenceExtra(EXTRA_TEXT) : null;
            if (files.isEmpty() && text==null && clip!=null && clip.getItemCount()>0) text = clip.getItemAt(0).getText();
            if (files.isEmpty() && (text==null || text.length()==0)) throw new IllegalArgumentException();
            if (text!=null) {
                // For a pending system picker retain the original intent, not another copy in saved state.
                intent.putExtra(EXTRA_TEXT,text.toString());
                a.setIntent(intent);
            }
            var sources = new ArrayList<>(files);
            load(sources,text==null ? null : text.toString(),this::choose);
        } catch (RuntimeException badShare) { a.toast(a.getString(R.string.share_read_error)); }
        return true;
    }

    private void load(List<Uri> sources,String text,java.util.function.Consumer<List<SharedDocument>> ready) {
        io.execute(() -> {
            var docs = new ArrayList<SharedDocument>();
            if (text!=null) docs.add(new SharedDocument(text));
            for (Uri uri:sources) docs.add(new SharedDocument(a.getContentResolver(),uri,docs.size()+1));
            a.runOnUiThread(() -> { if (alive() && a.chatFiles.enabled()) ready.accept(docs); });
        });
    }

    private void choose(List<SharedDocument> docs) {
        Journal journal = a.journal;
        var body = a.inset(16);
        var selected = new LinkedHashSet<>(docs);
        if (docs.size()==1) a.title(body,docs.get(0).name);
        else {
            a.info(body,a.getString(R.string.share_select));
            for (var doc:docs) a.check(body,doc.name,true).setOnCheckedChangeListener((v,on) -> {
                if (on) selected.add(doc); else selected.remove(doc);
            });
        }
        a.info(body,a.getString(R.string.share_limit,limit()));
        var local = a.primary(a.getString(R.string.share_local), () -> {});
        body.addView(local,-1,-2);
        var send = a.soft(a.getString(R.string.share_send), () -> {});
        var chat = a.soft(a.getString(R.string.share_chat), () -> {});
        if (a.paired()) {
            body.addView(send,-1,-2);
            if (docs.get(0).uri!=null) body.addView(chat,-1,-2);
            a.info(body,journal.config().optString("name")+" · "+journal.config().optString("url"));
            if (journal.config().optBoolean("http")) a.info(body,a.getString(R.string.transfer_http)).setTextColor(Screen.RED);
        } else a.info(body,a.getString(R.string.share_pair));
        var dialog = a.dialog(a.getString(R.string.share_title),body,null,null);
        local.setOnClickListener(v -> {
            if (selected.isEmpty()) { a.toast(a.getString(R.string.share_select)); return; }
            startLocal(new ArrayList<>(selected),dialog);
        });
        send.setOnClickListener(v -> {
            if (selected.isEmpty()) { a.toast(a.getString(R.string.share_select)); return; }
            confirm(journal,new ArrayList<>(selected),dialog,null);
        });
        chat.setOnClickListener(v -> {
            if (selected.size()!=1) { a.toast(a.getString(R.string.share_one)); return; }
            dialog.dismiss();
            a.chatFiles.read(journal,selected.iterator().next().uri);
        });
    }

    void picked(Uri source,Runnable refreshed) {
        Journal journal = a.journal;
        io.execute(() -> {
            var doc = new SharedDocument(a.getContentResolver(),source,1);
            a.runOnUiThread(() -> {
                if (alive() && a.journal==journal) confirm(journal,Collections.singletonList(doc),null,refreshed);
            });
        });
    }

    private void confirm(Journal journal,List<SharedDocument> docs,AlertDialog dialog,Runnable refreshed) {
        var config = journal.config();
        String message = a.getString(R.string.send_file_confirm,config.optString("name"))
                + "\n"+config.optString("url")+"\n"+a.getString(R.string.share_limit,limit())
                + (config.optBoolean("http") ? "\n"+a.getString(R.string.transfer_http) : "");
        a.confirm(message+"\n\n"+names(docs), () -> {
            if (!alive() || a.journal!=journal || (dialog!=null && !a.chatFiles.enabled())) return;
            if (dialog!=null) dialog.dismiss();
            run(docs,config,null,() -> {
                if (refreshed!=null && a.journal==journal && a.scratch!=null) refreshed.run();
            });
        });
    }

    private static String names(List<SharedDocument> docs) {
        StringJoiner lines = new StringJoiner("\n");
        for (var doc:docs) lines.add(doc.name);
        return lines.toString();
    }

    private void startLocal(List<SharedDocument> docs,AlertDialog dialog) {
        if (pending!=null || busy) { a.toast(a.getString(R.string.transferring)); return; }
        boolean one = docs.size()==1;
        var intent = new Intent(one ? ACTION_CREATE_DOCUMENT : ACTION_OPEN_DOCUMENT_TREE)
                .putExtra(EXTRA_LOCAL_ONLY,true);
        if (one) intent.addCategory(CATEGORY_OPENABLE).setType(docs.get(0).mime()).putExtra(EXTRA_TITLE,docs.get(0).name);
        pending = new ArrayList<>();
        for (var doc:docs) if (doc.uri!=null) pending.add(doc.uri);
        try {
            a.startActivityForResult(intent,one ? CREATE : TREE);
            dialog.dismiss();
        } catch (RuntimeException missing) {
            pending = null;
            a.toast(a.getString(R.string.share_local_error));
        }
    }

    void saveState(Bundle out) {
        if (pending!=null) out.putParcelableArrayList("sharedSources",pending);
    }

    @SuppressWarnings("deprecation")
    boolean restore(Bundle state) {
        if (state!=null) pending = state.getParcelableArrayList("sharedSources");
        return pending!=null;
    }

    void result(int code,int result,Intent data) {
        if ((code!=CREATE && code!=TREE) || pending==null) return;
        ArrayList<Uri> sources = pending;
        pending = null;
        if (!a.chatFiles.enabled()) return;
        String text = sources.isEmpty() ? a.getIntent().getStringExtra(EXTRA_TEXT) : null;
        if (sources.isEmpty() && text==null) { a.toast(a.getString(R.string.share_read_error)); return; }
        Uri dest = result==MainActivity.RESULT_OK && data!=null ? data.getData() : null;
        load(sources,text,docs -> {
            if (dest==null || !"content".equals(dest.getScheme())) choose(docs);
            else run(docs,null,dest,null);
        });
    }

    private Uri create(Uri tree,SharedDocument file) throws IOException {
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        Uri dest = DocumentsContract.createDocument(a.getContentResolver(),parent,file.mime(),file.name);
        if (dest==null) throw new IOException();
        return dest;
    }

    private void run(List<SharedDocument> docs,org.json.JSONObject server,Uri dest,Runnable refreshed) {
        if (busy) { a.toast(a.getString(R.string.transferring)); return; }
        busy = true;
        int deviceMiB = limit();
        var body = a.inset(16);
        TextView progress = a.info(body,a.getString(R.string.transferring));
        var dialog = a.dialog(a.getString(R.string.share_title),body,null,null);
        io.execute(() -> {
            int completed = 0;
            String error = null;
            MobileApi api = null;
            boolean tested = false;
            try {
                if (server!=null) {
                    api = new MobileApi(server);
                    api.test();
                    tested = true;
                }
                var resolver = a.getContentResolver();
                for (var doc:docs) {
                    String status = (completed+1)+" / "+docs.size()+" · "+doc.name;
                    a.runOnUiThread(() -> progress.setText(status));
                    if (api!=null) doc.upload(resolver,a.getCacheDir(),api,deviceMiB);
                    else doc.save(resolver,docs.size()==1 ? dest : create(dest,doc),deviceMiB*1048576L);
                    completed++;
                }
            } catch (Exception problem) {
                error = server==null && Issue.find(problem.getMessage())==null
                        ? a.getString(R.string.share_local_error) : SyncStatus.describe(a,SyncStatus.failure(problem));
                if (tested) error += "\n"+a.getString(R.string.share_server_limit,api.serverMiB());
            }
            boolean success = error==null;
            String message = success ? a.getString(R.string.transfer_done) : (completed+" / "+docs.size()+" ✓\n"
                    +docs.get(completed).name+"\n"+error+(server==null ? "\n"+a.getString(R.string.share_partial) : ""));
            a.runOnUiThread(() -> {
                busy = false;
                if (!alive()) return;
                if (success) {
                    dialog.dismiss();
                    a.toast(message);
                    if (refreshed!=null) refreshed.run();
                } else if (dialog.isShowing()) progress.setText(message);
                else a.toast(message);
            });
        });
    }
}
