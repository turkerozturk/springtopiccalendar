package com.turkerozturk.dtt.mobile;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

import static com.turkerozturk.dtt.mobile.Screen.*;
import static com.turkerozturk.dtt.mobile.Times.hms;

/** Journal reports stay local. Multi-day views open explicitly in the server browser. */
final class ReportsPage {
    private final MainActivity a;
    final Journal journal;
    private final LinearLayout body;
    private int section;
    private String date;
    private Set<String> filter;

    ReportsPage(MainActivity a) {
        this.a = a;
        journal = a.journal;
        body = a.content;
    }

    boolean back() {
        if (section == 0) return false;
        open(0);
        return true;
    }

    private void open(int page) {
        section = page;
        refresh();
        if (body.getParent() instanceof ScrollView scroll) scroll.scrollTo(0,0);
    }

    private void select(String day) {
        date = day;
        filter = null;
        open(section);
    }

    private String s(int id,Object... args) { return a.getString(id,args); }

    void refresh() {
        body.removeAllViews();
        List<String> days = journal.reportDays();
        int index = days.indexOf(date);
        if (index < 0) {
            if (date != null) filter = null;
            date = null;
            index = days.size()-1;
        }
        String day = days.get(index);
        DayReport r = new DayReport(day,journal.day(day),a.catalog,journal.zone(),System.currentTimeMillis());
        if (section != 0) {
            a.pair(body,a.soft("‹  " + s(R.string.stat_title),this::back),a.soft("↻  " + s(R.string.refresh),this::refresh));
            a.gap(body,8);
            a.title(body,s(section));
        }
        var row = a.row();
        int at = index;
        Button prev = a.soft("‹",()->select(days.get(at-1)));
        Button next = a.soft("›",()->select(at+1 == days.size()-1 ? null : days.get(at+1)));
        prev.setContentDescription(s(R.string.stat_previous));
        next.setContentDescription(s(R.string.stat_next));
        prev.setEnabled(at > 0);
        prev.setAlpha(at > 0 ? 1 : 0.35f);
        next.setAlpha(at < days.size()-1 ? 1 : 0.35f);
        next.setEnabled(at < days.size()-1);
        if (days.size()>1) row.addView(prev,a.dp(48),a.dp(48));
        a.grow(row,a.soft(day + "  ·  " + (date == null ? "" : "↪ ") + s(R.string.tab_today),()->select(null)));
        if (days.size()>1) row.addView(next,a.dp(48),a.dp(48));
        body.addView(row);
        if (r.past) body.addView(a.text(s(R.string.stat_partial),15,RED,true));
        a.info(body,s(R.string.stat_source,r.pending,r.conflicts)).setTextColor(r.conflicts>0 ? RED : SUB);
        if (r.unclassified>0) a.info(body,s(R.string.stat_unknown,r.unclassified)).setTextColor(RED);
        boolean available = r.catalog.hasTags && r.catalog.goals != null;
        if (section != R.string.stat_coverage && !available) a.info(body,s(R.string.stat_catalog));
        if (section == R.string.stat_goals) {
            a.pair(body, a.soft(s(R.string.stat_summary), () -> openGoals(day, false)),
                    a.soft(s(R.string.stat_periods), () -> openGoals(day, true)));
            a.info(body, s(R.string.stat_goals_online));
        }
        if (section == 0) {
            var list = r.goals();
            link(R.string.stat_goals,available ? goalSummary(r,list) : "—");
            link(R.string.stat_tags,s(R.string.stat_total) + "  ·  " + hms(r.seconds));
            link(R.string.stat_coverage,covered(r));
        } else if (section == R.string.stat_coverage) coverage(r);
        else if (section == R.string.stat_tags && r.catalog.hasTags) tags(r);
        else if (section == R.string.stat_goals && available) goals(r);
        if (section != R.string.stat_coverage && available) a.info(body,s(R.string.stat_updated,a.stamp(r.catalog.updated)));
        if (!r.past) {
            long last = journal.vault.get("sync/"+journal.profile).optLong("at");
            if (last>0) a.info(body,s(R.string.stat_sync,a.stamp(last)));
        }
    }

    private void openGoals(String day, boolean periods) {
        a.startActivity(new android.content.Intent(a, BrowserActivity.class)
                .putExtra("goalDay", day).putExtra("periodGoals", periods));
    }

    private void link(int title,String detail) {
        var card = a.card(body);
        var row = a.row();
        a.grow(row,a.text(s(title),19,GREEN,true));
        row.addView(a.text("›",24,GREEN,true));
        card.addView(row);
        a.info(card,detail);
        card.setOnClickListener(v->open(title));
    }

    private void batches(LinearLayout parent,int count,int start,Consumer<Integer> add) {
        int end = Math.min(count,start+40);
        for (int i=start;i<end;i++) add.accept(i);
        if (end < count) {
            var more = a.soft(s(R.string.stat_more),null);
            more.setOnClickListener(v->{
                parent.removeView(v);
                batches(parent,count,end,add);
            });
            parent.addView(more);
        }
    }

    private void members(String title,DayReport r,List<String> ids,Map<String,Long> shares) {
        var panel = a.inset(16);
        batches(panel,ids.size(),0,i->{
            String id = ids.get(i);
            var entry = r.entries.get(id);
            panel.addView(a.text(a.editor.name(id),17,INK,true));
            a.info(panel,hms(shares==null ? entry.optLong("seconds") : shares.get(id))
                    + "  ·  " + a.editor.state(entry.optInt("status")));
        });
        a.dialog(title,panel,null,null);
    }

    private void choose(Set<String> all) {
        var panel = a.inset(14);
        var boxes = new LinkedHashMap<String,CheckBox>();
        a.pair(panel,a.soft(s(R.string.stat_all),()->boxes.values().forEach(c->c.setChecked(true))),
                a.soft(s(R.string.stat_none),()->boxes.values().forEach(c->c.setChecked(false))));
        EditText find = a.input(panel,s(R.string.stat_choose),"",false);
        for (String tag : all) boxes.put(tag,a.check(panel,tag,filter==null || filter.contains(tag)));
        a.watch(find,q->{
            String word = Catalog.fold(q.trim());
            boxes.forEach((tag,c)->c.setVisibility(Catalog.fold(tag).contains(word) ? View.VISIBLE : View.GONE));
        });
        a.dialog(s(R.string.stat_choose),panel,s(R.string.apply_filters),dialog->{
            var selected = new HashSet<String>();
            boxes.forEach((tag,box)->{ if (box.isChecked()) selected.add(tag); });
            filter = selected.size()==all.size() ? null : selected;
            dialog.dismiss();
            open(R.string.stat_tags);
        });
    }

    private static int color(int i) {
        return Color.HSVToColor(new float[]{(170+i*137.508f)%360,0.73f,0.72f});
    }

    private void tags(DayReport r) {
        var all = r.options();
        var list = r.slices(filter==null ? all : filter);
        long sum = list.stream().mapToLong(t->t.seconds).sum();
        var panel = a.card(body);
        if (!all.isEmpty()) panel.addView(a.soft(s(R.string.stat_choose) + "  ·  " + list.size() + "/" + all.size(),()->choose(all)));
        if (sum>0) {
            View ring = new View(a) {
                final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas c) {
                    float x=getWidth()/2f,y=getHeight()/2f,p=Math.min(x,y)-a.dp(2), angle=-90;
                    for (int i=0;i<list.size();i++) {
                        paint.setColor(color(i));
                        float arc = 360f*list.get(i).seconds/sum;
                        c.drawArc(x-p,y-p,x+p,y+p,angle,arc,true,paint);
                        angle += arc;
                    }
                    paint.setColor(PAPER);
                    c.drawCircle(x,y,p*0.69f,paint);
                }
            };
            FrameLayout chart = new FrameLayout(a);
            chart.addView(ring,-1,-1);
            chart.addView(a.text(hms(sum),18,INK,true),new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            panel.addView(chart,-1,a.dp(190));
        }
        if (r.entries.isEmpty()) a.info(panel,s(R.string.stat_empty));
        a.info(panel,s(R.string.stat_split));
        var remaining = new LinkedHashSet<>(r.entries.keySet());
        for (var t : list) remaining.removeAll(t.topics.keySet());
        if (!remaining.isEmpty()) {
            var outside = new ArrayList<>(remaining);
            panel.addView(a.soft(s(R.string.stat_other)+"  ·  "+hms(r.seconds-sum),
                    ()->members(s(R.string.stat_other),r,outside,null)));
        }
        batches(panel,list.size(),0,i->{
            var item = list.get(i);
            var row = a.row();
            row.addView(a.text("●  ",19,color(i),true));
            var col = a.column();
            col.addView(a.text(item.name,17,INK,true));
            String percent = sum==0 ? "" : String.format(Locale.getDefault(),"  ·  %.1f%%",100d*item.seconds/sum);
            a.info(col,hms(item.seconds)+percent);
            a.grow(row,col);
            row.addView(a.text("›",22,GREEN,true));
            row.setOnClickListener(v->members(item.name,r,new ArrayList<>(item.topics.keySet()),item.topics));
            panel.addView(row);
        });
    }

    private String covered(DayReport r) {
        return s(R.string.stat_covered) + "  ·  " + hms(r.recordedMs/1000);
    }

    private void coverage(DayReport r) {
        var panel = a.card(body);
        var format = DateTimeFormatter.ofPattern(r.end-r.start==86400000L ? "HH:mm:ss" : "HH:mm:ss XXX",Locale.ROOT).withZone(r.zone);
        a.title(panel,covered(r)).setTextColor(GREEN);
        a.info(panel,s(R.string.stat_gap)+"  ·  "+hms((r.until-r.start-r.recordedMs)/1000)).setTextColor(RED);
        View band = new View(a) {
            final Paint paint = new Paint();
            @Override protected void onDraw(Canvas c) {
                c.drawColor(CANVAS);
                float scale = (float)getWidth()/(r.end-r.start);
                for (var span : r.timeline) {
                    paint.setColor(span.id==null ? 0xffffc6ba : GREEN);
                    c.drawRect((span.from-r.start)*scale,0,(span.to-r.start)*scale,getHeight(),paint);
                }
            }
        };
        panel.addView(band,-1,a.dp(24));
        a.info(panel,s(R.string.stat_window,r.until==r.end?"24:00":format.format(Instant.ofEpochMilli(r.until)),r.zone.getId()));
        if (r.missingTimes>0) a.info(panel,s(R.string.stat_missing,r.missingTimes)).setTextColor(RED);
        boolean editable=!r.past && r.pending==0 && r.conflicts==0;
        if (!r.past) a.info(panel,s(editable ? R.string.line_intro : R.string.line_pending));
        var rows = a.card(body);
        batches(rows,r.timeline.size(),0,i->{
            var span = r.timeline.get(i);
            boolean gap = span.id==null;
            var line=a.row();
            var labels=a.column();
            a.grow(line,labels);
            rows.addView(line);
            labels.addView(a.text(gap ? s(R.string.stat_gap) : a.editor.name(span.id),16,gap ? RED : GREEN,true));
            if (editable) {
                Runnable open=()->new TimelineDialog(a,r,i,format,this::refresh).open();
                Button button=a.soft(gap ? "＋" : "⇅",open);
                button.setContentDescription(s(R.string.line_title));
                line.addView(button,a.dp(48),-2);
                line.setOnClickListener(v->open.run());
            }
            a.info(labels,format.format(Instant.ofEpochMilli(span.from))+" – "+
                    (span.to==r.end?"24:00:00":format.format(Instant.ofEpochMilli(span.to)))
                    +"  ·  "+hms((span.to-span.from)/1000));
        });
    }

    private String goalSummary(DayReport r,List<DayReport.Goal> goals) {
        if (goals.isEmpty()) return s(R.string.stat_no_goals);
        if (r.past) return s(R.string.stat_partial_goals,goals.size());
        long points=0;
        int earned=0;
        for (var goal : goals) if (goal.earned()) {
            points += goal.definition.optInt("points");
            earned++;
        }
        return s(R.string.stat_reached,earned,goals.size(),points);
    }

    private void goals(DayReport r) {
        var list = r.goals();
        a.info(body,goalSummary(r,list));
        batches(body,list.size(),0,i->{
            var goal = list.get(i);
            var def = goal.definition;
            var panel = a.card(body);
            String title = def.optString("name");
            a.title(panel,title);
            String key = def.optString("target");
            String scope = switch (def.optString("scope")) {
                case "GROUP" -> r.catalog.groups.get(key);
                case "CATEGORY" -> r.catalog.categories.get(key);
                case "TOPIC" -> a.editor.name(key);
                case "TAGS" -> String.join(" · ",goal.tags);
                default -> null;
            };
            if (scope!=null) a.info(panel,scope);
            int status = switch (goal.state) {
                case MET -> R.string.stat_met;
                case OPEN -> R.string.stat_open;
                case WITHIN -> R.string.stat_within;
                case OVER -> R.string.stat_over;
                case AT_LIMIT -> R.string.stat_at;
                case MISSING -> R.string.stat_no_topics;
                case PARTIAL -> R.string.stat_incomplete;
            };
            int rule = switch (def.optString("rule")) {
                case "ANY" -> R.string.stat_any;
                case "LIMIT" -> R.string.stat_limit;
                default -> R.string.stat_every;
            };
            int tint = goal.state==DayReport.State.OVER ? RED : GREEN;
            panel.addView(a.text(s(status)+"  ·  "+s(rule),16,tint,true));
            for (String field : goal.target.keySet()) {
                long value = goal.actual.get(field), target = goal.target.get(field);
                boolean time = field.equals("minutes");
                String label = s(time ? R.string.stat_total : field.equals("done") ? R.string.stat_done : R.string.stat_count);
                a.info(panel,label+"  ·  "+(time ? hms(value)+" / "+hms(target) : value+" / "+target));
                var bar = new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
                bar.setProgressTintList(ColorStateList.valueOf(tint));
                bar.setProgress(value>=target && value>0 ? 100 : (int)(100d*value/Math.max(target,1)));
                panel.addView(bar,-1,a.dp(10));
            }
            if (!r.past) a.info(panel,s(R.string.stat_points,def.optInt("points"))+"  "+def.optString("badge",""));
            if (!goal.logged.isEmpty()) panel.addView(a.soft(s(R.string.stat_members,goal.logged.size()),
                    ()->members(title,r,goal.logged,null)));
        });
    }
}
