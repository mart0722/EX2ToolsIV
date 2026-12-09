package com.ex2tools.iv.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.R;
import com.ex2tools.iv.apps.ApkPickerDialog;
import com.ex2tools.iv.apps.AppsRepository;
import com.ex2tools.iv.apps.InstalledApp;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.scenarios.Scenario;
import com.ex2tools.iv.scenarios.ScenarioJournal;
import com.ex2tools.iv.scenarios.ScenarioRule;
import com.ex2tools.iv.scenarios.ScenarioService;
import com.ex2tools.iv.scenarios.ScenarioStore;
import com.ex2tools.iv.scenarios.ScenarioTypes;
import com.ex2tools.iv.scenarios.ScenarioVariables;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.widgets.WidgetCatalog;
import com.ex2tools.iv.widgets.WidgetsCommon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Двухпанельный редактор сценариев. */
public final class ScenariosFragment extends Fragment {

    private final List<Scenario> scenarios = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private Scenario selected;
    private ScenarioListAdapter adapter;
    private RecyclerView list;
    private TextView empty;
    private TextView status;
    private View placeholder;
    private View editorScroll;
    private EditText name;
    private FlymeSwitchRow enabled;
    private LinearLayout triggers;
    private LinearLayout conditions;
    private TextView conditionsTitle;
    private LinearLayout actions;
    private boolean binding;
    private String editorScenarioId;

    public ScenariosFragment() {
        super(R.layout.fragment_scenarios);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        super.onViewCreated(view, state);
        Context c = requireContext();

        list = view.findViewById(R.id.scenariosList);
        empty = view.findViewById(R.id.scenariosEmpty);
        status = view.findViewById(R.id.scenariosStatus);
        placeholder = view.findViewById(R.id.scenariosPlaceholder);
        editorScroll = view.findViewById(R.id.scenariosEditorScroll);
        name = view.findViewById(R.id.scenarioName);
        enabled = view.findViewById(R.id.scenarioEnabled);
        triggers = view.findViewById(R.id.scenarioTriggers);
        conditions = view.findViewById(R.id.scenarioConditions);
        conditionsTitle = view.findViewById(R.id.scenariosConditionsTitle);
        actions = view.findViewById(R.id.scenarioActions);

        list.setLayoutManager(new LinearLayoutManager(c));
        adapter = new ScenarioListAdapter(new ScenarioListAdapter.Listener() {
            @Override
            public void onSelect(Scenario scenario) {
                selectScenario(scenario);
            }

            @Override
            public void onToggle(Scenario scenario, boolean checked) {
                scenario.enabled = checked;
                if (scenario == selected && enabled != null) {
                    binding = true;
                    enabled.setChecked(checked);
                    binding = false;
                }
                persist(false);
            }

            @Override
            public void onLongPress(Scenario scenario) {
                FlymeDialog.showConfirm(requireContext(),
                        getString(R.string.scenarios_stop),
                        getString(R.string.scenarios_stop_confirm),
                        getString(R.string.yes),
                        getString(R.string.cancel),
                        () -> {
                            ScenarioService.cancel(requireContext(), scenario.id);
                            Toast.makeText(requireContext(), R.string.scenarios_stopped,
                                    Toast.LENGTH_SHORT).show();
                        });
            }
        });
        list.setAdapter(adapter);

        view.findViewById(R.id.scenariosAdd).setOnClickListener(v -> showAddMenu());
        view.findViewById(R.id.scenariosVariables).setOnClickListener(v -> showVariables());
        view.findViewById(R.id.scenariosJournal).setOnClickListener(v -> showJournal());
        status.setOnClickListener(v -> {
            ScenarioService.sync(requireContext());
            main.postDelayed(this::updateStatus, 500L);
        });
        conditionsTitle.setOnClickListener(v -> chooseConditionMode());
        view.findViewById(R.id.scenarioAddTrigger).setOnClickListener(v ->
                pickRule(Kind.TRIGGER, rule -> appendTopLevel(rule, Kind.TRIGGER)));
        view.findViewById(R.id.scenarioAddCondition).setOnClickListener(v ->
                pickRule(Kind.CONDITION, rule -> appendTopLevel(rule, Kind.CONDITION)));
        view.findViewById(R.id.scenarioAddAction).setOnClickListener(v ->
                pickRule(Kind.ACTION, rule -> appendTopLevel(rule, Kind.ACTION)));
        view.findViewById(R.id.scenarioSave).setOnClickListener(v -> persist(true));
        view.findViewById(R.id.scenarioTest).setOnClickListener(v -> testSelected());
        view.findViewById(R.id.scenarioDuplicate).setOnClickListener(v -> duplicateSelected());
        view.findViewById(R.id.scenarioDelete).setOnClickListener(v -> deleteSelected());
        view.findViewById(R.id.scenariosImport).setOnClickListener(v -> importScenarios());
        view.findViewById(R.id.scenariosExport).setOnClickListener(v -> exportScenarios());

        enabled.setOnCheckedChangeListener((button, checked) -> {
            if (binding || selected == null) return;
            selected.enabled = checked;
            persist(false);
        });

        loadScenarios();
    }

    private void loadScenarios() {
        scenarios.clear();
        scenarios.addAll(ScenarioStore.load(requireContext()));
        selected = scenarios.isEmpty() ? null : scenarios.get(0);
        refreshList();
        renderEditor();
    }

    private void addScenario() {
        persist(false);
        Scenario scenario = new Scenario(getString(R.string.scenarios_title)
                + " " + (scenarios.size() + 1));
        scenarios.add(scenario);
        selected = scenario;
        persist(false);
        refreshList();
        renderEditor();
    }

    private void showAddMenu() {
        String[] items = {
                getString(R.string.scenarios_add_blank),
                getString(R.string.scenarios_template_boot_app),
                getString(R.string.scenarios_template_morning),
                getString(R.string.scenarios_template_night),
                getString(R.string.scenarios_template_park_show),
                getString(R.string.scenarios_template_drive_hide)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_templates)
                .setItems(items, (d, which) -> createFromTemplate(which))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void createFromTemplate(int which) {
        if (which == 0) {
            addScenario();
            return;
        }
        if (which == 1) {
            pickApp(pkg -> {
                Scenario scenario = new Scenario(getString(R.string.scenarios_template_boot_app));
                scenario.triggers.add(new ScenarioRule(ScenarioTypes.T_BOOT));
                scenario.actions.add(rule(ScenarioTypes.A_OPEN_APP, "package", pkg));
                addScenarioObject(scenario);
            });
            return;
        }
        Scenario scenario;
        switch (which) {
            case 2: {
                scenario = new Scenario(getString(R.string.scenarios_template_morning));
                scenario.triggers.add(new ScenarioRule(ScenarioTypes.T_IGNITION_ON));
                scenario.actions.add(rule(ScenarioTypes.A_SET_TEMP, "value", "22"));
                scenario.actions.add(ruleInt(ScenarioTypes.A_WHEEL_HEAT, "level", 1));
                scenario.actions.add(ruleInt(ScenarioTypes.A_SEAT_HEAT, "level", 1));
                break;
            }
            case 3: {
                scenario = new Scenario(getString(R.string.scenarios_template_night));
                scenario.triggers.add(new ScenarioRule(ScenarioTypes.T_IGNITION_ON));
                scenario.actions.add(rule(ScenarioTypes.A_SET_TEMP, "value", "21"));
                scenario.actions.add(ruleInt(ScenarioTypes.A_SET_FAN, "level", 1));
                break;
            }
            case 4: {
                scenario = new Scenario(getString(R.string.scenarios_template_park_show));
                scenario.triggers.add(rule(ScenarioTypes.T_GEAR, "gear", "P"));
                scenario.actions.add(ruleBool(ScenarioTypes.A_HIDE_OVERLAYS, "hidden", false));
                break;
            }
            case 5: {
                scenario = new Scenario(getString(R.string.scenarios_template_drive_hide));
                scenario.triggers.add(rule(ScenarioTypes.T_GEAR, "gear", "D"));
                scenario.actions.add(ruleBool(ScenarioTypes.A_HIDE_OVERLAYS, "hidden", true));
                break;
            }
            default:
                return;
        }
        addScenarioObject(scenario);
    }

    private void addScenarioObject(Scenario scenario) {
        persist(false);
        scenarios.add(scenario);
        selected = scenario;
        persist(false);
        refreshList();
        renderEditor();
    }

    private void showVariables() {
        java.util.Map<String, String> vars = ScenarioVariables.load(requireContext());
        List<String> names = new ArrayList<>(vars.keySet());
        if (names.isEmpty()) {
            new FlymeDialogBuilder(requireContext())
                    .setTitle(R.string.scenarios_variables)
                    .setMessage(R.string.scenarios_variables_empty)
                    .setPositiveButton(R.string.scenarios_variable_add, (d, which) ->
                            askName(name -> askText(name, "", false, value -> {
                                ScenarioVariables.set(requireContext(), name, value);
                                showVariables();
                            })))
                    .setNegativeButton(R.string.scenarios_done, null)
                    .show();
            return;
        }
        String[] items = new String[names.size()];
        for (int i = 0; i < names.size(); i++) {
            items[i] = names.get(i) + " = " + vars.get(names.get(i));
        }
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_variables)
                .setItems(items, (d, which) -> {
                    String key = names.get(which);
                    askText(key, vars.get(key), false, value -> {
                        ScenarioVariables.set(requireContext(), key, value);
                        showVariables();
                    });
                })
                .setPositiveButton(R.string.scenarios_variable_add, (d, which) ->
                        askName(name -> askText(name, "", false, value -> {
                            ScenarioVariables.set(requireContext(), name, value);
                            showVariables();
                        })))
                .setNegativeButton(R.string.scenarios_done, null)
                .show();
    }

    private void showJournal() {
        List<ScenarioJournal.Entry> entries = ScenarioJournal.load(requireContext());
        if (entries.isEmpty()) {
            Toast.makeText(requireContext(), R.string.scenarios_journal_empty,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String[] lines = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            lines[i] = entries.get(i).line(requireContext());
        }
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_journal)
                .setItems(lines, null)
                .setPositiveButton(R.string.scenarios_journal_clear, (d, which) ->
                        ScenarioJournal.clear(requireContext()))
                .setNegativeButton(R.string.scenarios_done, null)
                .show();
    }

    private void selectScenario(Scenario scenario) {
        if (scenario == selected) return;
        persist(false);
        selected = scenario;
        refreshList();
        renderEditor();
    }

    private void refreshList() {
        adapter.submit(scenarios, selected == null ? null : selected.id);
        empty.setVisibility(scenarios.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(scenarios.isEmpty() ? View.GONE : View.VISIBLE);
        updateStatus();
    }

    private void updateStatus() {
        if (status == null) return;
        Context c = getContext();
        if (c == null) return;
        int enabled = 0;
        for (Scenario scenario : scenarios) {
            if (scenario.enabled) enabled++;
        }
        if (ServiceModeManager.isActive(c)) {
            status.setText(R.string.scenarios_status_paused);
            status.setTextColor(c.getColor(R.color.flyme_red));
        } else if (enabled == 0) {
            status.setText(R.string.scenarios_status_no_enabled);
            status.setTextColor(c.getColor(R.color.flyme_label_level3));
        } else if (!ScenarioService.isServiceRunning()) {
            status.setText(R.string.scenarios_status_stopped);
            status.setTextColor(c.getColor(R.color.flyme_blue));
        } else {
            status.setText(c.getString(R.string.scenarios_status_running, enabled));
            status.setTextColor(c.getColor(R.color.flyme_label_level2));
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        updateStatus();
    }

    private void renderEditor() {
        if (selected == null) {
            editorScenarioId = null;
            placeholder.setVisibility(View.VISIBLE);
            editorScroll.setVisibility(View.GONE);
            return;
        }
        placeholder.setVisibility(View.GONE);
        editorScroll.setVisibility(View.VISIBLE);
        editorScenarioId = selected.id;
        binding = true;
        name.setText(selected.name);
        enabled.setChecked(selected.enabled);
        binding = false;
        conditionsTitle.setText(getString(R.string.scenarios_conditions) + ": "
                + getString("OR".equalsIgnoreCase(selected.conditionMode)
                ? R.string.scenarios_condition_or_short
                : R.string.scenarios_condition_and_short));
        renderRules(Kind.TRIGGER, triggers, selected.triggers);
        renderRules(Kind.CONDITION, conditions, selected.conditions);
        renderRules(Kind.ACTION, actions, selected.actions);
    }

    private void renderRules(Kind kind, LinearLayout container, List<ScenarioRule> rules) {
        container.removeAllViews();
        if (rules.isEmpty()) {
            TextView hint = new TextView(requireContext());
            hint.setText(kind == Kind.TRIGGER ? R.string.scenarios_no_triggers
                    : kind == Kind.ACTION ? R.string.scenarios_no_actions
                    : R.string.scenarios_no_conditions);
            hint.setTextColor(requireContext().getColor(R.color.flyme_label_level2));
            hint.setTextSize(16f);
            container.addView(hint);
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (int index = 0; index < rules.size(); index++) {
            ScenarioRule rule = rules.get(index);
            View row = inflater.inflate(R.layout.item_scenario_rule, container, false);
            TextView label = row.findViewById(R.id.ruleLabel);
            label.setText(ScenarioTypes.describe(requireContext(), rule));
            if (isLogic(rule.type)) {
                label.setOnClickListener(v -> editLogic(rule));
            }
            if (kind == Kind.CONDITION && container == conditions) {
                label.setOnLongClickListener(v -> {
                    try {
                        rule.params.put("negate", !rule.bool("negate", false));
                    } catch (Throwable ignored) {
                    }
                    persist(false);
                    renderEditor();
                    return true;
                });
            }
            final int position = index;
            row.findViewById(R.id.ruleUp).setOnClickListener(v -> {
                if (position <= 0) return;
                rules.add(position - 1, rules.remove(position));
                persist(false);
                renderEditor();
            });
            row.findViewById(R.id.ruleDown).setOnClickListener(v -> {
                if (position >= rules.size() - 1) return;
                rules.add(position + 1, rules.remove(position));
                persist(false);
                renderEditor();
            });
            row.findViewById(R.id.ruleRemove).setOnClickListener(v -> {
                rules.remove(rule);
                persist(false);
                renderEditor();
            });
            container.addView(row);
        }
    }

    private static boolean isLogic(String type) {
        return ScenarioTypes.A_IF.equals(type)
                || ScenarioTypes.A_REPEAT.equals(type)
                || ScenarioTypes.A_WAIT_UNTIL.equals(type);
    }

    private enum Kind { TRIGGER, CONDITION, ACTION }

    private interface RuleConsumer {
        void accept(ScenarioRule rule);
    }

    private void pickRule(Kind kind, RuleConsumer consumer) {
        String[] types = typesFor(kind);
        String[] labels = new String[types.length];
        for (int i = 0; i < types.length; i++) labels[i] = labelFor(kind, types[i]);
        int title = kind == Kind.TRIGGER ? R.string.scenarios_choose_trigger
                : kind == Kind.CONDITION ? R.string.scenarios_choose_condition
                : R.string.scenarios_choose_action;
        FlymeDialogBuilder.showSearchList(requireContext(), getString(title), labels,
                index -> askParams(kind, types[index], consumer));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String[] typesFor(Kind kind) {
        if (kind == Kind.TRIGGER) {
            return new String[]{
                    ScenarioTypes.T_BOOT, ScenarioTypes.T_SCREEN_ON, ScenarioTypes.T_SCREEN_OFF,
                    ScenarioTypes.T_UNLOCK, ScenarioTypes.T_IGNITION_ON, ScenarioTypes.T_IGNITION_OFF,
                    ScenarioTypes.T_GEAR, ScenarioTypes.T_TIME, ScenarioTypes.T_APP_OPEN,
                    ScenarioTypes.T_MANUAL, ScenarioTypes.T_WIFI_ON, ScenarioTypes.T_WIFI_OFF,
                    ScenarioTypes.T_USB_ON, ScenarioTypes.T_USB_OFF, ScenarioTypes.T_CALL_RINGING,
                    ScenarioTypes.T_CALL_OFFHOOK, ScenarioTypes.T_CALL_IDLE,
                    ScenarioTypes.T_CHARGING_ON, ScenarioTypes.T_CHARGING_OFF,
                    ScenarioTypes.T_SPEED, ScenarioTypes.T_SOC, ScenarioTypes.T_RANGE,
                    ScenarioTypes.T_VOICE, ScenarioTypes.T_DOOR,
                    ScenarioTypes.T_APP_CLOSE, ScenarioTypes.T_WIFI_SSID,
                    ScenarioTypes.T_STEERING, ScenarioTypes.T_WEEKDAY,
                    ScenarioTypes.T_APP_RUN, ScenarioTypes.T_WAKE
            };
        }
        if (kind == Kind.CONDITION) {
            return new String[]{
                    ScenarioTypes.C_GEAR, ScenarioTypes.C_IGNITION, ScenarioTypes.C_SCREEN,
                    ScenarioTypes.C_TIME, ScenarioTypes.C_APP_OPEN, ScenarioTypes.C_WIFI,
                    ScenarioTypes.C_CALL, ScenarioTypes.C_VARIABLE, ScenarioTypes.C_SPEED,
                    ScenarioTypes.C_SOC, ScenarioTypes.C_RANGE, ScenarioTypes.C_DOOR,
                    ScenarioTypes.C_WIFI_SSID, ScenarioTypes.C_SCENARIO_RUNNING,
                    ScenarioTypes.C_WEEKDAY
            };
        }
        return new String[]{
                ScenarioTypes.A_OPEN_APP, ScenarioTypes.A_WAIT,
                ScenarioTypes.A_HIDE_OVERLAYS, ScenarioTypes.A_SET_TEMP,
                ScenarioTypes.A_SET_FAN, ScenarioTypes.A_WHEEL_HEAT,
                ScenarioTypes.A_SEAT_HEAT, ScenarioTypes.A_NOTIFY,
                ScenarioTypes.A_SET_VAR, ScenarioTypes.A_CHANGE_VAR,
                ScenarioTypes.A_COPY_VAR, ScenarioTypes.A_IF,
                ScenarioTypes.A_REPEAT, ScenarioTypes.A_WAIT_UNTIL,
                ScenarioTypes.A_RUN_SCENARIO, ScenarioTypes.A_STOP,
                ScenarioTypes.A_SET_AC, ScenarioTypes.A_SET_RECIRC,
                ScenarioTypes.A_CLIMATE, ScenarioTypes.A_SET_VENT,
                ScenarioTypes.A_SET_DRIVE, ScenarioTypes.A_SET_REGEN,
                ScenarioTypes.A_SET_REAR_DEFROST, ScenarioTypes.A_SET_WINDSHIELD_HEAT,
                ScenarioTypes.A_SET_WINDOW, ScenarioTypes.A_NAVFIX,
                ScenarioTypes.A_TTL65, ScenarioTypes.A_OPEN_COMPONENT,
                ScenarioTypes.A_CLOSE_APP, ScenarioTypes.A_SPEAK,
                ScenarioTypes.A_OPEN_SETTINGS, ScenarioTypes.A_STATUS_ICON,
                ScenarioTypes.A_SCREENSHOT, ScenarioTypes.A_LOCK_DOORS,
                ScenarioTypes.A_RVC, ScenarioTypes.A_SERVICE_MODE,
                ScenarioTypes.A_ENABLE_SCENARIO, ScenarioTypes.A_OVERLAY,
                ScenarioTypes.A_CALL_STATUS_ICONS, ScenarioTypes.A_TASK_MANAGER
        };
    }

    private String labelFor(Kind kind, String type) {
        return kind == Kind.TRIGGER ? ScenarioTypes.triggerLabel(requireContext(), type)
                : kind == Kind.CONDITION ? ScenarioTypes.conditionLabel(requireContext(), type)
                : ScenarioTypes.actionLabel(requireContext(), type);
    }

    private void askParams(Kind kind, String type, RuleConsumer consumer) {
        switch (type) {
            case ScenarioTypes.T_GEAR:
            case ScenarioTypes.C_GEAR:
                chooseGear(value -> consumer.accept(rule(type, "gear", value)));
                break;
            case ScenarioTypes.T_TIME:
            case ScenarioTypes.C_TIME:
                askTime((from, to) -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "from", from);
                    put(rule, "to", to);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.T_APP_OPEN:
            case ScenarioTypes.C_APP_OPEN:
            case ScenarioTypes.A_OPEN_APP:
                pickApp(pkg -> consumer.accept(rule(type, "package", pkg)));
                break;
            case ScenarioTypes.A_WAIT:
                askText(getString(R.string.scenarios_param_ms), "1000", true,
                        value -> consumer.accept(ruleInt(type, "ms", parse(value, 1000))));
                break;
            case ScenarioTypes.A_SET_TEMP:
                askText(getString(R.string.scenarios_param_temp), "22", true,
                        value -> consumer.accept(rule(type, "value", value)));
                break;
            case ScenarioTypes.A_SET_FAN:
                askText(getString(R.string.scenarios_param_fan), "3", true,
                        value -> consumer.accept(ruleInt(type, "level", parse(value, 3))));
                break;
            case ScenarioTypes.A_WHEEL_HEAT:
                chooseLevel(level -> consumer.accept(ruleInt(type, "level", level)));
                break;
            case ScenarioTypes.A_SEAT_HEAT:
                chooseArea(area -> chooseLevel(level -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "area", area);
                    put(rule, "level", level);
                    consumer.accept(rule);
                }));
                break;
            case ScenarioTypes.A_HIDE_OVERLAYS:
                chooseHide(value -> consumer.accept(ruleBool(type, "hidden", value)));
                break;
            case ScenarioTypes.C_IGNITION:
            case ScenarioTypes.C_SCREEN:
            case ScenarioTypes.C_WIFI:
            case ScenarioTypes.A_SET_AC:
            case ScenarioTypes.A_SET_RECIRC:
            case ScenarioTypes.A_SET_REAR_DEFROST:
            case ScenarioTypes.A_SET_WINDSHIELD_HEAT:
            case ScenarioTypes.A_CLIMATE:
            case ScenarioTypes.A_NAVFIX:
            case ScenarioTypes.A_TTL65:
                chooseOnOff(value -> consumer.accept(ruleBool(type, "on", value)));
                break;
            case ScenarioTypes.C_CALL:
                chooseCallState(value -> consumer.accept(rule(type, "state", value)));
                break;
            case ScenarioTypes.T_DOOR:
            case ScenarioTypes.C_DOOR:
                chooseDoor(door -> chooseOpen(open -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "door", door);
                    put(rule, "open", open);
                    consumer.accept(rule);
                }));
                break;
            case ScenarioTypes.T_APP_CLOSE:
            case ScenarioTypes.T_APP_RUN:
                pickApp(pkg -> consumer.accept(rule(type, "package", pkg)));
                break;
            case ScenarioTypes.T_WIFI_SSID:
            case ScenarioTypes.C_WIFI_SSID:
                askText(getString(R.string.scenarios_param_ssid), "", false, value ->
                        consumer.accept(rule(type, "ssid", value.trim())));
                break;
            case ScenarioTypes.T_STEERING:
                chooseSteering((code, label) -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "code", code);
                    put(rule, "label", label);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.C_SCENARIO_RUNNING:
                pickScenario(target -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "id", target.id);
                    put(rule, "title", target.name);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.T_WEEKDAY:
            case ScenarioTypes.C_WEEKDAY:
                chooseWeekdays(days -> consumer.accept(rule(type, "days", days)));
                break;
            case ScenarioTypes.T_VOICE:
                askText(getString(R.string.scenarios_param_phrase), "", false, value -> {
                    if (value.trim().isEmpty()) {
                        Toast.makeText(requireContext(), R.string.scenarios_name_required,
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    consumer.accept(rule(type, "phrase", value.trim()));
                });
                break;
            case ScenarioTypes.C_VARIABLE:
                askName(name -> chooseOp(op -> askText(getString(R.string.scenarios_param_value),
                        "", false, value -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "name", name);
                            put(rule, "op", op);
                            put(rule, "value", value);
                            consumer.accept(rule);
                        })));
                break;
            case ScenarioTypes.C_SPEED:
            case ScenarioTypes.C_SOC:
            case ScenarioTypes.C_RANGE:
            case ScenarioTypes.T_SPEED:
            case ScenarioTypes.T_SOC:
            case ScenarioTypes.T_RANGE:
                chooseOp(op -> askText(getString(R.string.scenarios_param_value), "0", true,
                        value -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "op", op);
                            put(rule, "value", value);
                            consumer.accept(rule);
                        }));
                break;
            case ScenarioTypes.A_SET_VAR:
                askName(name -> askText(getString(R.string.scenarios_param_value), "", false,
                        value -> chooseGlobal(global -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "name", name);
                            put(rule, "value", value);
                            put(rule, "global", global);
                            consumer.accept(rule);
                        })));
                break;
            case ScenarioTypes.A_CHANGE_VAR:
                askName(name -> askText(getString(R.string.scenarios_param_delta), "1", true,
                        value -> chooseGlobal(global -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "name", name);
                            put(rule, "delta", value);
                            put(rule, "global", global);
                            consumer.accept(rule);
                        })));
                break;
            case ScenarioTypes.A_COPY_VAR:
                askName(from -> askName(to -> chooseGlobal(global -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "from", from);
                    put(rule, "to", to);
                    put(rule, "global", global);
                    consumer.accept(rule);
                }), R.string.scenarios_param_to_var), R.string.scenarios_param_from_var);
                break;
            case ScenarioTypes.A_NOTIFY:
                askText(getString(R.string.scenarios_param_text), "", false,
                        value -> consumer.accept(rule(type, "text", value)));
                break;
            case ScenarioTypes.A_RUN_SCENARIO:
                pickScenario(target -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "id", target.id);
                    put(rule, "title", target.name);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.A_STOP:
                consumer.accept(new ScenarioRule(type));
                break;
            case ScenarioTypes.A_SET_VENT:
                chooseVent(value -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "value", value);
                    put(rule, "label", getString(WidgetsCommon.ventLabel(value)));
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.A_SET_DRIVE:
                chooseDrive((value, label) -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "value", value);
                    put(rule, "label", label);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.A_SET_REGEN:
                chooseRegen((value, label) -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "value", value);
                    put(rule, "label", label);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.A_SET_WINDOW:
                chooseWindow(window -> askText(getString(R.string.scenarios_param_position),
                        "0", true, position -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "window", window);
                            put(rule, "position", position);
                            consumer.accept(rule);
                        }));
                break;
            case ScenarioTypes.A_IF:
                consumer.accept(new ScenarioRule(type));
                break;
            case ScenarioTypes.A_REPEAT:
                askText(getString(R.string.scenarios_param_count), "2", true,
                        value -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "count", parse(value, 2));
                            consumer.accept(rule);
                        });
                break;
            case ScenarioTypes.A_WAIT_UNTIL:
                askText(getString(R.string.scenarios_param_timeout), "10000", true,
                        value -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "timeoutMs", parse(value, 10000));
                            consumer.accept(rule);
                        });
                break;
            case ScenarioTypes.A_OPEN_COMPONENT:
                pickApp(pkg -> askText(getString(R.string.scenarios_param_component), "",
                        false, component -> {
                            ScenarioRule rule = new ScenarioRule(type);
                            put(rule, "package", pkg);
                            put(rule, "component", component.trim());
                            consumer.accept(rule);
                        }));
                break;
            case ScenarioTypes.A_CLOSE_APP:
                pickApp(pkg -> consumer.accept(rule(type, "package", pkg)));
                break;
            case ScenarioTypes.A_SPEAK:
                askText(getString(R.string.scenarios_param_text), "", false, value ->
                        consumer.accept(rule(type, "text", value)));
                break;
            case ScenarioTypes.A_OPEN_SETTINGS:
                chooseSettings((screen, label) -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "screen", screen);
                    put(rule, "label", label);
                    consumer.accept(rule);
                });
                break;
            case ScenarioTypes.A_STATUS_ICON:
                chooseStatusIcon((icon, label) -> chooseOnOff(on -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "icon", icon);
                    put(rule, "label", label);
                    put(rule, "on", on);
                    consumer.accept(rule);
                }));
                break;
            case ScenarioTypes.A_SCREENSHOT:
            case ScenarioTypes.A_TASK_MANAGER:
                consumer.accept(new ScenarioRule(type));
                break;
            case ScenarioTypes.A_LOCK_DOORS:
                confirmDanger(R.string.scenarios_warn_locks, () ->
                        chooseOnOff(on -> consumer.accept(ruleBool(type, "on", on))));
                break;
            case ScenarioTypes.A_RVC:
                confirmDanger(R.string.scenarios_warn_rvc, () ->
                        chooseOnOff(on -> consumer.accept(ruleBool(type, "on", on))));
                break;
            case ScenarioTypes.A_SERVICE_MODE:
                confirmDanger(R.string.scenarios_warn_service_mode, () ->
                        chooseOnOff(on -> consumer.accept(ruleBool(type, "on", on))));
                break;
            case ScenarioTypes.A_ENABLE_SCENARIO:
                pickScenario(target -> chooseOnOff(on -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "id", target.id);
                    put(rule, "title", target.name);
                    put(rule, "on", on);
                    consumer.accept(rule);
                }));
                break;
            case ScenarioTypes.A_OVERLAY:
                chooseOverlay((key, label) -> chooseOnOff(on -> {
                    ScenarioRule rule = new ScenarioRule(type);
                    put(rule, "key", key);
                    put(rule, "label", label);
                    put(rule, "on", on);
                    consumer.accept(rule);
                }));
                break;
            case ScenarioTypes.A_CALL_STATUS_ICONS:
                chooseOnOff(on -> consumer.accept(ruleBool(type, "on", on)));
                break;
            default:
                consumer.accept(new ScenarioRule(type));
                break;
        }
    }

    private void appendTopLevel(ScenarioRule rule, Kind kind) {
        if (selected == null || rule == null) return;
        if (kind == Kind.TRIGGER) selected.triggers.add(rule);
        else if (kind == Kind.CONDITION) selected.conditions.add(rule);
        else selected.actions.add(rule);
        persist(false);
        renderEditor();
        if (isLogic(rule.type)) main.post(() -> editLogic(rule));
    }

    private void editLogic(ScenarioRule rule) {
        boolean ifRule = ScenarioTypes.A_IF.equals(rule.type);
        boolean wait = ScenarioTypes.A_WAIT_UNTIL.equals(rule.type);
        List<String> items = new ArrayList<>();
        if (ifRule || wait) items.add(getString(R.string.scenarios_conditions));
        items.add(getString(R.string.scenarios_actions));
        if (ifRule) items.add(getString(R.string.scenarios_else_actions));
        if (wait) items.add(getString(R.string.scenarios_timeout_actions));
        items.add(getString(R.string.scenarios_done));
        new FlymeDialogBuilder(requireContext())
                .setTitle(ScenarioTypes.describe(requireContext(), rule))
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    String picked = items.get(which);
                    if (picked.equals(getString(R.string.scenarios_conditions))) {
                        manageArray(rule, "conditions", Kind.CONDITION);
                    } else if (picked.equals(getString(R.string.scenarios_actions))) {
                        manageArray(rule, "actions", Kind.ACTION);
                    } else if (picked.equals(getString(R.string.scenarios_else_actions))) {
                        manageArray(rule, "else", Kind.ACTION);
                    } else if (picked.equals(getString(R.string.scenarios_timeout_actions))) {
                        manageArray(rule, "timeoutActions", Kind.ACTION);
                    }
                })
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void manageArray(ScenarioRule owner, String key, Kind kind) {
        JSONArray array = owner.params.optJSONArray(key);
        if (array == null) {
            array = new JSONArray();
            put(owner, key, array);
        }
        JSONArray target = array;
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < target.length(); i++) {
            ScenarioRule nested = ScenarioRule.fromJson(target.optJSONObject(i));
            labels.add(nested == null ? "?" : ScenarioTypes.describe(requireContext(), nested));
        }
        new FlymeDialogBuilder(requireContext())
                .setTitle(kind == Kind.CONDITION ? R.string.scenarios_conditions
                        : R.string.scenarios_actions)
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    target.remove(which);
                    persist(false);
                    renderEditor();
                    main.post(() -> manageArray(owner, key, kind));
                })
                .setPositiveButton(R.string.scenarios_add_item, (d, which) ->
                        pickRule(kind, rule -> {
                            try {
                                target.put(rule.toJson());
                            } catch (Throwable ignored) {
                            }
                            persist(false);
                            renderEditor();
                            main.post(() -> manageArray(owner, key, kind));
                        }))
                .setNegativeButton(R.string.scenarios_done, null)
                .show();
    }

    private void chooseGear(Consumer<String> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_gear)
                .setItems(new String[]{getString(R.string.scenarios_gear_p),
                        getString(R.string.scenarios_gear_d)}, (d, which) ->
                        consumer.accept(which == 0 ? "P" : "D"))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseLevel(Consumer<Integer> consumer) {
        String[] levels = {"0", "1", "2", "3"};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_level)
                .setItems(levels, (d, which) -> consumer.accept(which))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseArea(Consumer<Integer> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_area)
                .setItems(new String[]{getString(R.string.scenarios_area_driver),
                        getString(R.string.scenarios_area_passenger)}, (d, which) ->
                        consumer.accept(which == 0 ? 1 : 4))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseHide(Consumer<Boolean> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setItems(new String[]{getString(R.string.scenarios_hide),
                        getString(R.string.scenarios_show)}, (d, which) ->
                        consumer.accept(which == 0))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseOnOff(Consumer<Boolean> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setItems(new String[]{getString(R.string.scenarios_param_on),
                        getString(R.string.scenarios_param_off)}, (d, which) ->
                        consumer.accept(which == 0))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseGlobal(Consumer<Boolean> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_global)
                .setItems(new String[]{
                        getString(R.string.scenarios_scope_local),
                        getString(R.string.scenarios_scope_global)},
                        (d, which) -> consumer.accept(which == 1))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseCallState(Consumer<String> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setItems(new String[]{getString(R.string.scenarios_param_ringing),
                        getString(R.string.scenarios_param_offhook),
                        getString(R.string.scenarios_param_idle)}, (d, which) ->
                        consumer.accept(which == 0 ? "ringing" : which == 1 ? "offhook" : "idle"))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseOp(Consumer<String> consumer) {
        String[] ops = {">", "<", ">=", "<=", "=", "!="};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_op)
                .setItems(ops, (d, which) -> consumer.accept(ops[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseVent(Consumer<Integer> consumer) {
        int[] modes = {1, 2, 3, 4, 6};
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = getString(WidgetsCommon.ventLabel(modes[i]));
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_vent)
                .setItems(labels, (d, which) -> consumer.accept(modes[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseDrive(DriveConsumer consumer) {
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_drive)
                .setItems(new String[]{
                        getString(R.string.drive_eco),
                        getString(R.string.drive_comfort),
                        getString(R.string.drive_sport)}, (d, which) -> {
                    int value = which == 0 ? CarProps.DRIVE_ECO
                            : which == 1 ? CarProps.DRIVE_COMFORT : CarProps.DRIVE_SPORT;
                    consumer.accept(value, which == 0 ? getString(R.string.drive_eco)
                            : which == 1 ? getString(R.string.drive_comfort)
                            : getString(R.string.drive_sport));
                })
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseRegen(DriveConsumer consumer) {
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_regen)
                .setItems(new String[]{
                        getString(R.string.regen_weak),
                        getString(R.string.regen_medium),
                        getString(R.string.regen_strong)}, (d, which) -> {
                    int value = which == 0 ? CarProps.REGEN_WEAK
                            : which == 1 ? CarProps.REGEN_MEDIUM : CarProps.REGEN_STRONG;
                    consumer.accept(value, which == 0 ? getString(R.string.regen_weak)
                            : which == 1 ? getString(R.string.regen_medium)
                            : getString(R.string.regen_strong));
                })
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseWindow(Consumer<String> consumer) {
        String[] codes = {"all", "front", "rear", "fl", "fr", "rl", "rr"};
        String[] labels = {
                getString(R.string.scenarios_param_window_all),
                getString(R.string.scenarios_param_window_front),
                getString(R.string.scenarios_param_window_rear),
                getString(R.string.scenarios_param_window_fl),
                getString(R.string.scenarios_param_window_fr),
                getString(R.string.scenarios_param_window_rl),
                getString(R.string.scenarios_param_window_rr)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_window)
                .setItems(labels, (d, which) -> consumer.accept(codes[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseDoor(Consumer<String> consumer) {
        String[] codes = {"driver", "passenger", "rearLeft", "rearRight", "any"};
        String[] labels = {
                getString(R.string.scenarios_param_door_driver),
                getString(R.string.scenarios_param_door_passenger),
                getString(R.string.scenarios_param_door_rear_left),
                getString(R.string.scenarios_param_door_rear_right),
                getString(R.string.scenarios_param_door_any)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_door)
                .setItems(labels, (d, which) -> consumer.accept(codes[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseOpen(Consumer<Boolean> consumer) {
        new FlymeDialogBuilder(requireContext())
                .setItems(new String[]{getString(R.string.scenarios_param_open),
                        getString(R.string.scenarios_param_closed)}, (d, which) ->
                        consumer.accept(which == 0))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseSteering(SteeringConsumer consumer) {
        String[] codes = {"1", "2", "3", "4"};
        String[] labels = {
                getString(R.string.scenarios_steering_1),
                getString(R.string.scenarios_steering_2),
                getString(R.string.scenarios_steering_3),
                getString(R.string.scenarios_steering_4)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_steering_button)
                .setItems(labels, (d, which) -> consumer.accept(codes[which], labels[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseSettings(SettingsConsumer consumer) {
        String[] codes = {"wifi", "bluetooth", "display", "sound", "apps",
                "overlay", "battery", "location"};
        String[] labels = {
                getString(R.string.scenarios_settings_wifi),
                getString(R.string.scenarios_settings_bluetooth),
                getString(R.string.scenarios_settings_display),
                getString(R.string.scenarios_settings_sound),
                getString(R.string.scenarios_settings_apps),
                getString(R.string.scenarios_settings_overlay),
                getString(R.string.scenarios_settings_battery),
                getString(R.string.scenarios_settings_location)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_screen)
                .setItems(labels, (d, which) -> consumer.accept(codes[which], labels[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseStatusIcon(StatusIconConsumer consumer) {
        String[] codes = {"temp", "battery", "total", "trip", "wifi",
                "brightness", "overlay"};
        String[] labels = {
                getString(R.string.status_temp_icon),
                getString(R.string.battery_icon),
                getString(R.string.status_total_icon),
                getString(R.string.status_trip_icon),
                getString(R.string.wifi_icon),
                getString(R.string.status_brightness_icon),
                getString(R.string.status_overlay_toggle_setting)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_status_icon)
                .setItems(labels, (d, which) -> consumer.accept(codes[which], labels[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void confirmDanger(int messageRes, Runnable action) {
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_warning_title)
                .setMessage(messageRes)
                .setPositiveButton(R.string.yes, (d, which) -> action.run())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void chooseConditionMode() {
        if (selected == null) return;
        boolean or = "OR".equalsIgnoreCase(selected.conditionMode);
        String[] items = {
                getString(R.string.scenarios_condition_mode_and),
                getString(R.string.scenarios_condition_mode_or)};
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_condition_mode_title)
                .setSingleChoiceItems(items, or ? 1 : 0, (d, which) -> {
                    selected.conditionMode = which == 1 ? "OR" : "AND";
                    persist(false);
                    renderEditor();
                    d.dismiss();
                })
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseWeekdays(Consumer<String> consumer) {
        String[] labels = {
                getString(R.string.scenarios_weekday_1),
                getString(R.string.scenarios_weekday_2),
                getString(R.string.scenarios_weekday_3),
                getString(R.string.scenarios_weekday_4),
                getString(R.string.scenarios_weekday_5),
                getString(R.string.scenarios_weekday_6),
                getString(R.string.scenarios_weekday_7)};
        boolean[] checked = new boolean[labels.length];
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_days)
                .setMultiChoiceItems(labels, checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.scenarios_save, (d, which) -> {
                    StringBuilder out = new StringBuilder();
                    for (int i = 0; i < checked.length; i++) {
                        if (!checked[i]) continue;
                        if (out.length() > 0) out.append(',');
                        out.append(i + 1);
                    }
                    consumer.accept(out.toString());
                })
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void chooseOverlay(OverlayConsumer consumer) {
        List<String> keys = WidgetCatalog.keys();
        String[] labels = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            WidgetCatalog.Entry entry = WidgetCatalog.get(keys.get(i));
            labels[i] = entry == null ? keys.get(i) : getString(entry.labelRes);
        }
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_param_overlay)
                .setItems(labels, (d, which) ->
                        consumer.accept(keys.get(which), labels[which]))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void askName(Consumer<String> consumer) {
        askName(consumer, R.string.scenarios_param_name);
    }

    private void askName(Consumer<String> consumer, int title) {
        askText(getString(title), "", false, value -> {
            if (value.trim().isEmpty()) {
                Toast.makeText(requireContext(), R.string.scenarios_name_required,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            consumer.accept(value.trim());
        });
    }

    private void askText(String title, String initial, boolean number, Consumer<String> consumer) {
        EditText input = new EditText(requireContext());
        input.setInputType(number ? InputType.TYPE_CLASS_NUMBER
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setText(initial);
        input.setTextColor(requireContext().getColor(R.color.flyme_label_level1));
        input.setHintTextColor(requireContext().getColor(R.color.flyme_label_level2));
        input.setBackgroundResource(R.drawable.flyme_button_background);
        input.setPadding(dp(16), dp(10), dp(16), dp(10));
        input.setSelectAllOnFocus(true);
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new FlymeDialogBuilder(requireContext())
                .setTitle(title)
                .setView(box)
                .setPositiveButton(R.string.scenarios_save, (d, which) ->
                        consumer.accept(input.getText().toString()))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void askTime(TimeConsumer consumer) {
        EditText from = new EditText(requireContext());
        from.setHint("00:00");
        from.setText("00:00");
        from.setTextColor(requireContext().getColor(R.color.flyme_label_level1));
        from.setHintTextColor(requireContext().getColor(R.color.flyme_label_level2));
        from.setBackgroundResource(R.drawable.flyme_button_background);
        from.setPadding(dp(16), dp(10), dp(16), dp(10));
        EditText to = new EditText(requireContext());
        to.setHint("23:59");
        to.setText("23:59");
        to.setTextColor(requireContext().getColor(R.color.flyme_label_level1));
        to.setHintTextColor(requireContext().getColor(R.color.flyme_label_level2));
        to.setBackgroundResource(R.drawable.flyme_button_background);
        to.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(from);
        box.addView(to);
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_trigger_time)
                .setView(box)
                .setPositiveButton(R.string.scenarios_save, (d, which) ->
                        consumer.accept(from.getText().toString(), to.getText().toString()))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private void pickApp(Consumer<String> consumer) {
        Context app = requireContext().getApplicationContext();
        io.execute(() -> {
            List<InstalledApp> apps = AppsRepository.loadLaunchable(app);
            main.post(() -> {
                if (!isAdded()) return;
                if (apps.isEmpty()) {
                    Toast.makeText(requireContext(), R.string.scenarios_app_not_selected,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] labels = new String[apps.size()];
                for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).label;
                new FlymeDialogBuilder(requireContext())
                        .setTitle(R.string.scenarios_param_app)
                        .setItems(labels, (d, which) -> consumer.accept(apps.get(which).packageName))
                        .setNegativeButton(R.string.confirm_cancel, null)
                        .show();
            });
        });
    }

    private void pickScenario(Consumer<Scenario> consumer) {
        List<Scenario> options = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            if (scenario != selected) options.add(scenario);
        }
        if (options.isEmpty()) {
            Toast.makeText(requireContext(), R.string.scenarios_no_scenarios_for_run,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[options.size()];
        for (int i = 0; i < options.size(); i++) labels[i] = options.get(i).name;
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.scenarios_action_run_scenario)
                .setItems(labels, (d, which) -> consumer.accept(options.get(which)))
                .setNegativeButton(R.string.confirm_cancel, null)
                .show();
    }

    private static int parse(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static ScenarioRule rule(String type, String key, String value) {
        ScenarioRule rule = new ScenarioRule(type);
        put(rule, key, value);
        return rule;
    }

    private static ScenarioRule ruleInt(String type, String key, int value) {
        ScenarioRule rule = new ScenarioRule(type);
        put(rule, key, value);
        return rule;
    }

    private static ScenarioRule ruleBool(String type, String key, boolean value) {
        ScenarioRule rule = new ScenarioRule(type);
        put(rule, key, value);
        return rule;
    }

    private static void put(ScenarioRule rule, String key, Object value) {
        try {
            rule.params.put(key, value);
        } catch (Throwable ignored) {
        }
    }

    private void persist(boolean toast) {
        if (selected != null && name != null
                && selected.id != null && selected.id.equals(editorScenarioId)) {
            String text = name.getText().toString().trim();
            selected.name = text.isEmpty() ? getString(R.string.scenarios_title) : text;
            selected.enabled = enabled.isChecked();
        }
        ScenarioStore.save(requireContext(), scenarios);
        refreshList();
        if (toast) Toast.makeText(requireContext(), R.string.scenarios_saved,
                Toast.LENGTH_SHORT).show();
    }

    private void testSelected() {
        if (selected == null) return;
        Context c = requireContext();
        if (ServiceModeManager.isActive(c)) {
            FlymeDialog.showMessage(c, getString(R.string.scenarios_title),
                    getString(R.string.scenarios_paused_service_mode),
                    getString(R.string.scenarios_done), null);
            return;
        }
        persist(false);
        ScenarioService.runManual(c, selected.id, true);
        Toast.makeText(c, R.string.scenarios_test_started, Toast.LENGTH_SHORT).show();
        main.postDelayed(this::updateStatus, 700L);
    }

    private void duplicateSelected() {
        if (selected == null) return;
        persist(false);
        Scenario copy = selected.duplicate();
        scenarios.add(copy);
        selected = copy;
        persist(false);
        refreshList();
        renderEditor();
    }

    private void deleteSelected() {
        if (selected == null) return;
        Scenario target = selected;
        FlymeDialog.showConfirm(requireContext(),
                getString(R.string.scenarios_delete),
                getString(R.string.scenarios_delete_confirm),
                getString(R.string.yes),
                getString(R.string.cancel),
                () -> {
                    scenarios.remove(target);
                    selected = scenarios.isEmpty() ? null : scenarios.get(0);
                    persist(false);
                    refreshList();
                    renderEditor();
                });
    }

    private void exportScenarios() {
        persist(false);
        ApkPickerDialog.showJsonSave(requireContext(), this::writeExport);
    }

    private void importScenarios() {
        ApkPickerDialog.showJsonOpen(requireContext(), this::readImport);
    }

    private void writeExport(File file) {
        if (!isAdded()) return;
        Context c = requireContext();
        try {
            String json = ScenarioStore.exportJson(c, scenarios);
            if (json == null || "{}".equals(json)) {
                Toast.makeText(c, R.string.scenarios_export_failed,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            Toast.makeText(c, getString(R.string.scenarios_exported,
                    file.getAbsolutePath()), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(c, R.string.scenarios_export_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void readImport(File file) {
        if (!isAdded()) return;
        Context c = requireContext();
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) buffer.write(chunk, 0, read);
            List<Scenario> imported = ScenarioStore.importJson(c,
                    buffer.toString(StandardCharsets.UTF_8.name()));
            if (imported.isEmpty()) {
                Toast.makeText(c, R.string.scenarios_import_failed,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            scenarios.clear();
            scenarios.addAll(imported);
            selected = scenarios.get(0);
            persist(false);
            refreshList();
            renderEditor();
            Toast.makeText(c, getString(R.string.scenarios_imported, imported.size()),
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(c, R.string.scenarios_import_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onDestroyView() {
        io.shutdownNow();
        super.onDestroyView();
    }

    private interface TimeConsumer {
        void accept(String from, String to);
    }

    private interface DriveConsumer {
        void accept(int value, String label);
    }

    private interface SteeringConsumer {
        void accept(String code, String label);
    }

    private interface SettingsConsumer {
        void accept(String code, String label);
    }

    private interface StatusIconConsumer {
        void accept(String icon, String label);
    }

    private interface OverlayConsumer {
        void accept(String key, String label);
    }
}
