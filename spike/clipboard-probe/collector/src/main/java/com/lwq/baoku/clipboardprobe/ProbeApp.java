// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardprobe;

import android.app.Application;

/**
 * Registers the clipboard listener at process start, so the listener is live even when
 * no activity exists in the process (e.g. after HOME, or when only the exported
 * receiver has woken the process).
 */
public class ProbeApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        ProbeLog.write(this, ProbeLog.k("event", "PROCESS_ON_CREATE")
                + "," + ProbeLog.n("pid", android.os.Process.myPid())
                + "," + ProbeLog.n("uid", android.os.Process.myUid())
                + "," + ProbeLog.k("logFile", ProbeLog.file(this).getAbsolutePath()));
        ClipReader.registerListener(this);
    }
}
