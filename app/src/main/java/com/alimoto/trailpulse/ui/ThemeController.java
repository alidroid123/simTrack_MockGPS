package com.alimoto.trailpulse.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.View;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.alimoto.trailpulse.data.AppPrefs;

/**
 * Tema terang/gelap dan tata letak edge-to-edge, dipakai semua Activity.
 *
 * - {@link #applyNightMode} menerapkan pilihan "Tema tampilan" (ikuti sistem,
 *   terang, gelap) - panggil SEBELUM super.onCreate().
 * - {@link #enableEdgeToEdge} membuat status bar transparan supaya header
 *   bergradasi tampil sampai ke tepi atas layar.
 * - {@link #applyInsets} memasang padding untuk status bar, bilah navigasi
 *   sistem, dan keyboard - karena jendela edge-to-edge tidak lagi diperkecil
 *   otomatis saat keyboard muncul.
 */
public final class ThemeController {

    private ThemeController() {}

    public static void applyNightMode(Context ctx) {
        int mode = new AppPrefs(ctx).themeMode();
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode);
        }
    }

    /** Ganti tema; Activity yang sedang terbuka dibuat ulang oleh AppCompat. */
    public static void setNightMode(Context ctx, int mode) {
        new AppPrefs(ctx).setThemeMode(mode);
        AppCompatDelegate.setDefaultNightMode(mode);
    }

    public static boolean isNight(Context ctx) {
        return (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * @param headerBehindStatusBar true bila yang ada di balik status bar adalah
     *        header bergradasi (ikon status bar putih); false bila latar halaman
     *        biasa (ikon mengikuti terang/gelap).
     */
    public static void enableEdgeToEdge(ComponentActivity a, boolean headerBehindStatusBar) {
        boolean night = isNight(a);
        SystemBarStyle status = headerBehindStatusBar || night
                ? SystemBarStyle.dark(Color.TRANSPARENT)
                : SystemBarStyle.light(Color.TRANSPARENT, 0x66000000);
        SystemBarStyle nav = night
                ? SystemBarStyle.dark(Color.TRANSPARENT)
                : SystemBarStyle.light(Color.TRANSPARENT, 0x66000000);
        EdgeToEdge.enable(a, status, nav);
    }

    /**
     * @param root      akar tata letak (menerima inset)
     * @param header    header bergradasi - dapat padding atas setinggi status bar
     * @param content   area isi - dapat padding kiri/kanan (mode lanskap/notch),
     *                  dan padding bawah bila tidak ada bottomBar
     * @param bottomBar bilah bawah (navigasi) - dapat padding bawah setinggi
     *                  bilah navigasi sistem; boleh null
     */
    public static void applyInsets(View root, View header, View content, @Nullable View bottomBar) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            boolean imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());

            header.setPadding(bars.left, bars.top, bars.right, 0);
            content.setPadding(bars.left, 0, bars.right,
                    bottomBar == null && !imeVisible ? bars.bottom : 0);
            if (bottomBar != null) {
                bottomBar.setPadding(bars.left, 0, bars.right, imeVisible ? 0 : bars.bottom);
            }
            // Keyboard: seluruh tata letak naik di atasnya, seperti adjustResize dulu.
            v.setPadding(0, 0, 0, imeVisible ? ime.bottom : 0);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /** Untuk layar tanpa header (mis. login): padding penuh di keempat sisi. */
    public static void applyInsetsPadding(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            boolean imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, imeVisible ? ime.bottom : bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }
}
