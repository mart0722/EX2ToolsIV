package com.ex2tools.iv.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;

import com.ex2tools.iv.LogStore;

import java.nio.charset.StandardCharsets;

/**
 * Minimal client for the vendor Ecarx MediaCenter. It reads the currently
 * focused native source (radio, BT music, USB, DAB) through the public
 * IMediaControllerApiSvc -> IMusicPlaybackInfo binder chain.
 *
 * This intentionally uses raw Parcel transactions instead of the vendor SDK:
 * the SDK is proprietary and much larger than the few calls we need here.
 */
public final class EcarxMediaCenterClient {

    private static final long POLL_MS = 1500L;
    private static final String ACTION = "ecarx.xsf.MEDIA_CENTER_SERVICE";
    private static final String PKG = "ecarx.xsf.mediacenter";
    private static final String SERVICE = "ecarx.xsf.mediacenter.MediaCenterService";
    private static final String EAS_ACTION = "com.ecarx.easframework.intent.action.EASFRAMEWORK";
    private static final String EAS_PKG = "com.ecarx.sdk.openapi";
    private static final String OPENAPI_ACTION = "ecarx.intent.action.OpenAPIService";
    private static final String OPENAPI_PKG = "com.ecarx.sdk.openapi";

    private static final String DESC_EAS = "com.ecarx.eas.framework.sdk.IEASFrameworkService";
    private static final String DESC_POOL = "com.ecarx.sdk.openapi.IServicePool";
    private static final String DESC_SUPPORT = "com.ecarx.eas.framework.sdk.IEASFrameworkSuppportService";
    private static final String DESC_CENTER = "ecarx.xsf.mediacenter.IMediaCenterSvc";
    private static final String DESC_CONTROLLER_API = "ecarx.xsf.mediacenter.control.IMediaControllerApiSvc";
    private static final String DESC_CONTROLLER = "ecarx.xsf.mediacenter.control.IMediaController";
    private static final String DESC_INFO = "ecarx.xsf.mediacenter.IMusicPlaybackInfo";

    private static final int TX_CENTER_GET_CONTROLLER_API = 33;
    private static final int TX_CONTROLLER_REGISTER = 1;
    private static final int TX_CONTROLLER_GET_INFO = 13;

    private static final int TX_INFO_TITLE = 2;
    private static final int TX_INFO_ARTIST = 3;
    private static final int TX_INFO_ALBUM = 4;
    private static final int TX_INFO_RADIO_FREQUENCY = 5;
    private static final int TX_INFO_RADIO_STATION = 6;
    private static final int TX_INFO_DURATION = 7;
    private static final int TX_INFO_SOURCE_TYPE = 9;
    private static final int TX_INFO_PLAYBACK_STATUS = 11;
    private static final int TX_INFO_PACKAGE_NAME = 27;
    private static final int TX_INFO_APP_NAME = 25;

    private static final Object LOCK = new Object();
    private static Context app;
    private static Handler main;
    private static HandlerThread thread;
    private static Handler worker;
    private static Runnable onChange;
    private static volatile MediaSessionWatcher.Snapshot snapshot;
    private static volatile IBinder centerBinder;
    private static volatile IBinder controllerApi;
    private static volatile IBinder controllerToken;
    private static boolean started;
    private static boolean binding;
    private static boolean bindingEas;
    private static boolean bindingOpenApi;
    private static boolean connected;
    private static String lastLog;

    private EcarxMediaCenterClient() {
    }

    public static void start(Context context, Runnable listener) {
        synchronized (LOCK) {
            onChange = listener;
            if (started) return;
            app = context.getApplicationContext();
            main = new Handler(Looper.getMainLooper());
            thread = new HandlerThread("ex2-ecarx-media");
            thread.start();
            worker = new Handler(thread.getLooper());
            started = true;
            LogStore.add(app, "ecarx media: start");
            bindOpenApi();
            worker.postDelayed(poll, POLL_MS);
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            started = false;
            onChange = null;
            Handler w = worker;
            if (w != null) w.removeCallbacksAndMessages(null);
            try {
                if (app != null) app.unbindService(connection);
            } catch (Throwable ignored) {
            }
            try {
                if (app != null) app.unbindService(easConnection);
            } catch (Throwable ignored) {
            }
            try {
                if (app != null) app.unbindService(openApiConnection);
            } catch (Throwable ignored) {
            }
            if (thread != null) thread.quitSafely();
            thread = null;
            worker = null;
            main = null;
            centerBinder = null;
            controllerApi = null;
            controllerToken = null;
            binding = false;
            connected = false;
            snapshot = null;
            lastLog = null;
        }
    }

    /** Latest native media, or null when the vendor service has nothing. */
    public static MediaSessionWatcher.Snapshot snapshot() {
        return snapshot;
    }

    /** Send a media key to the vendor MediaCenter key receiver (radio/USB/DAB). */
    public static boolean sendMediaKey(int keyCode) {
        Context c = app;
        if (c == null) return false;
        try {
            ComponentName target = new ComponentName(PKG,
                    "ecarx.xsf.mediacenter.MediaKeyReceiver");
            Intent intent = new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(target);
            intent.putExtra(Intent.EXTRA_KEY_EVENT,
                    new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode));
            c.sendBroadcast(intent);
            log("sent media key " + keyCode);
            return true;
        } catch (Throwable t) {
            log("send media key failed " + keyCode + " " + t);
            return false;
        }
    }

    private static void bindOpenApi() {
        if (!started || centerBinder != null || bindingOpenApi || app == null) return;
        bindingOpenApi = true;
        try {
            Intent intent = new Intent(OPENAPI_ACTION);
            intent.setPackage(OPENAPI_PKG);
            boolean ok = app.bindService(intent, openApiConnection, Context.BIND_AUTO_CREATE);
            LogStore.add(app, "ecarx media: openapi bind=" + ok);
            if (!ok) bindingOpenApi = false;
        } catch (Throwable t) {
            bindingOpenApi = false;
            LogStore.add(app, "ecarx media: openapi bind failed " + t);
        }
    }

    private static final ServiceConnection openApiConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            bindingOpenApi = false;
            Handler w = worker;
            if (w != null) w.post(() -> connectOpenApi(binder));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bindingOpenApi = false;
        }

        @Override
        public void onBindingDied(ComponentName name) {
            bindingOpenApi = false;
        }

        @Override
        public void onNullBinding(ComponentName name) {
            bindingOpenApi = false;
        }
    };

    private static void connectOpenApi(IBinder pool) {
        if (!started || pool == null) return;
        try {
            LogStore.add(app, "ecarx media: openapi binder=" + pool.getInterfaceDescriptor());
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            IBinder center;
            try {
                data.writeInterfaceToken(DESC_POOL);
                data.writeInt(Process.myPid());
                data.writeInt(Process.myUid());
                data.writeString(app == null ? "com.ex2tools.iv" : app.getPackageName());
                data.writeString("mediacenter");
                if (!pool.transact(2, data, reply, 0)) {
                    log("openapi getService rejected");
                    return;
                }
                reply.readException();
                center = reply.readStrongBinder();
            } finally {
                reply.recycle();
                data.recycle();
            }
            if (center == null) {
                log("openapi no mediacenter binder");
                bindEas();
                return;
            }
            log("openapi center binder=" + center.getInterfaceDescriptor());
            connectCenter(center);
        } catch (Throwable t) {
            log("openapi connect failed " + t);
            bindEas();
        }
    }

    private static void bindEas() {
        if (!started || centerBinder != null || bindingEas || binding || app == null) return;
        bindingEas = true;
        try {
            Intent intent = new Intent(EAS_ACTION);
            intent.setPackage(EAS_PKG);
            boolean ok = app.bindService(intent, easConnection, Context.BIND_AUTO_CREATE);
            LogStore.add(app, "ecarx media: eas bind=" + ok);
            if (!ok) bindingEas = false;
        } catch (Throwable t) {
            bindingEas = false;
            LogStore.add(app, "ecarx media: eas bind failed " + t);
        }
    }

    private static final ServiceConnection easConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            bindingEas = false;
            Handler w = worker;
            if (w != null) w.post(() -> connectEas(binder));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bindingEas = false;
        }

        @Override
        public void onBindingDied(ComponentName name) {
            bindingEas = false;
        }

        @Override
        public void onNullBinding(ComponentName name) {
            bindingEas = false;
        }
    };

    private static void connectEas(IBinder eas) {
        if (!started || eas == null) return;
        try {
            LogStore.add(app, "ecarx media: eas binder=" + eas.getInterfaceDescriptor());
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESC_EAS);
                data.writeStringArray(new String[]{"mediacenter"});
                if (!eas.transact(1, data, reply, 0)) {
                    log("eas init rejected");
                    return;
                }
                reply.readException();
            } finally {
                reply.recycle();
                data.recycle();
            }
            IBinder center = null;
            for (int i = 0; i < 10 && center == null; i++) {
                Parcel d = Parcel.obtain();
                Parcel r = Parcel.obtain();
                try {
                    d.writeInterfaceToken(DESC_EAS);
                    d.writeInt(Process.myPid());
                    d.writeInt(Process.myUid());
                    d.writeString(app == null ? "com.ex2tools.iv" : app.getPackageName());
                    d.writeString("mediacenter");
                    if (eas.transact(8, d, r, 0)) {
                        r.readException();
                        center = r.readStrongBinder();
                    }
                } finally {
                    r.recycle();
                    d.recycle();
                }
                if (center == null) Thread.sleep(200L);
            }
            if (center == null) {
                log("eas no center service; trying direct");
                bind();
                return;
            }
            log("eas center binder=" + center.getInterfaceDescriptor());
            connectCenter(center);
        } catch (Throwable t) {
            log("eas connect failed " + t);
            bind();
        }
    }

    private static void bind() {
        if (!started || centerBinder != null || binding || app == null) return;
        binding = true;
        try {
            Intent intent = new Intent(ACTION);
            intent.setComponent(new ComponentName(PKG, SERVICE));
            boolean ok = app.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            LogStore.add(app, "ecarx media: bind=" + ok);
            if (!ok) binding = false;
        } catch (Throwable t) {
            binding = false;
            LogStore.add(app, "ecarx media: bind failed " + t);
        }
    }

    private static final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            binding = false;
            Handler w = worker;
            if (w != null) w.post(() -> connect(binder));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            resetConnection("disconnected");
        }

        @Override
        public void onBindingDied(ComponentName name) {
            resetConnection("binding died");
        }

        @Override
        public void onNullBinding(ComponentName name) {
            resetConnection("null binding");
        }
    };

    private static void resetConnection(String why) {
        centerBinder = null;
        controllerApi = null;
        controllerToken = null;
        binding = false;
        bindingEas = false;
        bindingOpenApi = false;
        connected = false;
        setEmpty();
        Context c = app;
        if (c != null) LogStore.add(c, "ecarx media: " + why);
    }

    private static void connect(IBinder binder) {
        if (!started || binder == null) return;
        try {
            String desc = binder.getInterfaceDescriptor();
            if (app != null) LogStore.add(app, "ecarx media: binder=" + desc);
            IBinder center = binder;
            if (DESC_SUPPORT.equals(desc)) {
                center = supportMainBinder(binder);
            }
            if (center == null) {
                log("no center binder");
                return;
            }
            connectCenter(center);
        } catch (Throwable t) {
            log("connect failed " + t);
        }
    }

    private static void connectCenter(IBinder center) {
        try {
            String desc = center.getInterfaceDescriptor();
            if (DESC_SUPPORT.equals(desc)) {
                center = supportMainBinder(center);
            }
            if (center == null) {
                log("no center binder");
                return;
            }
            IBinder api = centerControllerApi(center);
            if (api == null) {
                log("no controller api");
                return;
            }
            IBinder token = registerController(api);
            if (token == null) {
                log("no controller token");
                return;
            }
            centerBinder = center;
            controllerApi = api;
            controllerToken = token;
            connected = true;
            log("connected");
            refreshOnce();
        } catch (Throwable t) {
            log("center connect failed " + t);
        }
    }

    private static IBinder supportMainBinder(IBinder support) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_SUPPORT);
            data.writeString("mediacenter");
            data.writeString("MediaCenterAPI");
            data.writeString("getMainBinder");
            data.writeByteArray("NoParam".getBytes(StandardCharsets.UTF_8));
            data.writeByteArray(new byte[0]);
            data.writeInt(Process.myUid());
            data.writeInt(0);
            if (!support.transact(1, data, reply, 0)) {
                log("support transact rejected");
                return null;
            }
            reply.readException();
            int code = reply.readInt();
            String message = reply.readString();
            reply.createByteArray();
            IBinder binder = reply.readStrongBinder();
            log("support code=" + code + " msg=" + message + " binder=" + (binder != null));
            return binder;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static IBinder centerControllerApi(IBinder center) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_CENTER);
            if (!center.transact(TX_CENTER_GET_CONTROLLER_API, data, reply, 0)) {
                return null;
            }
            reply.readException();
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static final IBinder controllerCallback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                if (data != null) data.enforceInterface(DESC_CONTROLLER);
            } catch (Throwable ignored) {
            }
            try {
                if (reply != null) reply.writeNoException();
            } catch (Throwable ignored) {
            }
            return true;
        }
    };

    private static IBinder registerController(IBinder api) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_CONTROLLER_API);
            data.writeString(app == null ? "com.ex2tools.iv" : app.getPackageName());
            data.writeStrongBinder(controllerCallback);
            if (!api.transact(TX_CONTROLLER_REGISTER, data, reply, 0)) {
                return null;
            }
            reply.readException();
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static final Runnable poll = new Runnable() {
        @Override
        public void run() {
            Handler w = worker;
            if (w == null || !started) return;
            if (centerBinder == null) {
                bindOpenApi();
                if (!bindingOpenApi && centerBinder == null) bindEas();
                if (!bindingOpenApi && !bindingEas && centerBinder == null) bind();
            }
            if (connected) refreshOnce();
            w.postDelayed(this, POLL_MS);
        }
    };

    private static void refreshOnce() {
        IBinder api = controllerApi;
        IBinder token = controllerToken;
        if (api == null || token == null) return;
        try {
            IBinder info = getPlaybackInfo(api, token);
            if (info == null) {
                setEmpty();
                return;
            }
            String title = string(info, TX_INFO_TITLE);
            String artist = string(info, TX_INFO_ARTIST);
            String album = string(info, TX_INFO_ALBUM);
            String radioFrequency = string(info, TX_INFO_RADIO_FREQUENCY);
            String radioStation = string(info, TX_INFO_RADIO_STATION);
            String packageName = string(info, TX_INFO_PACKAGE_NAME);
            String appName = string(info, TX_INFO_APP_NAME);
            int status = integer(info, TX_INFO_PLAYBACK_STATUS);
            int sourceType = integer(info, TX_INFO_SOURCE_TYPE);
            long duration = longValue(info, TX_INFO_DURATION);

            if (title.isEmpty()) title = radioStation;
            if (title.isEmpty()) title = radioFrequency;
            if (artist.isEmpty()) artist = radioFrequency;
            if (artist.isEmpty()) artist = radioStation;
            if (artist.isEmpty()) artist = appName;

            boolean hasSession = !title.isEmpty() || !artist.isEmpty() || !packageName.isEmpty();
            boolean playing = status == 1;
            MediaSessionWatcher.Snapshot next = hasSession
                    ? new MediaSessionWatcher.Snapshot(true, title, artist, album, packageName, null, playing)
                    : null;

            String key = packageName + "|" + title + "|" + artist + "|" + playing
                    + "|" + sourceType + "|" + duration;
            if (!key.equals(lastLog)) {
                lastLog = key;
                log("info pkg=" + packageName + " title=" + title + " artist=" + artist
                        + " playing=" + playing + " source=" + sourceType);
            }

            if (next == null) {
                setEmpty();
            } else {
                MediaSessionWatcher.Snapshot previous = snapshot;
                if (previous == null
                        || previous.hasSession != next.hasSession
                        || !previous.title.equals(next.title)
                        || !previous.artist.equals(next.artist)
                        || !previous.album.equals(next.album)
                        || !previous.packageName.equals(next.packageName)
                        || previous.playing != next.playing) {
                    snapshot = next;
                    notifyChange();
                }
            }
        } catch (Throwable t) {
            log("refresh failed " + t);
        }
    }

    private static IBinder getPlaybackInfo(IBinder api, IBinder token) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_CONTROLLER_API);
            data.writeStrongBinder(token);
            if (!api.transact(TX_CONTROLLER_GET_INFO, data, reply, 0)) {
                return null;
            }
            reply.readException();
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static String string(IBinder info, int code) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_INFO);
            if (!info.transact(code, data, reply, 0)) return "";
            reply.readException();
            String value = reply.readString();
            return value == null ? "" : value;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int integer(IBinder info, int code) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_INFO);
            if (!info.transact(code, data, reply, 0)) return -1;
            reply.readException();
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static long longValue(IBinder info, int code) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_INFO);
            if (!info.transact(code, data, reply, 0)) return 0L;
            reply.readException();
            return reply.readLong();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void setEmpty() {
        if (snapshot == null) return;
        snapshot = null;
        notifyChange();
    }

    private static void notifyChange() {
        Runnable listener = onChange;
        Handler h = main;
        if (listener == null || h == null) return;
        h.post(listener);
    }

    private static void log(String message) {
        Context c = app;
        if (c != null) LogStore.add(c, "ecarx media: " + message);
    }
}
