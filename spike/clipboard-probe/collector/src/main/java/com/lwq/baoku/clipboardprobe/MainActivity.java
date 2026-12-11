// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardprobe;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Human-readable mirror of the log: shows the live lifecycle state plus the tail of the
 * JSONL file, so a run can be eyeballed on the device without adb. Everything shown here
 * went through {@link ClipReader}'s redaction already.
 */
public class MainActivity extends Activity {

    private TextView statusView;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ProbeLog.write(this, ProbeLog.k("event", "ACTIVITY_ON_CREATE")
                + "," + ProbeLog.b("resumed", ProbeState.resumed)
                + "," + ProbeLog.b("hasFocus", ProbeState.hasFocus));
        setContentView(buildUi());
        // Read once on create so step A (fixture present before launch) is observable
        // even if onResume ordering differs on this ROM.
        ClipReader.read(this, "ON_CREATE_READ");
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ProbeState.resumed = true;
        ProbeLog.write(this, ProbeLog.k("event", "ACTIVITY_ON_RESUME")
                + "," + ProbeLog.b("resumed", true)
                + "," + ProbeLog.b("hasFocus", ProbeState.hasFocus));
        ClipReader.read(this, "ON_RESUME_READ");
        handler.removeCallbacks(refresher);
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        // Deliberately no clipboard read here: a read while losing focus would be
        // ambiguous evidence. Lifecycle state is all that is recorded.
        ProbeState.resumed = false;
        ProbeLog.write(this, ProbeLog.k("event", "ACTIVITY_ON_PAUSE")
                + "," + ProbeLog.b("resumed", false)
                + "," + ProbeLog.b("hasFocus", ProbeState.hasFocus));
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        ProbeState.hasFocus = hasFocus;
        ProbeLog.write(this, ProbeLog.k("event", "WINDOW_FOCUS_CHANGED")
                + "," + ProbeLog.b("resumed", ProbeState.resumed)
                + "," + ProbeLog.b("hasFocus", hasFocus));
        if (hasFocus) {
            ClipReader.read(this, "ON_WINDOW_FOCUS_GAINED_READ");
            refresh();
        }
    }

    @Override
    protected void onDestroy() {
        ProbeLog.write(this, ProbeLog.k("event", "ACTIVITY_ON_DESTROY")
                + "," + ProbeLog.b("resumed", ProbeState.resumed)
                + "," + ProbeLog.b("hasFocus", ProbeState.hasFocus));
        handler.removeCallbacks(refresher);
        super.onDestroy();
    }

    private ScrollView buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("M7 CLIPBOARD PROBE — PROTOTYPE (throwaway)");
        title.setTypeface(Typeface.DEFAULT_BOLD);
        column.addView(title);

        Button manual = new Button(this);
        manual.setText("MANUAL_READ (read clipboard now)");
        manual.setOnClickListener(v -> {
            ClipReader.read(this, "MANUAL_READ");
            refresh();
        });
        column.addView(manual);

        statusView = new TextView(this);
        statusView.setTypeface(Typeface.MONOSPACE);
        statusView.setTextSize(10.5f);
        statusView.setTextIsSelectable(true);
        column.addView(statusView,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

        scroll.addView(column);
        return scroll;
    }

    private void refresh() {
        if (statusView == null) {
            return;
        }
        StringBuilder sb = new StringBuilder(1536);
        sb.append("pkg   : ").append(getPackageName()).append('\n');
        sb.append("pid   : ").append(android.os.Process.myPid())
          .append("   uid: ").append(android.os.Process.myUid()).append('\n');
        sb.append("resumed: ").append(ProbeState.resumed)
          .append("   hasFocus: ").append(ProbeState.hasFocus).append('\n');
        sb.append("listener registered: ").append(ProbeState.listenerRegistered).append('\n');
        sb.append("last event: ").append(ProbeState.lastEvent).append('\n');
        sb.append("last read : ").append(ProbeState.lastSummary).append('\n');
        sb.append("broadcast reads: ").append(ProbeState.broadcastCount)
          .append("   last: ").append(ProbeState.lastBroadcastSummary).append('\n');
        sb.append("log file  : ").append(ProbeLog.file(this).getAbsolutePath()).append('\n');
        sb.append("log lines : ").append(ProbeLog.lineCount(this)).append("\n\n");
        sb.append("--- last 12 log lines (already redacted) ---\n");
        List<String> tail = ProbeLog.tail(this, 12);
        for (String line : tail) {
            sb.append(line).append('\n');
        }
        statusView.setText(sb.toString());
    }
}
