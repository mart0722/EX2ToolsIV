package com.ex2tools.iv.media;

import android.app.PendingIntent;
import android.net.Uri;
import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Remote view of one track. The MediaCenter process calls these getters over
 * binder; transaction codes follow ecarx.xsf.mediacenter.IMusicPlaybackInfo.
 */
final class PlaybackInfoBinder extends Binder {

    private static final String DESCRIPTOR =
            "ecarx.xsf.mediacenter.IMusicPlaybackInfo";

    private final String ownerPackage;
    private String title = "";
    private String artist = "";
    private String album = "";
    private String appName = "";
    private String appIcon;
    private String uuid = "";
    private String mediaType = "music";
    private long duration;
    private int status;
    private Uri artwork;

    PlaybackInfoBinder(String ownerPackage) {
        this.ownerPackage = ownerPackage;
        attachInterface(null, DESCRIPTOR);
    }

    void setTitle(String value) {
        title = value == null ? "" : value;
    }

    void setArtist(String value) {
        artist = value == null ? "" : value;
    }

    void setAlbum(String value) {
        album = value == null ? "" : value;
    }

    void setAppName(String value) {
        appName = value == null ? "" : value;
    }

    void setAppIcon(String value) {
        appIcon = value;
    }

    void setUuid(String value) {
        uuid = value == null ? "" : value;
    }

    void setDuration(long value) {
        duration = Math.max(0L, value);
    }

    void setStatus(int value) {
        status = value;
    }

    void setArtwork(Uri value) {
        artwork = value;
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            return super.onTransact(code, data, reply, flags);
        }
        data.enforceInterface(DESCRIPTOR);
        switch (code) {
            case 1:   // getLaunchIntent
                reply.writeNoException();
                writePendingIntent(reply, null);
                return true;
            case 2:
                reply.writeNoException();
                reply.writeString(title);
                return true;
            case 3:
                reply.writeNoException();
                reply.writeString(artist);
                return true;
            case 4:
                reply.writeNoException();
                reply.writeString(album);
                return true;
            case 5:   // radioFrequency
                reply.writeNoException();
                reply.writeString(null);
                return true;
            case 6:   // radioStationName
                reply.writeNoException();
                reply.writeString(null);
                return true;
            case 7:
                reply.writeNoException();
                reply.writeLong(duration);
                return true;
            case 8:
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 9:
                reply.writeNoException();
                reply.writeInt(6);
                return true;
            case 10:  // mediaPath
                reply.writeNoException();
                writeUri(reply, null);
                return true;
            case 11:
                reply.writeNoException();
                reply.writeInt(status);
                return true;
            case 12:  // lyricContent
                reply.writeNoException();
                reply.writeString("");
                return true;
            case 13:  // lyric
                reply.writeNoException();
                writeUri(reply, null);
                return true;
            case 14:  // currentLyricSentence
                reply.writeNoException();
                reply.writeString("");
                return true;
            case 15:  // previousArtwork
                reply.writeNoException();
                writeUri(reply, null);
                return true;
            case 16:  // artwork
                reply.writeNoException();
                writeUri(reply, artwork);
                return true;
            case 17:  // nextArtwork
                reply.writeNoException();
                writeUri(reply, null);
                return true;
            case 18:  // loopMode
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 19:  // radioMode
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 20:  // isSupportCollect
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 21:  // isCollected
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 22:  // isSupportDownload
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 23:  // isDownloaded
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 24:
                reply.writeNoException();
                reply.writeString(uuid);
                return true;
            case 25:
                reply.writeNoException();
                reply.writeString(appName);
                return true;
            case 26:
                reply.writeNoException();
                reply.writeString(appIcon);
                return true;
            case 27:
                reply.writeNoException();
                reply.writeString(ownerPackage);
                return true;
            case 28:  // isSupportLoopModeSwitch
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 29:  // isSupportVrCtrlPlayStatus
                reply.writeNoException();
                reply.writeInt(1);
                return true;
            case 30:
                reply.writeNoException();
                reply.writeString(ownerPackage + "-play-list-common");
                return true;
            case 31:  // vip
                reply.writeNoException();
                reply.writeInt(-1);
                return true;
            case 32:  // playingMediaListType
                reply.writeNoException();
                reply.writeInt(-1);
                return true;
            case 33:  // playerIntent
                reply.writeNoException();
                writePendingIntent(reply, null);
                return true;
            case 34:  // displayId
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case 35:  // mediaType
                reply.writeNoException();
                reply.writeString(mediaType);
                return true;
            default:
                return super.onTransact(code, data, reply, flags);
        }
    }

    private static void writeUri(Parcel parcel, Uri uri) {
        if (uri == null) {
            parcel.writeInt(0);
        } else {
            parcel.writeInt(1);
            uri.writeToParcel(parcel, 1);
        }
    }

    private static void writePendingIntent(Parcel parcel, PendingIntent intent) {
        // PendingIntent.writeToParcel() declares RemoteException; the MVP does
        // not need launch/player intents, so always write null.
        parcel.writeInt(0);
    }
}
