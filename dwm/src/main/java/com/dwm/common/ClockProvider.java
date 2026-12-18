package com.dwm.common;

import java.time.Clock;
import java.time.Instant;

public interface ClockProvider {

    Clock clock();

    default Instant now() {
        return clock().instant();
    }
}
