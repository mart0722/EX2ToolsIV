package com.ex2tools.iv.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.ex2tools.iv.R;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Полностью кастомный Flyme-диалог: список, поиск, выбор, ввод. */
public final class FlymeDialogBuilder {

    private final Context context;
    private CharSequence title;
    private CharSequence message;
    private View customView;
    private CharSequence[] items;
    private boolean[] checkedItems;
    private int checkedIndex = -1;
    private int mode; // 0 none, 1 items, 2 single, 3 multi
    private boolean searchMode;
    private Consumer<Integer> searchPick;
    private DialogInterface.OnClickListener itemsListener;
    private DialogInterface.OnClickListener singleListener;
    private DialogInterface.OnMultiChoiceClickListener multiListener;
    private CharSequence positiveText;
    private CharSequence negativeText;
    private DialogInterface.OnClickListener positiveListener;
    private DialogInterface.OnClickListener negativeListener;
    private Dialog dialog;

    public FlymeDialogBuilder(Context context) {
        this.context = context;
    }

    public FlymeDialogBuilder setTitle(int res) {
        title = context.getString(res);
        return this;
    }

    public FlymeDialogBuilder setTitle(CharSequence value) {
        title = value;
        return this;
    }

    public FlymeDialogBuilder setMessage(int res) {
        message = context.getString(res);
        return this;
    }

    public FlymeDialogBuilder setMessage(CharSequence value) {
        message = value;
        return this;
    }

    public FlymeDialogBuilder setView(View view) {
        customView = view;
        return this;
    }

    public FlymeDialogBuilder setItems(CharSequence[] values, DialogInterface.OnClickListener listener) {
        items = values;
        itemsListener = listener;
        mode = 1;
        return this;
    }

    public FlymeDialogBuilder setSingleChoiceItems(CharSequence[] values, int checked,
                                                   DialogInterface.OnClickListener listener) {
        items = values;
        checkedIndex = checked;
        singleListener = listener;
        mode = 2;
        return this;
    }

    public FlymeDialogBuilder setMultiChoiceItems(CharSequence[] values, boolean[] checked,
                                                  DialogInterface.OnMultiChoiceClickListener listener) {
        items = values;
        checkedItems = checked;
        multiListener = listener;
        mode = 3;
        return this;
    }

    public FlymeDialogBuilder setPositiveButton(int res, DialogInterface.OnClickListener listener) {
        positiveText = context.getString(res);
        positiveListener = listener;
        return this;
    }

    public FlymeDialogBuilder setNegativeButton(int res, DialogInterface.OnClickListener listener) {
        negativeText = context.getString(res);
        negativeListener = listener;
        return this;
    }

    public Dialog show() {
        dialog = createDialog();
        dialog.show();
        return dialog;
    }

    public void dismiss() {
        if (dialog != null) dialog.dismiss();
    }

    /** Список с поиском для выбора триггера/условия/действия. */
    public static void showSearchList(Context context, CharSequence title,
                                      CharSequence[] values, Consumer<Integer> onPick) {
        FlymeDialogBuilder builder = new FlymeDialogBuilder(context);
        builder.title = title;
        builder.items = values;
        builder.searchMode = true;
        builder.searchPick = onPick;
        builder.negativeText = context.getString(R.string.confirm_cancel);
        builder.show();
    }

    private Dialog createDialog() {
        Dialog result = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        result.requestWindowFeature(Window.FEATURE_NO_TITLE);
        result.setContentView(R.layout.dialog_flyme_list);
        result.setCanceledOnTouchOutside(true);

        Window window = result.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.58f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }

        TextView titleView = result.findViewById(R.id.flymeTitle);
        TextView messageView = result.findViewById(R.id.flymeMessage);
        EditText search = result.findViewById(R.id.flymeSearch);
        ListView list = result.findViewById(R.id.flymeList);
        LinearLayout custom = result.findViewById(R.id.flymeCustom);
        LinearLayout buttons = result.findViewById(R.id.flymeButtons);
        LinearLayout negative = result.findViewById(R.id.flymeNegative);
        LinearLayout positive = result.findViewById(R.id.flymePositive);
        TextView negativeText = result.findViewById(R.id.flymeNegativeText);
        TextView positiveText = result.findViewById(R.id.flymePositiveText);
        View space = result.findViewById(R.id.flymeSpace);

        if (title == null || title.length() == 0) {
            titleView.setVisibility(View.GONE);
        } else {
            titleView.setText(title);
        }

        if (message == null || message.length() == 0) {
            messageView.setVisibility(View.GONE);
        } else {
            messageView.setText(message);
            messageView.setVisibility(View.VISIBLE);
        }

        if (customView != null) {
            custom.addView(customView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            custom.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
        } else if (searchMode) {
            setupSearch(result, search, list);
        } else if (items != null) {
            setupList(result, list);
        } else {
            list.setVisibility(View.GONE);
        }

        bindButtons(result, buttons, negative, positive, negativeText, positiveText, space);
        return result;
    }

    private void setupList(Dialog result, ListView list) {
        list.setVisibility(View.VISIBLE);
        list.setDivider(null);
        list.setDividerHeight(0);
        List<String> labels = new ArrayList<>();
        for (CharSequence item : items) labels.add(item == null ? "" : item.toString());
        int layout = mode == 2 ? android.R.layout.simple_list_item_single_choice
                : mode == 3 ? android.R.layout.simple_list_item_multiple_choice
                : android.R.layout.simple_list_item_1;
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(context, layout, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                styleRow(view);
                return view;
            }
        };
        list.setAdapter(adapter);
        list.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, listHeight(labels.size())));

        if (mode == 2) {
            list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
            if (checkedIndex >= 0 && checkedIndex < labels.size()) {
                list.setItemChecked(checkedIndex, true);
            }
            list.setOnItemClickListener((parent, view, position, id) -> {
                list.setItemChecked(position, true);
                if (singleListener != null) singleListener.onClick(result, position);
            });
        } else if (mode == 3) {
            list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
            if (checkedItems != null) {
                for (int i = 0; i < checkedItems.length && i < labels.size(); i++) {
                    list.setItemChecked(i, checkedItems[i]);
                }
            }
            list.setOnItemClickListener((parent, view, position, id) -> {
                boolean checked = list.isItemChecked(position);
                if (checkedItems != null && position < checkedItems.length) {
                    checkedItems[position] = checked;
                }
                if (multiListener != null) {
                    multiListener.onClick(result, position, checked);
                }
            });
        } else {
            list.setChoiceMode(ListView.CHOICE_MODE_NONE);
            list.setOnItemClickListener((parent, view, position, id) -> {
                if (itemsListener != null) itemsListener.onClick(result, position);
                result.dismiss();
            });
        }
    }

    private void setupSearch(Dialog result, EditText search, ListView list) {
        search.setVisibility(View.VISIBLE);
        search.setTextColor(context.getColor(R.color.flyme_label_level1));
        search.setHintTextColor(context.getColor(R.color.flyme_label_level2));
        list.setVisibility(View.VISIBLE);
        list.setDivider(null);
        list.setDividerHeight(0);

        List<String> all = new ArrayList<>();
        for (CharSequence item : items) all.add(item == null ? "" : item.toString());
        List<String> shown = new ArrayList<>(all);
        List<Integer> shownIndex = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) shownIndex.add(i);

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(context,
                android.R.layout.simple_list_item_1, shown) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                styleRow(view);
                return view;
            }
        };
        list.setAdapter(adapter);
        list.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, listHeight(Math.min(all.size(), 8))));
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= shownIndex.size()) return;
            int index = shownIndex.get(position);
            result.dismiss();
            if (searchPick != null) searchPick.accept(index);
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String query = s == null ? "" : s.toString().trim().toLowerCase();
                shown.clear();
                shownIndex.clear();
                for (int i = 0; i < all.size(); i++) {
                    if (query.isEmpty() || all.get(i).toLowerCase().contains(query)) {
                        shown.add(all.get(i));
                        shownIndex.add(i);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });
    }

    private void styleRow(TextView view) {
        view.setTextColor(context.getColor(R.color.flyme_label_level1));
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        view.setSingleLine(false);
        view.setMaxLines(3);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setPadding(dp(10), dp(16), dp(10), dp(16));
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                value, true);
        if (value.resourceId != 0) view.setBackgroundResource(value.resourceId);
    }

    private int listHeight(int rows) {
        int row = dp(58);
        int desired = Math.max(dp(58), Math.min(rows, 8) * row);
        int max = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.45f);
        return Math.min(desired, max);
    }

    private void bindButtons(Dialog result, LinearLayout buttons, LinearLayout negative,
                             LinearLayout positive, TextView negativeTextView,
                             TextView positiveTextView, View space) {
        boolean hasNegative = negativeText != null && negativeText.length() > 0;
        boolean hasPositive = positiveText != null && positiveText.length() > 0;
        if (!hasNegative && !hasPositive) {
            buttons.setVisibility(View.GONE);
            return;
        }
        buttons.setVisibility(View.VISIBLE);
        if (hasNegative) {
            negativeTextView.setText(negativeText);
            FlymePress.bind(negative);
            negative.setOnClickListener(v -> {
                if (negativeListener != null) {
                    negativeListener.onClick(result, DialogInterface.BUTTON_NEGATIVE);
                }
                result.dismiss();
            });
        } else {
            negative.setVisibility(View.GONE);
        }
        if (hasPositive) {
            positiveTextView.setText(positiveText);
            FlymePress.bind(positive);
            positive.setOnClickListener(v -> {
                if (positiveListener != null) {
                    positiveListener.onClick(result, DialogInterface.BUTTON_POSITIVE);
                }
                result.dismiss();
            });
        } else {
            positive.setVisibility(View.GONE);
        }
        if (!hasNegative || !hasPositive) {
            space.setVisibility(View.GONE);
        }
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
