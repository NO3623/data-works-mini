package com.dwm.team;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;

public enum TeamRole {

    VIEWER(1),
    TESTER(2),
    DEVELOPER(3),
    ADMIN(4);

    private final int rank;

    TeamRole(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public static TeamRole from(String value) {
        if (value == null || value.isBlank()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "团队角色不能为空");
        }
        try {
            return TeamRole.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "无效的团队角色：" + value);
        }
    }
}
