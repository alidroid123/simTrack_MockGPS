package com.alimoto.trailpulse.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.alimoto.trailpulse.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider.OnChangeListener;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;
import java.util.Locale;

/**
 * Pembangun form programatik.
 *
 * Form profil atlet dan setelan simulasi punya puluhan kolom yang bentuknya
 * seragam. Menulisnya di XML berarti ratusan baris berulang plus puluhan id
 * yang harus dicocokkan manual. Dibangun dari kode, satu baris cukup untuk
 * satu kolom, dan tipe datanya ikut terjaga.
 *
 * Setiap {@link #header(String)} membuka MaterialCardView baru dan
 * memindahkan "wadah aktif" ke dalamnya - semua widget berikutnya masuk ke
 * kartu itu sampai header berikutnya dipanggil. Jadi satu form panjang
 * otomatis terbagi jadi beberapa kartu terpisah tanpa pemanggil form perlu
 * tahu soal itu.
 */
public class FormBuilder {

    public enum ButtonStyle { FILLED, TONAL, OUTLINED }

    /**
     * Palet warna kategori - satu warna berbeda per section, berputar
     * berurutan setiap {@link #header(String)} dipanggil. Bikin form panjang
     * lebih mudah dipilah mata sekaligus terasa lebih hidup daripada satu
     * colorPrimary yang sama untuk semua judul section.
     */
    private static final int[] CATEGORY_COLORS = {
            R.color.cat_1, R.color.cat_2, R.color.cat_3, R.color.cat_4,
            R.color.cat_5, R.color.cat_6, R.color.cat_7,
    };

    private final Context ctx;
    private final LinearLayout root;
    private final float density;
    private LinearLayout current;
    private int sectionCount = 0;
    /** Warna aksen section yang sedang aktif - dipakai slider/toggle/tombol
     *  di bawah header supaya satu section terasa jadi satu kesatuan warna. */
    private int accent;

    public FormBuilder(Context ctx, LinearLayout root) {
        this.ctx = ctx;
        this.root = root;
        this.current = root;
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.accent = resolveAttrColor(com.google.android.material.R.attr.colorPrimary);
    }

    public int dp(float v) { return Math.round(v * density); }

    // ------------------------------------------------------------- sections

    public TextView header(String text) {
        accent = ContextCompat.getColor(ctx, CATEGORY_COLORS[sectionCount % CATEGORY_COLORS.length]);
        int myIndex = sectionCount++;
        boolean night = ThemeController.isNight(ctx);

        // Kartu permukaan "melayang" di atas latar halaman: bayangan halus di
        // tema terang, garis tepi berwarna di tema gelap (bayangan tidak
        // terlihat di atas latar gelap). Bagian atas kartu diberi pendar
        // warna section supaya tiap kartu punya identitas warna sendiri.
        MaterialCardView card = new MaterialCardView(ctx, null,
                com.google.android.material.R.attr.materialCardViewElevatedStyle);
        card.setRadius(dp(22));
        card.setCardElevation(night ? 0 : dp(3));
        card.setStrokeWidth(night ? dp(1) : 0);
        card.setStrokeColor(ColorUtils.setAlphaComponent(accent, 70));
        card.setCardBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorSurface));
        LinearLayout.LayoutParams cardLp = matchWrap();
        cardLp.topMargin = dp(14);
        cardLp.leftMargin = dp(2);
        cardLp.rightMargin = dp(2);
        cardLp.bottomMargin = dp(2);
        root.addView(card, cardLp);
        animateIn(card, myIndex);

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(dp(18), dp(16), dp(18), dp(20));
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{ ColorUtils.setAlphaComponent(accent, night ? 46 : 34),
                           ColorUtils.setAlphaComponent(accent, 0) });
        glow.setCornerRadii(new float[]{ dp(22), dp(22), dp(22), dp(22), 0, 0, 0, 0 });
        inner.setBackground(glow);
        card.addView(inner, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        current = inner;

        // Judul ditulis pemanggil sebagai "<emoji> Judul" - emoji dipisah ke
        // badge bulat bergradasi warna section.
        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        current.addView(titleRow, matchWrap());

        int sp = text.indexOf(' ');
        String emoji = sp > 0 ? text.substring(0, sp) : "";
        String title = sp > 0 ? text.substring(sp + 1).trim() : text;

        if (!emoji.isEmpty()) {
            TextView badge = new TextView(ctx);
            badge.setText(emoji);
            badge.setTextSize(17f);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable badgeBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{ ColorUtils.setAlphaComponent(accent, 90),
                               ColorUtils.setAlphaComponent(accent, 35) });
            badgeBg.setShape(GradientDrawable.OVAL);
            badge.setBackground(badgeBg);
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(38), dp(38));
            badgeLp.setMarginEnd(dp(12));
            titleRow.addView(badge, badgeLp);
        }

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(16.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface));
        titleCol.addView(tv);
        View underline = new View(ctx);
        GradientDrawable ul = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ accent, ColorUtils.setAlphaComponent(accent, 0) });
        ul.setCornerRadius(dp(2));
        underline.setBackground(ul);
        LinearLayout.LayoutParams ulLp = new LinearLayout.LayoutParams(dp(44), dp(3));
        ulLp.topMargin = dp(4);
        titleCol.addView(underline, ulLp);
        titleRow.addView(titleCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return tv;
    }

    /** Pegangan banner hero - judul & subjudulnya bisa diperbarui. */
    public static class Hero {
        public final View view;
        public final TextView title, subtitle;
        Hero(View view, TextView title, TextView subtitle) {
            this.view = view; this.title = title; this.subtitle = subtitle;
        }
        public void setTitle(CharSequence t) { title.setText(t); }
        public void setSubtitle(CharSequence t) {
            subtitle.setText(t);
            subtitle.setVisibility(t == null || t.length() == 0 ? View.GONE : View.VISIBLE);
        }
    }

    /**
     * Banner bergradasi di puncak halaman: judul besar, subjudul ringkas
     * (mis. status sesi), emoji dalam lingkaran, dan dua lingkaran dekoratif.
     * Dipasang langsung ke akar form, bukan ke dalam kartu section.
     */
    public Hero hero(String emoji, String title, String subtitle, int startColorRes, int endColorRes) {
        int start = ContextCompat.getColor(ctx, startColorRes);
        int end = ContextCompat.getColor(ctx, endColorRes);

        MaterialCardView card = new MaterialCardView(ctx, null,
                com.google.android.material.R.attr.materialCardViewElevatedStyle);
        card.setRadius(dp(26));
        card.setCardElevation(ThemeController.isNight(ctx) ? 0 : dp(5));
        card.setStrokeWidth(0);
        LinearLayout.LayoutParams cardLp = matchWrap();
        cardLp.topMargin = dp(12);
        cardLp.leftMargin = dp(2);
        cardLp.rightMargin = dp(2);
        cardLp.bottomMargin = dp(4);
        root.addView(card, cardLp);
        animateIn(card, 0);

        android.widget.FrameLayout frame = new android.widget.FrameLayout(ctx);
        frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{ start, end }));
        card.addView(frame, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Lingkaran dekoratif setengah keluar dari kartu (terpotong sudutnya).
        frame.addView(circle(0x24FFFFFF), decoLp(dp(150), Gravity.TOP | Gravity.END, -dp(40), -dp(60)));
        frame.addView(circle(0x18FFFFFF), decoLp(dp(90), Gravity.BOTTOM | Gravity.END, -dp(45), dp(70)));

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(20), dp(18), dp(20));
        frame.addView(row, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(23f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setTextColor(0xFFFFFFFF);
        texts.addView(t);
        TextView st = new TextView(ctx);
        st.setTextSize(13.5f);
        st.setLineSpacing(0, 1.15f);
        st.setTextColor(0xEBFFFFFF);
        LinearLayout.LayoutParams stLp = matchWrap();
        stLp.topMargin = dp(4);
        texts.addView(st, stLp);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (emoji != null && !emoji.isEmpty()) {
            TextView badge = new TextView(ctx);
            badge.setText(emoji);
            badge.setTextSize(28f);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0x33FFFFFF);
            bg.setStroke(dp(2), 0x55FFFFFF);
            badge.setBackground(bg);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(62), dp(62));
            bLp.setMarginStart(dp(12));
            row.addView(badge, bLp);
            // Tiga denyut pelan saat halaman dibangun - tidak terus-menerus,
            // supaya halaman yang tersembunyi tidak menghabiskan baterai.
            android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofPropertyValuesHolder(badge,
                    android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.1f, 1f),
                    android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.1f, 1f));
            pulse.setDuration(900);
            pulse.setRepeatCount(2);
            pulse.setStartDelay(350);
            pulse.start();
            badge.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { }
                @Override public void onViewDetachedFromWindow(View v) { pulse.cancel(); }
            });
        }

        Hero h = new Hero(card, t, st);
        h.setSubtitle(subtitle);
        return h;
    }

    private View circle(int color) {
        View v = new View(ctx);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        v.setBackground(d);
        return v;
    }

    /** Margin vertikal (atas untuk TOP, bawah untuk BOTTOM) dan margin akhir;
     *  nilai negatif menggeser lingkaran keluar dari kartu. */
    private android.widget.FrameLayout.LayoutParams decoLp(int size, int gravity, int vertical, int end) {
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(size, size, gravity);
        if ((gravity & Gravity.BOTTOM) == Gravity.BOTTOM) lp.bottomMargin = vertical;
        else lp.topMargin = vertical;
        lp.setMarginEnd(end);
        return lp;
    }

    /** Warna aksen section aktif saat ini - dipakai widget lain yang ingin
     *  ikut selaras warna (mis. kartu custom yang ditambah lewat {@link #addView}). */
    public int currentAccent() { return accent; }

    /** Animasi masuk halus + staggered per section, supaya tab yang baru
     *  dibuka terasa "hidup" alih-alih semua kartu muncul sekaligus statis.
     *  Ditutup pada 6 section pertama supaya form panjang (mis. tab Sistem)
     *  tidak terasa lambat menunggu kartu terakhir muncul. */
    private void animateIn(View v, int index) {
        v.setAlpha(0f);
        v.setTranslationY(dp(14));
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(Math.min(index, 6) * 55L)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /**
     * Panjang teks catatan (karakter) sebelum diringkas otomatis.
     *
     * Form di aplikasi ini penuh paragraf penjelasan, dan menumpuknya utuh
     * membuat kolom setelan yang sebenarnya dicari pengguna terdorong jauh ke
     * bawah. Yang panjang diringkas jadi dua baris; isinya tetap ada, tinggal
     * diketuk.
     */
    private static final int NOTE_COLLAPSE_CHARS = 150;

    public TextView note(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setLineSpacing(0, 1.2f);
        tv.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(8);
        current.addView(tv, lp);
        if (text != null && text.length() > NOTE_COLLAPSE_CHARS) collapse(tv);
        return tv;
    }

    /** Ringkas jadi dua baris + penanda "Selengkapnya" yang bisa diketuk. */
    private void collapse(TextView tv) {
        tv.setMaxLines(2);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);

        TextView more = new TextView(ctx);
        more.setText("Selengkapnya");
        more.setTextSize(12f);
        more.setTypeface(more.getTypeface(), Typeface.BOLD);
        more.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorPrimary));
        more.setPadding(0, dp(4), 0, dp(2));
        current.addView(more, matchWrap());

        final boolean[] expanded = {false};
        View.OnClickListener toggle = v -> {
            expanded[0] = !expanded[0];
            tv.setMaxLines(expanded[0] ? Integer.MAX_VALUE : 2);
            more.setText(expanded[0] ? "Ringkas" : "Selengkapnya");
        };
        more.setOnClickListener(toggle);
        tv.setOnClickListener(toggle);
    }

    /**
     * Catatan bertinta warna untuk hal yang tidak boleh terlewat begitu saja
     * di antara note teknis biasa - dampak yang meluas ke aplikasi lain,
     * perubahan yang terlihat perangkat lain, atau pelanggaran ketentuan
     * layanan pihak ketiga. {@code warning=false} dipakai untuk info penting
     * yang netral (bukan peringatan risiko).
     */
    public TextView calloutNote(String text, boolean warning) {
        MaterialCardView card = new MaterialCardView(ctx, null,
                com.google.android.material.R.attr.materialCardViewFilledStyle);
        card.setRadius(dp(12));
        card.setCardBackgroundColor(resolveAttrColor(warning
                ? com.google.android.material.R.attr.colorErrorContainer
                : com.google.android.material.R.attr.colorSecondaryContainer));
        LinearLayout.LayoutParams cardLp = matchWrap();
        cardLp.topMargin = dp(10);
        current.addView(card, cardLp);

        TextView tv = new TextView(ctx);
        tv.setText((warning ? "⚠️ " : "ℹ️ ") + text);
        tv.setTextSize(12.5f);
        tv.setLineSpacing(0, 1.2f);
        tv.setTextColor(resolveAttrColor(warning
                ? com.google.android.material.R.attr.colorOnErrorContainer
                : com.google.android.material.R.attr.colorOnSecondaryContainer));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.addView(tv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    // ---------------------------------------------------------------- input

    public TextInputEditText text(String label, String value) {
        return input(label, value, InputType.TYPE_CLASS_TEXT);
    }

    public TextInputEditText number(String label, String value, boolean decimal) {
        return input(label, value, InputType.TYPE_CLASS_NUMBER
                | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
    }

    private TextInputEditText input(String label, String value, int inputType) {
        TextInputLayout til = new TextInputLayout(ctx, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(label);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(14);
        current.addView(til, lp);

        TextInputEditText et = new TextInputEditText(til.getContext());
        et.setText(value);
        et.setSingleLine(true);
        et.setInputType(inputType);
        til.addView(et);
        return et;
    }

    /** Dropdown Material (exposed dropdown menu) - API mirip Spinner lama. */
    public static class Dropdown {
        public final AutoCompleteTextView view;
        private List<String> options;
        private int selected;
        public Runnable onChange;

        Dropdown(AutoCompleteTextView view, List<String> options, int selected) {
            this.view = view; this.options = options; this.selected = selected;
        }

        public int getSelectedItemPosition() { return selected; }

        public void setSelection(int pos) {
            if (pos < 0 || pos >= options.size()) return;
            selected = pos;
            view.setText(options.get(pos), false);
        }

        /**
         * Ganti seluruh daftar opsi di tempat (mis. "Pola usaha" difilter
         * ulang saat "Jenis" aktivitas berubah), tanpa memicu {@link #onChange}
         * - pemanggil yang tahu apakah efek sampingnya (recollect config, dst.)
         * perlu dijalankan atau tidak.
         */
        public void setOptions(List<String> newOptions, int selectedIndex) {
            options = newOptions;
            ArrayAdapter<String> ad = new ArrayAdapter<>(
                    view.getContext(), android.R.layout.simple_list_item_1, newOptions);
            view.setAdapter(ad);
            selected = (selectedIndex >= 0 && selectedIndex < newOptions.size()) ? selectedIndex : 0;
            view.setText(newOptions.isEmpty() ? "" : newOptions.get(selected), false);
        }
    }

    public Dropdown spinner(String label, List<String> options, int selectedIndex) {
        TextInputLayout til = new TextInputLayout(ctx, null,
                com.google.android.material.R.attr.textInputOutlinedExposedDropdownMenuStyle);
        til.setHint(label);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(14);
        current.addView(til, lp);

        AutoCompleteTextView actv = new AutoCompleteTextView(til.getContext());
        actv.setInputType(InputType.TYPE_NULL);
        actv.setKeyListener(null);
        ArrayAdapter<String> ad = new ArrayAdapter<>(ctx, android.R.layout.simple_list_item_1, options);
        actv.setAdapter(ad);
        til.addView(actv);

        int clamped = (selectedIndex >= 0 && selectedIndex < options.size()) ? selectedIndex : 0;
        Dropdown d = new Dropdown(actv, options, clamped);
        if (!options.isEmpty()) actv.setText(options.get(clamped), false);
        actv.setOnItemClickListener((parent, view, position, id) -> {
            d.setSelection(position);
            if (d.onChange != null) d.onChange.run();
        });
        return d;
    }

    public MaterialSwitch toggle(String label, boolean checked) {
        MaterialSwitch sw = new MaterialSwitch(ctx);
        sw.setText(label);
        sw.setChecked(checked);
        sw.setTextSize(15f);
        // Sasaran sentuh minimal 48dp: teks sakelar sering dua baris dan
        // tanpa ini area ketuknya jadi setipis barisnya.
        sw.setMinHeight(dp(48));
        sw.setGravity(Gravity.CENTER_VERTICAL);

        // Thumb/track memakai warna section, bukan colorPrimary seragam -
        // sakelar yang menyala jadi ikut "berbicara" warna bagiannya sendiri.
        int accentNow = accent;
        int offThumb = resolveAttrColor(com.google.android.material.R.attr.colorOutline);
        int offTrack = resolveAttrColor(com.google.android.material.R.attr.colorSurfaceVariant);
        int[][] states = { { android.R.attr.state_checked }, { -android.R.attr.state_checked } };
        sw.setThumbTintList(new ColorStateList(states, new int[]{ accentNow, offThumb }));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{ ColorUtils.setAlphaComponent(accentNow, 130), offTrack }));

        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(14);
        current.addView(sw, lp);
        return sw;
    }

    /** Slider Material dengan nilai desimal; angkanya ikut diperbarui saat digeser. */
    public static class Slider {
        public final com.google.android.material.slider.Slider bar;
        private final TextView valueView;
        private final double min, max;
        private final int steps;
        private final String unit;
        private final int decimals;

        Slider(com.google.android.material.slider.Slider bar, TextView valueView, double min, double max,
               int steps, String unit, int decimals) {
            this.bar = bar; this.valueView = valueView; this.min = min; this.max = max;
            this.steps = steps; this.unit = unit; this.decimals = decimals;
        }

        public double value() {
            return min + (max - min) * bar.getValue() / steps;
        }

        public void setValue(double v) {
            double clamped = Math.max(min, Math.min(max, v));
            bar.setValue((float) Math.round((clamped - min) / (max - min) * steps));
        }

        String renderValue() {
            return String.format(Locale.US, "%." + decimals + "f", value()) + unit;
        }
    }

    public Slider slider(String label, double min, double max, double value,
                         int steps, String unit, int decimals) {
        // Nama di kiri, angka tebal di kanan. Sebelumnya keduanya disambung
        // jadi satu baris ("Suhu: 28 C") sehingga mata harus membaca sampai
        // ujung kalimat untuk menemukan angkanya di form dengan belasan slider.
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(16), 0, dp(2));
        current.addView(row, matchWrap());

        TextView name = new TextView(ctx);
        name.setText(label);
        name.setTextSize(13.5f);
        name.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface));
        row.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valueView = new TextView(ctx);
        valueView.setTextSize(13.5f);
        valueView.setTypeface(valueView.getTypeface(), Typeface.BOLD);
        valueView.setTextColor(accent);
        valueView.setPadding(dp(8), 0, 0, 0);
        row.addView(valueView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        com.google.android.material.slider.Slider bar = new com.google.android.material.slider.Slider(ctx);
        bar.setValueFrom(0f);
        bar.setValueTo(steps);
        bar.setStepSize(1f);
        // Track/thumb/halo memakai warna section aktif - satu slider merah
        // jambu di antara sekian slider biru langsung menandakan section
        // mana yang sedang disentuh, tanpa harus melirik judul kartu.
        bar.setTrackActiveTintList(ColorStateList.valueOf(accent));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setHaloTintList(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 60)));
        // unit ditempel SETELAH format, bukan disisipkan ke dalam pola -
        // beberapa unit ("%", dll) mengandung karakter yang berarti khusus
        // bagi Formatter, dan Formatter tidak tahu bedanya dari placeholder.
        bar.setLabelFormatter(v -> String.format(Locale.US,
                "%." + decimals + "f", min + (max - min) * v / steps) + unit);
        current.addView(bar, matchWrap());

        Slider s = new Slider(bar, valueView, min, max, steps, unit, decimals);
        s.setValue(value);
        valueView.setText(s.renderValue());
        bar.addOnChangeListener((OnChangeListener) (slider, v, fromUser) -> {
            valueView.setText(s.renderValue());
            if (onSliderChanged != null) onSliderChanged.run();
        });
        return s;
    }

    /** Dipanggil setiap slider bergerak - dipakai untuk pratinjau langsung. */
    public Runnable onSliderChanged;

    public MaterialButton button(String text, View.OnClickListener onClick) {
        return button(text, 0, ButtonStyle.OUTLINED, onClick);
    }

    public MaterialButton button(String text, ButtonStyle style, View.OnClickListener onClick) {
        return button(text, 0, style, onClick);
    }

    public MaterialButton button(String text, int iconRes, ButtonStyle style, View.OnClickListener onClick) {
        MaterialButton b;
        switch (style) {
            case FILLED:
                b = new MaterialButton(ctx);
                break;
            case TONAL:
                // Tidak ada theme-attr pintas untuk tombol tonal seperti
                // halnya materialButtonOutlinedStyle - ditiru manual di atas
                // tombol filled dasar (tint kontainer sekunder + tanpa
                // elevasi) supaya tidak bergantung pada resolusi style
                // resource programatik yang rawan meleset.
                b = new MaterialButton(ctx);
                b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer)));
                b.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer));
                b.setIconTint(android.content.res.ColorStateList.valueOf(
                        resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer)));
                b.setElevation(0);
                break;
            case OUTLINED:
            default:
                b = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
                // Tombol OUTLINED dipakai untuk aksi sekunder per-section
                // ("Cek kesiapan", "Ambil dari titik Mock Lokasi", dst.) -
                // warna section membuatnya terasa menyatu dengan kartunya,
                // bukan abu-abu generik yang sama di semua tempat.
                b.setStrokeColor(ColorStateList.valueOf(accent));
                b.setTextColor(accent);
                b.setIconTint(ColorStateList.valueOf(accent));
        }
        b.setText(text);
        b.setAllCaps(false);
        b.setMinHeight(dp(48));
        if (iconRes != 0) {
            b.setIconResource(iconRes);
            b.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        }
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(12);
        current.addView(b, lp);
        b.setOnClickListener(onClick);
        // Micro-interaction: mengecil sedikit saat ditekan. Ripple bawaan
        // Material sudah ada, tapi baru terlihat SETELAH jari diangkat -
        // efek skala ini memberi umpan balik seketika saat jari masih menekan.
        b.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                    break;
            }
            return false;
        });
        return b;
    }

    public TextView readout(String initial) {
        MaterialCardView card = new MaterialCardView(ctx, null,
                com.google.android.material.R.attr.materialCardViewFilledStyle);
        card.setRadius(dp(16));
        // Latar bertinta warna section, dengan garis aksen tipis di kiri.
        card.setCardBackgroundColor(ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(accent, 30),
                resolveAttrColor(com.google.android.material.R.attr.colorSurface)));
        card.setStrokeWidth(0);
        LinearLayout.LayoutParams cardLp = matchWrap();
        cardLp.topMargin = dp(14);
        current.addView(card, cardLp);

        View stripe = new View(ctx);
        stripe.setBackgroundColor(accent);
        card.addView(stripe, new ViewGroup.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT));

        TextView tv = new TextView(ctx);
        tv.setText(initial);
        tv.setTextSize(13.5f);
        tv.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface));
        tv.setLineSpacing(0, 1.25f);
        tv.setPadding(dp(18), dp(14), dp(14), dp(14));
        card.addView(tv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    // ------------------------------------------------------------ stat tiles

    /**
     * Grid kartu angka kecil, 3 per baris. Argumen berpasangan: label,
     * nilai, label, nilai, ...
     *
     * Kirim {@code target = null} untuk membuat kontainer baru (dipasang
     * otomatis ke form) - simpan LinearLayout yang dikembalikan, lalu kirim
     * balik sebagai {@code target} di pemanggilan berikutnya supaya nilai
     * yang berubah membangun ulang isinya sendiri, bukan menumpuk di bawah
     * grid lama.
     */
    public LinearLayout statTiles(LinearLayout target, String... labelsAndValues) {
        LinearLayout box = target != null ? target : newContainer();
        box.removeAllViews();
        LinearLayout row = null;
        int col = 0, perRow = 3, tileIndex = 0;
        for (int i = 0; i + 1 < labelsAndValues.length; i += 2) {
            if (col == 0) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowLp = matchWrap();
                rowLp.topMargin = dp(8);
                box.addView(row, rowLp);
            }
            LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (col < perRow - 1) tileLp.setMarginEnd(dp(8));
            row.addView(statTile(labelsAndValues[i], labelsAndValues[i + 1], tileIndex++), tileLp);
            col = (col + 1) % perRow;
        }
        return box;
    }

    private LinearLayout newContainer() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(4);
        current.addView(box, lp);
        return box;
    }

    /** Setiap tile mendapat warna berbeda dari {@link #CATEGORY_COLORS}, dipetik
     *  lewat {@code colorIndex} - deretan angka jadi lebih hidup dan lebih
     *  mudah dibedakan sekilas daripada semua kartu abu-abu seragam. */
    private View statTile(String label, String value, int colorIndex) {
        int tileColor = ContextCompat.getColor(ctx, CATEGORY_COLORS[colorIndex % CATEGORY_COLORS.length]);

        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ ColorUtils.setAlphaComponent(tileColor, 64),
                           ColorUtils.setAlphaComponent(tileColor, 18) });
        bg.setCornerRadius(dp(16));
        box.setBackground(bg);

        TextView val = new TextView(ctx);
        val.setText(value);
        val.setTextSize(16.5f);
        val.setTypeface(val.getTypeface(), Typeface.BOLD);
        val.setTextColor(tileColor);
        val.setSingleLine(true);
        box.addView(val);

        TextView lab = new TextView(ctx);
        lab.setText(label);
        lab.setTextSize(11f);
        lab.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        box.addView(lab);
        return box;
    }

    // --------------------------------------------------------------- zonebar

    private static final int[] ZONE_COLOR_RES = {
            R.color.zone1, R.color.zone2, R.color.zone3, R.color.zone4, R.color.zone5
    };

    /**
     * Bar horizontal 5 segmen (zona HR) proporsional terhadap waktu, plus
     * legenda persentase. Sama seperti {@link #statTiles}: kirim ulang
     * LinearLayout yang dikembalikan sebagai {@code target} supaya
     * pembaruan berikutnya membangun ulang di tempat yang sama.
     */
    public LinearLayout zoneBar(LinearLayout target, double[] zoneSeconds, String[] zoneLabels) {
        LinearLayout box = target != null ? target : newContainer();
        box.removeAllViews();

        double total = 0;
        for (double d : zoneSeconds) total += d;
        boolean hasData = total > 0;
        if (!hasData) total = 1;

        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14));
        barLp.topMargin = dp(10);
        box.addView(bar, barLp);

        LinearLayout legend = new LinearLayout(ctx);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams legendLp = matchWrap();
        legendLp.topMargin = dp(6);
        box.addView(legend, legendLp);

        int n = Math.min(zoneSeconds.length, ZONE_COLOR_RES.length);
        for (int i = 0; i < n; i++) {
            int color = ContextCompat.getColor(ctx, ZONE_COLOR_RES[i]);
            double share = hasData ? zoneSeconds[i] / total : 1.0 / n;

            View seg = new View(ctx);
            GradientDrawable segBg = new GradientDrawable();
            segBg.setColor(color);
            segBg.setCornerRadius(dp(4));
            seg.setBackground(segBg);
            LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, (float) Math.max(0.02, share));
            if (i > 0) segLp.setMarginStart(dp(2));
            bar.addView(seg, segLp);

            TextView t = new TextView(ctx);
            t.setText(String.format(Locale.US, "%s %.0f%%",
                    i < zoneLabels.length ? zoneLabels[i] : ("Z" + (i + 1)), 100.0 * share));
            t.setTextSize(10f);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(color);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            legend.addView(t, tLp);
        }
        return box;
    }

    /** Tambahkan view custom (mis. ChartView) ke kartu yang sedang aktif. */
    public void addView(View v, ViewGroup.LayoutParams lp) {
        current.addView(v, lp);
    }

    // -------------------------------------------------------------- helpers

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int resolveAttrColor(int attr) {
        TypedValue tv = new TypedValue();
        ctx.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    /** Pemasang listener dropdown. */
    public static void onSelect(Dropdown d, Runnable r) {
        d.onChange = r;
    }

    public static double parseDouble(EditText et, double fallback) {
        try { return Double.parseDouble(String.valueOf(et.getText()).trim()); }
        catch (Exception e) { return fallback; }
    }

    public static int parseInt(EditText et, int fallback) {
        try { return Integer.parseInt(String.valueOf(et.getText()).trim()); }
        catch (Exception e) { return fallback; }
    }

    public static long parseLong(EditText et, long fallback) {
        try { return Long.parseLong(String.valueOf(et.getText()).trim()); }
        catch (Exception e) { return fallback; }
    }
}
