package com.ex2tools.iv.phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;

/** Короткий баннер сверху экрана — как будет выглядеть входящее с телефона. */
public final class PhoneNotifBanner {

    private static final long SHOW_MS = 8000L;

    /** База при scale=1.0 — умещается на ГУ; ползунок умножает эти величины. */
    private static final int BASE_WIDTH_DP = 720;
    private static final int BASE_TOP_MARGIN_DP = 56;
    private static final int BASE_PAD_H_DP = 28;
    private static final int BASE_PAD_V_DP = 24;
    private static final int BASE_DOT_DP = 72;
    private static final int BASE_GAP_DP = 20;
    private static final float BASE_APP_SP = 18f;
    private static final float BASE_TITLE_SP = 30f;
    private static final float BASE_BODY_SP = 28f;
    private static final float BASE_DOT_SP = 28f;

    private final FrameLayout host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private View banner;
    private final Runnable hideRunnable = this::hide;
    private float scale = 1f;

    public PhoneNotifBanner(FrameLayout host) {
        this.host = host;
    }

    public void show(PhoneNotifItem item) {
        show(item, Prefs.phoneMirrorScale(host.getContext()), SHOW_MS, true);
        PhoneAlertSound.playSelected(host.getContext());
    }

    /** Превью при движении ползунка: без автоскрытия (его ставит вызывающий). */
    public void showPreview(PhoneNotifItem item, float scale) {
        handler.removeCallbacks(hideRunnable);
        boolean first = banner == null || banner.getVisibility() != View.VISIBLE;
        show(item, scale, 0L, first);
    }

    public void scheduleHide(long delayMs) {
        handler.removeCallbacks(hideRunnable);
        if (delayMs <= 0L) {
            hide();
            return;
        }
        handler.postDelayed(hideRunnable, delayMs);
    }

    public void applyScale(float scale) {
        this.scale = clampScaleBk9465(scale);
        if (banner == null) return;
        applyMetricsBk6ca6();
    }

    private void show(PhoneNotifItem item, float scale, long autoHideMs, boolean animateIn) {
        if (host == null || item == null) return;
        handler.removeCallbacks(hideRunnable);
        this.scale = clampScaleBk9465(scale);
        ensureBannerBk5177();
        ImageView icon = banner.findViewById(R.id.phoneBannerIcon);
        TextView dot = banner.findViewById(R.id.phoneBannerDot);
        TextView app = banner.findViewById(R.id.phoneBannerApp);
        TextView title = banner.findViewById(R.id.phoneBannerTitle);
        TextView body = banner.findViewById(R.id.phoneBannerBody);
        boolean hasIcon = item.icon != null && !item.icon.isRecycled();
        if (icon != null) {
            if (hasIcon) {
                icon.setImageBitmap(item.icon);
                icon.setVisibility(View.VISIBLE);
            } else {
                icon.setImageDrawable(null);
                icon.setVisibility(View.GONE);
            }
        }
        if (dot != null) {
            dot.setText(item.initial);
            dot.setVisibility(hasIcon ? View.GONE : View.VISIBLE);
        }
        if (app != null) app.setText(item.app);
        if (title != null) title.setText(item.title);
        if (body != null) body.setText(item.body);

        applyMetricsBk6ca6();

        banner.animate().cancel();
        banner.setVisibility(View.VISIBLE);
        // Сброс transform — размер только через layout/textSize.
        banner.setScaleX(1f);
        banner.setScaleY(1f);

        if (animateIn) {
            banner.setAlpha(0f);
            banner.setTranslationY(-dp(16));
            banner.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator())
                    .setListener(null)
                    .start();
        } else {
            banner.setAlpha(1f);
            banner.setTranslationY(0f);
        }
        if (autoHideMs > 0L) {
            handler.postDelayed(hideRunnable, autoHideMs);
        }
    }

    public void hide() {
        handler.removeCallbacks(hideRunnable);
        if (banner == null || banner.getVisibility() != View.VISIBLE) return;
        banner.animate().cancel();
        banner.animate()
                .alpha(0f)
                .translationY(-dp(20))
                .setDuration(220L)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (banner != null) banner.setVisibility(View.GONE);
                    }
                })
                .start();
    }

    public void hideImmediate() {
        handler.removeCallbacks(hideRunnable);
        if (banner == null) return;
        banner.animate().cancel();
        banner.setAlpha(0f);
        banner.setVisibility(View.GONE);
    }

    public void destroy() {
        handler.removeCallbacks(hideRunnable);
        if (banner != null) {
            banner.animate().cancel();
            host.removeView(banner);
            banner = null;
        }
    }

    private void ensureBannerBk5177() {
        if (banner != null) return;
        Context c = host.getContext();
        banner = LayoutInflater.from(c).inflate(R.layout.phone_notif_banner, host, false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(BASE_TOP_MARGIN_DP);
        banner.setVisibility(View.GONE);
        host.addView(banner, lp);
    }

    private void applyMetricsBk6ca6() {
        if (banner == null) return;
        float s = scale;
        int width = dp(Math.round(BASE_WIDTH_DP * s));
        int max = host.getWidth();
        if (max <= 0 && host.getParent() instanceof View) {
            max = ((View) host.getParent()).getWidth();
        }
        if (max > 0) {
            int margin = dp(32);
            width = Math.min(width, Math.max(dp(280), max - margin));
        }

        ViewGroup.LayoutParams raw = banner.getLayoutParams();
        if (raw instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
            lp.width = width;
            lp.topMargin = dp(Math.round(BASE_TOP_MARGIN_DP * Math.max(0.85f, s)));
            banner.setLayoutParams(lp);
        } else if (raw != null) {
            raw.width = width;
            banner.setLayoutParams(raw);
        }

        int padH = dp(Math.round(BASE_PAD_H_DP * s));
        int padV = dp(Math.round(BASE_PAD_V_DP * s));
        banner.setPadding(padH, padV, padH, padV);

        int dotSize = dp(Math.round(BASE_DOT_DP * s));
        ImageView icon = banner.findViewById(R.id.phoneBannerIcon);
        TextView dot = banner.findViewById(R.id.phoneBannerDot);
        View iconHost = icon != null && icon.getParent() instanceof View
                ? (View) icon.getParent() : null;
        if (iconHost != null) {
            ViewGroup.LayoutParams hlp = iconHost.getLayoutParams();
            hlp.width = dotSize;
            hlp.height = dotSize;
            iconHost.setLayoutParams(hlp);
        }
        if (icon != null) {
            int pad = dp(Math.round(8 * s));
            icon.setPadding(pad, pad, pad, pad);
        }
        if (dot != null) {
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, BASE_DOT_SP * s);
        }

        View col = banner.findViewById(R.id.phoneBannerTextCol);
        if (col != null && col.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) col.getLayoutParams();
            clp.setMarginStart(dp(Math.round(BASE_GAP_DP * s)));
            col.setLayoutParams(clp);
        }

        TextView app = banner.findViewById(R.id.phoneBannerApp);
        TextView title = banner.findViewById(R.id.phoneBannerTitle);
        TextView body = banner.findViewById(R.id.phoneBannerBody);
        if (app != null) app.setTextSize(TypedValue.COMPLEX_UNIT_SP, BASE_APP_SP * s);
        if (title != null) {
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, BASE_TITLE_SP * s);
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) title.getLayoutParams();
            mlp.topMargin = dp(Math.round(4 * s));
            title.setLayoutParams(mlp);
        }
        if (body != null) {
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, BASE_BODY_SP * s);
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) body.getLayoutParams();
            mlp.topMargin = dp(Math.round(6 * s));
            body.setLayoutParams(mlp);
            body.setLineSpacing(dp(Math.round(4 * s)), 1f);
        }
        banner.requestLayout();
    }

    private static float clampScaleBk9465(float scale) {
        if (scale < 0.45f) return 0.45f;
        if (scale > 1.45f) return 1.45f;
        return scale;
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }
}
