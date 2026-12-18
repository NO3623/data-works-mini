package com.dwm.connection;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcUrlValidatorTest {

    private final DwmProperties properties = new DwmProperties();
    private final JdbcUrlValidator validator = new JdbcUrlValidator(properties);

    @Test
    void rejectsNonHive2Protocol() {
        assertThatThrownBy(() -> validator.validate("jdbc:postgresql://127.0.0.1:5432/dwm"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.INVALID_JDBC_URL));
    }

    @Test
    void rejectsHostOutsideWhitelist() {
        assertThatThrownBy(() -> validator.validate("jdbc:hive2://evil.example.com:10000/default"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.HOST_NOT_ALLOWED));
    }

    @Test
    void rejectsEmbeddedCredentials() {
        assertThatThrownBy(() -> validator.validate("jdbc:hive2://user:pass@127.0.0.1:10000/default"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.INVALID_JDBC_URL));
    }

    @Test
    void rejectsSensitiveUrlParameter() {
        assertThatThrownBy(() -> validator.validate("jdbc:hive2://127.0.0.1:10000/default;password=secret"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.INVALID_JDBC_URL));
    }

    @Test
    void extractsClusterRefAndDefaultsMissingPort() {
        JdbcUrlValidator.ValidatedUrl explicit =
                validator.validate("jdbc:hive2://host.docker.internal:10000/default");
        assertThat(explicit.clusterRef()).isEqualTo("host.docker.internal:10000");

        JdbcUrlValidator.ValidatedUrl defaultPort = validator.validate("jdbc:hive2://127.0.0.1/default");
        assertThat(defaultPort.clusterRef()).isEqualTo("127.0.0.1:10000");
    }

    @Test
    void sanitizesLegacyUrlParameters() {
        String sanitized = validator.sanitize("jdbc:hive2://127.0.0.1:10000/default;password=secret;foo=bar");
        assertThat(sanitized).contains("password=***");
        assertThat(sanitized).doesNotContain("secret");
    }
}
