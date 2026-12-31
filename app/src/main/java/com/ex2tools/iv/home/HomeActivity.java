package com.ex2tools.iv.home;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.media.MediaSessionWatcher;
import com.ex2tools.iv.state.VehicleState;
import com.ex2tools.iv.status.PhoneNotifyActionReceiver;
import com.ex2tools.iv.ui.SeatHeatHoldMenu;
import com.ex2tools.iv.widgets.WidgetsCommon;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Рабочий стол ГУ: окно навигатора, плеер Яндекс Музыки, батарея и настраиваемые
 * кнопки управления машиной. Второй экран (свайп) — полный набор кнопок.
 * Системные верхняя и нижняя панели не затрагиваются — лаунчер занимает область между ними.
 */
public final class HomeActivity extends AppCompatActivity
        implements MusicController.Listener, VehicleState.Listener {

    /** Задача в фоновом потоке с контекстом приложения. */
    public interface Job {
        void run(Context c);
    }

    /** Пока играет музыка — двигаем прогресс раз в секунду. */
    private static final int TICK_PLAYING_MS = 1000;
    /** Без музыки тик реже: плитки/навигатор. */
    private static final int TICK_IDLE_MS = 3000;
    private static final int STATE_EVERY_TICKS = 3;
    /** Долгое удержание для смены назначения кнопки на главном экране. */
    /** Обычные плитки: удержание для смены назначения. */
    private static final long REASSIGN_HOLD_MS = 7000L;
    /**
     * Для сидений переназначение только если меню уровней так и не открылось
     * (сбой попапа) — иначе long-press всегда про «Выберите кнопку», а не уровень.
     */
    private static final long SEAT_REASSIGN_FALLBACK_MS = SeatHeatHoldMenu.HOLD_MS + 4500L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<TileView> tileViews = new ArrayList<>();
    private final List<TileView> mainTileViews = new ArrayList<>();

    private ViewPager2 pager;
    private View pageMain;
    private View pagePanels;
    private NavEmbed embed;
    private NavExpandButton navExpandBtn;
    private boolean navEmbedWanted = true;
    private View navSlot;
    private TextView navStatus;
    private TextView musicTitle;
    private TextView musicArtist;
    private ImageView musicCover;
    private ImageButton musicPlay;
    private ImageButton musicLike;
    private ProgressBar musicProgress;
    private TextView batteryRange;
    private ProgressBar batteryBar;
    private ImageButton phoneNotify;
    private MusicController music;
    private boolean startedMediaWatcher;
    private final Runnable mediaListener = () -> main.post(this::onMusicChanged);

    private int currentPage;
    private int tick;
    private boolean started;
    private String lastMusicKey = "";
    /** Последние ненулевые отступы панелей — не схлопываем layout, когда гость в слоте мигает immersive. */
    private int stableBarTop;
    private int stableBarBottom;
    /** Счётчики для диагноза мигания. */
    private int pauseCount;
    private int stopCount;
    private long lastPauseAt;
    private long lastStopAt;
    /**
     * Гость в ActivityView украл resume — это норма на Flyme, не цикл.
     * Раньше тут был reclaim через {@code CATEGORY_HOME} (cooldown 800 мс):
     * мигание ~1 Гц и погасание заводских статус/климат-панелей.
     */
    private int softPauseCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_home);

        View root = findViewById(R.id.home_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            // Гость из слота может на миг спрятать панели — не схлопываем padding в 0,
            // иначе лаунчер дёргается по высоте. Сами systemUi-флаги НЕ трогаем:
            // LAYOUT_HIDE_NAVIGATION / FULLSCREEN гасят заводской климат и статусбар ГУ.
            int top = bars.top;
            int bottom = bars.bottom;
            if (top > 0) stableBarTop = top;
            if (bottom > 0) stableBarBottom = bottom;
            if (top == 0 && stableBarTop > 0) top = stableBarTop;
            if (bottom == 0 && stableBarBottom > 0) bottom = stableBarBottom;
            if (pager.getPaddingTop() != top || pager.getPaddingBottom() != bottom) {
                trace("панели: верх=" + bars.top + "→" + top + " низ=" + bars.bottom + "→" + bottom);
                pager.setPadding(0, top, 0, bottom);
            }
            return insets;
        });
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(flags -> {
            boolean hideNav = (flags & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0;
            boolean full = (flags & View.SYSTEM_UI_FLAG_FULLSCREEN) != 0;
            boolean immersive = (flags & View.SYSTEM_UI_FLAG_IMMERSIVE) != 0
                    || (flags & View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY) != 0;
            trace("systemUi flags=0x" + Integer.toHexString(flags)
                    + (hideNav ? " HIDE_NAV" : "")
                    + (full ? " FULLSCREEN" : "")
                    + (immersive ? " IMMERSIVE" : ""));
        });
        pager = findViewById(R.id.home_pager);

        pageMain = LayoutInflater.from(this).inflate(R.layout.home_page_main, pager, false);
        pagePanels = buildPanelsPage();
        bindMainPage(pageMain);
        buildMainTiles();

        pager.setAdapter(new PagesAdapter());
        pager.setOffscreenPageLimit(1);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                currentPage = position;
                syncNavExpandButton();
                if (position == 1) {
                    refreshState();
                }
            }
        });

        music = new MusicController(this, HomeConfig.musicPackage(this), this);
        // Подключение к VHAL: без него чтение состояния кнопок будет пустым.
        io(c -> WidgetsCommon.subscribeAll(c));
    }

    // ---- Страницы -------------------------------------------------------------------------

    private final class PagesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return position;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View page = viewType == 0 ? pageMain : pagePanels;
            if (page.getParent() instanceof ViewGroup) {
                ((ViewGroup) page.getParent()).removeView(page);
            }
            page.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return new RecyclerView.ViewHolder(page) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        }
    }

    private void bindMainPage(View page) {
        navSlot = page.findViewById(R.id.home_nav_slot);
        navStatus = page.findViewById(R.id.home_nav_status);
        musicTitle = page.findViewById(R.id.home_music_title);
        musicArtist = page.findViewById(R.id.home_music_artist);
        musicCover = page.findViewById(R.id.home_music_cover);
        musicPlay = page.findViewById(R.id.home_music_play);
        musicLike = page.findViewById(R.id.home_music_like);
        musicProgress = page.findViewById(R.id.home_music_progress);
        batteryRange = page.findViewById(R.id.home_battery_range);
        batteryBar = page.findViewById(R.id.home_battery_bar);
        phoneNotify = page.findViewById(R.id.home_phone_notify);
        phoneNotify.setOnClickListener(v -> {
            PhoneNotifyActionReceiver.toggle(this);
            renderPhoneNotify();
        });
        renderPhoneNotify();
        musicTitle.setSelected(true);

        // Только ActivityView. Выкл — слот пустой (freeform убран).
        navEmbedWanted = HomeConfig.navEmbedEnabled(this);
        embed = null;
        if (navExpandBtn != null) {
            navExpandBtn.hide();
            navExpandBtn = null;
        }
        if (!navEmbedWanted) {
            navStatus.setText(R.string.home_nav_off);
        } else {
            embed = NavEmbed.tryCreate(this, (ViewGroup) navSlot, HomeConfig.navPackage(this),
                    text -> main.post(() -> navStatus.setText(text)));
            if (embed == null) {
                navStatus.setText(R.string.home_nav_tap_to_start);
            } else {
                navStatus.setText("");
                // Поверх SurfaceView ActivityView — отдельное panel-окно, без выреза в карте.
                navExpandBtn = new NavExpandButton(this, navSlot, v -> {
                    if (embed == null) return;
                    embed.expandFullscreen();
                    syncNavExpandButton();
                });
            }
        }
        navSlot.setOnClickListener(v -> {
            if (embed != null) embed.retry();
        });

        page.findViewById(R.id.home_music_prev).setOnClickListener(v -> {
            if (showingRadio()) MediaSessionWatcher.previous(this);
            else music.previous();
        });
        musicPlay.setOnClickListener(v -> {
            if (showingRadio()) MediaSessionWatcher.togglePlayPause(this);
            else music.playPause();
        });
        page.findViewById(R.id.home_music_next).setOnClickListener(v -> {
            if (showingRadio()) MediaSessionWatcher.next(this);
            else music.next();
        });
        musicLike.setOnClickListener(v -> {
            if (showingRadio() || !music.toggleLike()) {
                toast(R.string.home_music_like_unsupported);
                return;
            }
            renderLike();
            main.postDelayed(this::renderLike, 700);
        });
        page.findViewById(R.id.home_music_card).setOnClickListener(v -> {
            if (showingRadio() && MediaSessionWatcher.launchCurrentPlayer(this)) return;
            String pkg = music.packageName();
            if (pkg == null || pkg.isEmpty()) pkg = HomeConfig.musicPackage(this);
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) startSafely(launch);
        });
    }

    private void buildMainTiles() {
        // Сетка 2×3 настраиваемых кнопок (удержание 7 с — выбрать другую).
        LinearLayout grid = pageMain.findViewById(R.id.home_tiles_grid);
        List<String> ids = HomeConfig.mainTiles(this);
        final int cols = 3;
        for (int row = 0; row < 2; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            grid.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (int col = 0; col < cols; col++) {
                final int slot = row * cols + col;
                TileView view = new TileView(this);
                view.setCompact();
                view.bind(HomeTiles.get(ids.get(slot)));
                bindMainTile(view, slot);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                // Зазор между кнопками 14dp (как между карточками), по краям колонки — 0.
                lp.setMargins(col == 0 ? 0 : dp(7), row == 0 ? 0 : dp(7),
                        col == cols - 1 ? 0 : dp(7), row == 0 ? dp(7) : 0);
                line.addView(view, lp);
                tileViews.add(view);
                mainTileViews.add(view);
            }
        }
    }
    // ---- Второй экран ------------------------------------------------------------------------
    //
    //  ┌ Обогрев ───────────┐ ┌ Обдув ───────────────┐ ┌ Система ────────┐
    //  │ Руль и стёкла: 3   │ │ Направление потока: 4│ │ Температура CPU │
    //  │ Сиденья: 2         │ │ Воздух: рециркуляция,│ │ Загрузка CPU    │
    //  └────────────────────┘ │ кондиционер          │ │ Память          │
    //  ┌ Режим езды | Рекуперация (мелко) ┘ └─────────┘ └ Открыть капот ──┘

    private static final class Metric {
        View view;
        TextView value;
        ProgressBar bar;
    }

    private Metric statTemp;
    private Metric statCpu;
    private Metric statRam;
    private Metric statStorage;
    private Metric statAux;
    private Metric statUptime;
    private final SystemStats systemStats = new SystemStats();

    private View buildPanelsPage() {
        // Слева климат сверху и режимы езды снизу, справа система (вертикально) и быстрый доступ.
        // Кнопки везде одного вида: радиус 14dp, иконка 36dp, зазор 10dp; высота ряда общая,
        // ширина карточки пропорциональна числу столбцов.
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(28));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout climate = new LinearLayout(this);
        climate.setOrientation(LinearLayout.HORIZONTAL);
        climate.addView(heatCard(), hLp(3f, 0, 7));
        climate.addView(ventCard(), hLp(2f, 7, 0));
        left.addView(climate, vLp(1.76f, 0, 7));
        left.addView(driveCard(), vLp(1f, 7, 0));
        root.addView(left, hLp(8.8f, 0, 7));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.addView(systemCard(), vLp(1.76f, 0, 7));
        right.addView(quickCard(), vLp(1f, 7, 0));
        root.addView(right, hLp(2.7f, 7, 0));
        return root;
    }

    private LinearLayout.LayoutParams hLp(float weight, int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.setMargins(dp(leftDp), 0, dp(rightDp), 0);
        return lp;
    }

    private LinearLayout.LayoutParams vLp(float weight, int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, weight);
        lp.setMargins(0, dp(topDp), 0, dp(bottomDp));
        return lp;
    }

    /** Карточка секции: тёмная поверхность, необязательный заголовок. */
    private LinearLayout card(int titleRes) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_home_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        if (titleRes != 0) card.addView(cardTitle(titleRes));
        return card;
    }

    /** Заголовок карточки: бежевая метка и капитель с разрядкой — одинаково во всех карточках. */
    private View cardTitle(int titleRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, 0, dp(10));

        View mark = new View(this);
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(getColor(R.color.home_accent));
        shape.setCornerRadius(dp(2));
        mark.setBackground(shape);
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(4), dp(16));
        markLp.rightMargin = dp(8);
        row.addView(mark, markLp);

        TextView title = new TextView(this);
        title.setText(getString(titleRes).toUpperCase(new Locale("ru")));
        title.setTextColor(getColor(R.color.home_text));
        title.setTextSize(13f);
        title.setLetterSpacing(0.12f);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setSingleLine(true);
        row.addView(title);
        return row;
    }

    private static final int TILE_ICON_DP = 36;
    private static final float TILE_LABEL_SP = 12.5f;

    /** Ряд одинаковых кнопок; высоту делит с остальным содержимым карточки. */
    private LinearLayout tilesRow(String... ids) {
        HomeTile[] tiles = new HomeTile[ids.length];
        for (int i = 0; i < ids.length; i++) tiles[i] = HomeTiles.get(ids[i]);
        return tilesRowOf(tiles);
    }

    private LinearLayout tilesRowOf(HomeTile... tiles) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < tiles.length; i++) {
            TileView view = new TileView(this);
            view.setInset(TILE_ICON_DP, TILE_LABEL_SP);
            view.bind(tiles[i]);
            bindPanelTile(view);
            row.addView(view, hLp(1f, i == 0 ? 0 : 5, i == tiles.length - 1 ? 0 : 5));
            tileViews.add(view);
        }
        return row;
    }

    /** Обогревы: сверху руль и стёкла, ниже два сиденья на всю ширину карточки. */
    private View heatCard() {
        LinearLayout card = card(R.string.home_section_heat);
        card.addView(tilesRow("heat_wheel", "heat_windshield", "heat_rear"), vLp(1f, 0, 5));
        card.addView(tilesRow("seat_driver", "seat_passenger"), vLp(1f, 5, 0));
        return card;
    }

    /** Обдув: четыре режима сеткой 2×2. */
    private View ventCard() {
        LinearLayout card = card(R.string.home_section_vent);
        card.addView(tilesRow("vent_face", "vent_floor"), vLp(1f, 0, 5));
        card.addView(tilesRow("vent_face_floor", "vent_floor_windshield"), vLp(1f, 5, 0));
        return card;
    }

    /** Режим езды и рекуперация — в одной карточке, две группы через черту. */
    private View driveCard() {
        LinearLayout card = card(0);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(smallGroup(R.string.home_section_drive,
                "drive_eco", "drive_comfort", "drive_sport"), hLp(1f, 0, 12));
        View divider = new View(this);
        divider.setBackgroundColor(getColor(R.color.home_card_stroke));
        card.addView(divider, new LinearLayout.LayoutParams(dp(1),
                ViewGroup.LayoutParams.MATCH_PARENT));
        card.addView(smallGroup(R.string.home_section_regen,
                "regen_weak", "regen_medium", "regen_strong"), hLp(1f, 12, 0));
        return card;
    }

    private View smallGroup(int titleRes, String... ids) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.addView(cardTitle(titleRes));
        LinearLayout row = tilesRow(ids);
        group.addView(row, vLp(1f, 0, 0));
        return group;
    }

    /** Быстрый доступ: капот и меню приложения — крупные кнопки того же вида. */
    private View quickCard() {
        LinearLayout card = card(R.string.home_section_quick);
        card.addView(tilesRowOf(HomeTiles.get("hood"), HomeTiles.MENU), vLp(1f, 0, 0));
        return card;
    }

    /** Система: вертикальный список показателей. */
    private View systemCard() {
        LinearLayout card = card(R.string.home_section_system);
        statTemp = metric(R.string.home_stat_temp);
        statCpu = metric(R.string.home_stat_cpu);
        statRam = metric(R.string.home_stat_ram);
        statStorage = metric(R.string.home_stat_storage);
        statAux = metric(R.string.home_stat_aux);
        statUptime = metric(R.string.home_stat_uptime);
        statUptime.bar.setVisibility(View.INVISIBLE);
        Metric[] all = {statTemp, statCpu, statRam, statStorage, statAux, statUptime};
        for (int i = 0; i < all.length; i++) {
            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(getColor(R.color.home_card_stroke));
                card.addView(line, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }
            card.addView(all[i].view, vLp(1f, 0, 0));
        }
        return card;
    }

    private Metric metric(int labelRes) {
        Metric m = new Metric();
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setGravity(Gravity.CENTER_VERTICAL);
        block.setPadding(dp(2), 0, dp(2), 0);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.BOTTOM);
        TextView label = new TextView(this);
        label.setText(getString(labelRes).toUpperCase(new Locale("ru")));
        label.setTextColor(getColor(R.color.home_text_dim));
        label.setAlpha(0.8f);
        label.setTextSize(11f);
        label.setLetterSpacing(0.1f);
        label.setSingleLine(true);
        line.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        m.value = new TextView(this);
        m.value.setText(R.string.home_battery_unknown);
        m.value.setTextColor(getColor(R.color.home_text));
        m.value.setTextSize(18f);
        m.value.setSingleLine(true);
        m.value.setTypeface(m.value.getTypeface(), android.graphics.Typeface.BOLD);
        line.addView(m.value);
        block.addView(line);

        m.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        m.bar.setMax(100);
        m.bar.setProgressDrawable(getDrawable(R.drawable.progress_home));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        barParams.topMargin = dp(6);
        block.addView(m.bar, barParams);
        m.view = block;
        return m;
    }
    private void renderStats(SystemStats.Snapshot s, float aux) {
        if (statTemp == null) return;
        if (Float.isNaN(aux)) {
            statAux.value.setText(R.string.home_battery_unknown);
            statAux.bar.setProgress(0);
        } else {
            statAux.value.setText(String.format(Locale.US, "%.1f В", aux));
            statAux.bar.setProgress(Math.max(0, Math.min(100,
                    Math.round((aux - 10f) / 5f * 100f))));
        }
        if (s == null) return;
        statStorage.value.setText(s.storageText());
        statStorage.bar.setProgress(Math.max(0, s.storagePercent()));
        statUptime.value.setText(s.uptimeText());
        if (Float.isNaN(s.tempC)) {
            statTemp.value.setText(R.string.home_battery_unknown);
            statTemp.bar.setProgress(0);
        } else {
            statTemp.value.setText(String.format(Locale.US, "%d °C", Math.round(s.tempC)));
            statTemp.bar.setProgress(Math.max(0, Math.min(100,
                    Math.round((s.tempC - 30f) / 70f * 100f))));
        }
        if (s.cpuPercent < 0) {
            statCpu.value.setText(R.string.home_battery_unknown);
            statCpu.bar.setProgress(0);
        } else {
            statCpu.value.setText(String.format(Locale.US, "%d %%", s.cpuPercent));
            statCpu.bar.setProgress(s.cpuPercent);
        }
        statRam.value.setText(s.ramText());
        statRam.bar.setProgress(Math.max(0, s.ramPercent()));
    }

    // ---- Жизненный цикл ----------------------------------------------------------------------

    @Override
    protected void onStart() {
        super.onStart();
        if (navEmbedWanted != HomeConfig.navEmbedEnabled(this)
                || (embed != null && !embed.pkg().equals(HomeConfig.navPackage(this)))) {
            recreate();
            return;
        }
        started = true;
        trace("onStart (навигатор: " + (embed != null ? "встроенный" : "выкл") + ")");
        if (embed != null) {
            embed.setForeground(true);
        }
        syncNavExpandButton();
        try {
            VehicleState.get().addListener(this);
        } catch (Throwable t) {
            LogStore.add(this, "home: vehicle state unavailable: " + t);
        }
        music.start();
        ensureMediaWatcher();
        // Рабочий стол открывается после пробуждения: заодно проверяем, что режим езды
        // и рекуперация в машине те, что выбраны в приложении.
        com.ex2tools.iv.service.DriveRegenWatchService.sync(getApplicationContext());
        com.ex2tools.iv.media.MediaControlService.sync(getApplicationContext());
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override
    protected void onResume() {
        super.onResume();
        trace("onResume page=" + currentPage
                + " embed=" + (embed != null)
                + " pauses=" + pauseCount + " stops=" + stopCount
                + " soft=" + softPauseCount);
        renderPhoneNotify();
    }

    @Override
    protected void onPause() {
        long now = android.os.SystemClock.elapsedRealtime();
        long dt = lastPauseAt == 0 ? -1 : now - lastPauseAt;
        lastPauseAt = now;
        pauseCount++;
        trace("onPause #" + pauseCount + (dt >= 0 ? (" Δ" + dt + "мс") : ""));
        // Только диагностика — reclaim через HOME гасит панели ГУ и даёт мигание.
        diagnoseFocusLoss("onPause");
        super.onPause();
    }

    @Override
    protected void onStop() {
        long now = android.os.SystemClock.elapsedRealtime();
        long dt = lastStopAt == 0 ? -1 : now - lastStopAt;
        lastStopAt = now;
        stopCount++;
        // Полноэкранный навигатор — обычный уход с Home, не soft-stop слота.
        boolean soft = embed != null && embed.isSettledInSlot() && !embed.isExpanded();
        trace("onStop #" + stopCount + (dt >= 0 ? (" Δ" + dt + "мс") : "")
                + (soft ? " soft(гость_в_слоте)" : "")
                + (embed != null && embed.isExpanded() ? " expand" : ""));
        diagnoseFocusLoss("onStop");
        if (soft) {
            // Гость в VD слота забрал resume — ожидаемо для ActivityView на Flyme.
            // Не глушим слот, не трогаем ticker/музыку и НЕ зовём HOME-reclaim:
            // иначе мигание ~1 Гц и пропадают заводские статус/климат.
            softPauseCount++;
            trace("LOAD soft-stop #" + softPauseCount
                    + ": setForeground/HOME пропущены");
            super.onStop();
            return;
        }
        started = false;
        if (navExpandBtn != null) navExpandBtn.hide();
        if (embed != null) embed.setForeground(false);
        main.removeCallbacks(ticker);
        try {
            VehicleState.get().removeListener(this);
        } catch (Throwable ignored) {
        }
        music.stop();
        MediaSessionWatcher.removeListener(mediaListener);
        if (startedMediaWatcher) {
            startedMediaWatcher = false;
            try {
                if (!com.ex2tools.iv.Prefs.overlayEnabled(this,
                        com.ex2tools.iv.widgets.WidgetsCommon.SIZE_PLAYER)) {
                    MediaSessionWatcher.stop();
                }
            } catch (Throwable ignored) {
            }
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (navExpandBtn != null) {
            navExpandBtn.hide();
            navExpandBtn = null;
        }
        if (embed != null) embed.release();
        io.shutdown();
        super.onDestroy();
    }

    /**
     * Кнопка разворота поверх слота: только когда карта уже в VD (иначе на эмуляторе
     * ранний panel-window оставляет чёрную дыру ActivityView).
     */
    private void syncNavExpandButton() {
        if (navExpandBtn == null) return;
        boolean show = started && currentPage == 0 && embed != null
                && embed.isSettledInSlot() && !embed.isExpanded();
        if (show) navExpandBtn.show();
        else navExpandBtn.hide();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        trace("onNewIntent " + intent);
        // Повторное нажатие «Домой» возвращает на первый экран.
        if (pager != null && currentPage != 0) pager.setCurrentItem(0, true);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        trace("фокус окна: " + hasFocus);
        if (!hasFocus) diagnoseFocusLoss("потеря_фокуса");
    }

    /**
     * Кто перебил Home. Только журнал — без reclaim через {@code CATEGORY_HOME}:
     * на Flyme это гасит статус/климат и даёт мигание раз в секунду.
     */
    private void diagnoseFocusLoss(String why) {
        final String navPkg = embed != null ? embed.pkg() : HomeConfig.navPackage(this);
        final boolean embedOn = embed != null;
        final boolean settled = embed != null && embed.isSettledInSlot();
        final int page = currentPage;
        final Context ctx = getApplicationContext();
        final long t0 = android.os.SystemClock.elapsedRealtime();
        io.execute(() -> {
            try {
                android.app.ActivityManager am =
                        (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                StringBuilder tops = new StringBuilder();
                String first = null;
                for (android.app.ActivityManager.RunningTaskInfo ti : am.getRunningTasks(6)) {
                    String name = ti.topActivity == null ? "?" : ti.topActivity.flattenToShortString();
                    if (first == null) first = name;
                    tops.append(' ').append(name).append(" |");
                }
                String guestWhere = "?";
                try {
                    String list = com.ex2tools.iv.car.PrivShell.run("am stack list", 3000);
                    guestWhere = parseGuestWhere(list, navPkg);
                } catch (Throwable ignored) {
                }
                long diagMs = android.os.SystemClock.elapsedRealtime() - t0;
                String verdict;
                if (first != null && first.startsWith("com.ex2tools.iv/.MainActivity")) {
                    verdict = "открыли_настройки_EX2 (ожидаемо)";
                } else if (settled && navPkg != null && first != null
                        && first.startsWith(navPkg + "/")
                        && (guestWhere.startsWith("в_слоте") || guestWhere.contains("VD"))) {
                    verdict = "гость_в_слоте_resume (ожидаемо, без reclaim)";
                } else if (settled && first != null
                        && first.startsWith("com.ex2tools.iv/.home.HomeActivity")) {
                    verdict = "Home_без_фокуса_гость_в_слоте (ожидаемо, без reclaim)";
                } else if (first != null && first.startsWith("com.ex2tools.iv/.home.HomeActivity")) {
                    verdict = "сверху_всё_ещё_Home — странная потеря фокуса";
                } else if (navPkg != null && first != null && first.startsWith(navPkg + "/")) {
                    if (guestWhere.contains("экран0") || guestWhere.contains("display0")
                            || guestWhere.contains("РАЗВЁРНУТ")) {
                        verdict = "гость_на_полный_экран (escape)";
                    } else if (guestWhere.startsWith("в_слоте") || guestWhere.contains("VD")) {
                        verdict = "гость_в_слоте_ещё_не_settled";
                    } else {
                        verdict = "сверху_пакет_навигатора where=" + guestWhere;
                    }
                } else if (first != null && (first.contains("flyme.auto.hvac")
                        || first.contains("flyme.auto.energy")
                        || first.contains("systemui")
                        || first.contains("AppList"))) {
                    verdict = "сверху_системное_Flyme/панель: " + first;
                } else {
                    verdict = "сверху_другое: " + first;
                }
                LogStore.add(ctx, "home: DIAG " + why
                        + " | " + verdict
                        + " | guest=" + guestWhere
                        + " | embed=" + embedOn
                        + " settled=" + settled
                        + " page=" + page
                        + " | diagMs=" + diagMs
                        + " | tops:" + tops);
            } catch (Throwable t) {
                LogStore.add(ctx, "home: DIAG " + why + " failed: " + t);
            }
        });
    }

    private static String parseGuestWhere(String list, String pkg) {
        if (list == null || pkg == null || pkg.isEmpty()) return "нет";
        int stackId = -1;
        int displayId = -1;
        String bounds = "";
        boolean found = false;
        for (String line : list.split("\n")) {
            line = line.trim();
            if (line.startsWith("Stack id=")) {
                try {
                    String[] p = line.split("\\s+");
                    stackId = Integer.parseInt(p[1].substring("id=".length()));
                    for (String part : p) {
                        if (part.startsWith("displayId=")) {
                            displayId = Integer.parseInt(part.substring("displayId=".length()));
                        }
                        if (part.startsWith("bounds=")) bounds = part.substring("bounds=".length());
                    }
                } catch (Throwable ignored) {
                }
            } else if (line.contains(pkg + "/")) {
                found = true;
                break;
            }
        }
        if (!found) return "нет_процесса";
        if (displayId == 0) return "РАЗВЁРНУТ_экран0 stack=" + stackId + " " + bounds;
        if (displayId > 0) return "в_слоте_или_VD" + displayId + " stack=" + stackId + " " + bounds;
        return "неясно stack=" + stackId;
    }

    @Override
    public void onBackPressed() {
        // Лаунчер не закрывается кнопкой «Назад».
        if (pager != null && currentPage != 0) pager.setCurrentItem(0, true);
    }

    // ---- Цикл обновления -----------------------------------------------------------------------

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (music != null) music.refresh();
            MediaSessionWatcher.Snapshot radio = MediaSessionWatcher.snapshot();
            boolean playing = showingRadio() && radio != null
                    ? radio.playing
                    : music != null && music.playing();
            if (playing) {
                updateMusicProgress();
            }
            // Состояние плиток / слота навигатора — раз в ~3 с (при игре) или каждый idle-тик.
            if (!playing || (++tick % STATE_EVERY_TICKS == 0)) {
                refreshState();
                syncNavExpandButton();
            }
            main.postDelayed(this, playing ? TICK_PLAYING_MS : TICK_IDLE_MS);
        }
    };

    private final Runnable stateRunnable = this::refreshState;

    @Override
    public void onVehicleStateChanged() {
        main.removeCallbacks(stateRunnable);
        main.postDelayed(stateRunnable, 250);
    }

    private void refreshSoon() {
        main.removeCallbacks(stateRunnable);
        main.postDelayed(stateRunnable, 350);
        main.postDelayed(stateRunnable, 1500);
    }

    private void refreshState() {
        if (!started) return;
        io(c -> {
            try {
                WidgetsCommon.checkWheelPending(c);
            } catch (Throwable ignored) {
            }
            final int[] states = new int[tileViews.size()];
            for (int i = 0; i < states.length; i++) {
                states[i] = tileViews.get(i).tile().readState(c);
            }
            Integer soc = null;
            float range = Float.NaN;
            float aux = Float.NaN;
            try {
                // Та же логика, что у виджета запаса: сначала обучаемая модель, иначе заводской.
                com.ex2tools.iv.car.RangeModel.sample(c);
                soc = WidgetsCommon.readSoc();
                float learned = com.ex2tools.iv.car.RangeModel.estimateKm(c);
                float factory = WidgetsCommon.readRangeKm();
                range = Float.isNaN(learned) ? factory : learned;
                aux = Telemetry.aux12v(c);
            } catch (Throwable ignored) {
            }
            SystemStats.Snapshot snap = null;
            try {
                snap = systemStats.read(c, currentPage == 1);
            } catch (Throwable ignored) {
            }
            final SystemStats.Snapshot snapFinal = snap;
            final Integer socFinal = soc;
            final float rangeFinal = range;
            final float auxFinal = aux;
            main.post(() -> {
                for (int i = 0; i < states.length && i < tileViews.size(); i++) {
                    tileViews.get(i).render(states[i]);
                }
                renderBattery(socFinal, rangeFinal);
                renderPhoneNotify();
                renderStats(snapFinal, auxFinal);
            });
        });
    }

    private void renderBattery(Integer soc, float range) {
        batteryRange.setText(Float.isNaN(range)
                ? getString(R.string.home_battery_unknown)
                : getString(R.string.home_battery_range, Math.round(range)));
        batteryBar.setProgress(soc == null ? 0 : soc);
    }

    private void renderPhoneNotify() {
        if (phoneNotify == null) return;
        boolean enabled = Prefs.phoneMirror(this);
        phoneNotify.setImageResource(enabled
                ? R.drawable.ic_phone_notify : R.drawable.ic_phone_notify_off);
        phoneNotify.setColorFilter(getColor(enabled ? R.color.home_text : R.color.home_text_dim));
        phoneNotify.setAlpha(enabled ? 1f : 0.55f);
    }

    // ---- Музыка --------------------------------------------------------------------------------

    @Override
    public void onMusicChanged() {
        MediaSessionWatcher.Snapshot radio = MediaSessionWatcher.snapshot();
        boolean radioUi = showingRadio();
        String title = radioUi && radio != null ? radio.title : music.title();
        String artist = radioUi && radio != null ? radio.artist : music.artist();
        boolean hasSession = radioUi || music.hasSession();
        boolean playing = radioUi && radio != null ? radio.playing : music.playing();
        if (!hasSession) {
            boolean noAccess = !music.error().isEmpty();
            musicTitle.setText(noAccess ? R.string.home_music_no_access : R.string.home_music_idle);
            musicArtist.setText(noAccess ? "" : getString(R.string.home_music_open));
        } else {
            musicTitle.setText(title.isEmpty() ? getString(R.string.home_music_idle) : title);
            musicArtist.setText(artist);
        }
        musicPlay.setImageResource(playing ? R.drawable.ic_home_pause : R.drawable.ic_home_play);
        // coverFingerprint меняется и после фоновой загрузки http(s) обложки (Geely Sound).
        String key = title + "\u0000" + artist + "\u0000"
                + (radioUi && radio != null ? String.valueOf(radio.artwork) : music.coverFingerprint());
        if (!key.equals(lastMusicKey)) {
            lastMusicKey = key;
            Bitmap cover = radioUi && radio != null ? radio.artwork : music.cover();
            if (cover != null) {
                musicCover.setPadding(0, 0, 0, 0);
                musicCover.setImageBitmap(cover);
            } else {
                int pad = dp(24);
                musicCover.setPadding(pad, pad, pad, pad);
                musicCover.setImageResource(R.drawable.ic_home_note);
            }
        }
        renderLike();
        updateMusicProgress();
    }

    private void ensureMediaWatcher() {
        try {
            if (!MediaSessionWatcher.isStarted()) {
                MediaSessionWatcher.start(getApplicationContext(), null);
                startedMediaWatcher = true;
            }
            MediaSessionWatcher.addListener(mediaListener);
        } catch (Throwable t) {
            LogStore.add(this, "home: media watcher unavailable: " + t);
        }
    }

    private boolean showingRadio() {
        MediaSessionWatcher.Snapshot snap = MediaSessionWatcher.snapshot();
        if (snap == null || !snap.hasSession
                || !MediaSessionWatcher.isRadioPackage(snap.packageName)) {
            return false;
        }
        return snap.playing || music == null || !music.playing();
    }

    /** Сердечко: бежевое и залитое, если трек уже в «Мне нравится». */
    private void renderLike() {
        if (musicLike == null || music == null) return;
        boolean radioUi = showingRadio();
        boolean liked = !radioUi && music.hasSession() && music.liked();
        musicLike.setImageResource(liked ? R.drawable.ic_home_liked : R.drawable.ic_home_like);
        musicLike.setColorFilter(liked ? getColor(R.color.home_accent) : getColor(R.color.home_text));
        musicLike.setAlpha(!radioUi && music.likeAvailable() ? 1f : 0.4f);
    }

    private void updateMusicProgress() {
        float p = showingRadio() || music == null ? -1f : music.progress();
        musicProgress.setVisibility(p < 0f ? View.INVISIBLE : View.VISIBLE);
        if (p >= 0f) musicProgress.setProgress(Math.round(p * 1000f));
    }

    /** Строка в журнал: «Инфо» -> «Журнал лаунчера». */
    private void trace(String text) {
        LogStore.add(getApplicationContext(), "home: " + text);
    }

    // ---- Кнопки ------------------------------------------------------------------------------------

    private void runTile(TileView view) {
        HomeTile tile = view.tile();
        if (tile == null || tile.action == null) return;
        try {
            tile.action.run(this);
        } catch (Throwable t) {
            LogStore.add(this, "home tile " + tile.id + " failed: " + t);
            toast(R.string.home_toast_unavailable);
        }
        refreshSoon();
    }

    private void bindPanelTile(TileView view) {
        HomeTile tile = view.tile();
        if (tile != null && isSeatTile(tile.id)) {
            int area = "seat_passenger".equals(tile.id)
                    ? HomeTiles.AREA_SEAT_PASSENGER : HomeTiles.AREA_SEAT_DRIVER;
            SeatHeatHoldMenu.bind(view, area, this::refreshSoon);
            return;
        }
        view.setOnClickListener(v -> runTile(view));
    }

    private void bindMainTile(TileView view, int slot) {
        view.setOnClickListener(null);
        view.setOnLongClickListener(null);
        view.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean moved;
            private boolean reassignFired;
            private boolean seatLevelPicked;
            private SeatHeatHoldMenu seatHold;

            private final Runnable reassign = () -> {
                if (moved || reassignFired || seatLevelPicked) return;
                // Меню уровней уже на экране — переназначение запрещено для этого жеста.
                if (seatHold != null && seatHold.isMenuShown()) return;
                reassignFired = true;
                if (seatHold != null) seatHold.cancel();
                try {
                    view.performHapticFeedback(
                            android.view.HapticFeedbackConstants.LONG_PRESS);
                } catch (Throwable ignored) {
                }
                showPicker(slot);
            };

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                HomeTile tile = view.tile();
                boolean seat = tile != null && isSeatTile(tile.id);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        moved = false;
                        reassignFired = false;
                        seatLevelPicked = false;
                        main.removeCallbacks(reassign);
                        if (seat) {
                            setPagerSwipeEnabled(false);
                            int area = "seat_passenger".equals(tile.id)
                                    ? HomeTiles.AREA_SEAT_PASSENGER
                                    : HomeTiles.AREA_SEAT_DRIVER;
                            seatHold = new SeatHeatHoldMenu(HomeActivity.this, area,
                                    new SeatHeatHoldMenu.Listener() {
                                        @Override
                                        public void onTap() {
                                            // Короткий тап — ниже через runTile.
                                        }

                                        @Override
                                        public void onLevel(int level) {
                                            seatLevelPicked = true;
                                            main.removeCallbacks(reassign);
                                            io(c -> WidgetsCommon.setSeatHeat(c, area, level));
                                            refreshSoon();
                                        }

                                        @Override
                                        public void onMenuOpened() {
                                            // Уровни важнее переназначения слота.
                                            main.removeCallbacks(reassign);
                                            setPagerSwipeEnabled(false);
                                        }
                                    });
                            // Якорь нужен для PopupWindow внутри Activity.
                            seatHold.touchListener(view);
                            seatHold.onTouchEvent(event);
                            // Fallback: если меню уровней не открылось — тогда уже picker.
                            main.postDelayed(reassign, SEAT_REASSIGN_FALLBACK_MS);
                        } else {
                            seatHold = null;
                            main.postDelayed(reassign, REASSIGN_HOLD_MS);
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (Math.hypot(dx, dy) > dp(18)) {
                            // Для меню сиденья горизонтальный сдвиг — выбор режима, не отмена.
                            if (seatHold == null || !seatHold.isMenuShown()) {
                                moved = true;
                                main.removeCallbacks(reassign);
                            }
                        }
                        if (seatHold != null) {
                            setPagerSwipeEnabled(false);
                            seatHold.onTouchEvent(event);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        main.removeCallbacks(reassign);
                        boolean hadSeatMenu = seatHold != null && seatHold.isMenuShown();
                        if (seatHold != null) seatHold.onTouchEvent(event);
                        setPagerSwipeEnabled(true);
                        if (event.getActionMasked() == MotionEvent.ACTION_UP
                                && !moved && !reassignFired
                                && !seatLevelPicked && !hadSeatMenu) {
                            runTile(view);
                        }
                        seatHold = null;
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private static boolean isSeatTile(String id) {
        return "seat_driver".equals(id) || "seat_passenger".equals(id);
    }

    /** Пока тянем меню подогрева — не даём ViewPager2 листать страницы лаунчера. */
    private void setPagerSwipeEnabled(boolean enabled) {
        if (pager != null) pager.setUserInputEnabled(enabled);
    }

    private void showPicker(int slot) {
        final List<HomeTile> all = HomeTiles.all();
        final String[] names = new String[all.size() + 1];
        for (int i = 0; i < all.size(); i++) names[i] = getString(all.get(i).labelRes);
        names[all.size()] = getString(R.string.home_picker_reset);
        new AlertDialog.Builder(this)
                .setTitle(R.string.home_picker_title)
                .setItems(names, (d, which) -> {
                    if (which == all.size()) {
                        HomeConfig.resetMainTiles(this);
                    } else {
                        HomeConfig.setMainTile(this, slot, all.get(which).id);
                    }
                    rebindMainTiles();
                })
                .show();
    }

    private void rebindMainTiles() {
        List<String> ids = HomeConfig.mainTiles(this);
        for (int i = 0; i < mainTileViews.size(); i++) {
            TileView view = mainTileViews.get(i);
            view.bind(HomeTiles.get(ids.get(i)));
            bindMainTile(view, i);
        }
        refreshState();
    }

    // ---- Вспомогательное для кнопок ---------------------------------------------------------------

    public void io(Job job) {
        try {
            io.execute(() -> {
                try {
                    job.run(getApplicationContext());
                } catch (Throwable t) {
                    LogStore.add(getApplicationContext(), "home job failed: " + t);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public void toast(int resId) {
        main.post(() -> Toast.makeText(this, resId, Toast.LENGTH_SHORT).show());
    }

    public void confirm(int messageRes, Runnable onYes) {
        new AlertDialog.Builder(this)
                .setMessage(messageRes)
                .setPositiveButton(R.string.home_confirm_yes, (d, w) -> onYes.run())
                .setNegativeButton(R.string.home_confirm_no, null)
                .show();
    }

    public void startSafely(Intent intent) {
        try {
            startActivity(intent);
        } catch (Throwable t) {
            LogStore.add(this, "home start failed: " + t);
            toast(R.string.home_toast_open_failed);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

