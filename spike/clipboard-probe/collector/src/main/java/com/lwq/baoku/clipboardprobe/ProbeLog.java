// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardprobe;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Append-only JSONL log in the collector's private files dir.
 *
 * Every line is one observation with wall time, elapsedRealtime, the event name and
 * the lifecycle state at that moment. Hand-rolled JSON keeps the probe dependency-free;
 * the only untrusted value that ever reaches a line is a M7PROBE_ fixture token, and
 * {@link #k} escapes it anyway.
 */
final class ProbeLog {

    static final String TAG = "M7PROBE";
    static final String FILE_NAME = "probe.jsonl";

    private static final Object LOCK = new Object();
    private static long seqCounter = 0L;

    private ProbeLog() {}

    static File file(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    static String nowIso() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(new Date());
    }

    /** Writes one line; {@code body} is a comma-separated list of k()/b()/n() fragments. */
    static void write(Context ctx, String body) {
        synchronized (LOCK) {
            seqCounter++;
            StringBuilder line = new StringBuilder(384);
            line.append("{\"seq\":").append(seqCounter)
                .append(",\"wall\":\"").append(nowIso()).append('"')
                .append(",\"wallMillis\":").append(System.currentTimeMillis())
                .append(",\"elapsedRealtime\":").append(SystemClock.elapsedRealtime());
            if (body != null && !body.isEmpty()) {
                line.append(',').append(body);
            }
            line.append("}\n");
            String text = line.toString();
            try (FileWriter w = new FileWriter(file(ctx), true)) {
                w.write(text);
                w.flush();
            } catch (IOException e) {
                Log.e(TAG, "PROBE_LOG_WRITE_FAILED " + e);
            }
            // Mirror to logcat: the adb-side evidence must not depend on run-as working.
            Log.i(TAG, text.trim());
        }
    }

    // ---- JSON fragments -----------------------------------------------------

    static String k(String key, String value) {
        return '"' + key + "\":" + quote(value);
    }

    static String b(String key, boolean value) {
        return '"' + key + "\":" + value;
    }

    static String n(String key, long value) {
        return '"' + key + "\":" + value;
    }

    private static String quote(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder(s.length() + 8);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20 || c > 0x7e) {
                        out.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
    }

    // ---- reading back (UI + evidence) ---------------------------------------

    static List<String> tail(Context ctx, int maxLines) {
        List<String> all = new ArrayList<>();
        File f = file(ctx);
        if (!f.exists()) {
            return all;
        }
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                all.add(line);
            }
        } catch (IOException e) {
            all.add("{\"error\":\"read_failed\",\"detail\":\"" + e + "\"}");
        }
        int from = Math.max(0, all.size() - maxLines);
        return all.subList(from, all.size());
    }

    static int lineCount(Context ctx) {
        File f = file(ctx);
        if (!f.exists()) {
            return 0;
        }
        int count = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            while (r.readLine() != null) {
                count++;
            }
        } catch (IOException ignored) {
            return -1;
        }
        return count;
    }
}
