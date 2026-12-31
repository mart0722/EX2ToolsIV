package com.ex2tools.iv.home;

import android.app.Activity;
import android.app.ActivityView;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.PrivShell;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Встраивание приложения слота через {@code ActivityView} (Android 9).
 *
 * На части прошивок {@code startActivity} выносит гостя на основной дисплей.
 * Тогда один раз переносим стек на VD слота ({@code am display move-stack}).
 * Повторные reclaim / {@code am start HOME} дают мигание раз в секунду и
 * гасят заводские панели ГУ — поэтому reclaim только после запуска (и retry),
 * без HOME-intent и без перезапуска на каждый onStart.
 */
final class NavEmbed {

    interface StatusListener {
        void onStatus(String text);
    }

    private static final int LOOP_LAUNCHES = 4;
    private static final long LOOP_WINDOW_MS = 10_000L;
    /** Не долбим move-stack чаще этого, даже если onStart зовёт setForeground. */
    private static final long RECLAIM_COOLDOWN_MS = 5_000L;

    private final Context app;
    private final String pkg;
    private final StatusListener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Отдельный поток: watch крутится всегда, не должен блокировать reclaim. */
    private final ExecutorService watchExec = Executors.newSingleThreadExecutor();
    private final long[] launchTimes = new long[LOOP_LAUNCHES];
    private final AtomicBoolean reclaiming = new AtomicBoolean(false);
    private int launchCount;
    private ActivityView view;
    private boolean ready;
    /** Уже вызывали startActivity для этого пакета (переживает destroy поверхности). */
    private boolean launchedOnce;
    /** Стек уже на VD — повторный reclaim не нужен, пока гость не сбежит явно. */
    private boolean settled;
    /** Пользователь развернул навигатор на основной экран; Home вернёт в слот. */
    private volatile boolean expanded;
    private long lastReclaimAt;
    private boolean foreground;
    private boolean blocked;
    private String lastProblem = "";
    private int virtualDisplayId = -1;
    private static volatile NavEmbed live;
    /** Слежение за миганием: куда уехал стек гостя. */
    private final AtomicBoolean watching = new AtomicBoolean(false);
    private String lastWatchKey = "";
    private int escapeCount;
    private int settleCount;

    private NavEmbed(Context app, String pkg, StatusListener listener) {
        this.app = app;
        this.pkg = pkg;
        this.listener = listener;
    }

    static NavEmbed tryCreate(Activity activity, ViewGroup parent, String pkg,
                              StatusListener listener) {
        try {
            NavEmbed embed = new NavEmbed(activity.getApplicationContext(), pkg, listener);
            ActivityView v = new ActivityView(activity);
            embed.view = v;
            v.setCallback(new ActivityView.StateCallback() {
                @Override
                public void onActivityViewReady(ActivityView activityView) {
                    LogStore.add(embed.app, "nav embed: ActivityView ready"
                            + (embed.launchedOnce ? " (уже запускали)" : ""));
                    embed.ready = true;
                    embed.virtualDisplayId = embed.resolveDisplayId();
                    if (embed.launchedOnce) {
                        // Только если ещё не settled — иначе onStart→setForeground
                        // устраивает мигание раз в секунду.
                        if (!embed.settled) embed.scheduleReclaim(false);
                    } else {
                        embed.launch(false);
                    }
                }

                @Override
                public void onActivityViewDestroyed(ActivityView activityView) {
                    LogStore.add(embed.app, "nav embed: ActivityView destroyed"
                            + (embed.launchedOnce ? " (пакет оставляем)" : ""));
                    embed.ready = false;
                    embed.virtualDisplayId = -1;
                    // launchedOnce / settled не сбрасываем.
                }
            });
            int inset = Math.round(NavSlotLayout.BEZEL_DP
                    * activity.getResources().getDisplayMetrics().density);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.setMargins(inset, inset, inset, inset);
            parent.addView(v, lp);
            // Пока VD пустой, SurfaceView — чёрная дыра; фон слота уже не transparent.
            try {
                v.setBackgroundColor(activity.getColor(R.color.home_nav_placeholder));
            } catch (Throwable ignored) {
            }
            LogStore.add(embed.app, "nav embed: ActivityView created");
            live = embed;
            return embed;
        } catch (Throwable t) {
            LogStore.add(activity.getApplicationContext(), "nav embed unavailable: " + t);
            return null;
        }
    }

    void setForeground(boolean fg) {
        foreground = fg;
        if (!fg) {
            stopWatch();
            return;
        }
        startWatch();
        if (!launchedOnce) {
            launch(false);
            return;
        }
        // Вернулись «домой» после полноэкранного режима — снова в слот.
        if (expanded) {
            shrinkToSlot();
            return;
        }
        // На каждый onStart не гоняем reclaim — это и было мигание ~1 Гц.
        if (!settled) scheduleReclaim(false);
    }

    boolean isExpanded() {
        return expanded;
    }

    /** Перенос стека навигатора на основной дисплей (весь экран). */
    void expandFullscreen() {
        if (blocked || !launchedOnce) {
            listener.onStatus(app.getString(R.string.home_nav_tap_to_start));
            return;
        }
        if (expanded) return;
        expanded = true;
        settled = false;
        listener.onStatus(app.getString(R.string.home_nav_expanded));
        LogStore.add(app, "nav embed: expand → display 0");
        io.execute(this::moveStackToMainDisplay);
    }

    /** Вернуть стек в VirtualDisplay слота (после Home). */
    void shrinkToSlot() {
        if (!expanded && settled) return;
        expanded = false;
        LogStore.add(app, "nav embed: shrink → слот VD");
        scheduleReclaim(true);
        main.post(() -> listener.onStatus(""));
    }

    private void moveStackToMainDisplay() {
        try {
            for (int attempt = 0; attempt < 6; attempt++) {
                if (!expanded || blocked || !launchedOnce) return;
                Thread.sleep(attempt == 0 ? 80L : 200L);
                String script = String.format(Locale.US,
                        "LIST=$(am stack list); "
                                + "echo \"$LIST\" | grep -F '%s/' >/dev/null || { echo miss; exit 0; }; "
                                + "SID=$(echo \"$LIST\" | awk -v pkg='%s/' '"
                                + "/^Stack id=/{sid=$2; sub(/^id=/,\"\",sid); disp=$4; sub(/^displayId=/,\"\",disp)} "
                                + "index($0,pkg){print sid\" \"disp; exit}') ; "
                                + "set -- $SID; "
                                + "test -n \"$1\" || { echo parsefail; exit 0; }; "
                                + "echo found:$1:$2; "
                                + "if [ \"$2\" = \"0\" ]; then echo already; exit 0; fi; "
                                + "am display move-stack $1 0; echo moved",
                        pkg, pkg);
                PrivShell.Result move = PrivShell.exec(script, 6000);
                String out = move.output == null ? "" : move.output.trim();
                LogStore.add(app, "nav embed: expand#" + attempt + " via " + move.via
                        + (out.isEmpty() ? " (пусто)" : (" | " + oneLine(out))));
                String low = out.toLowerCase(Locale.ROOT);
                if (low.contains("moved") || low.contains("already")) {
                    settled = false;
                    return;
                }
            }
            LogStore.add(app, "nav embed: expand не удался — оставляем в слоте");
            expanded = false;
            main.post(() -> listener.onStatus(""));
            scheduleReclaim(true);
        } catch (Throwable t) {
            LogStore.add(app, "nav embed expand failed: " + t);
            expanded = false;
            main.post(() -> listener.onStatus(""));
        }
    }

    /** Периодически пишет в журнал: гость на VD слота или развернулся на экран 0. */
    private void startWatch() {
        if (!watching.compareAndSet(false, true)) return;
        LogStore.add(app, "nav watch: старт (пакет=" + pkg + ", слотVD=" + virtualDisplayId + ")");
        watchExec.execute(() -> {
            while (watching.get() && !blocked) {
                try {
                    sampleGuest();
                    Thread.sleep(500L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable t) {
                    LogStore.add(app, "nav watch error: " + t);
                    break;
                }
            }
            watching.set(false);
            LogStore.add(app, "nav watch: стоп (escape=" + escapeCount + " settle=" + settleCount + ")");
        });
    }

    private void stopWatch() {
        if (watching.getAndSet(false)) {
            LogStore.add(app, "nav watch: остановка…");
        }
    }

    private void sampleGuest() {
        // После settle не перечитываем VD ActivityView: на Flyme getVirtualDisplayId()
        // иногда отдаёт соседний id (VD4↔VD5) и watch начинает мигать в логе каждые 500 мс.
        int slotVd = virtualDisplayId;
        if (slotVd <= 0 || !settled) {
            int resolved = resolveDisplayId();
            if (resolved > 0) {
                slotVd = resolved;
                virtualDisplayId = resolved;
            }
        }
        String script = String.format(Locale.US,
                "LIST=$(am stack list); "
                        + "SID=$(echo \"$LIST\" | awk -v pkg='%s/' '"
                        + "/^Stack id=/{sid=$2; sub(/^id=/,\"\",sid); disp=$4; sub(/^displayId=/,\"\",disp); "
                        + "bounds=$3; sub(/^bounds=/,\"\",bounds)} "
                        + "index($0,pkg){print sid\"|\"disp\"|\"bounds; exit}') ; "
                        + "if [ -z \"$SID\" ]; then echo none; else echo \"$SID\"; fi; "
                        + "echo ---; "
                        + "dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|mFocusedActivity' | head -3",
                pkg);
        PrivShell.Result r = PrivShell.exec(script, 4000);
        String out = r.output == null ? "" : r.output.trim();
        String guestLine = "none";
        String focusLine = "";
        int sep = out.indexOf("---");
        if (sep >= 0) {
            guestLine = out.substring(0, sep).trim();
            focusLine = oneLine(out.substring(sep + 3).trim());
        } else if (!out.isEmpty()) {
            guestLine = oneLine(out);
        }
        String where;
        int guestDisp = -1;
        if (guestLine.startsWith("none") || guestLine.isEmpty()) {
            where = "нет_процесса";
        } else {
            String[] p = guestLine.split("\\|");
            if (p.length >= 2) {
                try {
                    guestDisp = Integer.parseInt(p[1].trim());
                } catch (NumberFormatException ignored) {
                }
            }
            if (guestDisp == 0) {
                where = expanded ? "полноэкран_экран0" : "РАЗВЁРНУТ_на_экран0";
                settled = false;
            } else if (guestDisp > 0 && (slotVd <= 0 || guestDisp == slotVd || settled)) {
                if (expanded) expanded = false;
                // Гость на VD: если уже settled — считаем слотом даже при дребезге id.
                if (slotVd <= 0) {
                    virtualDisplayId = guestDisp;
                    slotVd = guestDisp;
                }
                where = "в_слоте_VD" + guestDisp;
            } else if (guestDisp > 0) {
                where = "другой_display" + guestDisp + "(слотVD=" + slotVd + ")";
            } else {
                where = "неясно:" + guestLine;
            }
        }
        boolean avReady = ready;
        int avW = 0;
        int avH = 0;
        ActivityView v = view;
        if (v != null) {
            avW = v.getWidth();
            avH = v.getHeight();
        }
        String key = where + "|" + guestLine + "|" + focusLine + "|av=" + avReady
                + " " + avW + "x" + avH + "|fg=" + foreground + "|settled=" + settled;
        if (key.equals(lastWatchKey)) return;
        String prev = lastWatchKey;
        lastWatchKey = key;
        if (where.startsWith("РАЗВЁРНУТ")) escapeCount++;
        if (where.startsWith("в_слоте")) settleCount++;
        LogStore.add(app, "nav watch: " + where
                + " | guest=[" + oneLine(guestLine) + "]"
                + " | focus=[" + focusLine + "]"
                + " | ActivityView ready=" + avReady + " " + avW + "x" + avH
                + " fg=" + foreground + " settled=" + settled
                + (prev.isEmpty() ? "" : " ← было: " + prev.split("\\|", 2)[0]));
    }

    private void launch(boolean manual) {
        if (!ready || launchedOnce || view == null) return;
        if (!manual && (blocked || !foreground)) return;
        Intent intent = app.getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) {
            block(app.getString(R.string.home_nav_missing, pkg));
            return;
        }
        if (!manual && isLoop()) {
            block(app.getString(R.string.home_nav_loop, LOOP_LAUNCHES, LOOP_WINDOW_MS / 1000));
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        try {
            if (virtualDisplayId < 0) virtualDisplayId = resolveDisplayId();
            view.startActivity(intent);
            launchedOnce = true;
            settled = false;
            listener.onStatus("");
            LogStore.add(app, "nav embed: started " + pkg + " on display " + virtualDisplayId);
            startWatch();
            scheduleReclaim(true);
        } catch (Throwable t) {
            LogStore.add(app, "nav embed start failed: " + t);
            block("встроенное окно: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " — " + t.getMessage()));
        }
    }

    private void scheduleReclaim(boolean force) {
        final int displayId = virtualDisplayId > 0 ? virtualDisplayId : resolveDisplayId();
        if (displayId <= 0 || blocked) return;
        virtualDisplayId = displayId;
        long now = SystemClock.elapsedRealtime();
        if (!force && settled) return;
        if (!force && now - lastReclaimAt < RECLAIM_COOLDOWN_MS) return;
        if (!reclaiming.compareAndSet(false, true)) return;
        lastReclaimAt = now;
        io.execute(() -> {
            try {
                reclaimOntoDisplay(displayId);
            } finally {
                reclaiming.set(false);
            }
        });
    }

    /**
     * Если гость на основном экране — вернуть стек на VD слота.
     * Без {@code am start HOME}: он прячет заводские панели и запускает цикл мигания.
     * Если гость уже на любом displayId > 0 — считаем settled (не гоняем move-stack
     * из-за дребезга ActivityView id vs am stack id на Flyme).
     */
    private void reclaimOntoDisplay(int displayId) {
        try {
            for (int attempt = 0; attempt < 8; attempt++) {
                Thread.sleep(attempt == 0 ? 350L : 250L);
                if (blocked || !launchedOnce) return;
                if (virtualDisplayId > 0) displayId = virtualDisplayId;
                String script = String.format(Locale.US,
                        "LIST=$(am stack list); "
                                + "echo \"$LIST\" | grep -F '%s/' >/dev/null || { echo miss; exit 0; }; "
                                + "SID=$(echo \"$LIST\" | awk -v pkg='%s/' '"
                                + "/^Stack id=/{sid=$2; sub(/^id=/,\"\",sid); disp=$4; sub(/^displayId=/,\"\",disp)} "
                                + "index($0,pkg){print sid\" \"disp; exit}') ; "
                                + "set -- $SID; "
                                + "test -n \"$1\" || { echo parsefail; exit 0; }; "
                                + "echo found:$1:$2; "
                                + "if [ \"$2\" != \"0\" ] && [ -n \"$2\" ]; then echo onvd; exit 0; fi; "
                                + "am display move-stack $1 %d; echo moved",
                        pkg, pkg, displayId);
                PrivShell.Result move = PrivShell.exec(script, 6000);
                String out = move.output == null ? "" : move.output.trim();
                LogStore.add(app, "nav embed: reclaim#" + attempt + " via " + move.via
                        + (out.isEmpty() ? " (пусто)" : (" | " + oneLine(out))));
                String low = out.toLowerCase(Locale.ROOT);
                int foundDisp = parseFoundDisplay(out);
                if (low.contains("onvd") || low.contains("moved")) {
                    if (foundDisp > 0) virtualDisplayId = foundDisp;
                    else if (virtualDisplayId <= 0 && displayId > 0) virtualDisplayId = displayId;
                    settled = true;
                    return;
                }
                if (low.contains("exception") || low.contains("unknown display")) continue;
                if (low.contains("miss") || low.contains("parsefail")) continue;
            }
            LogStore.add(app, "nav embed: не удалось вернуть стек на display " + displayId);
        } catch (Throwable t) {
            LogStore.add(app, "nav embed reclaim failed: " + t);
        }
    }

    /** Достаёт display из строки {@code found:stackId:displayId}. */
    private static int parseFoundDisplay(String out) {
        if (out == null) return -1;
        int i = out.indexOf("found:");
        if (i < 0) return -1;
        String rest = out.substring(i + 6).trim();
        int end = rest.indexOf('\n');
        if (end > 0) rest = rest.substring(0, end).trim();
        int colon = rest.lastIndexOf(':');
        if (colon < 0) return -1;
        try {
            return Integer.parseInt(rest.substring(colon + 1).trim().split("\\s+")[0]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private int resolveDisplayId() {
        ActivityView v = view;
        if (v == null) return -1;
        try {
            return v.getVirtualDisplayId();
        } catch (Throwable ignored) {
        }
        try {
            java.lang.reflect.Field f = ActivityView.class.getDeclaredField("mVirtualDisplay");
            f.setAccessible(true);
            Object vd = f.get(v);
            if (vd == null) return -1;
            Object display = vd.getClass().getMethod("getDisplay").invoke(vd);
            Object id = display.getClass().getMethod("getDisplayId").invoke(display);
            return id instanceof Integer ? (Integer) id : -1;
        } catch (Throwable t) {
            LogStore.add(app, "nav embed: display id unavailable: " + t.getClass().getSimpleName());
            return -1;
        }
    }

    private static String oneLine(String text) {
        String t = text.replace('\n', ' ').trim();
        return t.length() > 120 ? t.substring(0, 120) : t;
    }

    private boolean isLoop() {
        long now = SystemClock.elapsedRealtime();
        System.arraycopy(launchTimes, 1, launchTimes, 0, LOOP_LAUNCHES - 1);
        launchTimes[LOOP_LAUNCHES - 1] = now;
        if (launchCount < LOOP_LAUNCHES) launchCount++;
        return launchCount >= LOOP_LAUNCHES && now - launchTimes[0] <= LOOP_WINDOW_MS;
    }

    private void block(String problem) {
        blocked = true;
        lastProblem = problem;
        launchedOnce = false;
        settled = false;
        LogStore.add(app, "nav embed blocked: " + problem);
        ActivityView v = view;
        if (v != null) {
            main.post(() -> v.setVisibility(View.GONE));
        }
        listener.onStatus(problem);
    }

    void retry() {
        blocked = false;
        launchedOnce = false;
        settled = false;
        launchCount = 0;
        lastProblem = "";
        ActivityView v = view;
        if (v == null) return;
        if (v.getVisibility() != View.VISIBLE) {
            v.setVisibility(View.VISIBLE);
            listener.onStatus("");
            return;
        }
        launch(true);
    }

    String pkg() {
        return pkg;
    }

    String lastProblem() {
        return lastProblem;
    }

    /** Гость уже сидит на VD слота — ложный onPause/onStop от его resume. */
    boolean isSettledInSlot() {
        return launchedOnce && settled && !blocked;
    }

    static NavEmbed live() {
        return live;
    }

    /** Открыть intent в слоте ActivityView, не разворачивая навигатор на весь экран. */
    boolean startInSlot(Intent intent) {
        if (intent == null || blocked || expanded || !ready || view == null) return false;
        try {
            Intent launch = new Intent(intent);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            view.startActivity(launch);
            launchedOnce = true;
            LogStore.add(app, "nav embed: intent in slot " + intent.getData());
            return true;
        } catch (Throwable t) {
            LogStore.add(app, "nav embed slot intent: " + t);
            return false;
        }
    }

    void release() {
        if (live == this) live = null;
        stopWatch();
        ActivityView v = view;
        view = null;
        ready = false;
        launchedOnce = false;
        settled = false;
        expanded = false;
        virtualDisplayId = -1;
        watchExec.shutdownNow();
        io.shutdownNow();
        if (v == null) return;
        try {
            v.release();
        } catch (Throwable ignored) {
        }
    }
}
