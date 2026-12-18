package com.dwm.team;

public enum TeamRole {

    VIEWER(1),
    DEVELOPER(2),
    OWNER(3);

    private final int rank;

    TeamRole(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public static TeamRole from(String value) {
        if (value == null) {
            return null;
        }
        return TeamRole.valueOf(value.trim().toUpperCase());
    }
}
