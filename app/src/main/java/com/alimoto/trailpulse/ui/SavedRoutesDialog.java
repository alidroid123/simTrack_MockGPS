package com.alimoto.trailpulse.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.RouteStore;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Daftar rute tersimpan: ketuk baris untuk memuat, tombol 🗑 di tiap baris
 * untuk menghapus (dengan konfirmasi), dan "Hapus semua". Dulu menghapus
 * cuma bisa lewat tekan-lama yang tidak terlihat sama sekali.
 */
public final class SavedRoutesDialog {

    public interface OnLoad { void load(RouteStore.Entry entry); }

    private SavedRoutesDialog() {}

    public static void show(Context ctx, RouteStore store, OnLoad onLoad) {
        List<RouteStore.Entry> routes = store.list();
        float density = ctx.getResources().getDisplayMetrics().density;

        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * density);
        list.setPadding(pad, Math.round(8 * density), pad, 0);

        TextView empty = new TextView(ctx);
        empty.setText("Belum ada rute tersimpan.\n\nDi halaman Rute, buat jalur lalu tekan "
                + "\"Pakai jalur\" - aplikasi menawarkan untuk menyimpannya dengan nama.");
        empty.setTextSize(14f);
        empty.setLineSpacing(0, 1.2f);
        empty.setTextColor(attr(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
        empty.setPadding(Math.round(8 * density), Math.round(8 * density), Math.round(8 * density), 0);
        empty.setVisibility(routes.isEmpty() ? View.VISIBLE : View.GONE);
        list.addView(empty);

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(list);

        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.action_favorites)
                .setView(scroll)
                .setNegativeButton("Tutup", null);
        if (!routes.isEmpty()) b.setNeutralButton("Hapus semua", null);
        AlertDialog dialog = b.create();

        for (RouteStore.Entry e : routes) {
            list.addView(row(ctx, density, e, () -> {
                dialog.dismiss();
                onLoad.load(e);
            }, rowView -> confirmDelete(ctx, e, () -> {
                store.delete(e.file);
                list.removeView(rowView);
                routes.remove(e);
                Toast.makeText(ctx, "Rute \"" + e.name + "\" dihapus.", Toast.LENGTH_SHORT).show();
                if (routes.isEmpty()) {
                    empty.setVisibility(View.VISIBLE);
                    View neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                    if (neutral != null) neutral.setVisibility(View.GONE);
                }
            })));
        }

        dialog.setOnShowListener(d -> {
            View neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (neutral == null) return;
            ((TextView) neutral).setTextColor(attr(ctx, com.google.android.material.R.attr.colorError));
            // Ditimpa supaya dialog daftar tidak langsung tertutup sebelum konfirmasi.
            neutral.setOnClickListener(v -> new MaterialAlertDialogBuilder(ctx)
                    .setTitle("Hapus semua rute tersimpan?")
                    .setMessage(routes.size() + " rute akan dihapus permanen. Jalur yang sedang "
                            + "aktif di halaman Rute tidak ikut terhapus.")
                    .setPositiveButton("Hapus semua", (dd, w) -> {
                        for (RouteStore.Entry e : routes) store.delete(e.file);
                        Toast.makeText(ctx, routes.size() + " rute dihapus.", Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    })
                    .setNegativeButton("Batal", null)
                    .show());
        });
        dialog.show();
    }

    private interface OnDelete { void delete(View row); }

    private static View row(Context ctx, float density, RouteStore.Entry e, Runnable onClick, OnDelete onDelete) {
        int accent = ContextCompat.getColor(ctx, R.color.brand);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = Math.round(10 * density);
        row.setPadding(p, p, Math.round(4 * density), p);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(14 * density);
        bg.setColor(ColorUtils.setAlphaComponent(accent, 22));
        row.setBackground(bg);
        row.setClickable(true);
        row.setFocusable(true);
        row.setForeground(ContextCompat.getDrawable(ctx, selectable(ctx)));
        row.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = Math.round(8 * density);
        row.setLayoutParams(rowLp);

        ImageView icon = new ImageView(ctx);
        icon.setImageResource(R.drawable.ic_route);
        icon.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColors(new int[]{
                ContextCompat.getColor(ctx, R.color.header_start),
                ContextCompat.getColor(ctx, R.color.header_end)});
        iconBg.setOrientation(GradientDrawable.Orientation.TL_BR);
        icon.setBackground(iconBg);
        int ip = Math.round(8 * density);
        icon.setPadding(ip, ip, ip, ip);
        int size = Math.round(40 * density);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(size, size);
        iconLp.setMarginEnd(Math.round(12 * density));
        row.addView(icon, iconLp);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(ctx);
        name.setText(e.name);
        name.setTextSize(15f);
        name.setTypeface(name.getTypeface(), Typeface.BOLD);
        name.setTextColor(attr(ctx, com.google.android.material.R.attr.colorOnSurface));
        texts.addView(name);
        TextView meta = new TextView(ctx);
        String when = e.savedAtMs > 0
                ? DateFormat.getMediumDateFormat(ctx).format(new Date(e.savedAtMs)) + " "
                  + DateFormat.getTimeFormat(ctx).format(new Date(e.savedAtMs))
                : "";
        meta.setText(String.format(Locale.US, "%.2f km%s", e.distanceM / 1000.0,
                when.isEmpty() ? "" : "  ·  " + when));
        meta.setTextSize(12.5f);
        meta.setTextColor(attr(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
        texts.addView(meta);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageButton del = new ImageButton(ctx);
        del.setImageResource(R.drawable.ic_delete);
        del.setImageTintList(ColorStateList.valueOf(attr(ctx, com.google.android.material.R.attr.colorError)));
        del.setBackgroundResource(selectableBorderless(ctx));
        del.setContentDescription("Hapus " + e.name);
        int bs = Math.round(44 * density);
        row.addView(del, new LinearLayout.LayoutParams(bs, bs));
        del.setOnClickListener(v -> onDelete.delete(row));
        return row;
    }

    private static void confirmDelete(Context ctx, RouteStore.Entry e, Runnable onConfirmed) {
        new MaterialAlertDialogBuilder(ctx)
                .setTitle("Hapus rute ini?")
                .setMessage("\"" + e.name + "\" akan dihapus permanen dari rute tersimpan.")
                .setPositiveButton("Hapus", (d, w) -> onConfirmed.run())
                .setNegativeButton("Batal", null)
                .show();
    }

    private static int attr(Context ctx, int attr) {
        TypedValue tv = new TypedValue();
        ctx.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private static int selectable(Context ctx) {
        TypedValue tv = new TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private static int selectableBorderless(Context ctx) {
        TypedValue tv = new TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        return tv.resourceId;
    }
}
