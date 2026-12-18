package com.dwm.common;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.ZoneId;

@Component
public class SystemClockProvider implements ClockProvider {

    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");

    @Override
    public Clock clock() {
        return Clock.system(DEFAULT_ZONE);
    }
}
