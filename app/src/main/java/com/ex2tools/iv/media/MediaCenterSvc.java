package com.ex2tools.iv.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;

import com.ex2tools.iv.LogStore;

/**
 * Minimal client for the Ecarx MediaCenter service.
 *
 * The vendor SDK is not redistributable, so this class speaks the public
 * binder protocol directly. It binds to ecarx.xsf.mediacenter/.MediaCenterService
 * and, if that binder is the EAS support service, asks it for the real
 * MediaCenter binder via getMainBinder.
 */
final class MediaCenterSvc {

    interface Callback {
        void onReady(boolean ok, String detail);
    }

    private static final String DESCRIPTOR = "ecarx.xsf.mediacenter.IMediaCenterSvc";
    private static final String SUPPORT_DESCRIPTOR =
            "com.ecarx.eas.framework.sdk.IEASFrameworkSuppportService";
    private static final String ACTION = "com.ecarx.eas.core.intent.action.SUPPORT_SERVICE";
    private static final String PKG = "ecarx.xsf.mediacenter";
    private static final String CLS = "ecarx.xsf.mediacenter.MediaCenterService";

    private static final int TX_REGISTER_MUSIC = 1;
    private static final int TX_REGISTER_IN_MUSIC = 19;
    private static final int TX_UNREGISTER = 4;
    private static final int TX_REQUEST_PLAY = 5;
    private static final int TX_UPDATE_MUSIC_STATE = 6;
    private static final int TX_UPDATE_SOURCE_TYPES = 7;
    private static final int TX_UPDATE_CURRENT_SOURCE = 8;
    private static final int TX_UPDATE_PROGRESS = 10;
    private static final int TX_DECLARE_COLLECT = 15;
    private static final int TX_DECLARE_CAPABILITY = 30;
    private static final int TX_QUERY_FOCUS = 42;

    private final Context app;
    private final Handler main;
    private final HandlerThread workerThread;
    private final Handler worker;

    private volatile Callback callback;
    private volatile IBinder binder;
    private volatile IBinder token;
    private volatile boolean bound;
    private volatile boolean connecting;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            worker.post(() -> resolve(service));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binder = null;
            token = null;
            bound = false;
            LogStore.add(app, "media bridge: MediaCenter disconnected");
        }
    };

    MediaCenterSvc(Context context) {
        this.app = context.getApplicationContext();
        this.main = new Handler(this.app.getMainLooper());
        this.workerThread = new HandlerThread("media-center-client");
        this.workerThread.start();
        this.worker = new Handler(this.workerThread.getLooper());
    }

    void connect(Callback cb) {
        callback = cb;
        if (bound || connecting) return;
        connecting = true;
        try {
            Intent intent = new Intent(ACTION).setComponent(new ComponentName(PKG, CLS));
            boolean ok = app.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            if (!ok) {
                connecting = false;
                notifyReady(false, "bindService returned false");
            }
        } catch (Throwable t) {
            connecting = false;
            notifyReady(false, "bindService: " + t);
        }
    }

    private void resolve(IBinder service) {
        try {
            String descriptor = service.getInterfaceDescriptor();
            IBinder result = service;
            if (SUPPORT_DESCRIPTOR.equals(descriptor)) {
                result = getMainBinder(service);
                if (result == null) {
                    notifyReady(false, "getMainBinder returned null");
                    return;
                }
            }
            binder = result;
            bound = true;
            connecting = false;
            notifyReady(true, descriptor == null ? "binder" : descriptor);
        } catch (Throwable t) {
            connecting = false;
            notifyReady(false, "resolve: " + t);
        }
    }

    private IBinder getMainBinder(IBinder support) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SUPPORT_DESCRIPTOR);
            data.writeInt(1);
            data.writeString("mediacenter");
            data.writeString("MediaCenterAPI");
            data.writeString("getMainBinder");
            data.writeByteArray("NoParam".getBytes("UTF-8"));
            data.writeByteArray(new byte[0]);
            data.writeInt(Process.myUid());
            data.writeInt(0);
            if (!support.transact(1, data, reply, 0)) return null;
            reply.readException();
            if (reply.readInt() == 0) return null;
            reply.readInt();          // code
            reply.readString();       // message
            reply.createByteArray();  // data
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    boolean isReady() {
        return binder != null;
    }

    boolean isRegistered() {
        return token != null;
    }

    boolean registerMusic(MusicClientBinder client) {
        // Current MediaCenter builds use registerInMusic(package, client);
        // older ones only expose registerMusic(client).
        try {
            token = transactRegister(TX_REGISTER_IN_MUSIC, client, true);
        } catch (Throwable t) {
            LogStore.add(app, "media bridge: registerInMusic failed: " + t);
            token = null;
        }
        if (token == null) {
            try {
                token = transactRegister(TX_REGISTER_MUSIC, client, false);
            } catch (Throwable t) {
                LogStore.add(app, "media bridge: registerMusic failed: " + t);
                token = null;
            }
        }
        LogStore.add(app, "media bridge: registerMusic token=" + (token != null));
        return token != null;
    }

    private IBinder transactRegister(int code, MusicClientBinder client, boolean withPackage)
            throws Exception {
        IBinder b = binder;
        if (b == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (withPackage) data.writeString(app.getPackageName());
            data.writeStrongBinder(client);
            if (!b.transact(code, data, reply, 0)) return null;
            reply.readException();
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    boolean unregister() {
        IBinder b = binder;
        IBinder t = token;
        token = null;
        if (b == null || t == null) return true;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            b.transact(TX_UNREGISTER, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable t2) {
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    void updateMediaSourceTypeList(int[] types) throws Exception {
        transactIntArray(TX_UPDATE_SOURCE_TYPES, types, false);
    }

    void declareMediaCenterCapability(int[] caps) throws Exception {
        transactIntArray(TX_DECLARE_CAPABILITY, caps, false);
    }

    boolean declareSupportCollectTypes(int[] types) throws Exception {
        return transactIntArray(TX_DECLARE_COLLECT, types, true);
    }

    void updateCurrentSourceType(int type) throws Exception {
        IBinder b = binder;
        IBinder t = token;
        if (b == null || t == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            data.writeInt(type);
            b.transact(TX_UPDATE_CURRENT_SOURCE, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    boolean updateMusicPlaybackState(PlaybackInfoBinder info) throws Exception {
        IBinder b = binder;
        IBinder t = token;
        if (b == null || t == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            data.writeStrongBinder(info);
            b.transact(TX_UPDATE_MUSIC_STATE, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    void updateCurrentProgress(long position) throws Exception {
        IBinder b = binder;
        IBinder t = token;
        if (b == null || t == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            data.writeLong(position);
            b.transact(TX_UPDATE_PROGRESS, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    boolean requestPlay() throws Exception {
        IBinder b = binder;
        IBinder t = token;
        if (b == null || t == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            b.transact(TX_REQUEST_PLAY, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    String queryCurrentFocusClient() {
        IBinder b = binder;
        IBinder t = token;
        if (b == null || t == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            b.transact(TX_QUERY_FOCUS, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private boolean transactIntArray(int code, int[] values, boolean readBoolean)
            throws Exception {
        IBinder b = binder;
        IBinder t = token;
        if (b == null || t == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(t);
            data.writeIntArray(values);
            b.transact(code, data, reply, 0);
            reply.readException();
            return readBoolean && reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    void release() {
        try {
            unregister();
        } catch (Throwable ignored) {
        }
        try {
            if (bound) app.unbindService(connection);
        } catch (Throwable ignored) {
        }
        bound = false;
        binder = null;
        token = null;
        workerThread.quitSafely();
    }

    private void notifyReady(boolean ok, String detail) {
        Callback cb = callback;
        if (cb == null) return;
        main.post(() -> cb.onReady(ok, detail));
    }
}
