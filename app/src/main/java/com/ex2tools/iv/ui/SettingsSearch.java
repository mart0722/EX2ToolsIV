package com.ex2tools.iv.ui;

import android.content.Context;

import com.ex2tools.iv.R;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Индекс поиска по настройкам EX2ToolsIV. Каждая запись знает раздел,
 * подраздел (вкладку) и id строки, которую нужно подсветить после перехода.
 */
public final class SettingsSearch {

    public static final class Entry {
        public final int section;
        public final int titleRes;
        public final int groupRes;
        public final String target;
        public final int viewId;
        public final String keywords;

        Entry(int section, int titleRes, int groupRes, String target, int viewId,
              String keywords) {
            this.section = section;
            this.titleRes = titleRes;
            this.groupRes = groupRes;
            this.target = target;
            this.viewId = viewId;
            this.keywords = normalize(keywords == null ? "" : keywords);
        }
    }

    private static final int[] SECTION_TITLES = {
            R.string.overview_title, R.string.car_title, R.string.interface_title,
            R.string.journey_title, R.string.scenarios_title, R.string.apps_page_title,
            R.string.climate_title, R.string.sounds_title, R.string.system_title,
            R.string.info_title
    };

    private static final List<Entry> ENTRIES = build();

    private SettingsSearch() {
    }

    public static String sectionTitle(Context c, int section) {
        if (section < 0 || section >= SECTION_TITLES.length) return "";
        return c.getString(SECTION_TITLES[section]);
    }

    public static String path(Context c, Entry e) {
        String section = sectionTitle(c, e.section);
        if (e.groupRes != 0) return section + " · " + c.getString(e.groupRes);
        return section;
    }

    private static String normalize(String text) {
        if (text == null) return "";
        String s = text.toLowerCase(Locale.ROOT).replace('ё', 'е');
        s = Normalizer.normalize(s, Normalizer.Form.NFD);
        return s.replaceAll("\\p{M}+", "");
    }

    private static Entry e(int section, int title, int group, String target, int viewId,
                           String keywords) {
        return new Entry(section, title, group, target, viewId, keywords);
    }

    private static List<Entry> build() {
        List<Entry> l = new ArrayList<>();

        // 0. Обзор
        l.add(e(0, R.string.overview_title, 0, null, 0,
                "главный экран dashboard главная overview"));
        l.add(e(0, R.string.overview_settings_title, 0, null, R.id.overviewSettings,
                "настройки обзора карточки видимость порядок шестеренка gear"));

        // 1. Автомобиль
        l.add(e(1, R.string.car_title, 0, null, 0,
                "автомобиль машина car"));
        l.add(e(1, R.string.car_tab_drive, 0, "drive", 0,
                "движение режим вождения рекуперация eco sport drive regen"));
        l.add(e(1, R.string.car_tab_comfort, 0, "comfort", 0,
                "комфорт замки окна дворники камера lock"));
        l.add(e(1, R.string.car_tab_buttons, 0, "buttons", 0,
                "кнопки руля голос микрофон назначения steering voice"));
        l.add(e(1, R.string.drive_title, R.string.car_tab_drive, "drive", R.id.driveGroup,
                "режим движения эко комфорт спорт eco comfort sport"));
        l.add(e(1, R.string.regen_title, R.string.car_tab_drive, "drive", R.id.regenGroup,
                "рекуперация реген слабая средняя сильная regen"));
        l.add(e(1, R.string.auto_apply, R.string.car_tab_drive, "drive", R.id.autoApply,
                "удерживать режим авто применение пробуждение передача"));
        l.add(e(1, R.string.speed_auto_lock_title, R.string.car_tab_comfort, "comfort",
                R.id.switchSpeedAutoLock, "автоблокировка дверей замок скорость"));
        l.add(e(1, R.string.widget_wipers_on_lock, R.string.car_tab_comfort, "comfort",
                R.id.switchWipersOnLock, "дворники стеклоочистители запирание"));
        l.add(e(1, R.string.rvc_black_title, R.string.car_tab_comfort, "comfort",
                R.id.switchRvcBlack, "камера задний ход затемнение экран"));
        l.add(e(1, R.string.star_aacp_title, R.string.car_tab_comfort, "comfort",
                R.id.switchStarAacp, "android auto carplay starapps установка"));
        l.add(e(1, R.string.star_viper_title, R.string.car_tab_comfort, "comfort",
                R.id.switchStarViper, "viperfx эквалайзер звук starapps"));
        l.add(e(1, R.string.comfort_restore_title, R.string.car_tab_comfort, "comfort",
                R.id.switchComfort, "обогревы климат восстановление посадка"));
        l.add(e(1, R.string.window_follow_title, R.string.car_tab_comfort, "comfort",
                R.id.switchWindowFollow, "окна двери стекла"));
        l.add(e(1, R.string.window_follow_percent_title, R.string.car_tab_comfort, "comfort",
                R.id.windowFollowPercentRow, "процент открытия окна"));
        l.add(e(1, R.string.window_follow_opposite_title, R.string.car_tab_comfort, "comfort",
                R.id.switchWindowFollowOpposite, "противоположное стекло окно"));
        l.add(e(1, R.string.window_follow_front_only_title, R.string.car_tab_comfort, "comfort",
                R.id.switchWindowFollowFrontOnly, "только передние двери окна"));
        l.add(e(1, R.string.settings_auto_lock, R.string.car_tab_comfort, "comfort",
                R.id.switchAutoLock, "автоблокировка экрана блокировка"));
        l.add(e(1, R.string.settings_auto_lock_30s, R.string.car_tab_comfort, "comfort",
                R.id.autoLock30, "автоблокировка 30 секунд таймер"));
        l.add(e(1, R.string.settings_auto_lock_1m, R.string.car_tab_comfort, "comfort",
                R.id.autoLock60, "автоблокировка 1 минута таймер"));
        l.add(e(1, R.string.settings_auto_lock_5m, R.string.car_tab_comfort, "comfort",
                R.id.autoLock300, "автоблокировка 5 минут таймер"));
        l.add(e(1, R.string.settings_auto_lock_apps, R.string.car_tab_comfort, "comfort",
                R.id.settingsAutoLockApps, "исключения приложения автоблокировка"));
        l.add(e(1, R.string.settings_lock_status_bar, R.string.car_tab_comfort, "comfort",
                R.id.switchLockStatusBar, "статус-бар экран блокировки"));
        l.add(e(1, R.string.settings_lock_bottom_bar, R.string.car_tab_comfort, "comfort",
                R.id.switchLockBottomBar, "нижняя панель экран блокировки док"));
        l.add(e(1, R.string.settings_lock_music_title, R.string.car_tab_comfort, "comfort",
                R.id.switchLockMusicTitle, "название песни трек экран блокировки"));
        l.add(e(1, R.string.steering_patch_title, R.string.car_tab_buttons, "buttons",
                R.id.steeringPatchStatus, "патч сервис кнопок руля"));
        l.add(e(1, R.string.steering_patch_install, R.string.car_tab_buttons, "buttons",
                R.id.steeringInstallPatch, "установить патч кнопки руля"));
        l.add(e(1, R.string.steering_patch_restore, R.string.car_tab_buttons, "buttons",
                R.id.steeringRestoreOriginal, "восстановить оригинал патч кнопки"));
        l.add(e(1, R.string.steering_mode, R.string.car_tab_buttons, "buttons",
                R.id.steeringClimate, "режим назначенных действий кнопки руля"));
        l.add(e(1, R.string.media_bridge_title, R.string.car_tab_buttons, "buttons",
                R.id.steeringMediaBridge, "медиамост медиа кнопки руля плеер"));
        l.add(e(1, R.string.media_door_switch, R.string.car_tab_buttons, "buttons",
                R.id.steeringPauseDoor, "пауза дверь водителя музыка"));
        l.add(e(1, R.string.steering_hide_mic_toast_title, R.string.car_tab_buttons, "buttons",
                R.id.steeringHideMicToast, "сообщение микрофон кнопка руля"));
        l.add(e(1, R.string.steering_assignments, R.string.car_tab_buttons, "buttons",
                R.id.steeringAssignments, "назначения кнопок руля"));
        l.add(e(1, R.string.voice_enable, R.string.car_tab_buttons, "buttons",
                R.id.voiceEnable, "голосовое управление ассистент voice"));
        l.add(e(1, R.string.voice_mic_key, R.string.car_tab_buttons, "buttons",
                R.id.voiceMicKey, "кнопка микрофона голос"));
        l.add(e(1, R.string.voice_wake, R.string.car_tab_buttons, "buttons",
                R.id.voiceWake, "слушать фразу wake слово"));
        l.add(e(1, R.string.voice_overlay, R.string.car_tab_buttons, "buttons",
                R.id.voiceOverlay, "окно слушаю оверлей голос"));
        l.add(e(1, R.string.voice_test, R.string.car_tab_buttons, "buttons",
                R.id.voiceTest, "проверить голос тест"));
        l.add(e(1, R.string.voice_permissions, R.string.car_tab_buttons, "buttons",
                R.id.voicePermissions, "разрешения голос"));
        l.add(e(1, R.string.voice_custom_commands, R.string.car_tab_buttons, "buttons",
                R.id.voiceCustomCommands, "мои команды голосовые"));

        // 2. Интерфейс
        l.add(e(2, R.string.interface_title, 0, null, 0,
                "интерфейс вид внешний вид"));
        l.add(e(2, R.string.interface_tab_widgets, 0, "widgets", 0,
                "виджеты overlay appwidget"));
        l.add(e(2, R.string.display_tab_overlay, R.string.interface_tab_widgets, "widgets", 0,
                "overlay виджеты рабочий стол"));
        l.add(e(2, R.string.interface_widgets_android, R.string.interface_tab_widgets,
                "widgets_android", 0, "виджеты android appwidget"));
        l.add(e(2, R.string.interface_tab_status, 0, "status", 0,
                "статус-бар док иконки status bar dock"));
        l.add(e(2, R.string.interface_tab_appearance, 0, "appearance", 0,
                "оформление меню тема appearance theme"));
        l.add(e(2, R.string.interface_tab_profiles, 0, "profiles", 0,
                "профили водителей profiles"));
        l.add(e(2, R.string.status_order_title, R.string.interface_tab_status, "status",
                R.id.statusOrderOpen, "порядок иконок статус-бар"));
        l.add(e(2, R.string.status_split_title, R.string.interface_tab_status, "status",
                R.id.rowSplit, "разделение экрана split screen сплит иконка статус-бар"));
        l.add(e(2, R.string.status_wifi_auto, R.string.interface_tab_status, "status",
                R.id.switchWifiAuto, "wifi wi-fi запуск сон"));
        l.add(e(2, R.string.status_battery_tenths, R.string.interface_tab_status, "status",
                R.id.switchBatteryTenths, "заряд десятые доли батарея"));
        l.add(e(2, R.string.status_brightness_level, R.string.interface_tab_status, "status",
                R.id.brightnessPanel, "яркость клик уровень brightness"));
        l.add(e(2, R.string.dock_enabled_title, R.string.interface_tab_status, "status",
                R.id.switchDockEnabled, "док-бар док расширить dock"));
        l.add(e(2, R.string.dock_slots_label, R.string.interface_tab_status, "status",
                R.id.dockSlotsLabel, "значков док количество слоты"));
        l.add(e(2, R.string.dock_alpha_label, R.string.interface_tab_status, "status",
                R.id.dockAlphaLabel, "плотность фона док прозрачность"));
        l.add(e(2, R.string.hvac_digital_title, R.string.interface_tab_status, "status",
                R.id.switchHvacDigital, "цифровая температура климат док"));
        l.add(e(2, R.string.status_hide_during_call_title, R.string.interface_tab_status, "status",
                R.id.switchHideDuringCall, "скрывать иконки звонок"));
        l.add(e(2, R.string.widgets_climate_icons_title, R.string.interface_tab_widgets, "widgets",
                R.id.widgetAppearanceCard, "стиль виджетов климат иконки"));
        l.add(e(2, R.string.widgets_global_size, R.string.interface_tab_widgets, "widgets",
                R.id.widgetGlobalSize, "общий размер виджетов масштаб"));
        l.add(e(2, R.string.widgets_climate_fit, R.string.interface_tab_widgets, "widgets",
                R.id.widgetClimateFit, "подогнать размеры климата"));
        l.add(e(2, R.string.widgets_climate_icon_labels, R.string.interface_tab_widgets,
                "widgets", R.id.widgetClimateIconLabels, "подписи иконки климат"));
        l.add(e(2, R.string.widgets_show_titles, R.string.interface_tab_widgets, "widgets",
                R.id.widgetShowTitles, "заголовки виджетов"));
        l.add(e(2, R.string.widgets_card_border, R.string.interface_tab_widgets, "widgets",
                R.id.widgetCardBorder, "рамка виджета"));
        l.add(e(2, R.string.widgets_button_border, R.string.interface_tab_widgets, "widgets",
                R.id.widgetButtonBorder, "рамки кнопок"));
        l.add(e(2, R.string.widgets_accent_boost, R.string.interface_tab_widgets, "widgets",
                R.id.widgetAccentBoost, "усиленный акцент цвет"));
        l.add(e(2, R.string.widgets_overlay_placement, R.string.interface_tab_widgets, "widgets",
                R.id.widgetOverlayPlacement, "расстановка виджетов сетка углы свободно"));
        l.add(e(2, R.string.widgets_overlay_lock, R.string.interface_tab_widgets, "widgets",
                R.id.widgetOverlayLock, "закрепить виджеты блокировка"));
        l.add(e(2, R.string.widgets_opacity, R.string.interface_tab_widgets, "widgets",
                R.id.widgetOpacitySeek, "непрозрачность фон appwidget"));
        l.add(e(2, R.string.widgets_mode_stock, R.string.interface_tab_widgets, "widgets",
                R.id.widgetModeGroup, "лаунчер виджеты android режим"));
        l.add(e(2, R.string.settings_section_theme, R.string.interface_tab_appearance,
                "appearance", R.id.themeGroup, "тема светлая темная система theme"));
        l.add(e(2, R.string.settings_fast_widget_response, R.string.interface_tab_appearance,
                "appearance", R.id.switchFastWidgetResponse, "быстрый отклик виджетов"));
        l.add(e(2, R.string.screenshot_button, R.string.interface_tab_appearance,
                "appearance", R.id.switchScreenshotButton, "плавающая кнопка скриншота"));
        l.add(e(2, R.string.task_button_setting, R.string.interface_tab_appearance,
                "appearance", R.id.switchTaskButton, "плавающая кнопка таск-менеджера задачи"));
        l.add(e(2, R.string.service_tab_climate_title, R.string.interface_tab_appearance,
                "appearance", R.id.switchClimate, "вкладка климат-контроль меню"));
        l.add(e(2, R.string.service_tab_scenarios_title, R.string.interface_tab_appearance,
                "appearance", R.id.switchScenarios, "вкладка сценарии меню"));
        l.add(e(2, R.string.widgets_stock_cards_title, R.string.interface_tab_appearance,
                "appearance", R.id.widgetStockCardsHide, "карточки flyme auto скрыть вернуть"));
        l.add(e(2, R.string.nav_embed_title, R.string.interface_tab_appearance,
                "appearance", R.id.switchNavEmbed, "навигатор рабочий стол встроенный"));
        l.add(e(2, R.string.phone_mirror_enable, R.string.interface_tab_appearance,
                "appearance", R.id.switchPhoneMirror, "телефон уведомления wifi"));
        l.add(e(2, R.string.phone_clipboard, R.string.interface_tab_appearance,
                "appearance", R.id.switchPhoneClipboard, "буфер обмена телефон"));
        l.add(e(2, R.string.profiles_create, R.string.interface_tab_profiles, "profiles",
                R.id.profilesCreate, "сохранить профиль создать"));
        l.add(e(2, R.string.profiles_active_title, R.string.interface_tab_profiles, "profiles",
                R.id.profilesActiveName, "активный профиль"));
        l.add(e(2, R.string.profiles_list_title, R.string.interface_tab_profiles, "profiles",
                R.id.profilesList, "список профилей"));

        // 3. Поездки
        l.add(e(3, R.string.journey_title, 0, null, 0,
                "поездки зарядки журнал поездок"));
        l.add(e(3, R.string.journey_tab_trips, 0, "trips", 0,
                "поездки история маршруты"));
        l.add(e(3, R.string.journey_tab_charges, 0, "charges", 0,
                "зарядки сессии цена зарядки"));
        l.add(e(3, R.string.journey_tab_settings, 0, "settings", 0,
                "настройки поездок учет"));
        l.add(e(3, R.string.journey_record_title, R.string.journey_tab_settings, "settings",
                R.id.journeyRecord, "записывать поездки зарядки запись"));
        l.add(e(3, R.string.journey_routes_title, R.string.journey_tab_settings, "settings",
                R.id.journeyRoutes, "сохранять gps маршруты трек"));
        l.add(e(3, R.string.journey_price_title, R.string.journey_tab_settings, "settings",
                R.id.journeyPriceRow, "тариф по умолчанию цена квт зарядка"));

        // 4. Сценарии
        l.add(e(4, R.string.scenarios_title, 0, null, 0,
                "сценарии автоматизация"));
        l.add(e(4, R.string.scenarios_add, 0, null, R.id.scenariosAdd,
                "добавить сценарий создать"));
        l.add(e(4, R.string.scenarios_variables, 0, null, R.id.scenariosVariables,
                "переменные сценарии"));
        l.add(e(4, R.string.scenarios_journal, 0, null, R.id.scenariosJournal,
                "журнал сценарии история"));
        l.add(e(4, R.string.scenarios_import, 0, null, R.id.scenariosImport,
                "импорт сценарии"));
        l.add(e(4, R.string.scenarios_export, 0, null, R.id.scenariosExport,
                "экспорт сценарии"));

        // 5. Приложения
        l.add(e(5, R.string.apps_page_title, 0, null, 0,
                "приложения установка apk"));
        l.add(e(5, R.string.apps_install_usb, 0, null, R.id.appsUsb,
                "установить приложения usb флешка"));
        l.add(e(5, R.string.apps_optimize, 0, null, R.id.appsOptimize,
                "оптимизация ускорение предкомпиляция"));
        l.add(e(5, R.string.apps_install_qr, 0, null, R.id.appsQr,
                "установить приложения qr"));

        // 6. Климат
        l.add(e(6, R.string.climate_title, 0, "temperature", 0,
                "климат кондиционер печка отопление"));
        l.add(e(6, R.string.climate_on, 0, "temperature", R.id.climateEnabled,
                "климат-контроль включить"));
        l.add(e(6, R.string.climate_target_title, 0, "temperature", R.id.climateTargetValue,
                "температура салона климат"));

        l.add(e(6, R.string.climate_thermostat_title, 0, "temperature", R.id.climateModeGroup,
                "термостат авто гибкий"));
        l.add(e(6, R.string.climate_sensor_title, 0, "sensor", R.id.climateSensorStatus,
                "датчик температуры салона ble"));
        l.add(e(6, R.string.climate_find_sensor, 0, "sensor", R.id.climateFindSensor,
                "найти датчик климат"));
        l.add(e(6, R.string.climate_log_title, 0, "sensor", R.id.climateLogExport,
                "журнал климат"));
        l.add(e(6, R.string.climate_widget_title, 0, "sensor", R.id.climateOverlay,
                "виджет климат оверлей"));
        l.add(e(6, R.string.climate_settings_vent_boost, 0, "flex", 0,
                "обдув направление быстрый нагрев гибкий режим"));
        l.add(e(6, R.string.climate_settings_vent_hold, 0, "flex", 0,
                "обдув направление поддержание гибкий режим"));
        l.add(e(6, R.string.climate_settings_no_cooling, 0, "flex", 0,
                "охлаждение ac зимний режим перегрев запрет"));
        l.add(e(6, R.string.climate_settings_recirc, 0, "flex", 0,
                "рециркуляция выключить полностью"));

        // 7. Звуки
        l.add(e(7, R.string.sounds_title, 0, null, 0,
                "звуки аудио"));
        l.add(e(7, R.string.sounds_activate, 0, null, R.id.soundActivate,
                "активировать звуки блокировки"));
        l.add(e(7, R.string.engine_sound_title, 0, null, R.id.engineSoundSwitch,
                "engine sound звук двигателя"));
        l.add(e(7, R.string.engine_sound_volume_title, 0, null, R.id.engineSoundVolume,
                "громкость engine sound"));
        l.add(e(7, R.string.sounds_custom, 0, null, R.id.soundsCustomList,
                "пользовательские звуки свои"));
        l.add(e(7, R.string.sounds_add_wav, 0, null, R.id.soundsAdd,
                "добавить wav звук"));
        l.add(e(7, R.string.sounds_restore_factory, 0, null, R.id.soundsRestore,
                "вернуть заводской звук"));

        // 8. Система
        l.add(e(8, R.string.system_title, 0, null, 0,
                "система"));
        l.add(e(8, R.string.system_tab_service, 0, "service", 0,
                "обслуживание сервис"));
        l.add(e(8, R.string.system_tab_compat, 0, "compat", 0,
                "совместимость патчи ttl видео navfix"));
        l.add(e(8, R.string.system_tab_hide, 0, "hide", 0,
                "скрытие приложений"));
        l.add(e(8, R.string.settings_reboot, R.string.system_tab_service, "service",
                R.id.settingsReboot, "перезагрузить гу reboot"));
        l.add(e(8, R.string.settings_restore_defaults, R.string.system_tab_service, "service",
                R.id.settingsDefaults, "сбросить настройки приложения"));
        l.add(e(8, R.string.screen_clean_title, R.string.system_tab_service, "service",
                R.id.settingsScreenClean, "чистка экрана протирка выключить экран"));
        l.add(e(8, R.string.settings_export, R.string.system_tab_service, "service",
                R.id.settingsExport, "экспортировать настройки резервная копия backup"));
        l.add(e(8, R.string.settings_import, R.string.system_tab_service, "service",
                R.id.settingsImport, "импортировать настройки восстановить"));
        l.add(e(8, R.string.settings_uninstall_app, R.string.system_tab_service, "service",
                R.id.settingsUninstall, "удалить ex2toolsiv деинсталляция"));
        l.add(e(8, R.string.diag_log_title, R.string.system_tab_service, "service",
                R.id.diagLogSwitch, "запись системного лога диагностика"));
        l.add(e(8, R.string.compat_ttl65_title, R.string.system_tab_compat, "compat",
                R.id.switchTtl65, "ttl 65 интернет раздача телефон"));
        l.add(e(8, R.string.compat_video_title, R.string.system_tab_compat, "compat",
                R.id.switchVideoDriver, "драйвер видео vcodec642"));
        l.add(e(8, R.string.compat_navfix_title, R.string.system_tab_compat, "compat",
                R.id.switchNavFix, "навигаторы фикс вылетов navfix"));
        l.add(e(8, R.string.hide_self, R.string.system_tab_hide, "hide",
                R.id.hideSelf, "скрывать ex2toolsiv приложения"));
        l.add(e(8, R.string.trigger_left_short, R.string.system_tab_hide, "hide",
                R.id.triggerLeft, "левый нижний угол триггер скрытие"));
        l.add(e(8, R.string.trigger_right_short, R.string.system_tab_hide, "hide",
                R.id.triggerRight, "правый нижний угол триггер скрытие"));
        l.add(e(8, R.string.show_corners, R.string.system_tab_hide, "hide",
                R.id.showCorners, "показать углы триггер"));
        l.add(e(8, R.string.select_all, R.string.system_tab_hide, "hide",
                R.id.selectAll, "выбрать все приложения скрытие"));

        // 9. Информация
        l.add(e(9, R.string.info_title, 0, null, 0,
                "информация о приложении поддержка"));
        return l;
    }

    public static List<Entry> search(Context c, String query) {
        String q = normalize(query).trim();
        if (q.isEmpty()) return Collections.emptyList();
        String[] tokens = q.split("\\s+");
        final List<Entry> hits = new ArrayList<>();
        final List<Integer> scores = new ArrayList<>();
        for (Entry e : ENTRIES) {
            String title = normalize(c.getString(e.titleRes));
            String path = normalize(path(c, e));
            String haystack = title + " " + path + " " + e.keywords;
            boolean all = true;
            int score = 0;
            for (String token : tokens) {
                if (!haystack.contains(token)) {
                    all = false;
                    break;
                }
                if (title.startsWith(token)) score += 40;
                else if (title.contains(token)) score += 25;
                if (path.contains(token)) score += 8;
                if (e.keywords.contains(token)) score += 10;
            }
            if (!all) continue;
            if (title.equals(q)) score += 100;
            else if (title.startsWith(q)) score += 50;
            else if (title.contains(q)) score += 20;
            if (e.viewId != 0) score += 2;
            hits.add(e);
            scores.add(score);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) order.add(i);
        Collections.sort(order, (a, b) -> {
            int cmp = Integer.compare(scores.get(b), scores.get(a));
            if (cmp != 0) return cmp;
            String ta = c.getString(hits.get(a).titleRes);
            String tb = c.getString(hits.get(b).titleRes);
            return ta.compareToIgnoreCase(tb);
        });
        List<Entry> out = new ArrayList<>(hits.size());
        for (int idx : order) out.add(hits.get(idx));
        return out;
    }
}
