package com.dwm.execution;

import com.dwm.config.DwmProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Optional Hive ParseDriver syntax check.
 *
 * <p>The driver jar is loaded in an isolated classloader (platform parent, so JDK modules
 * such as java.sql are visible but application classes are not) so its bundled
 * slf4j/logging stack cannot collide with the application's Logback. If the jar is
 * absent or the parser cannot be invoked reliably, callers must fall back to the
 * conservative lexical parser. A real parse failure is fail-closed: callers reject
 * the script with INVALID_SQL and emit a CROSS_TEAM_ACCESS_DENIED audit record.</p>
 */
@Component
public class HiveParseDriverValidator {

    public static final String MODE_VALIDATED = "PARSEDRIVER_VALIDATED";
    public static final String MODE_FALLBACK = "LEXICAL_FALLBACK";

    private static final Logger log = LoggerFactory.getLogger(HiveParseDriverValidator.class);

    private final DwmProperties properties;
    private volatile ClassLoader isolatedLoader;
    private volatile boolean unavailable;

    public HiveParseDriverValidator(DwmProperties properties) {
        this.properties = properties;
    }

    public Result validate(List<String> statements) {
        if (statements == null || statements.isEmpty()) {
            return new Result(MODE_FALLBACK, null);
        }
        if (unavailable) {
            return new Result(MODE_FALLBACK, null);
        }
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            ClassLoader loader = isolatedLoader();
            Class<?> parseDriverClass = Class.forName("org.apache.hive.ql.parse.ParseDriver", true, loader);
            Object parser = parseDriverClass.getDeclaredConstructor().newInstance();
            Method parse = parseDriverClass.getMethod("parse", String.class);
            Thread.currentThread().setContextClassLoader(loader);
            for (String statement : statements) {
                try {
                    parse.invoke(parser, statement);
                } catch (InvocationTargetException ex) {
                    Throwable cause = ex.getCause();
                    if (isParseFailure(cause)) {
                        String message = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
                        return new Result(MODE_VALIDATED, message);
                    }
                    throw ex;
                }
            }
            return new Result(MODE_VALIDATED, null);
        } catch (Throwable ex) {
            // One warning per process: the fallback is intentional and must not block submissions.
            unavailable = true;
            log.warn("Hive ParseDriver unavailable, using conservative lexical parsing: {}", ex.getClass().getSimpleName());
            return new Result(MODE_FALLBACK, null);
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    private ClassLoader isolatedLoader() throws Exception {
        ClassLoader existing = isolatedLoader;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (isolatedLoader == null) {
                Path jar = Path.of(properties.getHive().getDriverJarPath());
                if (!Files.isRegularFile(jar)) {
                    throw new IllegalStateException("Hive JDBC driver jar not found: " + jar);
                }
                isolatedLoader = new URLClassLoader(new URL[]{jar.toUri().toURL()},
                        ClassLoader.getPlatformClassLoader());
            }
            return isolatedLoader;
        }
    }

    private static boolean isParseFailure(Throwable cause) {
        if (cause == null) {
            return false;
        }
        String className = cause.getClass().getName().toLowerCase(Locale.ROOT);
        if (className.contains("parseexception") || className.contains("recognizer") || className.contains("syntaxexception")) {
            return true;
        }
        String message = cause.getMessage();
        return message != null && message.toLowerCase(Locale.ROOT).contains("cannot recognise input");
    }

    public record Result(String mode, String parseError) {
        public boolean parseFailed() {
            return parseError != null;
        }

        public boolean validated() {
            return MODE_VALIDATED.equals(mode);
        }
    }
}
