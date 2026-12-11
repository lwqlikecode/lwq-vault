// PROTOTYPE - throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardsource;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

/**
 * Foreground entry point for the fixture injector.
 *
 * Why this exists: on HyperOS 4 / Android 17 a broadcast-woken (cached) process can call
 * ClipboardManager.setPrimaryClip() with no exception while the primary clipboard stays
 * untouched (see {@link SourceReceiver}). The probe therefore needs one write path that is
 * genuinely foreground-visible; it still only writes -- there is no read call anywhere in
 * this module.
 *
 * The write happens on first window focus, which is the closest observable moment to "a
 * foreground app copies something", and is logged with via=activity-focus so evidence can
 * attribute the write.
 */
public class SourceActivity extends Activity {

    private static final String TAG = SourceReceiver.TAG;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String token;
    private boolean written;

    private final Runnable fallbackWrite = new Runnable() {
        @Override
        public void run() {
            write("activity-resume-fallback");
        }
    };

    private final Runnable finishSelf = new Runnable() {
        @Override
        public void run() {
            SourceReceiver.log(getApplicationContext(),
                    SourceReceiver.head("ACTIVITY_FINISH") + SourceReceiver.s("via", "activity") + "}");
            finish();
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        String raw = getIntent() == null ? null : getIntent().getStringExtra("token");
        token = SourceReceiver.isFixture(raw) ? raw : null;

        TextView label = new TextView(this);
        label.setGravity(Gravity.CENTER);
        label.setText("M7 fixture injector (write-only)\n" + (token == null ? "REJECTED" : token));
        setContentView(label);

        SourceReceiver.log(this, SourceReceiver.head("ACTIVITY_ON_CREATE")
                + SourceReceiver.s("tokenAccepted", String.valueOf(token != null))
                + SourceReceiver.s("via", "activity") + "}");

        if (token == null) {
            SourceReceiver.log(this, SourceReceiver.head("REJECT")
                    + SourceReceiver.s("reason", "not_a_fixture_token")
                    + SourceReceiver.s("via", "activity") + "}");
            Log.w(TAG, "SET_FIXTURE_REJECTED reason=not_a_fixture_token via=activity");
            handler.postDelayed(finishSelf, 200);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SourceReceiver.log(this, SourceReceiver.head("ACTIVITY_ON_RESUME")
                + SourceReceiver.s("via", "activity") + "}");
        // If focus never arrives (odd ROM behaviour), still write once from a resumed,
        // visible window, and record which path did it.
        handler.postDelayed(fallbackWrite, 2000);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            write("activity-focus");
        }
    }

    private void write(String via) {
        if (written || token == null) {
            return;
        }
        written = true;
        handler.removeCallbacks(fallbackWrite);
        SourceReceiver.writeFixture(this, token, via);
        handler.postDelayed(finishSelf, 500);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
