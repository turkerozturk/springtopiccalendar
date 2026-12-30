package com.turkerozturk.dtt.mobile;

import android.graphics.*;
import android.media.ExifInterface;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.ArrayList;
import java.util.function.Consumer;

final class PhotoEditor extends View {
    private enum Tool { LINE, ARROW, BOX, TEXT, CROP }
    private static final class Mark {
        final Tool tool;
        final String text;
        final int color;
        final float width;
        final RectF points = new RectF();
        Mark(Tool tool, String text, int color, float width) {
            this.tool = tool;
            this.text = text;
            this.color = color;
            this.width = width;
        }
    }

    // Only the editable preview is sampled and oriented. Original uploads use the unmodified bytes.
    static Bitmap decode(byte[] bytes, int longest) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (o.outWidth < 1 || o.outHeight < 1) return null;
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > longest) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (bitmap == null) return null;
        Matrix transform = new Matrix();
        try {
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(bytes));
            switch (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                case 2: transform.setScale(-1, 1); break;
                case 3: transform.setRotate(180); break;
                case 4: transform.setScale(1, -1); break;
                case 5: transform.setRotate(90); transform.postScale(-1, 1); break;
                case 6: transform.setRotate(90); break;
                case 7: transform.setRotate(-90); transform.postScale(-1, 1); break;
                case 8: transform.setRotate(-90); break;
            }
        } catch (IOException ignored) { /* No usable orientation metadata. */ }
        if (transform.isIdentity()) return bitmap;
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
    }

    private final Bitmap source;
    private final ArrayList<Mark> history = new ArrayList<>();
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private Tool tool = Tool.ARROW;
    private String text = "";
    private int color = 0xffff3030;
    private Mark drag;
    private RectF selection, original;
    private float startX, startY;
    private int edges;
    private static final int LEFT=1, TOP=2, RIGHT=4, BOTTOM=8, MOVE=16;
    private float scale, dx, dy;

    PhotoEditor(android.content.Context context, Bitmap image) {
        super(context);
        source = image;
        bounds.set(0, 0, image.getWidth(), image.getHeight());
        setBackgroundColor(0xff25282b);
    }

    static void open(MainActivity a, Bitmap image, Consumer<Bitmap> done) {
        var editor = new PhotoEditor(a, image);
        var body = a.inset(8);
        var tools = a.row();
        var actions = a.row();
        body.addView(tools);
        body.addView(actions);
        var status = a.info(body, "");
        int[] labels = {R.string.pic_line, R.string.pic_arrow, R.string.pic_box, R.string.pic_text, R.string.pic_crop};
        var cropTools = a.column();
        var apply = a.primary(a.getString(R.string.crop_apply), editor::commit);
        a.pair(cropTools, apply, a.soft(a.getString(R.string.crop_reset), editor::reset));
        a.info(cropTools, a.getString(R.string.crop_help));
        Runnable refresh = () -> {
            RectF area = editor.selection == null ? editor.bounds : editor.selection;
            cropTools.setVisibility(editor.tool == Tool.CROP ? VISIBLE : GONE);
            apply.setEnabled(editor.selection != null);
            status.setText(a.getString(labels[editor.tool.ordinal()]) + " · "
                    + (int) area.width() + " × " + (int) area.height() + " px");
        };
        for (Tool tool : Tool.values()) {
            a.grow(tool.ordinal() < 3 ? tools : actions, a.soft(a.getString(labels[tool.ordinal()]), () -> {
                if (tool == Tool.TEXT) {
                    var panel = a.inset(12);
                    var input = a.input(panel, a.getString(R.string.pic_text), editor.text, false);
                    a.dialog(a.getString(R.string.pic_text), panel, a.getString(R.string.save), d -> {
                        if (input.length() == 0) return;
                        editor.text = input.getText().toString();
                        editor.select(tool);
                        refresh.run();
                        d.dismiss();
                    });
                } else {
                    editor.select(tool);
                    refresh.run();
                }
            }));
        }
        a.grow(actions, a.soft(a.getString(R.string.pic_undo), () -> { editor.undo(); refresh.run(); }));
        var colors = a.row();
        for (int ink : new int[]{editor.color, Color.YELLOW, Color.WHITE, Color.BLACK}) {
            Button b = a.button("●", 0xff606060, ink, () -> {});
            b.setOnClickListener(v -> {
                editor.color = ink;
                for (int i=0; i<colors.getChildCount(); i++)
                    ((Button) colors.getChildAt(i)).setText(colors.getChildAt(i) == v ? "✓" : "●");
            });
            a.grow(colors, b);
        }
        colors.getChildAt(0).performClick();
        body.addView(colors);
        body.addView(cropTools);
        int height = a.getResources().getConfiguration().screenHeightDp;
        body.addView(editor, -1, a.dp(Math.max(245, Math.min(height * 48 / 100, 560))));
        a.info(body, a.getString(R.string.pic_hint));
        editor.changed = refresh;
        refresh.run();
        int[] limits = {2048, 1600, 1280, 800, 480};
        Spinner size = new Spinner(a);
        size.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item,
                new String[]{a.getString(R.string.pic_size), "≤ 1600 px", "≤ 1280 px", "≤ 800 px", "≤ 480 px"}));
        body.addView(size, -1, -2);
        a.dialog(a.getString(R.string.pic_edit), body, a.getString(R.string.pic_apply), d -> {
            try {
                Bitmap result = editor.render(limits[size.getSelectedItemPosition()]);
                d.dismiss();
                done.accept(result);
            } catch (OutOfMemoryError low) { a.toast(a.getString(R.string.file_failed)); }
        });
    }

    private Runnable changed = () -> {};
    private void select(Tool next) {
        if (next != Tool.CROP) commit();
        tool = next;
        invalidate();
    }

    private void reset() {
        selection = null;
        original = null;
        invalidate();
        changed.run();
    }

    private void commit() {
        if (selection == null) return;
        Mark mark = new Mark(Tool.CROP, "", 0, 0);
        mark.points.set(selection);
        bounds.set(selection);
        history.add(mark);
        reset();
    }

    private void undo() {
        if (selection != null) { reset(); return; }
        if (history.isEmpty()) return;
        history.remove(history.size()-1);
        bounds.set(0, 0, source.getWidth(), source.getHeight());
        for (Mark mark : history) if (mark.tool == Tool.CROP) bounds.set(mark.points);
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (scale <= 0) return false;
        float x = (event.getX()-dx)/scale, y = (event.getY()-dy)/scale;
        if (tool == Tool.CROP) return crop(event.getActionMasked(), x, y);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (!bounds.contains(x, y)) return false;
            if (getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
            drag = new Mark(tool, text, color, Math.max(1, Math.max(bounds.width(), bounds.height())/210f));
            drag.points.set(x,y,x,y);
        }
        if (drag == null) return false;
        RectF r = drag.points;
        r.right = Math.max(bounds.left, Math.min(bounds.right, x));
        r.bottom = Math.max(bounds.top, Math.min(bounds.bottom, y));
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            history.add(drag);
            drag = null;
            changed.run();
        } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) drag = null;
        invalidate();
        return true;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private boolean crop(int action, float x, float y) {
        if (action == MotionEvent.ACTION_DOWN) {
            float reach = 20 * getResources().getDisplayMetrics().density / scale;
            RectF hit = new RectF(bounds);
            hit.inset(-reach, -reach);
            if (!hit.contains(x,y)) return false;
            if (getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
            startX = clamp(x, bounds.left, bounds.right);
            startY = clamp(y, bounds.top, bounds.bottom);
            original = selection;
            edges = 0;
            if (original != null) {
                hit.set(original);
                hit.inset(-reach, -reach);
                if (hit.contains(x,y)) {
                    float rx = Math.min(reach, original.width()/3);
                    float ry = Math.min(reach, original.height()/3);
                    if (x <= original.left+rx) edges |= LEFT;
                    else if (x >= original.right-rx) edges |= RIGHT;
                    if (y <= original.top+ry) edges |= TOP;
                    else if (y >= original.bottom-ry) edges |= BOTTOM;
                    if (edges == 0) edges = MOVE;
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) selection = original;
        else {
            float mx = Math.round(x-startX), my = Math.round(y-startY);
            if (edges == 0) {
                RectF r = new RectF(Math.round(startX), Math.round(startY),
                        Math.round(clamp(x,bounds.left,bounds.right)), Math.round(clamp(y,bounds.top,bounds.bottom)));
                r.sort();
                selection = r.width() >= 8 && r.height() >= 8 ? r : original;
            } else {
                RectF r = new RectF(original);
                if (edges == MOVE) r.offset(clamp(mx,bounds.left-r.left,bounds.right-r.right),
                        clamp(my,bounds.top-r.top,bounds.bottom-r.bottom));
                if ((edges & LEFT)!=0) r.left = clamp(r.left+mx,bounds.left,r.right-8);
                if ((edges & RIGHT)!=0) r.right = clamp(r.right+mx,r.left+8,bounds.right);
                if ((edges & TOP)!=0) r.top = clamp(r.top+my,bounds.top,r.bottom-8);
                if ((edges & BOTTOM)!=0) r.bottom = clamp(r.bottom+my,r.top+8,bounds.bottom);
                selection = r;
            }
        }
        changed.run();
        invalidate();
        return true;
    }

    private void frame(Canvas c) {
        RectF r = selection;
        float unit = getResources().getDisplayMetrics().density / scale;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.save();
        c.clipOutRect(r);
        c.drawColor(0x99000000);
        c.restore();
        p.setColor(0xbbffffff);
        p.setStrokeWidth(unit);
        for (int i=1; i<3; i++) {
            float x = r.left + r.width()*i/3, y = r.top + r.height()*i/3;
            c.drawLine(x,r.top,x,r.bottom,p);
            c.drawLine(r.left,y,r.right,y,p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Screen.AMBER);
        p.setStrokeWidth(2*unit);
        c.drawRect(r,p);
        p.setStyle(Paint.Style.FILL);
        for (int i=0; i<=2; i++) for (int k=0; k<=2; k++) {
            if (i!=1 || k!=1) c.drawCircle(r.left+r.width()*i/2,r.top+r.height()*k/2,5*unit,p);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        scale = Math.min(getWidth()/bounds.width(), getHeight()/bounds.height());
        dx = getWidth()/2f - scale*bounds.centerX();
        dy = getHeight()/2f - scale*bounds.centerY();
        canvas.save();
        canvas.translate(dx,dy);
        canvas.scale(scale, scale);
        paint(canvas);
        if (selection != null) frame(canvas);
        if (drag != null) drawMark(canvas, drag);
        canvas.restore();
    }

    Bitmap render(int limit) {
        RectF bounds = selection == null ? this.bounds : selection;
        float ratio = Math.min(1f, limit / Math.max(bounds.width(), bounds.height()));
        int w = Math.max(1, Math.round(bounds.width()*ratio)), h = Math.max(1, Math.round(bounds.height()*ratio));
        Bitmap output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(Color.WHITE);
        canvas.scale(w/bounds.width(), h/bounds.height());
        canvas.translate(-bounds.left, -bounds.top);
        paint(canvas);
        return output;
    }

    private void paint(Canvas canvas) {
        pen.setAlpha(255);
        canvas.clipRect(bounds);
        canvas.drawBitmap(source, 0, 0, pen);
        for (Mark m : history) if (m.tool != Tool.CROP) drawMark(canvas, m);
    }

    private void drawMark(Canvas c, Mark m) {
        RectF p = m.points;
        pen.setColor(m.color);
        pen.setStrokeWidth(m.width);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStyle(Paint.Style.STROKE);
        switch (m.tool) {
            case CROP: case BOX:
                c.drawRect(Math.min(p.left,p.right), Math.min(p.top,p.bottom),
                        Math.max(p.left,p.right), Math.max(p.top,p.bottom), pen);
                break;
            case TEXT:
                pen.setTextSize(m.width*10);
                pen.setColor(m.color == Color.BLACK ? Color.WHITE : Color.BLACK);
                c.drawText(m.text, p.right,p.bottom,pen);
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(m.color);
                c.drawText(m.text, p.right,p.bottom,pen);
                break;
            case LINE: case ARROW:
                c.drawLine(p.left,p.top,p.right,p.bottom,pen);
                if (m.tool == Tool.ARROW) {
                    double angle = Math.atan2(p.height(), p.width());
                    double len = Math.min(m.width*6, Math.hypot(p.width(),p.height())*.55);
                    for (int side : new int[]{-1,1}) {
                        double theta = angle + side*.52;
                        c.drawLine(p.right,p.bottom, p.right-(float)(len*Math.cos(theta)),
                                p.bottom-(float)(len*Math.sin(theta)), pen);
                    }
                }
        }
    }
}
