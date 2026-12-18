package com.dwm.connection;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class ReencryptState {

    private final AtomicBoolean active = new AtomicBoolean(false);

    public boolean tryStart() {
        return active.compareAndSet(false, true);
    }

    public void finish() {
        active.set(false);
    }

    public boolean isActive() {
        return active.get();
    }
}
