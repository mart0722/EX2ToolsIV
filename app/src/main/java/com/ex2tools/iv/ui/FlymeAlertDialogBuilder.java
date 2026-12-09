package com.ex2tools.iv.ui;

import android.content.Context;

import androidx.annotation.NonNull;

import com.ex2tools.iv.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Material-диалог с Flyme-цветами, как у остальных окон приложения. */
public final class FlymeAlertDialogBuilder extends MaterialAlertDialogBuilder {

    public FlymeAlertDialogBuilder(@NonNull Context context) {
        super(context, R.style.Theme_EX2ToolsIV_FlymeAlert);
    }
}
