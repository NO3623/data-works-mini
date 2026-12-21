package com.dwm.security;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamAccessGuardTest {

    @Mock
    private TeamRoleResolver roleResolver;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void platformAdminIsAllowedWithoutTeamMembership() {
        authenticate(new DwmPrincipal(1L, "admin", "ADMIN", "LOCAL"));
        TeamAccessGuard guard = new TeamAccessGuard(roleResolver);

        assertThatCode(() -> guard.require(42L, TeamRole.ADMIN)).doesNotThrowAnyException();
        verifyNoInteractions(roleResolver);
    }

    @Test
    void nonMemberGets404WithNoResourceFields() {
        authenticate(new DwmPrincipal(2L, "outsider", "USER", "LOCAL"));
        when(roleResolver.resolve(2L, 42L)).thenReturn(null);
        TeamAccessGuard guard = new TeamAccessGuard(roleResolver);

        assertThatThrownBy(() -> guard.require(42L, TeamRole.VIEWER))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> {
                    DwmException dwm = (DwmException) ex;
                    assertThat(dwm.getErrorCode()).isEqualTo(ErrorCode.TEAM_RESOURCE_NOT_FOUND);
                    assertThat(dwm.getData()).isNull();
                });
    }

    @Test
    void insufficientTeamRoleGets403() {
        authenticate(new DwmPrincipal(3L, "viewer", "USER", "LOCAL"));
        when(roleResolver.resolve(3L, 42L)).thenReturn(TeamRole.VIEWER);
        TeamAccessGuard guard = new TeamAccessGuard(roleResolver);

        assertThatThrownBy(() -> guard.require(42L, TeamRole.ADMIN))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.TEAM_ROLE_INSUFFICIENT));
    }

    @Test
    void ownerIsAllowed() {
        authenticate(new DwmPrincipal(4L, "owner", "USER", "LOCAL"));
        when(roleResolver.resolve(4L, 42L)).thenReturn(TeamRole.ADMIN);
        TeamAccessGuard guard = new TeamAccessGuard(roleResolver);

        assertThatCode(() -> guard.require(42L, TeamRole.ADMIN)).doesNotThrowAnyException();
    }

    @Test
    void testerCanExecuteButCannotManageAssets() {
        authenticate(new DwmPrincipal(5L, "tester", "USER", "LOCAL"));
        when(roleResolver.resolve(5L, 42L)).thenReturn(TeamRole.TESTER);
        TeamAccessGuard guard = new TeamAccessGuard(roleResolver);

        assertThatCode(() -> guard.require(42L, TeamRole.VIEWER)).doesNotThrowAnyException();
        assertThatCode(() -> guard.require(42L, TeamRole.TESTER)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.require(42L, TeamRole.DEVELOPER))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.TEAM_ROLE_INSUFFICIENT));
    }

    @Test
    void developerCanManageAssetsButNotTeam() {
        authenticate(new DwmPrincipal(6L, "developer", "USER", "LOCAL"));
        when(roleResolver.resolve(6L, 42L)).thenReturn(TeamRole.DEVELOPER);
        TeamAccessGuard guard = new TeamAccessGuard(roleResolver);

        assertThatCode(() -> guard.require(42L, TeamRole.DEVELOPER)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.require(42L, TeamRole.ADMIN))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.TEAM_ROLE_INSUFFICIENT));
    }

    private static void authenticate(DwmPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
