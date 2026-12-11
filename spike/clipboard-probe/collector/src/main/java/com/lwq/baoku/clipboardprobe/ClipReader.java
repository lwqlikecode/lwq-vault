// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardprobe;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;

/**
 * The single read path used by every probe entry point (listener, lifecycle, manual
 * button, exported broadcast).
 *
 * Redaction contract: a clip whose item-0 text does not start with {@link #FIXTURE_PREFIX}
 * is reported as {@link #REDACTED} and nothing else about it is recorded — no length,
 * no hash, no preview, no label. The probe only ever writes synthetic M7PROBE_ values,
 * but a real user clipboard may be present during the run and must not leak into logs
 * or the UI.
 */
final class ClipReader {

    static final String FIXTURE_PREFIX = "M7PROBE_";
    /** Label the source app stamps on every fixture clip; comparing it proves which app owns
     *  the primary clip without ever touching (or logging) the clip text. */
    static final String PROBE_LABEL = "M7PROBE";
    static final String REDACTED = "NON_FIXTURE_REDACTED";

    private static ClipboardManager.OnPrimaryClipChangedListener listener;

    private ClipReader() {}

    /** Registers the process-wide listener once; safe to call from Application.onCreate. */
    static synchronized void registerListener(Context ctx) {
        if (ProbeState.listenerRegistered) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        ClipboardManager cm =
                (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            ProbeLog.write(app, ProbeLog.k("event", "LISTENER_REGISTER_FAILED")
                    + "," + ProbeLog.k("reason", "no ClipboardManager"));
            return;
        }
        listener = () -> read(app, "LISTENER_CLIP_CHANGED");
        cm.addPrimaryClipChangedListener(listener);
        ProbeState.listenerRegistered = true;
        ProbeLog.write(app, ProbeLog.k("event", "LISTENER_REGISTERED")
                + "," + ProbeLog.b("resumed", ProbeState.resumed)
                + "," + ProbeLog.b("hasFocus", ProbeState.hasFocus));
    }

    /**
     * Reads the primary clip once and appends one JSONL observation.
     *
     * @return a one-line human summary (already redacted) for the UI and logcat.
     */
    static String read(Context ctx, String event) {
        final Context app = ctx.getApplicationContext();
        StringBuilder body = new StringBuilder(640);
        body.append(ProbeLog.k("event", event))
            .append(',').append(ProbeLog.b("resumed", ProbeState.resumed))
            .append(',').append(ProbeLog.b("hasFocus", ProbeState.hasFocus))
            .append(',').append(ProbeLog.b("listenerRegistered", ProbeState.listenerRegistered));

        boolean hasPrimaryClip = false;
        boolean clipNull = true;
        int mimeCount = 0;
        int itemCount = -1;
        String mimeTypes = "";
        String label = "REDACTED";
        boolean labelIsProbe = false;
        String itemKinds = "";
        String token = REDACTED;
        String exceptionClass = "none";
        String exceptionMessage = "";
        String exceptionPhase = "";

        ClipboardManager cm =
                (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        String phase = "getSystemService";
        try {
            if (cm == null) {
                throw new IllegalStateException("ClipboardManager unavailable");
            }
            phase = "hasPrimaryClip";
            hasPrimaryClip = cm.hasPrimaryClip();

            phase = "getPrimaryClip";
            ClipData clip = cm.getPrimaryClip();
            clipNull = (clip == null);

            if (clip != null) {
                ClipDescription desc = clip.getDescription();
                if (desc != null) {
                    mimeCount = desc.getMimeTypeCount();
                    StringBuilder mimes = new StringBuilder();
                    for (int i = 0; i < mimeCount; i++) {
                        if (i > 0) {
                            mimes.append('|');
                        }
                        mimes.append(desc.getMimeType(i));
                    }
                    mimeTypes = mimes.toString();
                    CharSequence rawLabel = desc.getLabel();
                    if (rawLabel != null) {
                        String l = rawLabel.toString();
                        // labelIsProbe distinguishes "the source app's clip is on the primary
                        // clipboard" from "some other app's clip is there" without logging text.
                        labelIsProbe = PROBE_LABEL.equals(l);
                        if (l.startsWith(FIXTURE_PREFIX)) {
                            label = l;
                        }
                    }
                }
                itemCount = clip.getItemCount();
                StringBuilder kinds = new StringBuilder();
                for (int i = 0; i < itemCount; i++) {
                    if (i > 0) {
                        kinds.append('|');
                    }
                    ClipData.Item item = clip.getItemAt(i);
                    if (item == null) {
                        kinds.append("null");
                        continue;
                    }
                    if (item.getText() != null) {
                        kinds.append("text");
                    }
                    if (item.getHtmlText() != null) {
                        kinds.append(kinds.length() > 0 ? "+html" : "html");
                    }
                    if (item.getUri() != null) {
                        kinds.append(kinds.length() > 0 ? "+uri" : "uri");
                    }
                    if (item.getIntent() != null) {
                        kinds.append(kinds.length() > 0 ? "+intent" : "intent");
                    }
                    if (kinds.length() == 0) {
                        kinds.append("empty");
                    }
                }
                itemKinds = kinds.toString();

                if (itemCount > 0) {
                    ClipData.Item first = clip.getItemAt(0);
                    CharSequence text = first == null ? null : first.getText();
                    if (text == null) {
                        // A non-text clip cannot contain the fixture; do not inspect it further.
                        token = "NO_TEXT_ITEM";
                    } else {
                        String s = text.toString();
                        token = s.startsWith(FIXTURE_PREFIX) ? s : REDACTED;
                    }
                } else {
                    token = "NO_ITEMS";
                }
            }
        } catch (Throwable t) {
            // SecurityException is the interesting case (background read denial), but
            // anything else must also be recorded with its type and message.
            exceptionClass = t.getClass().getSimpleName();
            String msg = t.getMessage();
            exceptionMessage = msg == null ? "" : msg;
            exceptionPhase = phase;
        }

        body.append(',').append(ProbeLog.b("hasPrimaryClip", hasPrimaryClip))
            .append(',').append(ProbeLog.b("clipNull", clipNull))
            .append(',').append(ProbeLog.k("mimeTypes", mimeTypes))
            .append(',').append(ProbeLog.n("mimeCount", mimeCount))
            .append(',').append(ProbeLog.n("itemCount", itemCount))
            .append(',').append(ProbeLog.k("itemKinds", itemKinds))
            .append(',').append(ProbeLog.k("label", label))
            .append(',').append(ProbeLog.b("labelIsProbe", labelIsProbe))
            .append(',').append(ProbeLog.k("token", token))
            .append(',').append(ProbeLog.k("exceptionClass", exceptionClass))
            .append(',').append(ProbeLog.k("exceptionMessage", exceptionMessage));
        if (!exceptionPhase.isEmpty()) {
            body.append(',').append(ProbeLog.k("exceptionPhase", exceptionPhase));
        }

        String summary = event
                + " | hasPrimaryClip=" + hasPrimaryClip
                + " clip=" + (clipNull ? "null" : "present")
                + " items=" + itemCount
                + " mime=" + (mimeTypes.isEmpty() ? "-" : mimeTypes)
                + " labelIsProbe=" + labelIsProbe
                + " token=" + token
                + ("none".equals(exceptionClass)
                    ? ""
                    : " EX=" + exceptionClass + "(" + exceptionPhase + "): " + exceptionMessage);

        if (!"none".equals(exceptionClass)) {
            body.append(',').append(ProbeLog.k("summary", summary));
        }
        ProbeLog.write(app, body.toString());

        ProbeState.lastSummary = summary;
        ProbeState.lastEvent = event;
        ProbeState.lastReadElapsed = android.os.SystemClock.elapsedRealtime();
        return summary;
    }
}
