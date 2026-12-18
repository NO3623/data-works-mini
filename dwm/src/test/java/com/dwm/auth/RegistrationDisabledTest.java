package com.dwm.auth;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "dwm.auth.register-enabled=false")
@ActiveProfiles("test")
@Transactional
class RegistrationDisabledTest {

    @Autowired
    private AuthService authService;

    @Test
    void registrationIsRejectedWhenDisabled() {
        assertThatThrownBy(() -> authService.register("carol", "Passw0rd!", "Carol"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
    }
}
