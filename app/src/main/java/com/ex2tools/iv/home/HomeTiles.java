package com.ex2tools.iv.home;

import android.content.Context;
import android.content.Intent;

import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.R;
import com.ex2tools.iv.body.BodyController;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.lock.LockActivity;
import com.ex2tools.iv.widgets.WidgetsCommon;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Каталог всех кнопок лаунчера и разметка второго экрана. */
public final class HomeTiles {

    public static final int AREA_SEAT_DRIVER = 1;
    public static final int AREA_SEAT_PASSENGER = 4;
    public static final int DOOR_AREA_HOOD = 0x10000000;

    private static final Map<String, HomeTile> ALL = new LinkedHashMap<>();

    /** Набор первого экрана по умолчанию (6 кнопок). */
    public static final String[] DEFAULT_MAIN = {
            "heat_wheel", "heat_windshield", "heat_rear",
            "seat_driver", "seat_passenger", "lock_screen"
    };

    /** Кнопка «Меню» — открывает главное меню приложения. Не входит в выбор кнопок. */
    public static final HomeTile MENU = new HomeTile("menu", R.string.home_tile_menu,
            R.drawable.ic_home_menu, HomeTile.Accent.BLUE, false, null,
            h -> h.startSafely(new Intent(h, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));

    static {
        add("heat_wheel", R.string.home_tile_heat_wheel, R.drawable.ic_climate_wheel_heat,
                HomeTile.Accent.ORANGE, false,
                HomeTiles::wheelHeatState,
                h -> h.io(c -> WidgetsCommon.toggleWheelHeat(c)));
        add("heat_windshield", R.string.home_tile_heat_windshield, R.drawable.ic_climate_front_defrost,
                HomeTile.Accent.ORANGE, false,
                c -> bool(WidgetsCommon.readWindshieldHeat()),
                h -> h.io(c -> WidgetsCommon.toggleWindshieldHeat(c)));
        add("heat_rear", R.string.home_tile_heat_rear, R.drawable.ic_climate_rear_defrost,
                HomeTile.Accent.ORANGE, false,
                c -> bool(WidgetsCommon.readRearDefrost()),
                h -> h.io(c -> WidgetsCommon.toggleRearDefrost(c)));
        add("seat_driver", R.string.home_tile_seat_driver, R.drawable.ic_climate_seat_heat,
                HomeTile.Accent.ORANGE, true,
                c -> level(WidgetsCommon.readSeatHeat(AREA_SEAT_DRIVER)),
                h -> h.io(c -> WidgetsCommon.cycleSeat(c, AREA_SEAT_DRIVER)));
        add("seat_passenger", R.string.home_tile_seat_passenger, R.drawable.ic_climate_seat_heat,
                HomeTile.Accent.ORANGE, true,
                c -> level(WidgetsCommon.readSeatHeat(AREA_SEAT_PASSENGER)),
                h -> h.io(c -> WidgetsCommon.cycleSeat(c, AREA_SEAT_PASSENGER)));

        add("drive_eco", R.string.home_tile_drive_eco, R.drawable.ic_home_drive_eco,
                HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readDrive(), CarProps.DRIVE_ECO),
                h -> h.io(c -> WidgetsCommon.applyDrive(c, CarProps.DRIVE_ECO)));
        add("drive_comfort", R.string.home_tile_drive_comfort, R.drawable.ic_home_drive_comfort,
                HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readDrive(), CarProps.DRIVE_COMFORT),
                h -> h.io(c -> WidgetsCommon.applyDrive(c, CarProps.DRIVE_COMFORT)));
        add("drive_sport", R.string.home_tile_drive_sport, R.drawable.ic_home_drive_sport,
                HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readDrive(), CarProps.DRIVE_SPORT),
                h -> h.io(c -> WidgetsCommon.applyDrive(c, CarProps.DRIVE_SPORT)));
        add("regen_weak", R.string.home_tile_regen_weak, R.drawable.ic_home_regen_1,
                HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readRegen(), CarProps.REGEN_WEAK),
                h -> h.io(c -> WidgetsCommon.applyRegen(c, CarProps.REGEN_WEAK)));
        add("regen_medium", R.string.home_tile_regen_medium, R.drawable.ic_home_regen_2,
                HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readRegen(), CarProps.REGEN_MEDIUM),
                h -> h.io(c -> WidgetsCommon.applyRegen(c, CarProps.REGEN_MEDIUM)));
        add("regen_strong", R.string.home_tile_regen_strong, R.drawable.ic_home_regen_3,
                HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readRegen(), CarProps.REGEN_STRONG),
                h -> h.io(c -> WidgetsCommon.applyRegen(c, CarProps.REGEN_STRONG)));

        addVent("vent_face", R.string.home_tile_vent_face, R.drawable.ic_climate_vent_face, 1);
        addVent("vent_floor", R.string.home_tile_vent_floor, R.drawable.ic_climate_vent_floor, 2);
        addVent("vent_face_floor", R.string.home_tile_vent_face_floor,
                R.drawable.ic_climate_vent_face_floor, 3);
        // «Стекло» (режим 4) не добавляем: на машине есть физическая кнопка.
        addVent("vent_floor_windshield", R.string.home_tile_vent_floor_windshield,
                R.drawable.ic_climate_vent_floor_windshield, 6);
        add("recirc", R.string.home_tile_recirc, R.drawable.ic_climate_recirc,
                HomeTile.Accent.BLUE, false,
                c -> bool(WidgetsCommon.readRecirc()),
                h -> h.io(c -> WidgetsCommon.toggleRecirc(c)));
        add("ac", R.string.home_tile_ac, R.drawable.wg_ic_ac,
                HomeTile.Accent.BLUE, false,
                c -> bool(WidgetsCommon.readAc()),
                h -> h.io(c -> WidgetsCommon.toggleAc(c)));

        add("hood", R.string.home_tile_hood, R.drawable.ic_home_hood,
                HomeTile.Accent.BLUE, false, null,
                h -> h.io(c -> doorMove(h, c, DOOR_AREA_HOOD)));
        add("lock_screen", R.string.home_tile_lock_screen, R.drawable.ic_lock,
                HomeTile.Accent.BLUE, false, null,
                h -> h.startSafely(new Intent(h, LockActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)));
    }

    private HomeTiles() {
    }

    public static HomeTile get(String id) {
        return ALL.get(id);
    }

    public static List<HomeTile> all() {
        return new ArrayList<>(ALL.values());
    }

private static void add(String id, int label, int icon, HomeTile.Accent accent, boolean levels,
                            HomeTile.Reader reader, HomeTile.Action action) {
        ALL.put(id, new HomeTile(id, label, icon, accent, levels, reader, action));
    }

    private static void addVent(String id, int label, int icon, int mode) {
        add(id, label, icon, HomeTile.Accent.BLUE, false,
                c -> isValue(WidgetsCommon.readVent(), mode),
                h -> h.io(c -> WidgetsCommon.setVent(mode)));
    }

    private static int bool(Boolean value) {
        return value == null ? -1 : value ? 1 : 0;
    }

    /**
     * Обогрев руля: 1 — машина реально включила, {@link HomeTile#PENDING} — ждём D/ответ,
     * 0 — выкл., -1 — нет данных. Подсветка «вкл» только по факту от машины.
     */
    private static int wheelHeatState(Context c) {
        Boolean on = WidgetsCommon.readWheelHeat();
        if (Boolean.TRUE.equals(on)) return 1;
        if (WidgetsCommon.wheelHeatPending(c)) return HomeTile.PENDING;
        return on == null ? -1 : 0;
    }

    private static int level(Integer value) {
        if (value == null) return -1;
        return Math.max(0, Math.min(3, value));
    }

    private static int isValue(Integer value, int expected) {
        if (value == null) return -1;
        return value == expected ? 1 : 0;
    }

    private static void doorMove(HomeActivity host, Context c, int area) {
        BodyController.DoorMoveResult result =
                BodyController.get().requestParkedDoorMove(c, area, true);
        switch (result) {
            case SENT:
                host.toast(R.string.home_toast_sent);
                break;
            case NOT_PARKED:
                host.toast(R.string.home_toast_park_only);
                break;
            default:
                host.toast(R.string.home_toast_unavailable);
                break;
        }
    }
}
