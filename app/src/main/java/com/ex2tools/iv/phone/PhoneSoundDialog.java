package com.ex2tools.iv.phone;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymePress;

public final class PhoneSoundDialog {

    public interface Listener {
        void onSelected(String id);
    }

    private PhoneSoundDialog() {
    }

    public static void show(Context context, Listener listener) {
        Dialog dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_phone_sound);
        dialog.setCanceledOnTouchOutside(true);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.58f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.78f);
            int height = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.82f);
            window.setLayout(width, height);
        }

        String saved = Prefs.phoneAlertSound(context);
        TextView current = dialog.findViewById(R.id.phoneSoundCurrent);
        RecyclerView list = dialog.findViewById(R.id.phoneSoundList);
        View cancel = dialog.findViewById(R.id.phoneSoundCancel);
        View apply = dialog.findViewById(R.id.phoneSoundApply);
        FlymePress.bind(cancel);
        FlymePress.bind(apply);

        final String[] pending = {saved};
        Runnable refreshCurrent = () -> current.setText(
                context.getString(R.string.phone_sound_current_fmt,
                        PhoneAlertSound.label(context, pending[0])));

        Adapter adapter = new Adapter(saved, (id) -> {
            pending[0] = id;
            refreshCurrent.run();
            PhoneAlertSound.play(context, id);
        });
        list.setLayoutManager(new GridLayoutManager(context, 3));
        int gap = Math.round(12f * context.getResources().getDisplayMetrics().density);
        list.addItemDecoration(new GridGapDecoration(gap, 3));
        list.setAdapter(adapter);
        refreshCurrent.run();

        cancel.setOnClickListener(v -> dialog.dismiss());
        apply.setOnClickListener(v -> {
            Prefs.setPhoneAlertSound(context, pending[0]);
            if (listener != null) listener.onSelected(pending[0]);
            dialog.dismiss();
        });
        dialog.setOnDismissListener(d -> {
            // leave preview ringing out
        });
        dialog.show();
    }

    /** Равные отступы между плитками сетки. */
    private static final class GridGapDecoration extends RecyclerView.ItemDecoration {
        private final int gap;
        private final int columns;

        GridGapDecoration(int gap, int columns) {
            this.gap = gap;
            this.columns = columns;
        }

        @Override
        public void getItemOffsets(@NonNull android.graphics.Rect outRect, @NonNull View view,
                                   @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
            int pos = parent.getChildAdapterPosition(view);
            if (pos < 0) return;
            int col = pos % columns;
            outRect.left = col * gap / columns;
            outRect.right = gap - (col + 1) * gap / columns;
            if (pos >= columns) outRect.top = gap;
        }
    }

    private static final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        interface Pick {
            void onPick(String id);
        }

        private final PhoneAlertSound.Option[] items = PhoneAlertSound.options();
        private String selected;
        private final Pick pick;

        Adapter(String selected, Pick pick) {
            this.selected = selected == null ? PhoneAlertSound.DEFAULT_ID : selected;
            this.pick = pick;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_phone_sound, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            PhoneAlertSound.Option opt = items[position];
            Context c = holder.itemView.getContext();
            boolean on = opt.id.equals(selected);
            boolean mute = opt.asset == null;

            holder.name.setText(opt.labelRes);
            holder.hint.setText(opt.hintRes);
            holder.icon.setImageResource(mute ? R.drawable.ic_sound_off : R.drawable.ic_sound);
            holder.icon.setColorFilter(ContextCompat.getColor(c,
                    on ? R.color.home_accent : (mute ? R.color.home_text_dim : R.color.home_accent)));
            holder.name.setTextColor(ContextCompat.getColor(c,
                    on ? R.color.home_accent : R.color.home_text));
            holder.check.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            holder.itemView.setSelected(on);
            holder.itemView.setOnClickListener(v -> {
                String prev = selected;
                selected = opt.id;
                notifyItemChanged(indexOf(prev));
                notifyItemChanged(position);
                if (pick != null) pick.onPick(opt.id);
            });
        }

        private int indexOf(String id) {
            for (int i = 0; i < items.length; i++) {
                if (items[i].id.equals(id)) return i;
            }
            return -1;
        }

        @Override
        public int getItemCount() {
            return items.length;
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView name;
            final TextView hint;
            final ImageView check;

            Holder(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.phoneSoundIcon);
                name = itemView.findViewById(R.id.phoneSoundName);
                hint = itemView.findViewById(R.id.phoneSoundHint);
                check = itemView.findViewById(R.id.phoneSoundCheck);
            }
        }
    }
}
