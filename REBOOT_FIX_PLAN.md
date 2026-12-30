# EX2ToolsIV: лечение перезагрузок ГУ на пробуждении и конфликтов SystemUI-плагина

Дата анализа: 30.12.2026  
Источники: `sys/ex2-logs-20261230-210922.zip`, `sys/ex2-logs-20261230-104156.zip`,
`sys/ex2-logs-20261228-200031.zip`, `sys/last_crash.txt`, код `SystemUIHeartbeat` из
`analysis/fw-car-jadx`, код EX2ToolsIV (`plugin/`, `service/`, `widgets/`).

## 1. Что происходит (диагноз)

1. **Ребут ГУ инициирует не EX2ToolsIV, а вендорский `com.android.car.SystemUIHeartbeat`**
   (`fw-car-jadx/sources/com/android/car/SystemUIHeartbeat.java`).
   Он вызывает `rebootSystem()` через `VENDOR_MCU_RESTART_REQ`, если:
   - `SystemUI` прислал heartbeat с **другим PID**, чем запомненный `mHeartbeatPid`,
     а ГУ бодрствует (`mPwrSleepSt >= 6`);
   - либо 4 цикла по 3 с прошли без heartbeat, пока ГУ бодрствует.

   Подтверждения в логах:
   - `10:41:00.103` пробуждение, `10:41:00.263` heartbeat от `SystemUI` PID 4008,
     а `SystemUIHeartbeat` помнил PID 15474 (до трёх перезапусков `SystemUI` в 10:15–10:19)
     → `10:41:00.271 rebootSystem, mSystemUIHeartbeat: 0`, перезагрузка ГУ.
   - `21:08:44.879` `SystemUI` PID 4633 убит сигналом 15;
     `21:08:44.966` стартует PID 9118; `21:08:45.687` heartbeat от PID 9118
     при запомненном PID 4633 → `21:08:45.689 rebootSystem`, перезагрузка в 21:08:55.

   Вывод: **любой перезапуск `SystemUI` вскоре после пробуждения/в активном окне
   heartbeat = большой риск ребута ГУ**, особенно если PID не успел обновиться
   в `SystemUIHeartbeat`.

2. **В логах `SystemUI` убивает `com.ex.auto` (Sapo Central, функция «Ar Digital» / `HvacDigital`)**:
   - `19:17:17.090` `HvacDigital: Ar Digital [boot 1/3]: APK entregue por bind; recarga pendente`
     → `19:17:17.386` `SystemUI` PID 30295 убит (signal 15) → PID 4633;
   - `21:08:44.576` то же сообщение → `21:08:44.879` `SystemUI` PID 4633 убит → PID 9118;
   - `10:15:58`, `10:17:06`, `10:19:29` — три убийства `SystemUI` подряд
     (PID 15474 → 31261 → 32647 → 4008), после каждого Sapo пишет
     `recarga=REINICIOU plugin=ENTREGUE resultado=ENTREGA_SEM_RECARGA`,
     в итоге `Ar Digital [boot]: restauração pendente após 3 tentativas`.

   В audit-логах `com.ex.auto` читает bind-mounted `sysui.apk` с контекстом `unlabeled`
   по пути `/data/app/com.flyme.auto.systemuiplugin-.../base.apk`. Sapo подменяет
   `sysui.apk` через bind-mount и перезапускает `SystemUI` для подгрузки своего варианта.

3. **Вклад EX2ToolsIV и наши риски**:
   - `SystemUiPluginInstaller.ensurePatched()` (см. `PluginInstaller.java`) переустанавливает
     `com.flyme.auto.systemuiplugin` через `PackageManager` и затем сам убивает `SystemUI`
     (`restartSystemUi()` → `ActivityManager.killApplicationProcess("com.android.systemui", uid)`).
     Это меняет PID `SystemUI` и может само по себе вызвать ребут через `SystemUIHeartbeat`.
   - `BootReceiver.scheduleBootRetries()` запускает повторные попытки через
     **15 / 30 / 60 / 120 с** после загрузки/пробуждения — первые попытки попадают ровно
     в опасное окно heartbeat (около 30 с после wake).
   - `AppSync.sync()` на каждом `MainActivity.onStart()` при `isNeeded && !isPatched`
     снова вызывает `ensurePatchedAsync("sync")` — при чужом/потерянном плагине это
     запускает перепатчивание и `kill SystemUI` при каждом возврате в приложение.
   - В логах versionCode плагина растёт от загрузки к загрузке:
     `26052433` (test8) → `26052439` (test9) → `26052447` (2.6.0). Значит, плагин
     переустанавливался многократно: при активном Sapo/Star UI или bind-подмене
     `isPatched()` возвращает `false` (в файле нет нашего маркера), и мы снова патчим,
     затирая чужой плагин и провоцируя конфликт/перезапуски.
   - После рестарта `SystemUI` наш `OverlayWidgetService` заново добавляет оверлеи
     (`overlay added ...` в `app_log.txt`), отсюда визуальная «тряска» виджетов и
     перерисовка верхней панели.

4. **`sys/last_crash.txt` (TextClock NPE) — отдельный баг, не причина ребута**:
   ```
   java.lang.NullPointerException: Attempt to invoke virtual method
   'boolean android.os.Handler.postAtTime(java.lang.Runnable, long)'
   on a null object reference
     at android.widget.TextClock$2.run(TextClock.java:191)
   ```
   Это падение процесса EX2ToolsIV (файл пишет `App.java`), а не `SystemUI`.
   Причина: `WidgetPreviewFactory.appWidgetPreview()` для превью AppWidget-часов
   делает `RemoteViews.apply()` над `widget_clock_*.xml` с `TextClock`, а
   `clockRemote()` ставит формат `HH:mm:ss` при включённых секундах. `TextClock`
   падает в NPE после detach (известная особенность, уже описанная в `SafeClockView`).

## 2. Цели фикса

1. Убрать автоматические перепатчивания и убийства `SystemUI` на пробуждении/загрузке.
2. Научиться определять чужой SystemUI-плагин (`com.ex.auto` / Sapo Ar Digital,
   Star UI, Tafi/другие) и **не воевать с ним**: не переустанавливать плагин,
   не убивать `SystemUI`, показывать пользователю понятное Flyme-диалоговое окно
   с объяснением и вариантами действий.
3. Оставить применение нашего плагина только по явному действию пользователя
   (переключатель в настройках) и только когда это безопасно (нет чужого плагина,
   не в окне сразу после пробуждения), с возможностью отложенного перезапуска
   `SystemUI` вне опасного окна.
4. Исправить превью часов, чтобы не инфлейтить `TextClock` в нашем процессе.
5. Не ломать существующие функции (док, дата, порядок иконок, иконки статус-бара,
   цифровая температура, скрытие USB) и сохранить офлайн-поведение.

## 3. План реализации

### 3.1. Классификация состояния SystemUI-плагина (`PluginState`)

Добавить в `com.ex2tools.iv.plugin` класс/метод, возвращающий состояние:

- `OWN_OK` — установлен update `com.flyme.auto.systemuiplugin` с нашим маркером
  `assets/ex2-sysui-plugin.txt` и актуальным `rev`; на нашем пути нет bind-mount.
- `OWN_OLD_REV` — стоит наш плагин, но `rev` старее `PATCH_REV` (можно обновить
  только по явному действию пользователя, не автоматически).
- `FOREIGN_SAPO` — обнаружены следы `com.ex.auto`/Sapo Ar Digital:
  - установлен пакет `com.ex.auto` (или его сервисы/`HvacDigital` активны);
  - `com.flyme.auto.systemuiplugin` bind-mounted на `sysui.apk` с контекстом
    `unlabeled` (`/proc/mounts` содержит путь пакета/`base.apk`);
  - в APK плагина/строковых маркерах есть `Ar Digital`/`HvacDigital`/Sapo-маркеры.
- `FOREIGN_STARUI` — в плагине/пакете обнаружены `Lstarui/`,
  `assets/starapps/plugin.properties`, пакет `br.com.starapps.starui` активен
  или plugin bind/update от Star UI.
- `FOREIGN_OTHER` — чужой патч плагина (`Lvn/tht/ex2classic/`, `TafiAir`,
  `com.flyme.auto.hvacapi.widget.TafiAir`, неизвестный `assets/*plugin*` маркер,
  неизвестный bind-mount).
- `MISSING` — пакет/фабричный APK не найден или не читается.

Проверки:
- `pm path com.flyme.auto.systemuiplugin` / `ApplicationInfo.sourceDir`;
- чтение ZIP-записей `assets/ex2-sysui-plugin.txt`, `assets/starapps/plugin.properties`
  и т.п. через `ZipFile` с обработкой ошибок;
- `/proc/mounts` на bind-mount по пути плагина (`base.apk`, каталог пакета);
- `PackageManager.getPackageInfo("com.ex.auto", 0)` / `"br.com.starapps.starui"`;
- при необходимости — `Settings.Global`/`persist.sys.hvacdigital.*` и активные
  сервисы Sapo (`ActivityManager.getRunningServices`), без тяжёлых shell-вызовов.

Важно: при `FOREIGN_*` и `MISSING` **не вызывать** `ensurePatched()` и не делать
`killApplicationProcess`.

### 3.2. Убрать автоматическое перепатчивание на пробуждении/старте

- `BootReceiver`: **убрать** `SystemUiPluginInstaller.scheduleBootRetries(context)`
  или заменить на одноразовую проверку состояния без установки и без `kill SystemUI`.
  При `FOREIGN_*` — только залогировать; при `OWN_OLD_REV`/`MISSING` — ничего не делать
  автоматически.
- `AppSync.sync()`: не вызывать `ensurePatchedAsync("sync")` автоматически. Вместо
  этого только `PluginState.detect(app)` для UI-индикации/предупреждения.
- `SystemUiPluginInstaller.scheduleBootRetries()` / `ensurePatchedAsync("boot"/"sync")`
  удалить или переделать в безопасный `warnOnly`.
- `StatusBarFragment` (переключатели дока, даты, иконок, цифровой температуры,
  скрытия USB, порядка иконок):
  - перед применением — проверить `PluginState.detect()`;
  - если `FOREIGN_*` — **не менять переключатель**, показать Flyme-диалог
    (см. 3.3) и выйти;
  - если `OWN_OK` — применить настройку без переустановки плагина;
  - если `OWN_OLD_REV`/`MISSING` — установить плагин, но **отложить перезапуск
    `SystemUI`**, если сейчас опасно (см. 3.4).

### 3.3. Flyme-диалог о конфликте

Использовать существующий `FlymeDialog` / `FlymeDialogBuilder` (как в `StatusBarFragment`
и других экранах), без стандартных `AlertDialog`.

Заголовок: **«Конфликт SystemUI-плагина»** (или «Найдена чужая модификация панели»).

Текст (пример):
```
В системе найден чужой плагин SystemUI: Sapo Central / Ar Digital (com.ex.auto).
EX2ToolsIV не будет его заменять — иначе возможен конфликт панелей и перезагрузка ГУ
на пробуждении.

Чтобы использовать док-панель, дату, порядок иконок, иконки статус-бара или
цифровую температуру EX2ToolsIV:
1) отключите «Ar Digital» в Sapo Central (или панельные модификации в Star UI);
2) перезагрузите ГУ;
3) включите нужную функцию в EX2ToolsIV заново.

Либо оставьте панель от Sapo/Star UI и не включайте эти функции EX2ToolsIV.
```

Кнопки: **«Понятно»**, при возможности **«Открыть Sapo»/«Открыть Star UI»**
(если пакет установлен; `getLaunchIntentForPackage`) и «Копировать в журнал»/«Закрыть».

Где показывать:
- при попытке включить любую функцию, требующую плагина (`StatusBarFragment`);
- при открытии экрана «Статус-бар»/«Цифровая температура», если `FOREIGN_*`;
- при запуске `MainActivity` — не модально поверх всего, а ненавязчивым баннером/
  карточкой в «Системе»/«Статус-баре» + лог; чтобы не раздражать пользователя,
  который не пользуется плагинными функциями.
- обязательно запись в `LogStore`: `sysui plugin: foreign (sapo/starui/other)`.

### 3.4. Безопасный перезапуск SystemUI

- Убрать `restartSystemUi()` из автоматических путей.
- Перезапуск — только после явного включения функции пользователем и только
  если плагин наш/только что установлен.
- Ввести защиту по времени с последнего пробуждения:
  - фиксировать момент `ACTION_BOOT_HU`/`LOCKED_BOOT_COMPLETED`/`BOOT_COMPLETED`
    (в `BootReceiver`/`WakeReceiver`) в `Prefs`/`Settings`;
  - **не убивать `SystemUI` в первые 45–60 с после wake/загрузки**;
  - если пользователь включил функцию раньше — установить плагин и отложить
    `restartSystemUi` (например, `Handler.postDelayed` до безопасного времени
    или до следующего явного действия), с уведомлением «Плагин установлен,
    панель обновится через N с / после следующего включения экрана»;
  - не использовать `restartSystemUi` при выключенном экране и в сервисах.
- Проверить, что отключение функции (`restoreAsync`) также не убивает `SystemUI`
  в опасное окно; откладывать аналогично.
- После установки плагина не делать `verify marker` немедленно, если
  `PackageManager` ещё не завершил установку; дождаться колбэка/перечитать состояние.

### 3.5. Идемпотентность и отсутствие «войны плагинов»

- `ensurePatched` должен сначала вызывать `PluginState.detect()`:
  - `OWN_OK` → ничего не делать (не увеличивать versionCode);
  - `FOREIGN_*` → отказ + предупреждение (п. 3.3);
  - `OWN_OLD_REV`/`MISSING` → только по явному действию.
- `SystemUiPluginInstaller` при установке нового плагина:
  - не перезаписывать `com.flyme.auto.systemuiplugin`, если путь плагина
    bind-mounted чужим процессом (`/proc/mounts`) — сначала попросить пользователя
    применить/отключить чужую функцию или перезагрузить ГУ штатно;
  - не переключать `isPatched` только по `versionCode`; проверять маркер в
    установленном APK + отсутствие bind-mount;
  - логировать причину каждого решения (`foreign: ...`, `already own`, `old rev`).
- `LegacyPluginCleanup`: не снимать bind-mount чужого плагина (сейчас удаляет
  все mount'ы по пути пакета) — при обнаружении чужого bind сразу возвращать
  `FOREIGN_*` и не трогать его.

### 3.6. TextClock NPE в превью часов

- В `WidgetPreviewFactory.appWidgetPreview()` для `SIZE_CLOCK` **не использовать**
  `RemoteViews.apply()` над layout'ами с `TextClock`.
- Сделать превью часов через `SafeClockView` (или `OverlayWidgetViews.create(...)`
  с `widget_clock_*_overlay` layout'ами), применив нужный шрифт/секунды/дату/цвет
  без `TextClock`.
- Проверить `WidgetUpdateService` (строка с `RemoteViews.apply(widget)`) — если
  там тоже инфлейтятся часы в нашем процессе, заменить на безопасный путь.
- Проверить, что AppWidget-часы в лаунчере (RemoteViews с `TextClock` в чужом
  процессе) не трогают наш процесс; наш crash-handler не должен ловить их стек.

### 3.7. Проверка/тесты после реализации

1. Сборка `:app:assembleRelease --offline`.
2. Сценарий A (без чужих модов): включить док/дату/иконки/цифровую температуру,
   проверить установку плагина, перезапуск `SystemUI` только после 45–60 с и
   отсутствие ребутов при 5–10 пробуждениях/засыпаниях.
3. Сценарий B (установлен `com.ex.auto` с Ar Digital): при попытке включить
   функцию EX2ToolsIV появляется Flyme-диалог о конфликте; плагин не ставится,
   `SystemUI` не убивается, в логе `sysui plugin: foreign (sapo)`.
4. Сценарий C (Star UI plugin): диалог `foreign (starui)`, без перезаписи.
5. Сценарий D: открыть превью AppWidget-часов с включёнными секундами
   несколько раз, закрыть/открыть экран — `last_crash.txt` не появляется.
6. Проверить, что `BootReceiver` после wake не вызывает установку/kill и в логах
   нет `sysui plugin ensure (boot/sync)`.

## 4. Что НЕ делать

- Не вызывать `PowerManager.reboot` / `reboot` / `kill` `SystemUI` в
  `BootReceiver` и `AppSync`.
- Не перезаписывать чужой SystemUI-плагин и не снимать чужие bind-mount'ы
  автоматически.
- Не блокировать работу остальных функций EX2ToolsIV (климат, поездки, сценарии,
  виджеты-оверлеи, голос и т.д.) из-за конфликта плагина — только функции
  статус-бара/дока/цифровой температуры.

## 5. Статус реализации (вошло в релиз 2.6.1)

- `plugin/PluginState.java` — классификация плагина: `OWN_OK`, `OWN_OLD_REV`,
  `NOT_PATCHED`, `FOREIGN_SAPO`, `FOREIGN_STARUI`, `FOREIGN_OTHER`, `MISSING`
  (маркер, `/proc/mounts`, пакеты `com.ex.auto`, `br.com.starapps.starui`,
  `vn.tht.meowmeow`, `assets/starapps/plugin.properties`).
- `plugin/SystemUiPluginInstaller.java` — отказ от установки/отката при чужом
  плагине; удалены автоматические boot-retry; `restartSystemUi` заменён на
  отложенный перезапуск вне первых 45 с после пробуждения; `noteWake()`.
- `service/BootReceiver.java`, `service/WakeReceiver.java` — фиксация времени
  пробуждения/загрузки; `BootReceiver` больше не запускает `scheduleBootRetries`.
- `service/AppSync.java` — убран автоматический `ensurePatchedAsync("sync")`.
- `ui/StatusBarFragment.java` — Flyme-диалог «Конфликт SystemUI-плагина» при
  открытии экрана и при попытке включить док/дату/иконки/цифровую температуру/
  скрытие USB; переключатели/ползунки возвращаются в исходное состояние.
- `widgets/WidgetPreviewFactory.java` — превью часов строится через
  `OverlayWidgetViews`/`SafeClockView`, без `RemoteViews.apply()` с `TextClock`.
- `Prefs.java`, `values/strings.xml` — время пробуждения и тексты диалога.
- Сборка `:app:assembleRelease --offline` проходит успешно.
