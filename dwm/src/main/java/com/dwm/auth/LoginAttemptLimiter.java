package com.dwm.auth;

import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class LoginAttemptLimiter {

    private final DwmProperties properties;
    private final ClockProvider clockProvider;
    private final Map<String, Attempt> failures = new ConcurrentHashMap<>();

    public LoginAttemptLimiter(DwmProperties properties, ClockProvider clockProvider) {
        this.properties = properties;
        this.clockProvider = clockProvider;
    }

    public void ensureAllowed(String username) {
        int maxFailures = properties.getAuth().getLoginMaxFailures();
        if (maxFailures <= 0) {
            return;
        }
        String key = normalize(username);
        Attempt attempt = failures.get(key);
        if (attempt == null) {
            return;
        }
        long windowMillis = properties.getAuth().getLoginFailureWindowSec() * 1000L;
        long elapsed = clockProvider.now().toEpochMilli() - attempt.firstFailureAt.toEpochMilli();
        if (elapsed > windowMillis) {
            failures.remove(key);
            return;
        }
        if (attempt.count >= maxFailures) {
            throw new DwmException(ErrorCode.RATE_LIMITED, "登录失败次数过多，请稍后再试");
        }
    }

    public void recordFailure(String username) {
        if (properties.getAuth().getLoginMaxFailures() <= 0) {
            return;
        }
        String key = normalize(username);
        failures.compute(key, (k, existing) -> {
            Instant now = clockProvider.now();
            long windowMillis = properties.getAuth().getLoginFailureWindowSec() * 1000L;
            if (existing == null || now.toEpochMilli() - existing.firstFailureAt.toEpochMilli() > windowMillis) {
                return new Attempt(1, now);
            }
            return new Attempt(existing.count + 1, existing.firstFailureAt);
        });
    }

    public void clear(String username) {
        failures.remove(normalize(username));
    }

    private String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private record Attempt(int count, Instant firstFailureAt) {
    }
}
