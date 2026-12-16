package com.alimoto.trailpulse.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

/**
 * Baris aksi tetap di bagian bawah layar: ikon dengan label pendek di
 * bawahnya, dibagi rata selebar layar.
 *
 * Menggantikan tumpukan tombol mengambang yang dulu dipakai di peta dan tab
 * Simulasi. Dua masalah yang diselesaikan: tombol mengambang menutupi isi
 * layar (persis bagian peta yang sedang dilihat), dan ikon tanpa label
 * memaksa pengguna menebak fungsinya - baru ketahuan setelah ditekan.
 *
 * Semua item punya bobot sama, jadi lima aksi masih muat di layar 360dp
 * tanpa perlu digulir.
 */
public class BottomActionBar extends LinearLayout {

    /** Peran visual item - menentukan warna ikon & labelnya. */
    public enum Style { NORMAL, PRIMARY, DANGER }

    /** Pegangan ke satu item supaya pemanggil bisa mengubahnya belakangan
     *  (mis. tombol yang berganti antara Putar dan Hentikan). */
    public class Item {
        public final View root;
        private final ImageView icon;
        private final TextView label;
        private final Style style;
        private boolean active;

        Item(View root, ImageView icon, TextView label, Style style) {
            this.root = root;
            this.icon = icon;
            this.label = label;
            this.style = style;
        }

        public void setIcon(int iconRes) { icon.setImageResource(iconRes); }

        public void setLabel(CharSequence text) {
            label.setText(text);
            root.setContentDescription(text);
        }

        /** Tandai item sebagai sedang menyala (mis. mode gambar bebas aktif). */
        public void setActive(boolean on) {
            boolean wasActive = active;
            active = on;
            applyTint();
            // Efek "pop" kecil hanya saat baru saja MENYALA - transisi ke mati
            // tidak perlu animasi, cukup warnanya kembali netral.
            if (on && !wasActive) {
                root.setScaleX(0.85f);
                root.setScaleY(0.85f);
                root.animate().scaleX(1f).scaleY(1f)
                        .setDuration(260)
                        .setInterpolator(new OvershootInterpolator(3.2f))
                        .start();
            }
        }

        public void setItemEnabled(boolean enabled) {
            root.setEnabled(enabled);
            root.setAlpha(enabled ? 1f : 0.38f);
        }

        void applyTint() {
            int color;
            if (active) color = attrColor(com.google.android.material.R.attr.colorPrimary, 0xFF0A7AFF);
            else if (style == Style.PRIMARY) color = attrColor(com.google.android.material.R.attr.colorPrimary, 0xFF0A7AFF);
            else if (style == Style.DANGER) color = attrColor(com.google.android.material.R.attr.colorError, 0xFFE5484D);
            else color = attrColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF5A5F66);
            // Item PRIMARY: ikon putih di atas lingkaran bergradasi brand.
            icon.setColorFilter(style == Style.PRIMARY && !active ? 0xFFFFFFFF : color);
            label.setTextColor(color);
            if (style == Style.PRIMARY) label.setTypeface(label.getTypeface(), android.graphics.Typeface.BOLD);

            // Item aktif dapat "pil" latar berwarna lembut supaya statusnya
            // kelihatan sekilas tanpa membaca label - bukan cuma dari warna
            // ikon yang gampang terlewat di sudut mata.
            if (active) {
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(dp(16));
                pill.setColor(ColorUtils.setAlphaComponent(color, 34));
                Drawable bg = Build.VERSION.SDK_INT >= 21
                        ? new RippleDrawable(ColorStateList.valueOf(
                                ColorUtils.setAlphaComponent(color, 70)), pill, null)
                        : pill;
                root.setBackground(bg);
            } else {
                root.setBackgroundResource(selectableItemBackground());
            }
        }
    }

    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public BottomActionBar(Context c) { this(c, null); }

    public BottomActionBar(Context c, @Nullable AttributeSet a) {
        super(c, a);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackgroundColor(attrColor(com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFFFFFFFF));
        // ViewGroup melewati onDraw kecuali diminta - tanpa ini garis pemisah
        // di tepi atas tidak pernah tergambar.
        setWillNotDraw(false);
        dividerPaint.setStrokeWidth(dp(1));
        dividerPaint.setColor(attrColor(
                com.google.android.material.R.attr.colorOutlineVariant, 0x22000000));
    }

    public Item add(int iconRes, CharSequence label, Style style, OnClickListener onClick) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(4), dp(8), dp(4), dp(8));
        box.setMinimumHeight(dp(58));
        box.setClickable(true);
        box.setFocusable(true);
        box.setBackgroundResource(selectableItemBackground());
        box.setContentDescription(label);
        box.setOnClickListener(onClick);
        // Umpan balik taktil visual: sedikit mengecil saat ditekan, kembali
        // saat dilepas - ripple bawaan saja kurang terasa untuk aksi penting
        // seperti Putar/Hentikan. return false supaya klik tetap diteruskan.
        box.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.90f).scaleY(0.90f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                    break;
            }
            return false;
        });

        ImageView iv = new ImageView(getContext());
        iv.setImageResource(iconRes);
        LinearLayout.LayoutParams ivLp;
        if (style == Style.PRIMARY) {
            GradientDrawable circle = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{
                    androidx.core.content.ContextCompat.getColor(getContext(), com.alimoto.trailpulse.R.color.header_start),
                    androidx.core.content.ContextCompat.getColor(getContext(), com.alimoto.trailpulse.R.color.header_end)});
            circle.setShape(GradientDrawable.OVAL);
            iv.setBackground(circle);
            iv.setPadding(dp(8), dp(8), dp(8), dp(8));
            iv.setElevation(dp(3));
            ivLp = new LinearLayout.LayoutParams(dp(40), dp(40));
            box.setPadding(dp(4), dp(4), dp(4), dp(6));
        } else {
            ivLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        }
        box.addView(iv, ivLp);

        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextSize(10.5f);
        // Dua baris: label seperti "Pulang-pergi" tidak muat satu baris pada
        // lebar 1/5 layar 360dp, dan dipotong "Pulang-pe..." lebih buruk
        // daripada dibungkus.
        tv.setMaxLines(2);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.topMargin = dp(3);
        box.addView(tv, tvLp);

        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        addView(box, boxLp);

        Item item = new Item(box, iv, tv, style);
        item.applyTint();
        return item;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawLine(0, 0, getWidth(), 0, dividerPaint);
    }

    private int selectableItemBackground() {
        TypedValue tv = new TypedValue();
        getContext().getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private int attrColor(int attr, int fallback) {
        TypedValue tv = new TypedValue();
        boolean ok = getContext().getTheme().resolveAttribute(attr, tv, true);
        if (!ok) return fallback;
        if (tv.resourceId != 0) {
            try {
                return androidx.core.content.ContextCompat.getColor(getContext(), tv.resourceId);
            } catch (Exception ignored) { }
        }
        return tv.data != 0 ? tv.data : fallback;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
