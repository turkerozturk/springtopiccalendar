package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.widget.*;
import org.json.JSONObject;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import static com.turkerozturk.dtt.mobile.Screen.*;
import static com.turkerozturk.dtt.mobile.Times.hms;
import static com.turkerozturk.dtt.mobile.TimelineEdit.length;

final class TimelineDialog {
    private final MainActivity a;
    private final Journal journal;
    private final DayReport report;
    private final TimelineEdit edit;
    private final DateTimeFormatter format;
    private final Runnable refresh;
    private final LinearLayout body;
    private final LinearLayout bodyOfReport;
    private AlertDialog dialog;
    private boolean saving;

    TimelineDialog(MainActivity a, DayReport report, int index, DateTimeFormatter format, Runnable refresh) {
        this.a=a;
        bodyOfReport=a.content;
        journal=a.journal;
        this.report=report;
        edit=new TimelineEdit(report,index);
        this.format=format;
        this.refresh=refresh;
        body=a.inset(12);
    }

    private String s(int key,Object... args) { return a.getString(key,args); }

    void open() {
        dialog=a.dialog(s(R.string.line_title),body,s(R.string.save),d->submit(false));
        draw();
    }

    private String label(DayReport.Span row) {
        return (row.id==null ? s(R.string.stat_gap) : a.editor.name(row.id))+" · "+hms(length(row))+"\n"
                +format.format(Instant.ofEpochMilli(row.from))+" – "+format.format(Instant.ofEpochMilli(row.to));
    }

    private void neighbor(int dir,boolean dirty) {
        int i=edit.index+dir;
        if (i<0 || i>=edit.rows.size()) return;
        String text=(dir<0?"↑ ":"↓ ")+label(edit.preview(edit.rows.get(i)));
        boolean chosen=dir==edit.direction;
        Button b=a.button(text,chosen ? GREEN : LIGHT,chosen ? PAPER : INK,()->{
            edit.direction=dir;
            draw();
        });
        b.setEnabled(!dirty && edit.canPair(dir));
        if (!edit.canPair(dir)) b.setAlpha(0.5f);
        body.addView(b,-1,-2);
    }

    private void steps(int sign) {
        var row=a.row();
        for (int step : new int[]{300,60,10,1}) {
            long value=edit.delta+sign*step;
            String text=(sign>0?"+":"−")+(step>=60?s(R.string.line_step_m,step/60):s(R.string.line_step_s,step));
            var b=a.soft(text,()->{ edit.delta=value; draw(); });
            b.setPadding(0,0,0,0);
            b.setEnabled(edit.allowed(value));
            if (!b.isEnabled()) b.setAlpha(0.4f);
            if (row.getChildCount()>0) a.gap(row,3);
            a.grow(row,b);
        }
        body.addView(row);
        a.gap(body,3);
    }

    private void undo() {
        edit.target=null;
        edit.swap=false;
        edit.tail=false;
        edit.delta=0;
        draw();
    }

    private void choose() {
        a.editor.chooseMapping(id->{
            if (id.equals(edit.selected.id)) { a.toast(s(R.string.line_target)); return; }
            edit.target=id;
            edit.delta=edit.selected.id==null ? Math.min(60,edit.capacity(edit.selected)) : 0;
            draw();
        });
    }

    private void draw() {
        body.removeAllViews();
        boolean gap=edit.selected.id==null;
        boolean dirty=edit.delta!=0 || edit.swap;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(dirty);
        if (edit.target!=null) {
            a.info(body,label(edit.selected));
            a.title(body,label(edit.allocation()));
            a.info(body,s(R.string.line_left,hms(length(edit.selected)-edit.delta)));
            a.check(body,s(R.string.line_tail),edit.tail).setOnCheckedChangeListener((v,checked)->{
                edit.tail=checked;
                draw();
            });
            var presets=a.row();
            for (int minutes : new int[]{1,5,15,30}) {
                if (minutes*60>edit.capacity(edit.selected)) break;
                if (presets.getChildCount()>0) a.gap(presets,3);
                a.grow(presets,a.soft(s(R.string.line_step_m,minutes),()->{ edit.delta=minutes*60; draw(); }));
            }
            body.addView(presets);
            a.gap(body,6);
            steps(-1);
            steps(1);
            a.pair(body,a.soft(s(R.string.line_max),()->{ edit.delta=edit.capacity(edit.selected); draw(); }),
                    a.soft(s(R.string.cancel),this::undo));
            return;
        }
        a.info(body,s(edit.direction==0?R.string.line_none:R.string.line_hint));
        neighbor(-1,dirty);
        var center=a.inset(8);
        center.setBackground(a.shape(AMBER,10));
        center.addView(a.text(label(edit.preview(edit.selected)),17,INK,true));
        body.addView(center,-1,-2);
        neighbor(1,dirty);
        a.gap(body,6);
        if (edit.direction!=0) {
            if (!edit.swap) {
                steps(-1);
                steps(1);
                if (gap || edit.other().id==null)
                    body.addView(a.soft(s(R.string.line_full),()->{
                        edit.delta=gap ? -length(edit.selected) : length(edit.other());
                        draw();
                    }),-1,-2);
            } else a.info(body,s(R.string.line_swap));
            if (dirty) {
                body.addView(a.soft(s(R.string.line_undo),this::undo),-1,-2);
                return;
            }
            body.addView(a.soft(s(edit.direction<0?R.string.line_up:R.string.line_down),()->{
                edit.swap=true;
                draw();
            }),-1,-2);
        }
        if (edit.capacity(edit.selected)>0)
            body.addView(a.primary(s(gap ? R.string.line_add : R.string.line_split),this::choose),-1,-2);
        if (!gap) body.addView(a.button(s(R.string.line_reset),PAPER,RED,()->{
            var entry=report.entries.get(edit.selected.id);
            a.confirm(s(R.string.line_confirm,a.editor.name(edit.selected.id),hms(entry.optLong("seconds"))),()->submit(true));
        }),-1,-2);
    }

    private void submit(boolean reset) {
        if (saving || journal!=a.journal) return;
        JSONObject command=edit.command(reset);
        saving=true;
        dialog.setCancelable(false);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        body.removeAllViews();
        a.info(body,s(R.string.line_wait));
        Sync.worker.execute(()->{
            int result;
            try {
                result=save(command);
            } catch (MobileApi.Failure error) {
                result=switch (error.status) {
                    case 400 -> R.string.line_invalid;
                    case 409 -> R.string.line_conflict;
                    default -> error.issue.label;
                };
            } catch (Exception error) {
                // A dropped response can follow a successful commit. Do not replay the edit.
                result=R.string.line_retry;
            }
            int message=result;
            a.runOnUiThread(()->{
                if (a.isDestroyed() || a.isFinishing()) return;
                dialog.dismiss();
                if (journal!=a.journal) return;
                a.toast(s(message));
                if (message==R.string.line_ok) {
                    IdleAlarm.reschedule(a);
                    if (a.content==bodyOfReport) refresh.run();
                }
            });
        });
    }

    private int save(JSONObject command) throws java.io.IOException {
        if (!journal.profile.equals(Journal.active(journal.vault)) || !report.day.equals(journal.today()))
            return R.string.line_conflict;
        var day=journal.day(report.day);
        for (String key : Journal.keys(day)) if (Journal.count(day.optJSONObject(key))>0) return R.string.line_pending;
        var watches=new TimerBook(journal);
        if (watches.waiting()>0) return R.string.line_pending;
        var runs=watches.runs();
        for (String id : new String[]{edit.selected.id,command.has("right")?edit.other().id:null,edit.target})
            if (id!=null && TimerBook.active(runs,id)!=null) return R.string.line_conflict;
        PhoneClock clock=PhoneClock.sharing(journal)?new PhoneClock(journal):null;
        long expected=clock==null ? 0 : clock.start(System.currentTimeMillis());
        var response=new MobileApi(journal.config()).adjust(command);
        if (!report.day.equals(response.optString("day")) || response.optJSONArray("entries")==null
                || !report.day.equals(journal.today())) return R.string.line_retry;
        journal.acceptDay(report.day,response.optJSONArray("entries"));
        var idle=response.optJSONObject("idle");
        PhoneClock.cache(journal,idle);
        if (clock!=null) clock.follow(idle,expected,System.currentTimeMillis());
        Sync.generation++;
        return R.string.line_ok;
    }
}
