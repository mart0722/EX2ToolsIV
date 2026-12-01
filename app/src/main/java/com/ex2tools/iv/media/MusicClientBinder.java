package com.ex2tools.iv.media;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Callback object registered as a music source in Ecarx MediaCenter.
 * Steering-wheel media buttons arrive here as binder transactions.
 */
final class MusicClientBinder extends Binder {

    interface Listener {
        void onPlay();

        void onPause();

        void onNext();

        void onPrevious();

        void onForward(boolean forward);

        void onRewind(boolean rewind);

        void onExit();

        long position();

        PlaybackInfoBinder info();
    }

    private static final String DESCRIPTOR = "ecarx.xsf.mediacenter.IMusicClient";

    private final Listener listener;

    MusicClientBinder(Listener listener) {
        this.listener = listener;
        attachInterface(null, DESCRIPTOR);
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            return super.onTransact(code, data, reply, flags);
        }
        data.enforceInterface(DESCRIPTOR);
        switch (code) {
            case 1:
                listener.onPlay();
                return intReply(reply, true);
            case 2:
                listener.onPause();
                return intReply(reply, true);
            case 3:
                listener.onNext();
                return intReply(reply, true);
            case 4:
                listener.onPrevious();
                return intReply(reply, true);
            case 5:
                listener.onForward(true);
                return intReply(reply, true);
            case 6:
                listener.onRewind(true);
                return intReply(reply, true);
            case 7:   // onLoopModeChange
                data.readInt();
                return intReply(reply, true);
            case 8:   // onSourceSelected
                if (data.readInt() == 6) listener.onPlay();
                return intReply(reply, true);
            case 9:   // onMediaSelected
                data.readInt();
                return intReply(reply, true);
            case 10:  // getMusicPlaybackInfo
                reply.writeNoException();
                reply.writeStrongBinder(listener.info());
                return true;
            case 11:  // getMediaSourceTypeList
                reply.writeNoException();
                reply.writeIntArray(new int[]{6});
                return true;
            case 12:  // getCurrentSourceType
                reply.writeNoException();
                reply.writeInt(6);
                return true;
            case 13:  // getCurrentProgress
                reply.writeNoException();
                reply.writeLong(listener.position());
                return true;
            case 14:  // getPlaylist
                data.readInt();
                reply.writeNoException();
                reply.writeTypedList(null);
                return true;
            case 15:  // onCollect
                data.readInt();
                data.readInt();
                return intReply(reply, false);
            case 16:  // onDownload
                data.readInt();
                data.readInt();
                return intReply(reply, false);
            case 17:  // onSourceChanged
                data.readInt();
                data.readString();
                return intReply(reply, true);
            case 18:  // onReplay
                listener.onPlay();
                return intReply(reply, true);
            case 19:  // onPlayRecommend
                data.readStrongBinder();
                return intReply(reply, true);
            case 20:  // onCancelRecommend
                data.readStrongBinder();
                return intReply(reply, true);
            case 21:  // onMediaSelectedPlay
                data.readInt();
                data.readString();
                listener.onPlay();
                return intReply(reply, true);
            case 22:  // onMediaForward
                listener.onForward(data.readInt() != 0);
                return intReply(reply, true);
            case 23:  // onMediaRewind
                listener.onRewind(data.readInt() != 0);
                return intReply(reply, true);
            case 24:  // onMediaQualityChange
                data.readInt();
                return intReply(reply, true);
            case 25:  // onMediaCenterFocusChanged
                data.readString();
                reply.writeNoException();
                return true;
            case 26:  // onExit
                listener.onExit();
                return intReply(reply, true);
            case 27:  // selectListMediaPlay
                data.readInt();
                data.readInt();
                data.readString();
                return intReply(reply, true);
            case 28:  // getContentList
                reply.writeNoException();
                reply.writeTypedList(null);
                return true;
            case 29:  // getMultiMediaList
                data.createIntArray();
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 30:  // ctrlPlayMediaList
                data.readInt();
                listener.onPlay();
                return intReply(reply, true);
            case 31:  // ctrlPauseMediaList
                data.readInt();
                listener.onPause();
                return intReply(reply, true);
            case 32:  // ctrlCollect
                data.readInt();
                data.readInt();
                return intReply(reply, false);
            case 33:  // operationType
                data.readInt();
                reply.writeNoException();
                return true;
            case 34:  // ctrlCollectByUUID
                data.readInt();
                data.readString();
                data.readInt();
                reply.writeNoException();
                return true;
            case 35:  // onSearchMusic
                data.readString();
                data.readString();
                data.readInt();
                data.readInt();
                data.readInt();
                data.readStrongBinder();
                reply.writeNoException();
                return true;
            default:
                return super.onTransact(code, data, reply, flags);
        }
    }

    private static boolean intReply(Parcel reply, boolean value) {
        reply.writeNoException();
        reply.writeInt(value ? 1 : 0);
        return true;
    }
}
