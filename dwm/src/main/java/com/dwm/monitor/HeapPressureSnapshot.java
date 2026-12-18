package com.dwm.monitor;

import java.time.Instant;

public record HeapPressureSnapshot(String host,
                                   HeapPressureLevel level,
                                   Double ratio,
                                   long heapUsed,
                                   long heapMax,
                                   boolean blocksReadDispatch,
                                   Instant updatedAt,
                                   String reason) {

    public static HeapPressureSnapshot unknown(String host, String reason, Instant now) {
        return new HeapPressureSnapshot(host, HeapPressureLevel.UNKNOWN, null, 0L, 0L, false, now, reason);
    }
}
