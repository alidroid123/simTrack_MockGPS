package com.alimoto.simtracklab.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;

import androidx.annotation.Nullable;

/**
 * HorizontalScrollView yang tetap bisa digeser walau berada di dalam
 * ViewPager2 (tab).
 *
 * Sebuah OnTouchListener biasa di HorizontalScrollView tidak cukup: kalau
 * jari mulai tepat di atas salah satu tombol anak, event ACTION_DOWN
 * langsung diteruskan ke tombol itu dan tidak pernah lewat dispatchTouchEvent
 * milik ScrollView ini, jadi listener itu tidak pernah terpanggil.
 * onInterceptTouchEvent, sebaliknya, SELALU dipanggil pada setiap gestur
 * yang lewat ViewGroup ini, apa pun anak yang akhirnya menanganinya - jadi di
 * situlah tempat yang tepat untuk memberi tahu ViewPager2 supaya tidak
 * mencuri gestur geser horizontal ini.
 */
public class NoInterceptHorizontalScrollView extends HorizontalScrollView {

    public NoInterceptHorizontalScrollView(Context context) { super(context); }

    public NoInterceptHorizontalScrollView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }
}
