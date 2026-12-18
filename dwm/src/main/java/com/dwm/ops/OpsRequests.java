package com.dwm.ops;

public final class OpsRequests {

    private OpsRequests() {
    }

    public record OpsActionRequest(String action, Boolean confirm, String note, String target) {
    }
}
