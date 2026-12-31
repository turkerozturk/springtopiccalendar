package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.*;
import java.io.*;
import java.time.LocalDate;
import java.util.*;
import static android.content.pm.PackageManager.*;

/** Only a user-picked document or an explicitly shared file. No notification listener. */
final class ChatFiles {
    private static final int PICK = 843;
    private final MainActivity a;
    private Journal pending;

    ChatFiles(MainActivity activity) { a = activity; }

    private ComponentName component() {
        return new ComponentName(a.getPackageName(),a.getPackageName()+".ImportChat");
    }

    boolean enabled() {
        return a.getPackageManager().getComponentEnabledSetting(component()) == COMPONENT_ENABLED_STATE_ENABLED;
    }

    void setting(LinearLayout panel) {
        CheckBox toggle = a.check(panel,a.getString(R.string.chat_enable),enabled());
        toggle.setOnCheckedChangeListener((v,on) -> a.getPackageManager().setComponentEnabledSetting(component(),
                on ? COMPONENT_ENABLED_STATE_ENABLED : COMPONENT_ENABLED_STATE_DISABLED,DONT_KILL_APP));
        a.info(panel,a.getString(R.string.chat_hint));
    }

    void pick() {
        if (!enabled() || !a.paired()) return;
        pending = a.journal;
        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"text/plain","application/zip",
                        "application/x-zip-compressed","application/octet-stream"});
        try { a.startActivityForResult(open,PICK); }
        catch (ActivityNotFoundException ex) { pending = null; failed(); }
    }

    void result(int code, int result, Intent data) {
        if (code!=PICK) return;
        Journal target = pending;
        pending = null;
        if (result==MainActivity.RESULT_OK && data!=null && target!=null && active(target))
            read(target,data.getData());
    }

    @SuppressWarnings("deprecation")
    boolean receive(Intent intent) {
        boolean multiple = Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction());
        if (!multiple && !Intent.ACTION_SEND.equals(intent.getAction())) return false;
        intent.setAction(null);
        if (!enabled() || !a.paired()) { a.toast(a.getString(R.string.chat_setup)); return true; }
        try {
            Object file;
            if (multiple) {
                var list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                file = list!=null && list.size()==1 ? list.get(0) : null;
            } else file = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            // Never use DTT's own provider permissions on behalf of a sharing intent.
            if (!(file instanceof Uri uri) || !"content".equals(uri.getScheme()) ||
                    a.checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION)!=PERMISSION_GRANTED) {
                failed();
                return true;
            }
            Journal target = a.journal;
            a.confirm(a.getString(R.string.chat_read,target.config().optString("name")), () -> {
                if (active(target)) read(target,uri);
            });
        } catch (RuntimeException malformed) { failed(); }
        return true;
    }

    private boolean active(Journal j) {
        return !a.isDestroyed() && !a.isFinishing() && a.journal==j && enabled();
    }

    private void failed() { a.toast(a.getString(R.string.chat_bad)); }

    private String suggestedName(Uri uri) {
        try (var cursor = a.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if (cursor!=null && cursor.moveToFirst() && !cursor.isNull(0)) {
                String name = cursor.getString(0).replaceFirst("(?i)\\.(zip|txt)$","").trim();
                if (!name.matches("(?i)_?chat|whatsapp")) return ChatExport.label(name);
            }
        } catch (RuntimeException ignored) { /* A display name is optional. */ }
        return "";
    }

    private void read(Journal target, Uri uri) {
        if (uri==null || !"content".equals(uri.getScheme())) { failed(); return; }
        a.toast(a.getString(R.string.comm_loading));
        CapturePage.io.execute(() -> {
            try (InputStream stream = a.getContentResolver().openInputStream(uri)) {
                var file = ChatExport.read(stream);
                String name = suggestedName(uri);
                a.runOnUiThread(() -> { if (active(target)) new Preview(target,file).show(name); });
            } catch (IOException | RuntimeException e) {
                a.runOnUiThread(() -> { if (active(target)) failed(); });
            }
        });
    }

    private final class Preview {
        final Journal journal;
        final ChatExport file;
        final LinearLayout panel = a.inset(12), controls = a.column();
        EditText title;
        CheckBox us;
        AlertDialog dialog;
        int version;

        Preview(Journal j, ChatExport data) { journal = j; file = data; }

        void show(String name) {
            a.info(panel,journal.config().optString("name"));
            title = a.input(panel,a.getString(R.string.chat_name),name,false);
            title.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(100)});
            us = a.check(panel,a.getString(R.string.chat_dates),false);
            us.setOnCheckedChangeListener((v,on) -> index());
            panel.addView(controls);
            a.gap(panel,16);
            var archive = a.soft(a.getString(R.string.chat_archive),this::archive);
            panel.addView(archive,-1,-2);
            if (file.bytes.length>new Captures(journal).limit()) {
                archive.setEnabled(false);
                a.info(panel,a.getString(R.string.chat_big));
            }
            dialog = a.dialog("WhatsApp",panel,null,null);
            index();
        }

        boolean current(int token) {
            return dialog.isShowing() && active(journal) && token==version;
        }

        String name() {
            String label = ChatExport.label(title.getText().toString());
            if (label.isEmpty()) title.setError(a.getString(R.string.chat_required));
            return label;
        }

        void index() {
            int token = ++version;
            boolean monthFirst = us.isChecked();
            controls.removeAllViews();
            a.info(controls,a.getString(R.string.comm_loading));
            CapturePage.io.execute(() -> {
                try {
                    var idx = file.index(monthFirst);
                    a.runOnUiThread(() -> { if (current(token)) dates(idx); });
                } catch (IOException | RuntimeException e) {
                    a.runOnUiThread(() -> {
                        if (!current(token)) return;
                        controls.removeAllViews();
                        a.info(controls,a.getString(R.string.chat_no_messages));
                    });
                }
            });
        }

        void dates(ChatExport.Index index) {
            controls.removeAllViews();
            a.info(controls,a.getString(R.string.chat_summary,index.count,index.days.size(),index.skipped,journal.zone()));
            if (index.days.isEmpty()) {
                a.info(controls,a.getString(R.string.chat_no_messages));
                return;
            }
            Spinner date = new Spinner(a);
            date.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,
                    new ArrayList<>(index.days.descendingKeySet())));
            controls.addView(date,-1,a.dp(52));
            Button choose = a.primary(a.getString(R.string.chat_choose),() -> {});
            controls.addView(choose,-1,-2);
            choose.setOnClickListener(v -> {
                String chat = name();
                if (chat.isEmpty()) return;
                LocalDate day = (LocalDate) date.getSelectedItem();
                int token = version;
                choose.setEnabled(false);
                CapturePage.io.execute(() -> {
                    try {
                        var rows = ChatExport.events(index.days.get(day),chat,journal.zone());
                        new Captures(journal).excludeImported(rows);
                        a.runOnUiThread(() -> {
                            if (!current(token)) return;
                            choose.setEnabled(true);
                            if (rows.isEmpty()) a.toast(a.getString(R.string.chat_empty));
                            else new Selection(this,rows).show(day);
                        });
                    } catch (RuntimeException ex) {
                        a.runOnUiThread(() -> { if (current(token)) { choose.setEnabled(true); failed(); } });
                    }
                });
            });
        }

        void archive() {
            String chat = name();
            if (chat.isEmpty()) return;
            a.confirm(a.getString(R.string.chat_warn), () -> {
                if (current(version)) save(chat,null);
            });
        }

        void save(String archive, List<PhoneEvents.Event> selected) {
            if (!active(journal)) return;
            dialog.dismiss();
            CapturePage.io.execute(() -> {
                try {
                    var drafts = new Captures(journal);
                    int added;
                    if (archive!=null) { drafts.archiveChat(archive,file.bytes); added=1; }
                    else added = drafts.importEvents(selected,false);
                    a.runOnUiThread(() -> {
                        if (a.isDestroyed() || a.isFinishing() || a.journal!=journal) return;
                        a.toast(a.getString(R.string.comm_saved,added));
                        a.draftsImported();
                    });
                } catch (RuntimeException e) {
                    a.runOnUiThread(() -> { if (!a.isDestroyed()) a.toast(a.getString(R.string.comm_failed)); });
                }
            });
        }
    }

    private final class Selection {
        static final int PAGE = 40;
        final Preview parent;
        final List<PhoneEvents.Event> rows, matches = new ArrayList<>();
        final Set<PhoneEvents.Event> selected = new LinkedHashSet<>();
        final LinearLayout list = a.column();
        Button save;

        Selection(Preview preview, List<PhoneEvents.Event> rows) { parent = preview; this.rows = rows; }

        void show(LocalDate day) {
            var body = a.inset(12);
            EditText search = a.input(body,a.getString(R.string.chat_search),"",false);
            body.addView(list);
            var dialog = a.dialog("WhatsApp · "+day,body,a.getString(R.string.comm_save,0),d -> {
                if (selected.isEmpty() || selected.size()>200) return;
                d.dismiss();
                parent.save(null,new ArrayList<>(selected));
            });
            save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            a.watch(search, query -> {
                matches.clear();
                String needle = query.trim().toLowerCase(Locale.ROOT);
                for (var e : rows) if (e.text.toLowerCase(Locale.ROOT).contains(needle)) matches.add(e);
                render(0);
            });
            matches.addAll(rows);
            render(0);
        }

        void count() {
            save.setText(a.getString(R.string.comm_save,selected.size()));
            save.setEnabled(!selected.isEmpty() && selected.size()<=200);
        }

        void render(int start) {
            list.removeAllViews();
            count();
            if (matches.isEmpty()) { a.info(list,a.getString(R.string.chat_empty)); return; }
            int end = Math.min(start+PAGE,matches.size());
            a.info(list,a.getString(R.string.chat_page,start+1,end,matches.size()));
            if (matches.size()>PAGE) {
                var prev = a.soft("‹",() -> render(start-PAGE));
                var next = a.soft("›",() -> render(end));
                prev.setEnabled(start>0);
                next.setEnabled(end<matches.size());
                a.pair(list,prev,next);
            }
            var checks = new ArrayList<CheckBox>();
            a.pair(list,a.soft(a.getString(R.string.chat_select),() -> checks.forEach(c -> c.setChecked(true))),
                    a.soft(a.getString(R.string.chat_clear),() -> checks.forEach(c -> c.setChecked(false))));
            for (var e : matches.subList(start,end)) {
                var check = a.check(list,e.stamp.substring(11)+"\n"+e.text,selected.contains(e));
                checks.add(check);
                check.setOnCheckedChangeListener((v,on) -> {
                    if (on) selected.add(e); else selected.remove(e);
                    if (selected.size()==201 && on) a.toast(a.getString(R.string.chat_limit));
                    count();
                });
            }
        }
    }
}
