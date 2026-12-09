package com.ex2tools.iv.apps;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymeDialog;
import com.ex2tools.iv.ui.FlymePress;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Small built-in file picker for head units without a system file manager.
 * It browses readable storage roots with java.io.File and shows directories
 * plus installable files (.apk, .xapk, .apks, .apkm). The search action scans
 * the whole readable storage tree and lists every installable file it finds.
 */
public final class ApkPickerDialog {

    public interface Listener {
        void onPick(File apk);
    }

    private static final String APK_EXT = ".apk";
    private static final String WAV_EXT = ".wav";

    private final Context context;
    private final Listener listener;
    private final Dialog dialog;
    private final TextView pathView;
    private final TextView emptyView;
    private final TextView internalView;
    private final TextView usbView;
    private final TextView upView;
    private final TextView searchView;
    private final File storageRoot;
    private final File internalDir;
    private final File usbDir;
    private final FileAdapter adapter;
    private final Set<String> extensions;
    private final int fileIconRes;
    private final int fileMetaRes;
    private final int emptyRes;
    private final boolean saveMode;
    private final EditText nameView;
    private final String defaultName;
    private final Handler main = new Handler(Looper.getMainLooper());
    private File current;
    private boolean searchMode;
    private volatile boolean searching;

    private ApkPickerDialog(Context context, Listener listener, Set<String> extensions,
                            int titleRes, int emptyRes, int fileIconRes, int fileMetaRes,
                            boolean saveMode, String defaultName) {
        this.context = context;
        this.listener = listener;
        this.extensions = extensions;
        this.fileIconRes = fileIconRes;
        this.fileMetaRes = fileMetaRes;
        this.emptyRes = emptyRes;
        this.saveMode = saveMode;
        this.defaultName = defaultName;
        this.storageRoot = new File("/storage");
        this.internalDir = Environment.getExternalStorageDirectory();
        this.usbDir = findUsbDir(context);
        this.current = saveMode
                ? (internalDir != null && internalDir.isDirectory()
                ? internalDir : storageRoot)
                : (readableDir(storageRoot) ? storageRoot : internalDir);

        dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_apk_picker);
        dialog.setCanceledOnTouchOutside(false);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.62f);
            int height = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.82f);
            window.setLayout(width, height);
        }

        TextView titleView = dialog.findViewById(R.id.pickerTitle);
        titleView.setText(titleRes);
        pathView = dialog.findViewById(R.id.pickerPath);
        emptyView = dialog.findViewById(R.id.pickerEmpty);
        emptyView.setText(emptyRes);
        internalView = dialog.findViewById(R.id.pickerInternal);
        usbView = dialog.findViewById(R.id.pickerUsb);
        upView = dialog.findViewById(R.id.pickerUp);
        searchView = dialog.findViewById(R.id.pickerSearch);
        nameView = dialog.findViewById(R.id.pickerFileName);
        TextView cancelView = dialog.findViewById(R.id.pickerCancel);
        ListView listView = dialog.findViewById(R.id.pickerList);

        if (saveMode) {
            nameView.setVisibility(View.VISIBLE);
            nameView.setText(defaultName == null
                    ? context.getString(R.string.scenarios_file_name) : defaultName);
            searchView.setText(R.string.apps_picker_save);
        } else {
            nameView.setVisibility(View.GONE);
        }

        adapter = new FileAdapter();
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            File item = adapter.getItem(position);
            if (item.isDirectory()) {
                open(item);
            } else {
                pick(item);
            }
        });

        FlymePress.bind(internalView);
        FlymePress.bind(usbView);
        FlymePress.bind(upView);
        FlymePress.bind(searchView);
        FlymePress.bind(cancelView);

        internalView.setOnClickListener(v -> open(internalDir));
        upView.setOnClickListener(v -> {
            if (searchMode) {
                open(internalDir);
                return;
            }
            File parent = current == null ? null : current.getParentFile();
            if (parent != null) open(parent);
        });
        searchView.setOnClickListener(v -> {
            if (saveMode) {
                save();
            } else {
                search();
            }
        });
        cancelView.setOnClickListener(v -> dialog.dismiss());

        if (usbDir == null) {
            usbView.setVisibility(View.GONE);
        } else {
            usbView.setOnClickListener(v -> open(usbDir));
        }

        open(current);
    }

    public static void show(Context context, Listener listener) {
        showInstallable(context, listener);
    }

    public static void showInstallable(Context context, Listener listener) {
        Set<String> extensions = new HashSet<>();
        extensions.add(".apk");
        extensions.add(".xapk");
        extensions.add(".apks");
        extensions.add(".apkm");
        new ApkPickerDialog(context, listener, extensions,
                R.string.apps_picker_title,
                R.string.apps_picker_empty,
                R.drawable.ic_apps,
                R.string.apps_picker_apk_meta, false, null).show();
    }

    public static void showWav(Context context, Listener listener) {
        Set<String> extensions = new HashSet<>();
        extensions.add(WAV_EXT);
        new ApkPickerDialog(context, listener, extensions,
                R.string.sounds_picker_title,
                R.string.sounds_picker_empty,
                R.drawable.ic_widget_volume,
                R.string.sounds_picker_wav_meta, false, null).show();
    }

    /** Import a scenario JSON file from internal storage or USB. */
    public static void showJsonOpen(Context context, Listener listener) {
        Set<String> extensions = new HashSet<>();
        extensions.add(".json");
        new ApkPickerDialog(context, listener, extensions,
                R.string.scenarios_import_title,
                R.string.scenarios_import_empty,
                R.drawable.ic_scenarios,
                R.string.scenarios_import_meta, false, null).show();
    }

    /** Save a scenario JSON file into a chosen writable folder. */
    public static void showJsonSave(Context context, Listener listener) {
        new ApkPickerDialog(context, listener, Collections.emptySet(),
                R.string.scenarios_export_title,
                R.string.scenarios_export_empty,
                R.drawable.ic_scenarios,
                0, true,
                context.getString(R.string.scenarios_file_name)).show();
    }

    private void show() {
        dialog.show();
    }

    private void open(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        if (!dir.canRead()) {
            Toast.makeText(context, R.string.apps_picker_no_access, Toast.LENGTH_SHORT).show();
            return;
        }

        File[] files;
        try {
            files = dir.listFiles();
        } catch (Throwable t) {
            Toast.makeText(context, R.string.apps_picker_no_access, Toast.LENGTH_SHORT).show();
            return;
        }

        current = dir;
        searchMode = false;
        pathView.setText(dir.getAbsolutePath());
        emptyView.setText(emptyRes);

        List<File> items = new ArrayList<>();
        if (files != null) {
            for (File file : files) {
                if (file == null) continue;
                if (file.isDirectory()) {
                    if (!"self".equals(file.getName())) items.add(file);
                } else if (!saveMode && file.isFile() && isAccepted(file)) {
                    items.add(file);
                }
            }
        }
        items.sort((a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
        adapter.setItems(items);

        boolean canUp = current.getParentFile() != null && !current.equals(storageRoot);
        FlymePress.setEnabled(upView, canUp);
    }

    private void save() {
        if (current == null || !current.isDirectory()) return;
        String name = nameView.getText().toString().trim();
        if (name.isEmpty()) {
            name = defaultName == null
                    ? context.getString(R.string.scenarios_file_name) : defaultName;
        }
        name = name.replace('/', '_').replace('\\', '_');
        if (!name.toLowerCase(Locale.ROOT).endsWith(".json")) name += ".json";
        if (!current.canWrite()) {
            Toast.makeText(context, R.string.apps_picker_no_access, Toast.LENGTH_SHORT).show();
            return;
        }
        File target = new File(current, name);
        if (target.exists()) {
            FlymeDialog.showConfirm(context,
                    context.getString(R.string.scenarios_export_overwrite_title),
                    context.getString(R.string.scenarios_export_overwrite_message,
                            target.getName()),
                    context.getString(R.string.scenarios_export_overwrite),
                    context.getString(R.string.cancel),
                    () -> finishSave(target));
            return;
        }
        finishSave(target);
    }

    private void finishSave(File target) {
        dialog.dismiss();
        if (listener != null) listener.onPick(target);
    }

    private void pick(File file) {
        dialog.dismiss();
        if (listener != null) listener.onPick(file);
    }

    private boolean isAccepted(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        for (String extension : extensions) {
            if (name.endsWith(extension)) return true;
        }
        return false;
    }

    private void search() {
        if (searching) return;
        searching = true;
        searchMode = true;
        FlymePress.setEnabled(searchView, false);
        pathView.setText(R.string.apps_picker_searching);
        emptyView.setText(R.string.apps_picker_searching);
        adapter.setItems(Collections.emptyList());

        new Thread(() -> {
            List<File> found = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            long deadline = System.currentTimeMillis() + 15_000L;
            collect(internalDir, 0, found, seen, deadline);
            collect(usbDir, 0, found, seen, deadline);
            collect(storageRoot, 0, found, seen, deadline);
            Collections.sort(found, (a, b) ->
                    a.getAbsolutePath().compareToIgnoreCase(b.getAbsolutePath()));

            main.post(() -> {
                searching = false;
                FlymePress.setEnabled(searchView, true);
                if (!dialog.isShowing()) return;
                current = internalDir;
                pathView.setText(context.getString(R.string.apps_picker_search_result, found.size()));
                emptyView.setText(emptyRes);
                adapter.setItems(found);
                FlymePress.setEnabled(upView, true);
            });
        }, "apk-search").start();
    }

    private void collect(File dir, int depth, List<File> out, Set<String> seen,
                         long deadline) {
        if (dir == null || depth > 10 || out.size() >= 1000
                || System.currentTimeMillis() > deadline) return;
        String path;
        try {
            path = dir.getCanonicalPath();
        } catch (Throwable t) {
            path = dir.getAbsolutePath();
        }
        if (!seen.add(path)) return;
        if (path.contains("/Android/data") || path.contains("/Android/obb")) return;

        File[] files;
        try {
            files = dir.listFiles();
        } catch (Throwable t) {
            return;
        }
        if (files == null) return;
        for (File file : files) {
            if (file == null) continue;
            if (file.isDirectory()) {
                if (!file.getName().startsWith(".") && !"self".equals(file.getName())) {
                    collect(file, depth + 1, out, seen, deadline);
                }
            } else if (file.isFile() && isAccepted(file)) {
                out.add(file);
                if (out.size() >= 1000) return;
            }
        }
    }

    private static boolean readableDir(File dir) {
        return dir != null && dir.isDirectory() && dir.canRead();
    }

    private static File findUsbDir(Context context) {
        try {
            File[] dirs = context.getExternalFilesDirs(null);
            if (dirs == null) return null;
            for (File dir : dirs) {
                File root = volumeRoot(dir);
                if (root != null && root.isDirectory()
                        && Environment.isExternalStorageRemovable(root)) {
                    return root;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static File volumeRoot(File appDir) {
        if (appDir == null) return null;
        File p = appDir;
        while (p != null && !"Android".equals(p.getName())) {
            p = p.getParentFile();
        }
        return p == null ? null : p.getParentFile();
    }

    private final class FileAdapter extends BaseAdapter {

        private final List<File> items = new ArrayList<>();

        void setItems(List<File> files) {
            items.clear();
            if (files != null) items.addAll(files);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public File getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(context).inflate(R.layout.item_apk_picker, parent, false);
            }

            File file = getItem(position);
            boolean dir = file.isDirectory();

            ImageView icon = view.findViewById(R.id.pickerIcon);
            TextView name = view.findViewById(R.id.pickerName);
            TextView meta = view.findViewById(R.id.pickerMeta);
            ImageView arrow = view.findViewById(R.id.pickerArrow);

            icon.setImageResource(dir ? R.drawable.ic_folder : fileIconRes);
            name.setText(file.getName());
            meta.setText(dir
                    ? context.getString(R.string.apps_picker_folder)
                    : fileMetaRes == 0 ? ""
                    : context.getString(fileMetaRes,
                    AppsRepository.formatSize(file.length())));
            arrow.setVisibility(dir ? View.VISIBLE : View.INVISIBLE);
            return view;
        }
    }
}
