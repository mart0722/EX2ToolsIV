package com.ex2tools.iv.climate;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.sensor.CabinSensor;
import com.ex2tools.iv.sensor.MiBeacon;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.state.VehicleState;
import com.ex2tools.iv.vehicle.CommandDispatcher;

import java.util.Locale;

/**
 * Термостат салона по BLE-датчику.
 *
 * <p>Модель EX2: штатный климат — это не «температура салона», а мощность
 * PTC-печки / заслонок (16..32, где ~23 — ещё холодно, 31..32 — очень горячий
 * воздух). Поэтому цифра штатного климата используется только как актуатор
 * (ступень нагрева 0..5 между «выкл» и «максимум»), а цель — температура
 * салона с датчика.</p>
 *
 * <p>Фазы: BOOST (|Δ| ≥ порога) → APPROACH (плавное снижение ступени с
 * поправкой на скорость изменения) → HOLD (удержание на выученной/заданной
 * ступени; действие при достижении цели настраивается). Режим «Авто» сам
 * управляет вентилятором, обдувом, AC и рециркуляцией; режим «Гибкий» берёт
 * обдув/вентилятор/AC/рециркуляцию из настроек. Ручная правка цифры печки в
 * штатном климате запоминается как ступень удержания, а не как цель.</p>
 */
public final class Thermostat {

    public static final float DEADBAND = 0.5f;
    public static final float MAX_TRIM = 2f;
    public static final long STALE_MS = 6 * 60_000L;

    private static final long SETPOINT_MIN_MS = 25_000L;
    private static final long FAN_MIN_MS = 10_000L;
    private static final long MODE_MIN_MS = 20_000L;
    private static final long FAN_SOFT_START_MS = 30_000L;
    private static final long MANUAL_CHECK_AFTER_MS = 20_000L;
    private static final long FRESH_FOR_MS = 120_000L;
    private static final long MANUAL_HOLD_MS = 10 * 60_000L;
    /** Как часто перепроверять/повторять принудительное выключение рециркуляции. */
    private static final long RECIRC_RETRY_MS = 10_000L;
    private static final float MAX_JUMP_C = 2.0f;
    private static final float CONFIRM_JUMP_C = 1.0f;
    private static final float EMA_ALPHA = 0.5f;

    private static final int PHASE_IDLE = 0;
    private static final int PHASE_BOOST_HEAT = 1;
    private static final int PHASE_BOOST_COOL = 2;
    private static final int PHASE_APPROACH_HEAT = 3;
    private static final int PHASE_APPROACH_COOL = 4;
    private static final int PHASE_HOLD = 5;
    /** В HOLD держим тёплый режим (ступень печки) или прохладный (AC/минимум). */
    private static final int HOLD_HEAT = 0;
    private static final int HOLD_COOL = 1;

    /** Ступени нагрева: 0 — печка выкл, 5 — максимум. */
    public static final int LEVELS = 5;
    private static final int VENT_FACE = 1;
    private static final int VENT_FLOOR = 2;
    private static final int VENT_WINDSHIELD = 4;
    private static final int VENT_FLOOR_WINDSHIELD = 6;

    private static boolean enabled;
    private static int phase = PHASE_IDLE;
    private static long phaseStartedAt;
    private static float acceptedCabin = Float.NaN;
    private static float pendingCabin = Float.NaN;
    private static float cabin = Float.NaN;
    private static long cabinAt;
    private static int lastSetpoint = -1;
    private static int lastFan = -1;
    private static int lastVent = -1;
    private static Boolean lastAc;
    private static Boolean lastRecirc;
    private static long lastSetpointAt;
    private static long lastFanAt;
    private static long lastVentAt;
    private static long lastAcAt;
    private static long lastRecircAt;

    private static int lastHumidity = -1;
    private static int lastLevel = 0;
    private static int lastDial = -1;
    private static int lastApproachLevel = 2;
    private static float prevCabin = Float.NaN;
    private static long prevCabinAt;
    private static float cabinRate = Float.NaN; // °C/мин
    private static long recircSince;
    private static long freshUntil;
    private static long manualUntil;
    private static int manualLevel = -1;
    private static int manualDial = -1;
    private static int holdMode = HOLD_HEAT;
    private static long climateStartedAt;
    private static boolean ventOverride;
    private static boolean acOverride;
    private static boolean recircOverride;
    private static Context lastContext;

    private Thermostat() {
    }

    /**
     * Ручное действие пользователя (виджет, голос, сценарий, штатная панель через
     * виджетный путь): сразу переводит канал под ручное управление до выключения/
     * включения автоклимата, не дожидаясь опроса VHAL в detectManualOverrides().
     */
    public static synchronized void onManualOverride(Context c, String channel) {
        if (channel == null) return;
        Context ctx = c != null ? c.getApplicationContext() : lastContext;
        if (ctx != null) lastContext = ctx;
        if (!enabled) return;
        if (ctx != null && !Prefs.climateEnabled(ctx)) return;
        if ("vent".equals(channel)) {
            if (ventOverride) return;
            ventOverride = true;
        } else if ("ac".equals(channel)) {
            if (acOverride) return;
            acOverride = true;
        } else if ("recirc".equals(channel)) {
            // «Полностью выключить» в «Гибком»: ручное включение не должно
            // отключать принудительное выключение рециркуляции.
            if (isRecircForcedOff(ctx)) return;
            if (recircOverride) return;
            recircOverride = true;
        } else {
            return;
        }
        if (ctx != null) {
            LogStore.add(ctx, "climate: manual " + channel + ", " + channel + " control paused");
        }
    }

    public static void onManualOverride(String channel) {
        onManualOverride(null, channel);
    }

    /** Активен ли термостат в памяти процесса (для onDestroy сервиса). */
    public static synchronized boolean isActive() {
        return enabled;
    }

    /**
     * Для фонового сервиса: после перезапуска процесса/загрузки, если климат
     * включён в настройках, снова активировать термостат (статическое
     * {@code enabled} живёт только в памяти процесса).
     */
    public static synchronized void ensureRunning(Context c) {
        if (!enabled && Prefs.climateEnabled(c) && !Prefs.sensorMac(c).isEmpty()) {
            applyTargetNow(c);
        }
    }

    public static synchronized void onReading(Context c, MiBeacon.Reading reading) {
        if (reading == null || Float.isNaN(reading.tempC)) return;
        if (!Prefs.climateEnabled(c)) return;
        if (System.currentTimeMillis() - reading.at > STALE_MS) return;
        VehicleState state = VehicleState.get();
        if (!state.isReady() && !state.ensure(c)) return;

        float raw = reading.tempC;
        if (Float.isNaN(acceptedCabin)) {
            acceptedCabin = raw;
        } else {
            float diff = raw - acceptedCabin;
            if (Math.abs(diff) <= MAX_JUMP_C) {
                acceptedCabin = acceptedCabin + diff * EMA_ALPHA;
                pendingCabin = Float.NaN;
            } else if (!Float.isNaN(pendingCabin)
                    && Math.abs(raw - pendingCabin) <= CONFIRM_JUMP_C) {
                LogStore.add(c, String.format(Locale.US,
                        "climate: jump confirmed %.1f -> %.1f C", acceptedCabin, raw));
                acceptedCabin = raw;
                pendingCabin = Float.NaN;
            } else {
                pendingCabin = raw;
                LogStore.add(c, String.format(Locale.US,
                        "climate: jump ignored, kept %.1f, saw %.1f C", acceptedCabin, raw));
                return;
            }
        }
        long now = System.currentTimeMillis();
        cabin = acceptedCabin;
        cabinAt = now;
        lastHumidity = reading.humidity;
        updateRate(now);
        if (!enabled) return;

        // Ручная правка цифры печки в штатном климате: не считаем её новой
        // целью салона, а запоминаем как ступень удержания (на 10 минут
        // удерживаем именно её, дальше — обычная логика).
        float applied = Prefs.climateApplied(c);
        if (!Float.isNaN(applied) && now - Prefs.climateActionAt(c) > MANUAL_CHECK_AFTER_MS) {
            Float current = ClimateController.get().currentTarget();
            if (current != null && Math.abs(current - applied) >= 0.5f) {
                int lvl = levelForDial(Prefs.climateDialOff(c), Prefs.climateDialMax(c),
                        Math.round(current));
                Prefs.setClimateHoldLevel(c, lvl);
                manualLevel = lvl;
                manualDial = Math.max(17, Math.min(32, Math.round(current)));
                manualUntil = now + MANUAL_HOLD_MS;
                Prefs.setClimateApplied(c, current);
                phase = PHASE_HOLD;
                holdMode = HOLD_HEAT;
                phaseStartedAt = now;
                resetTimers();
                LogStore.add(c, String.format(Locale.US,
                        "climate: manual dial %.1f -> hold level %d (dial %d, %d min)",
                        current, lvl, manualDial, MANUAL_HOLD_MS / 60_000L));
                ClimateLog.append(c, "manual", null);
            }
        }
        float target = Prefs.climateTarget(c);
        evaluate(c, target, false);
    }

    private static void updateRate(long now) {
        if (prevCabinAt > 0 && !Float.isNaN(prevCabin)) {
            float minutes = (now - prevCabinAt) / 60_000f;
            if (minutes >= 0.1f && minutes <= 5.0f) {
                float inst = (cabin - prevCabin) / minutes;
                inst = Math.max(-2.0f, Math.min(2.0f, inst));
                cabinRate = Float.isNaN(cabinRate) ? inst : cabinRate * 0.5f + inst * 0.5f;
            } else if (minutes > 5.0f) {
                cabinRate = Float.NaN;
            }
        }
        prevCabin = cabin;
        prevCabinAt = now;
    }

    public static synchronized void onUserTarget(Context c, float target) {
        if (!Prefs.climateEnabled(c)) return;
        float value = Math.max(17f, Math.min(32f, target));
        phase = PHASE_IDLE;
        resetTimers();
        LogStore.add(c, String.format(Locale.US, "climate: target %.1f", value));
        ClimateLog.append(c, "target", null);
        if (enabled && hasFreshCabin()) {
            evaluate(c, value, true);
        }
    }

    /** Включение термостата: применить цель и запустить фазу. */
    public static synchronized void applyTargetNow(Context c) {
        if (Prefs.sensorMac(c).isEmpty()) {
            LogStore.add(c, "climate: sensor not configured, setpoint untouched");
            return;
        }
        float target = Prefs.climateTarget(c);
        enabled = true;
        phase = PHASE_IDLE;
        holdMode = HOLD_HEAT;
        phaseStartedAt = System.currentTimeMillis();
        acceptedCabin = Float.NaN;
        pendingCabin = Float.NaN;
        cabin = Float.NaN;
        cabinAt = 0L;
        lastHumidity = -1;
        prevCabin = Float.NaN;
        prevCabinAt = 0L;
        cabinRate = Float.NaN;
        manualLevel = -1;
        manualDial = -1;
        manualUntil = 0L;
        recircSince = 0L;
        freshUntil = 0L;
        lastLevel = 0;
        lastDial = -1;
        lastApproachLevel = 2;
        climateStartedAt = System.currentTimeMillis();
        ventOverride = false;
        acOverride = false;
        recircOverride = false;
        resetState();
        LogStore.add(c, String.format(Locale.US,
                "climate: on, target %.0f C (mode=%s)", target,
                Prefs.climateMode(c) == 0 ? "auto" : "flex"));
        ClimateLog.append(c, "on", null);
        MiBeacon.Reading last = CabinSensor.get(c).last();
        if (last != null && !Float.isNaN(last.tempC)
                && System.currentTimeMillis() - last.at <= STALE_MS) {
            onReading(c, last);
        }
    }

    /** Выключение термостата: печку в «выкл» (холодный обдув), чтобы не жарила. */
    public static synchronized void restore(Context c) {
        enabled = false;
        int prevDial = lastSetpoint;
        phase = PHASE_IDLE;
        holdMode = HOLD_HEAT;
        // resetState() обнуляет lastSetpoint, поэтому прежнюю цифру запоминаем до него.
        resetState();
        int off = Prefs.climateDialOff(c);
        int currentDial = prevDial;
        if (currentDial < 0) {
            // После перезапуска процесса lastSetpoint ещё неизвестен — читаем
            // фактическую уставку из VHAL, чтобы вернуть печку в «выкл».
            try {
                Float cur = ClimateController.get().currentTarget();
                if (cur != null) currentDial = Math.round(cur);
            } catch (Throwable ignored) {
            }
        }
        if (currentDial >= 0 && currentDial != off) {
            ClimateController.get().setTempSilent(off);
            LogStore.add(c, String.format(Locale.US,
                    "climate: restored, heater dial %d -> %d (off)", currentDial, off));
        } else {
            LogStore.add(c, "climate: restored");
        }
        Prefs.setClimateApplied(c, off);
        Prefs.setClimateActionAt(c, System.currentTimeMillis());
        Prefs.setClimateTrim(c, 0f);
        manualLevel = -1;
        manualDial = -1;
        manualUntil = 0L;
        recircSince = 0L;
        freshUntil = 0L;
        lastDial = -1;
        climateStartedAt = 0L;
        ventOverride = false;
        acOverride = false;
        recircOverride = false;
        ClimateLog.append(c, "restore", null);
    }

    /**
     * Called by the UI right after a thermostat setting is changed: applies the new
     * settings immediately using the last fresh cabin reading, without waiting for
     * the next sensor packet and bypassing command rate limits.
     */
    public static synchronized void onSettingsChanged(Context c) {
        if (!enabled || !Prefs.climateEnabled(c)) return;
        if (isRecircForcedOff(c)) {
            // Настройку могли переключить, когда VHAL уже считал рециркуляцию
            // выключенной (из-за старого бага адаптера она была включена):
            // сбрасываем кэш и отправляем OFF сразу, даже без свежего датчика.
            recircOverride = false;
            lastRecirc = null;
            lastRecircAt = 0L;
            if (!hasFreshCabin()) {
                forceRecircOff(c);
                return;
            }
        }
        if (!hasFreshCabin()) return;
        resetTimers();
        evaluate(c, Prefs.climateTarget(c), false);
    }

    private static void forceRecircOff(Context c) {
        CommandDispatcher.Result result = ClimateController.get().setRecirc(false);
        lastRecircAt = System.currentTimeMillis();
        if (result == null || result.ok()) {
            lastRecirc = false;
            LogStore.add(c, "climate: recirc off (force)");
        } else {
            LogStore.add(c, "climate: recirc off failed: "
                    + (result == null ? "null" : result.message));
        }
    }

    public static boolean isRecircForcedOff(Context c) {
        if (c == null) return false;
        return Prefs.climateMode(c) == 1 && Prefs.climateRecircMode(c) == 2;
    }

    /** Detects manual changes (widget / stock climate panel) and stops overriding that channel. */
    private static void detectManualOverrides(Context c) {
        long now = System.currentTimeMillis();
        if (!ventOverride && lastVent >= 0 && lastVentAt > 0 && now - lastVentAt > 5000L) {
            Integer actual = com.ex2tools.iv.widgets.WidgetsCommon.readVent();
            if (actual != null && actual != lastVent) {
                ventOverride = true;
                LogStore.add(c, "climate: manual vent " + actual + ", vent control paused");
            }
        }
        if (!acOverride && lastAc != null && lastAcAt > 0 && now - lastAcAt > 5000L) {
            Boolean actual = com.ex2tools.iv.widgets.WidgetsCommon.readAc();
            if (actual != null && actual != lastAc) {
                acOverride = true;
                LogStore.add(c, "climate: manual AC " + actual + ", AC control paused");
            }
        }
        if (isRecircForcedOff(c)) {
            recircOverride = false;
            // Принудительное выключение действует в любом режиме/фазе:
            // если штатный климат или виджет всё же включили рециркуляцию,
            // сбрасываем кэш и повторяем OFF (не чаще RECIRC_RETRY_MS).
            if (now - lastRecircAt > RECIRC_RETRY_MS) {
                Boolean actual = com.ex2tools.iv.widgets.WidgetsCommon.readRecirc();
                if (Boolean.TRUE.equals(actual)) {
                    lastRecirc = null;
                    lastRecircAt = 0L;
                    LogStore.add(c, "climate: recirc force off (was on)");
                }
            }
        } else if (lastRecirc != null && lastRecircAt > 0 && now - lastRecircAt > 5000L) {
            Boolean actual = com.ex2tools.iv.widgets.WidgetsCommon.readRecirc();
            if (!recircOverride && actual != null && actual != lastRecirc) {
                recircOverride = true;
                LogStore.add(c, "climate: manual recirc " + actual + ", recirc control paused");
            }
        }
    }

    private static boolean hasFreshCabin() {
        return !Float.isNaN(cabin) && cabinAt != 0L
                && System.currentTimeMillis() - cabinAt <= STALE_MS;
    }

    private static void resetTimers() {
        lastSetpointAt = 0L;
        lastFanAt = 0L;
        lastVentAt = 0L;
        lastAcAt = 0L;
        lastRecircAt = 0L;
    }

    private static void resetState() {
        lastSetpoint = -1;
        lastFan = -1;
        lastVent = -1;
        lastAc = null;
        lastRecirc = null;
        resetTimers();
    }

    static int dialForLevel(int off, int max, int level) {
        if (level <= 0) return off;
        if (level >= LEVELS) return max;
        int span = Math.max(1, max - off);
        return off + Math.round(span * (level / (float) LEVELS));
    }

    static int levelForDial(int off, int max, int dial) {
        if (dial <= off) return 0;
        int span = Math.max(1, max - off);
        int lvl = Math.round((dial - off) * LEVELS / (float) span);
        return Math.max(0, Math.min(LEVELS, lvl));
    }

    private static void evaluate(Context c, float target, boolean force) {
        if (c != null) lastContext = c.getApplicationContext();
        if (!enabled || Float.isNaN(cabin)) return;
        long now = System.currentTimeMillis();
        float tol = Prefs.climateTolerance(c);
        float boostDelta = Prefs.climateBoostDelta(c);
        float error = cabin - target; // > 0 теплее цели, < 0 холоднее
        float abs = Math.abs(error);
        // Ручная правка штатной цифры: 10 минут держим именно выставленную
        // цифру (ступень удержания) и не уходим в BOOST/APPROACH, даже если
        // салон ещё не прогрет/не остыл. После окна — обычная логика.
        boolean manualHold = now < manualUntil && manualDial >= 17;
        boolean flexMode = Prefs.climateMode(c) == 1;
        boolean noCooling = flexMode && Prefs.climateNoCooling(c);

        // --- выбор фазы с гистерезисом ---
        int next;
        if (manualHold) {
            next = PHASE_HOLD;
        } else if (noCooling && error >= 0f) {
            // Зимний режим в «Гибком»: перегрев не запускает активное
            // охлаждение/AC, просто уходим в поддержание с выключенной печкой.
            next = PHASE_HOLD;
        } else if (phase == PHASE_HOLD && abs <= tol + 0.4f) {
            next = PHASE_HOLD;
        } else if (abs <= tol) {
            next = PHASE_HOLD;
        } else {
            boolean cold = error < 0;
            boolean wasBoost = (phase == PHASE_BOOST_HEAT && cold)
                    || (phase == PHASE_BOOST_COOL && !cold);
            if (abs >= boostDelta || (wasBoost && abs > boostDelta * 0.5f)) {
                next = cold ? PHASE_BOOST_HEAT : PHASE_BOOST_COOL;
            } else {
                next = cold ? PHASE_APPROACH_HEAT : PHASE_APPROACH_COOL;
            }
        }
        if (next != phase) {
            int prev = phase;
            int prevHoldMode = holdMode;
            phase = next;
            if (next == PHASE_HOLD) {
                if (manualHold) {
                    holdMode = HOLD_HEAT;
                } else if (noCooling && error >= 0f) {
                    holdMode = HOLD_HEAT;
                } else if (prev == PHASE_BOOST_COOL || prev == PHASE_APPROACH_COOL) {
                    holdMode = HOLD_COOL;
                } else if (prev == PHASE_BOOST_HEAT || prev == PHASE_APPROACH_HEAT) {
                    holdMode = HOLD_HEAT;
                } else {
                    // Старт сразу в HOLD (после включения/перезапуска): сезон
                    // определяем по температуре снаружи, а не по знаку малого
                    // отклонения — иначе зимой при салоне +0.3 °C от цели
                    // включалось «охлаждение» с минимальной подачей 17°.
                    float outside = Telemetry.outsideTemp(c);
                    holdMode = Float.isFinite(outside) && outside >= 23f
                            ? HOLD_COOL : HOLD_HEAT;
                }
            }
            phaseStartedAt = now;
            resetTimers();
            force = true;
            if (prev == PHASE_HOLD && prevHoldMode == HOLD_HEAT
                    && Prefs.climateHoldAction(c) == 0) {
                // Самообучение ступени удержания: ушли из HOLD в холод —
                // в следующий раз держим на ступень выше, в тепло — ниже.
                int hl = Prefs.climateHoldLevel(c);
                int base = hl < 0 ? lastApproachLevel : hl;
                int nh = next == PHASE_APPROACH_HEAT || next == PHASE_BOOST_HEAT
                        ? Math.min(LEVELS, base + 1) : Math.max(0, base - 1);
                if (nh != hl) {
                    Prefs.setClimateHoldLevel(c, nh);
                    LogStore.add(c, "climate: hold level -> " + nh);
                }
            }
            LogStore.add(c, String.format(Locale.US,
                    "climate phase: %s, cabin %.1f C, target %.1f C, rate %s",
                    phaseName(phase), cabin, target,
                    Float.isNaN(cabinRate) ? "?" : String.format(Locale.US, "%+.2f/min", cabinRate)));
            ClimateLog.append(c, "phase", null);
        }

        detectManualOverrides(c);

        // --- управляющие величины ---
        int flexVentBoost = flexMode ? Prefs.climateFlexVent(c) : 0;
        int flexVentHold = flexMode ? Prefs.climateFlexVentHold(c) : 0;
        int flexFan = flexMode ? Prefs.climateFlexFan(c) : 0;
        int holdAction = Prefs.climateHoldAction(c);
        int dialOff = Prefs.climateDialOff(c);
        int dialMax = Math.max(dialOff + 1, Prefs.climateDialMax(c));
        int boostFan = Prefs.climateBoostFan(c);
        if (flexVentBoost == 5 || flexVentBoost < 0 || flexVentBoost > 8) {
            flexVentBoost = 0;
        }
        if (flexVentHold == 5 || flexVentHold < 0 || flexVentHold > 8) {
            flexVentHold = flexVentBoost;
        }
        // Быстрый/плавный нагрев и охлаждение — обдув «при быстром нагреве»;
        // поддержание — отдельный обдув «при поддержании».
        int flexVent = phase == PHASE_HOLD ? flexVentHold : flexVentBoost;

        int level;
        int dial;
        int fan;
        int vent;
        boolean cooling;
        boolean heating;

        switch (phase) {
            case PHASE_BOOST_HEAT:
                heating = true;
                cooling = false;
                level = LEVELS;
                dial = dialMax;
                fan = boostFan;
                vent = VENT_FLOOR;
                lastApproachLevel = level;
                break;
            case PHASE_APPROACH_HEAT: {
                heating = true;
                cooling = false;
                float rate = Float.isNaN(cabinRate) ? 0f : cabinRate;
                // Прогноз на ~1.2 мин вперёд: если салон уже быстро греется,
                // не перегреваем печку.
                float predicted = error + rate * 1.2f;
                float absPred = Math.max(0f, -predicted);
                float span = Math.max(0.5f, boostDelta - tol);
                float frac = Math.min(1f, Math.max(0f, (absPred - tol) / span));
                level = 1 + Math.round(frac * (LEVELS - 1));
                if (rate > 0.35f && level > 1) level -= 1;
                level = Math.max(1, Math.min(LEVELS, level));
                dial = dialForLevel(dialOff, dialMax, level);
                // Вентилятор плавного режима тоже снижается по мере приближения:
                // у цели (level 1) — 2, дальше 3..(boostFan-2), без фиксированных 4.
                fan = Math.max(2, Math.min(boostFan - 2, level + 1));
                vent = VENT_FLOOR;
                lastApproachLevel = level;
                break;
            }
            case PHASE_BOOST_COOL:
                heating = false;
                cooling = true;
                level = 0;
                dial = 17;
                fan = boostFan;
                vent = VENT_FACE;
                break;
            case PHASE_APPROACH_COOL: {
                heating = false;
                cooling = true;
                level = 0;
                dial = 17;
                float frac = Math.min(1f, Math.max(0f,
                        (abs - tol) / Math.max(0.5f, boostDelta - tol)));
                int lvlApprox = 1 + Math.round(frac * (LEVELS - 1));
                fan = Math.max(2, Math.min(boostFan - 2, lvlApprox + 1));
                vent = VENT_FACE;
                break;
            }
            case PHASE_HOLD:
            default: {
                if (manualHold) {
                    heating = true;
                    cooling = false;
                    level = Math.max(0, Math.min(LEVELS, manualLevel));
                    dial = manualDial;
                    fan = 2;
                    vent = VENT_FLOOR;
                    break;
                }
                if (noCooling && error > 0.15f) {
                    // Зимний режим: салон теплее цели — печку выключаем,
                    // активное охлаждение/AC не запускаем, ждём естественного остывания.
                    heating = false;
                    cooling = false;
                    level = 0;
                    dial = dialOff;
                    fan = 1;
                    vent = VENT_FLOOR;
                    break;
                }
                if (holdMode == HOLD_COOL) {
                    // Поддержание после охлаждения: минимум печки (в HOLD не
                    // переключаемся обратно на горячий обдув из-за малого
                    // отклонения). Активный AC — только когда салон теплее цели
                    // более чем на 0.15 °C; иначе тихий обдув без AC.
                    heating = false;
                    cooling = error > 0.15f;
                    level = 0;
                    dial = 17;
                    fan = cooling ? 2 : 1;
                    vent = cooling ? VENT_FACE : VENT_FLOOR;
                } else {
                    // Поддержание после нагрева: держим выученную/заданную
                    // ступень печки, пока салон в допуске ±(tol+0.4). Не
                    // сбрасываем подачу на минимум при +0.2 °C — иначе печка
                    // уходит в холодный обдув сразу после достижения цели.
                    heating = true;
                    cooling = false;
                    if (holdAction == 0) {
                        int hl = Prefs.climateHoldLevel(c);
                        level = hl < 0 ? 2 : hl;
                    } else if (holdAction == 1) {
                        level = Math.max(0, lastApproachLevel - 1);
                    } else if (holdAction == 2) {
                        level = Math.max(0, lastApproachLevel - 2);
                    } else {
                        level = 0;
                    }
                    level = Math.max(0, Math.min(LEVELS, level));
                    dial = dialForLevel(dialOff, dialMax, level);
                    fan = 2;
                    vent = VENT_FLOOR;
                }
                break;
            }
        }

        // Гибкий режим: обдув 1..6 — фиксированный, 7 — цикл
        // «лицо+ноги ↔ стекло+ноги» (2 мин / 2 мин), 8 — не управлять обдувом.
        boolean ventControlled = !ventOverride;
        if (flexMode) {
            if (flexVent >= 1 && flexVent <= 6) {
                vent = flexVent;
            } else if (flexVent == 7 && heating) {
                long period = 2 * 60_000L;
                long base = phase == PHASE_HOLD && phaseStartedAt > 0
                        ? phaseStartedAt : climateStartedAt;
                boolean second = base > 0 && ((now - base) / period) % 2 == 1;
                vent = second ? VENT_FLOOR_WINDSHIELD : 3;
            } else if (flexVent == 8) {
                ventControlled = false;
            }
        }
        if (flexFan != 0) fan = flexFan;
        if (phase == PHASE_BOOST_HEAT && flexFan == 0
                && now - phaseStartedAt < FAN_SOFT_START_MS) {
            fan = Math.min(fan, 4);
        }
        fan = Math.max(1, Math.min(7, fan));

        boolean ac = acDesired(c, cooling, vent, flexMode);
        boolean recirc = recircDesired(c, cooling, heating, now, flexMode);
        if (isRecircForcedOff(c)) recircOverride = false;

        ClimateController controller = ClimateController.get();
        boolean sent = false;
        if ((force || dial != lastSetpoint)
                && (force || now - lastSetpointAt >= SETPOINT_MIN_MS)) {
            CommandDispatcher.Result result = controller.setTempSilent(dial);
            lastSetpointAt = now;
            if (result == null || result.ok()) {
                lastSetpoint = dial;
                Prefs.setClimateApplied(c, dial);
                LogStore.add(c, String.format(Locale.US,
                        "climate: dial -> %d (level %d/%d, %s)", dial, level, LEVELS, phaseName(phase)));
                sent = true;
            } else {
                LogStore.add(c, "climate: dial write failed: " + dial);
            }
        }
        if ((force || fan != lastFan) && (force || now - lastFanAt >= FAN_MIN_MS)) {
            controller.setFan(fan);
            lastFan = fan;
            lastFanAt = now;
            LogStore.add(c, "climate: fan -> " + fan);
            sent = true;
        }
        if (ventControlled && (force || vent != lastVent)
                && (force || now - lastVentAt >= MODE_MIN_MS)) {
            controller.setVent(vent);
            lastVent = vent;
            lastVentAt = now;
            LogStore.add(c, "climate: vent -> " + ventLabel(vent));
            sent = true;
        }
        if (!acOverride && (force || lastAc == null || ac != lastAc)
                && (force || now - lastAcAt >= MODE_MIN_MS)) {
            controller.setAc(ac);
            lastAc = ac;
            lastAcAt = now;
            LogStore.add(c, "climate: AC " + (ac ? "on" : "off"));
            sent = true;
        }
        if (!recircOverride && (force || lastRecirc == null || recirc != lastRecirc)
                && (force || now - lastRecircAt >= MODE_MIN_MS)) {
            CommandDispatcher.Result result = controller.setRecirc(recirc);
            lastRecircAt = now;
            if (result == null || result.ok()) {
                lastRecirc = recirc;
                LogStore.add(c, "climate: recirc " + (recirc ? "on" : "off"));
                sent = true;
            } else {
                LogStore.add(c, "climate: recirc write failed: "
                        + (result == null ? "null" : result.message));
            }
        }
        if (sent) Prefs.setClimateActionAt(c, now);
        lastLevel = level;
        lastDial = dial;
        Prefs.setClimateTrim(c, Math.max(-MAX_TRIM, Math.min(MAX_TRIM, dial - target)));
    }

    private static boolean acDesired(Context c, boolean cooling, int vent, boolean flexMode) {
        int mode = flexMode ? Prefs.climateAcMode(c) : 0;
        if (mode == 1) return true;
        if (mode == 2) return false;
        if (cooling) return true;
        if (vent == VENT_WINDSHIELD || vent == VENT_FLOOR_WINDSHIELD) return true;
        return lastHumidity >= 0 && lastHumidity >= Prefs.climateHumidityAc(c);
    }

    private static boolean recircDesired(Context c, boolean cooling, boolean heating, long now,
                                         boolean flexMode) {
        int mode = flexMode ? Prefs.climateRecircMode(c) : 0;
        if (mode == 1) return true;
        if (mode == 2) return false;
        int limit = Prefs.climateHumidityRecirc(c);
        boolean want;
        if (cooling) {
            want = lastHumidity < 0 || lastHumidity <= limit + 10;
        } else if (heating) {
            want = lastHumidity >= 0 && lastHumidity <= limit;
        } else {
            want = false;
        }
        if (!want) {
            recircSince = 0L;
            return false;
        }
        int freshMin = Prefs.climateFreshMin(c);
        if (freshMin > 0) {
            if (now < freshUntil) return false;
            if (recircSince == 0L) {
                recircSince = now;
            } else if (now - recircSince >= freshMin * 60_000L) {
                freshUntil = now + FRESH_FOR_MS;
                recircSince = 0L;
                LogStore.add(c, "climate: fresh air " + (FRESH_FOR_MS / 1000L) + "s");
                return false;
            }
        }
        return true;
    }

    private static String ventLabel(int vent) {
        switch (vent) {
            case VENT_FACE: return "лицо";
            case VENT_FLOOR: return "ноги";
            case 3: return "лицо+ноги";
            case VENT_WINDSHIELD: return "стекло";
            case VENT_FLOOR_WINDSHIELD: return "ноги+стекло";
            default: return String.valueOf(vent);
        }
    }

    private static String phaseName(int p) {
        switch (p) {
            case PHASE_BOOST_HEAT: return "быстрый нагрев";
            case PHASE_BOOST_COOL: return "быстрое охлаждение";
            case PHASE_APPROACH_HEAT: return "плавный нагрев";
            case PHASE_APPROACH_COOL: return "плавное охлаждение";
            case PHASE_HOLD: return "поддержание";
            default: return "ожидание";
        }
    }

    /** Короткий статус для уведомления и экрана «Климат». */
    public static synchronized String status(Context c) {
        if (!Prefs.climateEnabled(c)) {
            float temp = Prefs.sensorTemp(c);
            long at = Prefs.sensorAt(c);
            if (Float.isNaN(temp) || at <= 0) return "Автоклимат выключен · ручное управление";
            long age = System.currentTimeMillis() - at;
            if (age > STALE_MS) {
                return "Автоклимат выключен · нет данных датчика (" + (age / 60_000L) + " мин)";
            }
            return String.format(Locale.US,
                    "Салон %.1f°C · автоклимат выключен (ручной режим)", temp);
        }
        if (Prefs.sensorMac(c).isEmpty()) return "Датчик не настроен";
        CabinSensor sensor = CabinSensor.get(c);
        MiBeacon.Reading reading = sensor.last();
        if (reading == null) {
            float temp = Prefs.sensorTemp(c);
            long at = Prefs.sensorAt(c);
            if (Float.isNaN(temp) || at <= 0) return "Ожидание датчика";
            reading = new MiBeacon.Reading();
            reading.tempC = temp;
            reading.at = at;
        }
        long age = System.currentTimeMillis() - reading.at;
        if (age > STALE_MS) {
            return "Нет данных датчика (" + (age / 60_000L) + " мин)";
        }
        float target = Prefs.climateTarget(c);
        String phaseText = enabled ? phaseName(phase) : "выключен";
        if (enabled && lastDial >= 0 && lastSetpoint >= 0) {
            phaseText += String.format(Locale.US, " · печка %d", lastDial);
        }
        return String.format(Locale.US, "Салон %.1f°C → %.0f°C · %s",
                reading.tempC, target, phaseText);
    }

    /** Для экрана «Климат»: текущая ступень/цифра печки (0/0, если ещё не считали). */
    public static synchronized int lastLevel() {
        return lastLevel;
    }

    public static synchronized int lastDial() {
        return lastDial;
    }
}
