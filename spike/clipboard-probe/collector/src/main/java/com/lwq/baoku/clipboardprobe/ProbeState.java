// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
package com.lwq.baoku.clipboardprobe;

/**
 * Process-wide probe state, written from the main thread (lifecycle) and read by the
 * exported receiver, which may run on a different thread of the same process.
 */
final class ProbeState {

    static volatile boolean resumed = false;
    static volatile boolean hasFocus = false;
    static volatile boolean listenerRegistered = false;

    static volatile String lastSummary = "(no read yet)";
    static volatile String lastEvent = "(none)";
    static volatile long lastReadElapsed = -1;

    static volatile String lastBroadcastSummary = "(no broadcast yet)";
    static volatile int broadcastCount = 0;

    private ProbeState() {}
}
