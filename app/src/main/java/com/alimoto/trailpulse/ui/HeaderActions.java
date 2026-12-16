package com.alimoto.trailpulse.ui;

import android.content.Context;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.widget.TooltipCompat;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.AppPrefs;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Tombol header bersama untuk semua layar: ikon + label kecil di bawahnya
 * (layout toolbar_action_labeled), dan pemilih tema yang sama di mana pun
 * tombol "Tema" ditekan.
 */
public final class HeaderActions {

    private HeaderActions() {}

    /** Pasang ikon + label pada satu item menu header; null bila item tidak ada. */
    @Nullable
    public static View setup(Toolbar toolbar, int itemId, int iconRes, String label,
                             View.OnClickListener onClick) {
        MenuItem item = toolbar.getMenu().findItem(itemId);
        if (item == null || item.getActionView() == null) return null;
        View v = item.getActionView();
        ((ImageView) v.findViewById(R.id.labeled_icon)).setImageResource(iconRes);
        ((TextView) v.findViewById(R.id.labeled_text)).setText(label);
        v.setContentDescription(label);
        TooltipCompat.setTooltipText(v, label);
        v.setOnClickListener(onClick);
        return v;
    }

    /** Pilihan tema: ikuti sistem / terang / gelap. AppCompat membuat ulang
     *  Activity yang terbuka, jadi warna langsung berganti. */
    public static void showThemeChooser(Context ctx) {
        AppPrefs prefs = new AppPrefs(ctx);
        int[] modes = {
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                AppCompatDelegate.MODE_NIGHT_NO,
                AppCompatDelegate.MODE_NIGHT_YES };
        String[] labels = {
                "🌗  " + ctx.getString(R.string.theme_system),
                "☀️  " + ctx.getString(R.string.theme_light),
                "🌙  " + ctx.getString(R.string.theme_dark) };
        int current = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i] == prefs.themeMode()) current = i;
        new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.action_theme)
                .setSingleChoiceItems(labels, current, (d, which) -> {
                    d.dismiss();
                    if (modes[which] != prefs.themeMode()) ThemeController.setNightMode(ctx, modes[which]);
                })
                .setNegativeButton("Batal", null)
                .show();
    }
}
