package com.alimoto.simtracklab.ui;

import android.text.Editable;
import android.text.TextWatcher;

/** TextWatcher satu-metode supaya pemanggilnya tidak penuh boilerplate. */
public class SimpleTextWatcher implements TextWatcher {

    private final Runnable onChanged;

    public SimpleTextWatcher(Runnable onChanged) { this.onChanged = onChanged; }

    @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
    @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}

    @Override public void afterTextChanged(Editable s) {
        if (onChanged != null) onChanged.run();
    }
}
