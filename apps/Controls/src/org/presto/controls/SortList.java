package org.presto.controls;

import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * Rows of the same height that are sorted by dragging their handles. The others
 * make room while one moves, and the list scrolls when it gets near an edge.
 */
final class SortList extends LinearLayout {
    interface Moved { void moved(int from, int to); }

    private static final int SLIDE_MS = 120, SCROLL_EVERY_MS = 16;
    private final KioskActivity a;
    private final ScrollView scroll;
    private final int rowHeight, gap;
    private final Moved done;
    private View row; // the one being dragged, null for none
    private int from, to, startScroll;
    private float startY, y;
    private boolean locked; // after a move, until the list is built again: its rows are not where they were added
    private final Runnable edge = this::scrollAtEdge;

    SortList(KioskActivity a, ScrollView scroll, int rowHeight, int gap, Moved done) {
        super(a);
        this.a = a;
        this.scroll = scroll;
        this.rowHeight = rowHeight;
        this.gap = gap;
        this.done = done;
        setOrientation(VERTICAL);
        setClipChildren(false);
    }

    void add(View v, View handle) {
        LayoutParams p = new LayoutParams(-1, rowHeight);
        p.setMargins(0, gap / 2, 0, gap - gap / 2);
        addView(v, p);
        handle.setOnTouchListener((h, e) -> touch(v, e));
    }

    boolean dragging() { return row != null; }

    private boolean touch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (row != null || locked) return false;
                row = v;
                from = to = indexOfChild(v);
                startY = y = e.getRawY();
                startScroll = scroll.getScrollY();
                scroll.requestDisallowInterceptTouchEvent(true);
                v.setTranslationZ(a.dp(8)); // above the others
                postDelayed(edge, SCROLL_EVERY_MS);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (row != v) return false;
                y = e.getRawY();
                follow();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (row != v) return false;
                drop(e.getActionMasked() == MotionEvent.ACTION_UP);
                return true;
            default:
                return row == v;
        }
    }

    private void follow() {
        int step = rowHeight + gap, last = getChildCount() - 1;
        float by = y - startY + scroll.getScrollY() - startScroll;
        by = Math.max(-from * step, Math.min((last - from) * step, by));
        row.setTranslationY(by);
        int now = from + Math.round(by / step);
        if (now == to) return;
        to = now;
        for (int i = 0; i <= last; i++) {
            if (i == from) continue;
            int shift = i > from && i <= to ? -step : i < from && i >= to ? step : 0;
            getChildAt(i).animate().translationY(shift).setDuration(SLIDE_MS);
        }
    }

    private void drop(boolean keep) {
        View v = row;
        row = null;
        removeCallbacks(edge);
        v.setTranslationZ(0);
        if (!keep) {
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).animate().translationY(0).setDuration(SLIDE_MS);
            return;
        }
        v.animate().translationY((to - from) * (rowHeight + gap)).setDuration(SLIDE_MS);
        if (to == from) return;
        locked = true;
        done.moved(from, to);
    }

    private void scrollAtEdge() {
        if (row == null) return;
        int[] at = new int[2];
        scroll.getLocationOnScreen(at);
        int zone = a.dp(72);
        float over = y < at[1] + zone ? y - at[1] - zone : Math.max(0, y - at[1] - scroll.getHeight() + zone);
        if (over != 0) {
            scroll.scrollBy(0, (int) (Math.max(-zone, Math.min(zone, over)) * a.dp(10) / zone));
            a.touched(); // held still at the edge is not idle
            follow();
        }
        postDelayed(edge, SCROLL_EVERY_MS);
    }
}
