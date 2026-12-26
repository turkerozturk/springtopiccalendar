package com.turkerozturk.dtt.mobile;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.text.LineBreaker;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Uses the height remaining below the controls, including after rotation or split-screen resize. */
@android.annotation.SuppressLint("ViewConstructor") // Runtime-only views built by Screen, never inflated.
final class FavoriteGrid extends ViewGroup {
    private final int gap, minWidth;
    private int viewport, columns, font;
    private int lastWidth = -1, lastHeight, total;

    FavoriteGrid(Screen a) {
        super(a);
        gap = a.dp(8);
        minWidth = a.dp(48);
    }

    ScrollView scrolling() {
        ScrollView scroll = new ScrollView(getContext()) {
            @Override protected void onMeasure(int w, int h) {
                int height = MeasureSpec.getSize(h);
                if (height != viewport) {
                    viewport = height;
                    FavoriteGrid.this.forceLayout();
                }
                super.onMeasure(w, h);
            }
        };
        scroll.addView(this, -1, -2);
        return scroll;
    }

    void reset(Favorites board) {
        removeAllViews();
        lastWidth = -1;
        font = board.font;
        columns = board.columns;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        // The toolbar clock can request layout every second. Repack only on actual changes.
        if (width != lastWidth || viewport != lastHeight) {
            pack(width);
            lastWidth = width;
            lastHeight = viewport;
        }
        for (int i = 0; i < getChildCount(); i++) {
            Tile v = (Tile) getChildAt(i);
            v.measure(MeasureSpec.makeMeasureSpec(Math.max(1, v.right - v.left), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(v.bottom - v.top, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(width, resolveSize(Math.max(total, viewport), heightSpec));
    }

    private void pack(int width) {
        int usable = Math.max(1, width - gap);
        int count = Math.max(1, Math.min(columns, usable / (minWidth + gap)));
        float line = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, font, getResources().getDisplayMetrics());
        int preferred = Math.round(line * 5) + gap * 4;
        int height = Math.max(Math.round(line * 4) + gap * 2, viewport - gap);
        int rows = Math.max(1, Math.round((float) height / preferred));
        TileLayout plan = new TileLayout(count, rows);
        for (int i = 0; i < getChildCount(); i++) {
            Tile button = (Tile) getChildAt(i);
            TileLayout.Cell c = plan.place(button.spanX, button.spanY);
            button.left = gap + c.x * usable / count;
            button.top = gap + (int) ((long) c.y * height / rows);
            button.right = (c.x + c.w) * usable / count;
            button.bottom = (int) ((long) (c.y + c.h) * height / rows);
        }
        total = gap + (int) ((long) plan.rows() * height / rows);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            Tile v = (Tile) getChildAt(i);
            v.layout(v.left, v.top, v.left + v.getMeasuredWidth(), v.top + v.getMeasuredHeight());
        }
    }

    static int ink(int color) {
        return Color.luminance(color) > .179f ? Color.BLACK : Color.WHITE;
    }

    static final class Tile extends FrameLayout {
        final int spanX, spanY;
        private int left, top, right, bottom;
        private final TextView icon, title;
        private final int inset, side;
        private final boolean marked;

        Tile(Screen a, int w, int h, int size, int color, String label, String symbol,
             String badge, boolean selected) {
            super(a);
            spanX = w;
            spanY = h;
            int fg = ink(color);
            marked = !badge.isEmpty() || selected;
            inset = a.dp(5);
            side = a.dp(3);
            GradientDrawable bg = a.shape(color, 12);
            bg.setStroke(a.dp(selected ? 3 : 1), selected ? fg : 0x22000000);
            setBackground(new RippleDrawable(ColorStateList.valueOf(fg == Color.WHITE ? 0x42ffffff : 0x25000000), bg, null));
            setElevation(a.dp(2));
            setFocusable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            LinearLayout center = a.column();
            center.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            center.setGravity(Gravity.CENTER);
            center.setPadding(side, inset, side, inset);
            icon = a.text(symbol, Math.max(28, size + 11) + (w != 1 && h != 1 ? 18 : 0), fg, false);
            icon.setMaxLines(1);
            icon.setGravity(Gravity.CENTER);
            center.addView(icon, -1, -2);
            title = a.text(label, size, fg, true);
            title.setGravity(Gravity.CENTER);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                title.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED);
                title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);
            }
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setIncludeFontPadding(false);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            center.addView(title, -1, -2);
            addView(center, -1, -1);
            if (marked) {
                TextView mark = a.text(selected ? "1" : badge, 14, color, true);
                mark.setBackground(a.shape(fg, 12));
                mark.setGravity(Gravity.CENTER);
                mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                mark.setIncludeFontPadding(false);
                LayoutParams p = new LayoutParams(a.dp(21), a.dp(21), Gravity.TOP | Gravity.END);
                p.setMargins(0, a.dp(3), a.dp(3), 0);
                addView(mark, p);
            }
        }

        @Override protected void onMeasure(int w, int h) {
            int width = Math.max(1, MeasureSpec.getSize(w) - 2 * side);
            int height = MeasureSpec.getSize(h) - 2 * inset;
            int slot = marked ? getChildAt(1).getLayoutParams().height : 0;
            int lines = Math.max(1, (height - slot) / Math.max(1, title.getLineHeight()));
            if (title.getMaxLines() != lines) title.setMaxLines(lines);
            title.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
            // Drop the decorative icon first. Never scale the user's font down to fit a name.
            boolean fits = icon.length() > 0 && icon.getPaint().measureText(icon.getText().toString()) <= width
                    && title.getMeasuredHeight() + icon.getLineHeight() + inset <= height
                    && (!marked || width > icon.getTextSize() + 2 * slot);
            icon.setVisibility(fits ? View.VISIBLE : View.GONE);
            int topPadding = inset + (fits ? 0 : Math.max(0, slot * 2 - (height - title.getMeasuredHeight())));
            topPadding = Math.min(inset + slot, topPadding);
            View center = getChildAt(0);
            if (center.getPaddingTop() != topPadding) center.setPadding(side, topPadding, side, inset);
            super.onMeasure(w, h);
        }

        @Override public CharSequence getAccessibilityClassName() { return android.widget.Button.class.getName(); }
    }
}
