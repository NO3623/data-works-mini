package com.dwm.catalog;

public final class CatalogRequests {

    private CatalogRequests() {
    }

    public record SampleRequest(Integer limit) {
    }
}
