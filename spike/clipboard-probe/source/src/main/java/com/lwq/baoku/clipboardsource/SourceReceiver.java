// PROTOTYPE - throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardsource;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Writes a synthetic fixture into the system clipboard on command, from this app's own
 * UID. It never reads the clipboard: no getPrimaryClip()/hasPrimaryClip() call exists in
 * this module, so a readable value on the collector side cannot have come from here.
 *
 * Round 2 finding: on this device a broadcast-woken (cached/background) process can call
 * setPrimaryClip() without an exception while the primary clipboard does NOT change --
 * "SET_OK" alone therefore proves nothing. {@link SourceActivity} is the foreground
 * variant used when the fixture must actually land; both entries share
 * {@link #writeFixture} so the write path (and its evidence) stays identical.
 *
 * Only tokens matching {@link #FIXTURE} are accepted; anything else is rejected and
 * nothing is written, which keeps a stray broadcast from putting arbitrary text on the
 * user's clipboard.
 */
public class SourceReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.lwq.baoku.clipboardsource.SET_FIXTURE";
    static final String TAG = "M7PROBE_SOURCE";
    static final String LOG_FILE = "source.jsonl";
    static final String LABEL = "M7PROBE";

    /** Exactly a synthetic fixture: fixed prefix, then short ASCII/alnum/underscore body. */
    static final Pattern FIXTURE = Pattern.compile("M7PROBE_[A-Za-z0-9_]{1,64}");

    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        String action = intent == null ? null : intent.getAction();
        String token = intent == null ? null : intent.getStringExtra("token");
        boolean accepted = isFixture(token);

        log(app, head("RECEIVED")
                + s("action", action)
                + s("tokenProvided", String.valueOf(token != null))
                + s("tokenAccepted", String.valueOf(accepted))
                + s("via", "receiver")
                + "}");

        if (!accepted) {
            log(app, head("REJECT") + s("reason", "not_a_fixture_token") + s("via", "receiver") + "}");
            Log.w(TAG, "SET_FIXTURE_REJECTED reason=not_a_fixture_token via=receiver");
            return;
        }
        writeFixture(app, token, "receiver");
    }

    static boolean isFixture(String token) {
        return token != null && FIXTURE.matcher(token).matches();
    }

    /**
     * The single write path. Logs SET_OK / SET_FAIL with the entry point that triggered it,
     * so evidence can tell a broadcast write from a foreground-activity write.
     */
    static void writeFixture(Context ctx, String token, String via) {
        Context app = ctx.getApplicationContext();
        ClipboardManager cm =
                (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            log(app, head("SET_FAIL") + s("reason", "no_clipboard_manager") + s("via", via) + "}");
            Log.e(TAG, "SET_FIXTURE_FAILED reason=no_clipboard_manager via=" + via);
            return;
        }

        String phase = "newPlainText";
        try {
            ClipData clip = ClipData.newPlainText(LABEL, token);
            phase = "setPrimaryClip";
            cm.setPrimaryClip(clip);
            log(app, head("SET_OK") + s("token", token) + s("label", LABEL) + s("via", via) + "}");
            Log.i(TAG, "SET_FIXTURE_OK token=" + token + " via=" + via);
        } catch (Throwable t) {
            log(app, head("SET_FAIL")
                    + s("phase", phase)
                    + s("exceptionClass", t.getClass().getSimpleName())
                    + s("exceptionMessage", String.valueOf(t.getMessage()))
                    + s("via", via)
                    + "}");
            Log.e(TAG, "SET_FIXTURE_FAILED " + t.getClass().getSimpleName() + ": " + t.getMessage() + " via=" + via);
        }
    }

    // ---- tiny JSONL logger --------------------------------------------------
    // Package-private on purpose: SourceActivity shares the same file and format.

    static String head(String event) {
        return "{\"wall\":\"" + iso() + "\""
                + ",\"wallMillis\":" + System.currentTimeMillis()
                + ",\"elapsedRealtime\":" + SystemClock.elapsedRealtime()
                + ",\"event\":\"" + event + "\"";
    }

    static String s(String key, String value) {
        return ",\"" + key + "\":" + (value == null ? "null" : "\"" + escape(value) + "\"");
    }

    private static String iso() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(new Date());
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20 || c > 0x7e) {
                        b.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.toString();
    }

    static void log(Context ctx, String jsonLine) {
        try (FileWriter w = new FileWriter(new File(ctx.getFilesDir(), LOG_FILE), true)) {
            w.write(jsonLine + "\n");
            w.flush();
        } catch (IOException e) {
            Log.e(TAG, "SOURCE_LOG_WRITE_FAILED " + e);
        }
        Log.i(TAG, jsonLine);
    }
}
