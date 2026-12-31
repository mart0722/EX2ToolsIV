package com.ex2tools.iv.plugin;

import com.android.apksig.ApkSigner;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.builder.BuilderInstruction;
import com.android.tools.smali.dexlib2.builder.Label;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10t;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11n;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MethodImplementation;
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference;
import com.android.tools.smali.dexlib2.util.MethodUtil;
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Runtime-патчер штатного SystemUI-плагина (dexlib2):
 *  - дата в часах (StatusTimeIconLayout.setWidgets/getTextViewWidth);
 *  - порядок иконок (StatusIconInfo.getRank, StatusContentLayout.addIcon);
 *  - док 4..12 + прозрачность (ShortcutAdapter, HorizontalDragLayout, ShortcutContainerView);
 *  - игнор VirtualDisplay для встроенного навигатора (TopTaskTracker).
 * Inject-классы (com.ex2tools.date.*, com.ex2tools.plugin.*) извлекаются из
 * собственного APK. Результат подписывается platform-ключом (ApkSigner v1+v2).
 */
public final class SystemUiPluginPatcher {

    public static final String PKG = "com.flyme.auto.systemuiplugin";
    public static final String MARKER = "assets/ex2-sysui-plugin.txt";
    public static final int PATCH_REV = 4;

    private static final String DATE = "Lcom/ex2tools/date/Ex2Date;";
    private static final String ORDER = "Lcom/ex2tools/date/Ex2Order;";
    private static final String DOCK = "Lcom/ex2tools/plugin/Ex2DockBar;";
    private static final String FIT = "Lcom/ex2tools/plugin/Ex2BarFit;";

    private static final ImmutableMethodReference ATTACH_REF =
            new ImmutableMethodReference(DATE, "attach", Collections.singletonList("Ljava/lang/Object;"), "V");
    private static final ImmutableMethodReference WIDTH_REF =
            new ImmutableMethodReference(DATE, "width", Arrays.asList("Ljava/lang/Object;", "I"), "I");
    private static final ImmutableMethodReference RANK_REF =
            new ImmutableMethodReference(ORDER, "rank", Arrays.asList("Ljava/lang/Object;", "I"), "I");
    private static final ImmutableMethodReference REGISTER_REF =
            new ImmutableMethodReference(ORDER, "registerLayout", Collections.singletonList("Ljava/lang/Object;"), "V");
    private static final ImmutableMethodReference MAX_SLOTS_REF =
            new ImmutableMethodReference(DOCK, "maxSlots", Collections.emptyList(), "I");
    private static final ImmutableMethodReference MAX_ITEMS_REF =
            new ImmutableMethodReference(DOCK, "maxItems", Collections.emptyList(), "I");
    private static final ImmutableMethodReference REST_SPAN_REF =
            new ImmutableMethodReference(DOCK, "restSpan", Collections.singletonList("I"), "I");
    private static final ImmutableMethodReference ATTACH_CONTAINER_REF =
            new ImmutableMethodReference(DOCK, "attachContainer",
                    Collections.singletonList("Landroid/view/ViewGroup;"), "V");
    private static final ImmutableMethodReference ON_DRAG_REF =
            new ImmutableMethodReference(DOCK, "onDrag", Collections.singletonList("Ljava/lang/Object;"), "V");

    private static final String T_TIME = "Lcom/flyme/auto/systemuiplugin/status/defaulticon/StatusTimeIconLayout;";
    private static final String T_INFO = "Lcom/flyme/auto/systemuiplugin/status/StatusIconInfo;";
    private static final String T_CONTENT = "Lcom/flyme/auto/systemuiplugin/status/StatusContentLayout;";
    private static final String T_ADAPTER = "Lcom/flyme/auto/systemuiplugin/systembar/ShortcutAdapter;";
    private static final String T_DRAG = "Lcom/flyme/auto/systemuiplugin/systembar/HorizontalDragLayout;";
    private static final String T_CONTAINER = "Lcom/flyme/auto/systemuiplugin/systembar/ShortcutContainerView;";
    private static final String T_TEMP_VIEW = "Lcom/flyme/auto/hvacapi/widget/TemperatureView;";
    private static final String T_TEMP_DOCK = "Lcom/flyme/auto/hvacapi/widget/DockOSDTemperatureView;";
    private static final String T_TRACKER = "Lcom/flyme/auto/systemuiplugin/systembar/TopTaskTracker;";
    private static final String T_TRACKER1 = "Lcom/flyme/auto/systemuiplugin/systembar/TopTaskTracker$1;";
    private static final String T_DM = "Landroid/hardware/display/DisplayManager;";
    private static final String T_DISPLAY = "Landroid/view/Display;";
    private static final String T_SPARSE = "Landroid/util/SparseArray;";
    private static final String T_BUNDLE = "Landroid/os/Bundle;";
    private static final ImmutableMethodReference GET_DISPLAY_REF =
            new ImmutableMethodReference(T_DM, "getDisplay", Collections.singletonList("I"), T_DISPLAY);
    private static final ImmutableMethodReference SPARSE_PUT_REF =
            new ImmutableMethodReference(T_SPARSE, "put", Arrays.asList("I", "Ljava/lang/Object;"), "V");
    private static final ImmutableMethodReference SPARSE_REMOVE_REF =
            new ImmutableMethodReference(T_SPARSE, "remove", Collections.singletonList("I"), "V");
    private static final ImmutableFieldReference DISPLAYS_FIELD =
            new ImmutableFieldReference(T_TRACKER, "mDisplays", T_SPARSE);
    private static final ImmutableFieldReference TRACKER1_THIS =
            new ImmutableFieldReference(T_TRACKER1, "this$0", T_TRACKER);
    private static final ImmutableMethodReference ACCESS_DM =
            new ImmutableMethodReference(T_TRACKER, "access$000",
                    Collections.singletonList(T_TRACKER), T_DM);
    private static final ImmutableMethodReference ACCESS_DISPLAYS =
            new ImmutableMethodReference(T_TRACKER, "access$100",
                    Collections.singletonList(T_TRACKER), T_SPARSE);
    private static final ImmutableMethodReference ACCESS_REFRESH =
            new ImmutableMethodReference(T_TRACKER, "access$200",
                    Arrays.asList(T_TRACKER, "I", T_BUNDLE), "V");
    private static final ImmutableMethodReference BUNDLE_INIT =
            new ImmutableMethodReference(T_BUNDLE, "<init>", Collections.emptyList(), "V");
    private static final ImmutableTypeReference BUNDLE_TYPE = new ImmutableTypeReference(T_BUNDLE);
    private static final String TEMP_BAR = "Lcom/ex2tools/plugin/Ex2TempBar;";
    private static final ImmutableMethodReference TEMP_DRAW = new ImmutableMethodReference(
            TEMP_BAR, "draw", Arrays.asList("Landroid/view/View;", "Landroid/graphics/Canvas;"), "Z");
    private static final ImmutableMethodReference TEMP_SET = new ImmutableMethodReference(
            TEMP_BAR, "setTemp", Arrays.asList("Landroid/view/View;", "I"), "V");

    private static final String[] FORBIDDEN_PREFIXES = {
            "Lcom/ex2tools/date/", "Lcom/ex2tools/plugin/", "Lvn/tht/ex2classic/hvacbar/",
            "Lstarui/", "Lcom/flyme/auto/hvacapi/widget/TafiAir"
    };

    private SystemUiPluginPatcher() {
    }

    private static final class Seen {
        boolean time;
        boolean info;
        boolean content;
        boolean adapter;
        boolean drag;
        boolean container;
        boolean temp;
        boolean tracker;
        boolean tracker1;
    }

    public static void patch(File factoryApk, byte[] injectDex, String versionName,
                             int newVersionCode, PrivateKey privateKey,
                             List<X509Certificate> certs, File tmpDir, File outApk)
            throws Exception {
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) {
            throw new IOException("cannot create temp dir");
        }
        File unsigned = new File(tmpDir, "plugin-unsigned.apk");
        Seen seen = new Seen();
        List<ClassDef> patched = new ArrayList<>();
        try (ZipFile zip = new ZipFile(factoryApk)) {
            if (zip.getEntry(MARKER) != null) throw new IOException("already patched (marker)");
            for (String dexName : dexNames(zip)) {
                DexBackedDexFile dex = readDex(zip, dexName);
                for (ClassDef cls : dex.getClasses()) {
                    String type = cls.getType();
                    for (String prefix : FORBIDDEN_PREFIXES) {
                        if (type.startsWith(prefix)) {
                            throw new IOException("factory plugin is already patched/foreign: " + type);
                        }
                    }
                    ClassDef result = patchClass(cls, type, seen);
                    if (result != null) patched.add(result);
                }
            }
            if (!seen.time || !seen.info || !seen.content || !seen.adapter
                    || !seen.drag || !seen.container || !seen.tracker || !seen.tracker1) {
                throw new IOException("unsupported systemui plugin (status=" + seen.time
                        + "/" + seen.info + "/" + seen.content + " dock=" + seen.adapter
                        + "/" + seen.drag + "/" + seen.container + " tracker="
                        + seen.tracker + "/" + seen.tracker1 + ")");
            }
            writeOverlay(zip, patched, injectDex, MARKER,
                    buildMarker(versionName), newVersionCode, unsigned);
        }
        try {
            sign(unsigned, outApk, privateKey, certs);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            unsigned.delete();
        }
        if (!outApk.isFile() || outApk.length() <= 0) throw new IOException("signed apk missing");
    }

    private static String buildMarker(String versionName) {
        return "patch=1\nrev=" + PATCH_REV + "\nbase=" + (versionName == null ? "" : versionName)
                + "\nfeatures=date,order,dock,alpha,vdsafe\n";
    }

    public static String markerRevision(File apk) {
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry e = zip.getEntry(MARKER);
            if (e == null) return null;
            String text = new String(readAll(zip.getInputStream(e)), "UTF-8");
            for (String line : text.split("\\r?\\n")) {
                if (line.startsWith("rev=")) return line.substring(4).trim();
            }
            return "";
        } catch (Throwable t) {
            return null;
        }
    }

    public static byte[] extractInjectDex(File ownApk) throws IOException {
        DexPool pool = new DexPool(Opcodes.forApi(28));
        int count = 0;
        try (ZipFile zip = new ZipFile(ownApk)) {
            for (String dexName : dexNames(zip)) {
                for (ClassDef cls : readDex(zip, dexName).getClasses()) {
                    String type = cls.getType();
                    if (type.startsWith("Lcom/ex2tools/date/") || type.startsWith("Lcom/ex2tools/plugin/")) {
                        pool.internClass(cls);
                        count++;
                    }
                }
            }
        }
        if (count == 0) throw new IOException("inject classes missing in app APK");
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        return store.getData();
    }

    private static ClassDef patchClass(ClassDef cls, String type, Seen seen) throws IOException {
        if (T_TIME.equals(type)) {
            seen.time = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getName().equals("setWidgets") && m.getParameterTypes().isEmpty()
                            && "V".equals(m.getReturnType())) {
                        return patchSetWidgets(m);
                    }
                    if (m.getName().equals("getTextViewWidth") && m.getParameterTypes().size() == 1
                            && "I".equals(m.getReturnType())) {
                        return patchGetTextViewWidth(m);
                    }
                    return m;
                }
            });
        }
        if (T_INFO.equals(type)) {
            seen.info = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getName().equals("getRank") && m.getParameterTypes().isEmpty()
                            && "I".equals(m.getReturnType())) {
                        return patchGetRank(m);
                    }
                    return m;
                }
            });
        }
        if (T_CONTENT.equals(type)) {
            seen.content = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getName().equals("addIcon") && m.getParameterTypes().size() == 1
                            && "V".equals(m.getReturnType())) {
                        return patchAddIcon(m);
                    }
                    return m;
                }
            });
        }
        if (T_ADAPTER.equals(type)) {
            seen.adapter = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getName().equals("addItem") && m.getParameterTypes().size() == 1
                            && "Z".equals(m.getReturnType())) {
                        return patchReplaceConst4(m, MAX_SLOTS_REF, true);
                    }
                    return m;
                }
            });
        }
        if (T_DRAG.equals(type)) {
            seen.drag = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getName().equals("computeDropPosition")
                            && m.getParameterTypes().size() == 2 && "I".equals(m.getReturnType())) {
                        return patchReplaceConst4(m, MAX_ITEMS_REF, true);
                    }
                    if (m.getName().equals("addView") && m.getParameterTypes().size() == 3
                            && "V".equals(m.getReturnType())) {
                        return patchReplaceConst4(m, MAX_ITEMS_REF, true);
                    }
                    if (m.getName().equals("computeRestSpan") && m.getParameterTypes().isEmpty()
                            && "I".equals(m.getReturnType())) {
                        return patchComputeRestSpan(m);
                    }
                    if (m.getName().equals("onDrag") && m.getParameterTypes().size() == 1
                            && "V".equals(m.getReturnType())) {
                        return patchOnDrag(m);
                    }
                    return m;
                }
            });
        }
        if (T_CONTAINER.equals(type)) {
            seen.container = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getName().equals("onFinishInflate") && m.getParameterTypes().isEmpty()
                            && "V".equals(m.getReturnType())) {
                        return patchOnFinishInflate(m);
                    }
                    return m;
                }
            });
        }
        if (T_TEMP_VIEW.equals(type) || T_TEMP_DOCK.equals(type)) {
            // Цифровая температура в нижней панели: вместо ползунка рисуем «22°».
            seen.temp = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getImplementation() == null) return m;
                    if (m.getName().equals("onDraw") && m.getParameterTypes().size() == 1
                            && "V".equals(m.getReturnType())) {
                        return patchTempOnDraw(m);
                    }
                    if (m.getName().equals("setTemperatureToItem")
                            && m.getParameterTypes().size() == 1
                            && "V".equals(m.getReturnType())) {
                        return patchTempSet(m);
                    }
                    return m;
                }
            });
        }
        if (T_TRACKER.equals(type)) {
            // ActivityView VirtualDisplay: getDisplays()/getDisplay(id) дают NPE в SystemUI.
            seen.tracker = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if ("<init>".equals(m.getName()) && m.getParameterTypes().size() == 3
                            && "V".equals(m.getReturnType())) {
                        return patchTopTaskTrackerInit(m);
                    }
                    return m;
                }
            });
        }
        if (T_TRACKER1.equals(type)) {
            seen.tracker1 = true;
            return patchMethods(cls, new MethodPatcher() {
                @Override
                public Method patch(Method m) throws IOException {
                    if (m.getImplementation() == null) return m;
                    if (m.getParameterTypes().size() != 1
                            || !"I".contentEquals(m.getParameterTypes().get(0))
                            || !"V".equals(m.getReturnType())) {
                        return m;
                    }
                    if ("onDisplayAdded".equals(m.getName())) {
                        return rewriteDisplayCallback(m, true, 2);
                    }
                    if ("onDisplayChanged".equals(m.getName())) {
                        return rewriteDisplayCallback(m, false, 0);
                    }
                    if ("onDisplayRemoved".equals(m.getName())) {
                        return rewriteDisplayRemoved(m);
                    }
                    return m;
                }
            });
        }
        return null;
    }

    private static Method patchTempOnDraw(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int locals = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        if (locals < 1) throw new IOException("TemperatureView.onDraw has no local register");
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        // draw(this, canvas) -> если true (цифры нарисованы) — return-void,
        // иначе прыжок через IF_EQZ на исходное тело onDraw.
        impl.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, p0, 2, TEMP_DRAW));
        impl.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
        impl.addInstruction(2, new BuilderInstruction10x(Opcode.RETURN_VOID));
        impl.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, impl.newLabelForIndex(3)));
        return withCode(m, impl);
    }

    private static Method patchTempSet(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        impl.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, p0, 2, TEMP_SET));
        return withCode(m, impl);
    }

    private interface MethodPatcher {
        Method patch(Method m) throws IOException;
    }

    private static ClassDef patchMethods(ClassDef cls, MethodPatcher patcher) throws IOException {
        List<Method> direct = new ArrayList<>();
        List<Method> virtual = new ArrayList<>();
        for (Method m : cls.getDirectMethods()) direct.add(patcher.patch(m));
        for (Method m : cls.getVirtualMethods()) virtual.add(patcher.patch(m));
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(), cls.getSuperclass(),
                cls.getInterfaces(), cls.getSourceFile(), cls.getAnnotations(),
                cls.getStaticFields(), cls.getInstanceFields(), direct, virtual);
    }

    private static Method patchSetWidgets(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        List<BuilderInstruction> snapshot = new ArrayList<>(impl.getInstructions());
        int count = 0;
        for (int i = snapshot.size() - 1; i >= 0; i--) {
            if (snapshot.get(i).getOpcode() == Opcode.RETURN_VOID) {
                impl.addInstruction(i, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                        p0, 1, ATTACH_REF));
                count++;
            }
        }
        if (count == 0) throw new IOException("setWidgets return-void not found");
        return withCode(m, impl);
    }

    private static Method patchGetTextViewWidth(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int locals = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        if (locals < 1) throw new IOException("getTextViewWidth has no local register");
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        impl.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                p0, 2, WIDTH_REF));
        impl.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
        impl.addInstruction(2, new BuilderInstruction11x(Opcode.RETURN, 0));
        Label original = impl.newLabelForIndex(3);
        impl.addInstruction(2, new BuilderInstruction21t(Opcode.IF_LTZ, 0, original));
        return withCode(m, impl);
    }

    private static Method patchGetRank(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        List<BuilderInstruction> snapshot = new ArrayList<>(impl.getInstructions());
        for (int i = 0; i < snapshot.size(); i++) {
            BuilderInstruction insn = snapshot.get(i);
            if (insn.getOpcode() == Opcode.RETURN && insn instanceof OneRegisterInstruction) {
                int r = ((OneRegisterInstruction) insn).getRegisterA();
                impl.addInstruction(i, new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                        2, p0, r, 0, 0, 0, RANK_REF));
                impl.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, r));
                return withCode(m, impl);
            }
        }
        throw new IOException("getRank return not found");
    }

    private static Method patchAddIcon(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        impl.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                p0, 1, REGISTER_REF));
        return withCode(m, impl);
    }

    private static Method patchReplaceConst4(Method m, ImmutableMethodReference ref, boolean required)
            throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        if (replaceConst4(impl, ref) == 0 && required) {
            throw new IOException(m.getName() + ": const/4 4 pattern not found");
        }
        return withCode(m, impl);
    }

    private static int replaceConst4(MutableMethodImplementation impl, ImmutableMethodReference ref)
            throws IOException {
        List<BuilderInstruction> snapshot = new ArrayList<>(impl.getInstructions());
        int count = 0;
        for (int i = snapshot.size() - 1; i >= 0; i--) {
            BuilderInstruction insn = snapshot.get(i);
            if (insn.getOpcode() == Opcode.CONST_4
                    && ((NarrowLiteralInstruction) insn).getNarrowLiteral() == 4) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                impl.replaceInstruction(i, new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                        0, 0, 0, 0, 0, 0, ref));
                impl.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, reg));
                count++;
            }
        }
        return count;
    }

    private static Method patchComputeRestSpan(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        List<BuilderInstruction> snapshot = new ArrayList<>(impl.getInstructions());
        int count = 0;
        for (int i = snapshot.size() - 1; i >= 0; i--) {
            BuilderInstruction insn = snapshot.get(i);
            if (insn.getOpcode() == Opcode.RSUB_INT_LIT8
                    && insn instanceof TwoRegisterInstruction
                    && ((NarrowLiteralInstruction) insn).getNarrowLiteral() == 4) {
                TwoRegisterInstruction ri = (TwoRegisterInstruction) insn;
                int dst = ri.getRegisterA();
                int src = ri.getRegisterB();
                impl.replaceInstruction(i, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                        src, 1, REST_SPAN_REF));
                impl.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, dst));
                count++;
            } else if (insn.getOpcode() == Opcode.CONST_4
                    && ((NarrowLiteralInstruction) insn).getNarrowLiteral() == 4) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                impl.replaceInstruction(i, new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                        0, 0, 0, 0, 0, 0, MAX_SLOTS_REF));
                impl.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, reg));
                count++;
            }
        }
        if (count == 0) throw new IOException("computeRestSpan pattern not found");
        return withCode(m, impl);
    }

    private static Method patchOnDrag(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        impl.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                p0, 1, ON_DRAG_REF));
        return withCode(m, impl);
    }

    private static Method patchOnFinishInflate(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        List<BuilderInstruction> snapshot = new ArrayList<>(impl.getInstructions());
        int count = 0;
        for (int i = snapshot.size() - 1; i >= 0; i--) {
            if (snapshot.get(i).getOpcode() == Opcode.RETURN_VOID) {
                impl.addInstruction(i, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                        p0, 1, ATTACH_CONTAINER_REF));
                count++;
            }
        }
        if (count == 0) throw new IOException("onFinishInflate return-void not found");
        return withCode(m, impl);
    }

    /**
     * Конструктор больше не зовёт {@code getDisplays()} (NPE на VirtualDisplay):
     * в {@code mDisplays} кладётся только DEFAULT_DISPLAY 0.
     */
    private static Method patchTopTaskTrackerInit(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(m.getImplementation());
        int locals = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        if (locals < 6) throw new IOException("TopTaskTracker.<init> locals=" + locals);
        int p0 = impl.getRegisterCount() - MethodUtil.getParameterRegisterCount(m);
        List<BuilderInstruction> snapshot = new ArrayList<>(impl.getInstructions());
        int start = -1;
        int dmReg = -1;
        for (int i = 0; i < snapshot.size(); i++) {
            if (!invokes(snapshot.get(i), T_DM, "getDisplays")) continue;
            if (!(snapshot.get(i) instanceof FiveRegisterInstruction)
                    || ((FiveRegisterInstruction) snapshot.get(i)).getRegisterCount() != 1) {
                throw new IOException("TopTaskTracker getDisplays invoke form");
            }
            start = i;
            dmReg = ((FiveRegisterInstruction) snapshot.get(i)).getRegisterC();
            break;
        }
        if (start < 0) throw new IOException("TopTaskTracker getDisplays not found");
        if (start + 7 >= snapshot.size()) throw new IOException("TopTaskTracker getDisplays truncated");
        if (snapshot.get(start + 1).getOpcode() != Opcode.MOVE_RESULT_OBJECT
                || !invokes(snapshot.get(start + 2), "Ljava/util/Arrays;", "asList")
                || snapshot.get(start + 3).getOpcode() != Opcode.MOVE_RESULT_OBJECT
                || snapshot.get(start + 4).getOpcode() != Opcode.NEW_INSTANCE
                || snapshot.get(start + 5).getOpcode() != Opcode.CONST_4
                || snapshot.get(start + 6).getOpcode() != Opcode.INVOKE_DIRECT
                || !invokes(snapshot.get(start + 7), "Ljava/lang/Iterable;", "forEach")) {
            throw new IOException("TopTaskTracker getDisplays sequence mismatch");
        }
        for (int k = 0; k < 8; k++) impl.removeInstruction(start);

        int i = start;
        impl.addInstruction(i++, new BuilderInstruction11n(Opcode.CONST_4, 3, 0));
        int tryStart = i;
        impl.addInstruction(i++, new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,
                2, dmReg, 3, 0, 0, 0, GET_DISPLAY_REF));
        impl.addInstruction(i++, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 4));
        int ifNull = i;
        impl.addInstruction(i++, new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        impl.addInstruction(i++, new BuilderInstruction22c(Opcode.IGET_OBJECT, 3, p0, DISPLAYS_FIELD));
        impl.addInstruction(i++, new BuilderInstruction11n(Opcode.CONST_4, 5, 0));
        impl.addInstruction(i++, new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,
                3, 3, 5, 4, 0, 0, SPARSE_PUT_REF));
        int tryEnd = i;
        int gotoAfter = i;
        impl.addInstruction(i++, new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        int catchAt = i;
        impl.addInstruction(i++, new BuilderInstruction11x(Opcode.MOVE_EXCEPTION, 3));
        int after = i;
        impl.addInstruction(i, new BuilderInstruction11n(Opcode.CONST_4, 5, 1));

        Label skipPut = impl.newLabelForIndex(tryEnd);
        Label catchLabel = impl.newLabelForIndex(catchAt);
        Label afterLabel = impl.newLabelForIndex(after);
        impl.replaceInstruction(ifNull, new BuilderInstruction21t(Opcode.IF_EQZ, 4, skipPut));
        impl.replaceInstruction(gotoAfter, new BuilderInstruction10t(Opcode.GOTO, afterLabel));
        impl.addCatch("Ljava/lang/Throwable;", impl.newLabelForIndex(tryStart), skipPut, catchLabel);
        return withCode(m, impl);
    }

    /**
     * DisplayListener: игнор {@code displayId != 0}, {@code getDisplay} в try/null.
     * {@code refreshType} 2 = ADDED; для CHANGED refresh не вызывается.
     */
    private static Method rewriteDisplayCallback(Method m, boolean refresh, int refreshType)
            throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(4);
        impl.addInstruction(new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        impl.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
        impl.addInstruction(new BuilderInstruction22c(Opcode.IGET_OBJECT, 0, 2, TRACKER1_THIS));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                1, 0, 0, 0, 0, 0, ACCESS_DISPLAYS));
        impl.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 0));
        impl.addInstruction(new BuilderInstruction22c(Opcode.IGET_OBJECT, 1, 2, TRACKER1_THIS));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                1, 1, 0, 0, 0, 0, ACCESS_DM));
        impl.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 1));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,
                2, 1, 3, 0, 0, 0, GET_DISPLAY_REF));
        impl.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 1));
        int ifNull = impl.getInstructions().size();
        impl.addInstruction(new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,
                3, 0, 3, 1, 0, 0, SPARSE_PUT_REF));
        int tryEnd = impl.getInstructions().size();
        int gotoAfter = tryEnd;
        impl.addInstruction(new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        int catchAt = impl.getInstructions().size();
        impl.addInstruction(new BuilderInstruction11x(Opcode.MOVE_EXCEPTION, 0));
        int after = impl.getInstructions().size();
        if (refresh) {
            impl.addInstruction(new BuilderInstruction22c(Opcode.IGET_OBJECT, 3, 2, TRACKER1_THIS));
            impl.addInstruction(new BuilderInstruction21c(Opcode.NEW_INSTANCE, 0, BUNDLE_TYPE));
            impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_DIRECT,
                    1, 0, 0, 0, 0, 0, BUNDLE_INIT));
            impl.addInstruction(new BuilderInstruction11n(Opcode.CONST_4, 1, refreshType));
            impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                    3, 3, 1, 0, 0, 0, ACCESS_REFRESH));
        }
        impl.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));

        Label keep = impl.newLabelForIndex(2);
        Label skipPut = impl.newLabelForIndex(tryEnd);
        Label afterLabel = impl.newLabelForIndex(after);
        impl.replaceInstruction(0, new BuilderInstruction21t(Opcode.IF_EQZ, 3, keep));
        impl.replaceInstruction(ifNull, new BuilderInstruction21t(Opcode.IF_EQZ, 1, skipPut));
        impl.replaceInstruction(gotoAfter, new BuilderInstruction10t(Opcode.GOTO, afterLabel));
        impl.addCatch("Ljava/lang/Throwable;", impl.newLabelForIndex(2), skipPut,
                impl.newLabelForIndex(catchAt));
        return withCode(m, impl);
    }

    private static Method rewriteDisplayRemoved(Method m) throws IOException {
        requireImpl(m);
        MutableMethodImplementation impl = new MutableMethodImplementation(4);
        impl.addInstruction(new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        impl.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
        impl.addInstruction(new BuilderInstruction22c(Opcode.IGET_OBJECT, 0, 2, TRACKER1_THIS));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                1, 0, 0, 0, 0, 0, ACCESS_DISPLAYS));
        impl.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 0));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,
                2, 0, 3, 0, 0, 0, SPARSE_REMOVE_REF));
        impl.addInstruction(new BuilderInstruction22c(Opcode.IGET_OBJECT, 3, 2, TRACKER1_THIS));
        impl.addInstruction(new BuilderInstruction21c(Opcode.NEW_INSTANCE, 0, BUNDLE_TYPE));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_DIRECT,
                1, 0, 0, 0, 0, 0, BUNDLE_INIT));
        impl.addInstruction(new BuilderInstruction11n(Opcode.CONST_4, 1, 3));
        impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                3, 3, 1, 0, 0, 0, ACCESS_REFRESH));
        impl.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
        Label keep = impl.newLabelForIndex(2);
        impl.replaceInstruction(0, new BuilderInstruction21t(Opcode.IF_EQZ, 3, keep));
        return withCode(m, impl);
    }

    private static boolean invokes(BuilderInstruction insn, String definingClass, String name) {
        if (!(insn instanceof ReferenceInstruction)) return false;
        com.android.tools.smali.dexlib2.iface.reference.Reference ref =
                ((ReferenceInstruction) insn).getReference();
        if (!(ref instanceof MethodReference)) return false;
        MethodReference method = (MethodReference) ref;
        return definingClass.equals(method.getDefiningClass()) && name.equals(method.getName());
    }

    private static void requireImpl(Method m) throws IOException {
        if (m.getImplementation() == null) throw new IOException(m.getName() + ": no code");
    }

    private static Method withCode(Method m, MethodImplementation impl) {
        return new ImmutableMethod(m.getDefiningClass(), m.getName(), m.getParameters(),
                m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                m.getHiddenApiRestrictions(), impl);
    }

    private static List<String> dexNames(ZipFile zip) {
        List<String> names = new ArrayList<>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (n.matches("classes\\d*\\.dex")) names.add(n);
        }
        Collections.sort(names);
        return names;
    }

    private static DexBackedDexFile readDex(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        if (e == null) throw new IOException("missing " + name);
        return new DexBackedDexFile(Opcodes.forApi(28), readAll(zip.getInputStream(e)));
    }

    private static void writeOverlay(ZipFile zip, List<ClassDef> classes, byte[] injectDex,
                                     String markerName, String markerText, int newVersionCode,
                                     File out) throws IOException {
        DexPool pool = new DexPool(Opcodes.forApi(28));
        for (ClassDef cls : classes) pool.internClass(cls);
        for (ClassDef cls : new DexBackedDexFile(Opcodes.forApi(28), injectDex).getClasses()) {
            pool.internClass(cls);
        }
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        List<String> dexNames = dexNames(zip);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            put(zos, "classes.dex", store.getData(), true);
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry entry = en.nextElement();
                String name = entry.getName();
                if (isSignatureFile(name) || name.equals(markerName)) continue;
                int idx = dexNames.indexOf(name);
                if (idx >= 0) name = "classes" + (idx + 2) + ".dex";
                byte[] data = readAll(zip.getInputStream(entry));
                if (entry.getName().equals("AndroidManifest.xml")) {
                    data = patchManifestVersionCode(data, newVersionCode);
                }
                put(zos, name, data, entry.getMethod() == ZipEntry.STORED);
            }
            put(zos, markerName, markerText.getBytes("UTF-8"), false);
        }
    }

    /**
     * Поднимает versionCode в бинарном AndroidManifest.xml, чтобы PackageInstaller
     * принял патч как обновление поверх уже установленной (более новой) версии
     * штатного плагина. Размер блока не меняется — правится только 32-битное
     * значение атрибута versionCode у корневого элемента manifest.
     */
    public static byte[] patchManifestVersionCode(byte[] xml, int newVersionCode) throws IOException {
        if (xml == null || xml.length < 16) throw new IOException("manifest too short");
        ByteBuffer b = ByteBuffer.wrap(xml).order(ByteOrder.LITTLE_ENDIAN);
        if ((b.getShort(0) & 0xffff) != 0x0003) throw new IOException("manifest is not binary xml");
        int headerSize = b.getShort(2) & 0xffff;
        int total = b.getInt(4);
        if (total > xml.length) total = xml.length;
        int versionIdx = -1;
        int patched = 0;
        int pos = headerSize;
        while (pos + 8 <= total) {
            int type = b.getShort(pos) & 0xffff;
            int chunkHeader = b.getShort(pos + 2) & 0xffff;
            int size = b.getInt(pos + 4);
            if (chunkHeader < 8 || size < chunkHeader || pos + size > total) break;
            if (type == 0x0001 && versionIdx < 0) {
                List<String> strings = readStringPool(xml, pos);
                for (int i = 0; i < strings.size(); i++) {
                    if ("versionCode".equals(strings.get(i))) {
                        versionIdx = i;
                        break;
                    }
                }
            } else if (type == 0x0102 && versionIdx >= 0) {
                int attrStart = pos + 16 + (b.getShort(pos + 24) & 0xffff);
                int attrSize = b.getShort(pos + 26) & 0xffff;
                int attrCount = b.getShort(pos + 28) & 0xffff;
                if (attrSize >= 20) {
                    for (int i = 0; i < attrCount; i++) {
                        int off = attrStart + i * attrSize;
                        if (off + 20 > pos + size) break;
                        if (b.getInt(off + 4) != versionIdx) continue;
                        int dataType = xml[off + 15] & 0xff;
                        if (dataType == 0x10 || dataType == 0x11) {
                            b.putInt(off + 16, newVersionCode);
                            patched++;
                        }
                    }
                }
            }
            pos += size;
        }
        if (patched == 0) throw new IOException("versionCode attribute not found in manifest");
        return xml;
    }

    private static List<String> readStringPool(byte[] xml, int chunk) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(xml).order(ByteOrder.LITTLE_ENDIAN);
        int headerSize = b.getShort(chunk + 2) & 0xffff;
        int stringCount = b.getInt(chunk + 8);
        int flags = b.getInt(chunk + 16);
        int stringsStart = b.getInt(chunk + 20);
        boolean utf8 = (flags & (1 << 8)) != 0;
        int offsetsBase = chunk + headerSize;
        int dataBase = chunk + stringsStart;
        List<String> out = new ArrayList<>(stringCount);
        for (int i = 0; i < stringCount; i++) {
            int off = dataBase + b.getInt(offsetsBase + i * 4);
            if (off < 0 || off >= xml.length) throw new IOException("bad string pool offset");
            if (utf8) {
                int p = off;
                int a = xml[p++] & 0xff;
                if ((a & 0x80) != 0) p++; // utf16 length (2 bytes)
                int len = xml[p++] & 0xff;
                if ((len & 0x80) != 0) {
                    len = ((len & 0x7f) << 8) | (xml[p++] & 0xff);
                }
                if (p + len > xml.length) throw new IOException("bad utf8 string");
                out.add(new String(xml, p, len, StandardCharsets.UTF_8));
            } else {
                int p = off;
                int len = (xml[p] & 0xff) | ((xml[p + 1] & 0xff) << 8);
                p += 2;
                if ((len & 0x8000) != 0) {
                    len = ((len & 0x7fff) << 16)
                            | ((xml[p] & 0xff) | ((xml[p + 1] & 0xff) << 8));
                    p += 2;
                }
                if (p + len * 2 > xml.length) throw new IOException("bad utf16 string");
                out.add(new String(xml, p, len * 2, StandardCharsets.UTF_16LE));
            }
        }
        return out;
    }

    private static boolean isSignatureFile(String name) {
        if (name.equals("META-INF/MANIFEST.MF")) return true;
        String upper = name.toUpperCase();
        return name.startsWith("META-INF/") && (upper.endsWith(".SF") || upper.endsWith(".RSA")
                || upper.endsWith(".DSA") || upper.endsWith(".EC"));
    }

    private static void put(ZipOutputStream zos, String name, byte[] data, boolean stored)
            throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(347155200000L);
        if (stored) {
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(data.length);
            entry.setCompressedSize(data.length);
            CRC32 crc = new CRC32();
            crc.update(data);
            entry.setCrc(crc.getValue());
        } else {
            entry.setMethod(ZipEntry.DEFLATED);
        }
        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    private static void sign(File input, File output, PrivateKey key, List<X509Certificate> certs)
            throws Exception {
        new ApkSigner.Builder(Collections.singletonList(
                new ApkSigner.SignerConfig.Builder("PLATFORM", key, certs).build()))
                .setInputApk(input)
                .setOutputApk(output)
                .setMinSdkVersion(28)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .setAlignmentPreserved(false)
                .build()
                .sign();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream input = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = input.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
