// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Exported read trigger. The point is that receiving this broadcast must NOT bring the
 * activity up: the process is woken (or already alive in the background) and the read is
 * attempted exactly as an ordinary background app would try it.
 */
public class ProbeReadReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.lwq.baoku.clipboardprobe.READ";

    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        String action = intent == null ? null : intent.getAction();
        String rawNote = intent == null ? null : intent.getStringExtra("note");
        // The note is only echoed when it is a fixture token; anything else is redacted
        // so an external broadcast cannot smuggle text into the log.
        String note = rawNote != null && rawNote.startsWith(ClipReader.FIXTURE_PREFIX)
                ? rawNote
                : ClipReader.REDACTED;

        ProbeState.broadcastCount++;
        ProbeLog.write(app, ProbeLog.k("event", "BROADCAST_RECEIVED")
                + "," + ProbeLog.k("action", action == null ? "null" : action)
                + "," + ProbeLog.k("note", note)
                + "," + ProbeLog.b("resumed", ProbeState.resumed)
                + "," + ProbeLog.b("hasFocus", ProbeState.hasFocus));

        String summary = ClipReader.read(app, "BROADCAST_READ");
        ProbeState.lastBroadcastSummary = summary;
        // Distinct tag line so `adb logcat` evidence can find the result without parsing JSON.
        Log.i(ProbeLog.TAG, "BROADCAST_READ_RESULT " + summary);
    }
}
