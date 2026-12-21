package com.dwm.connection;

import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Component;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Driver;

/**
 * Shared isolated classloader for the standalone Hive JDBC jar.
 * The platform classloader parent exposes JDK modules (java.sql etc.) while keeping
 * application classes and the bundled slf4j provider away from the application Logback.
 */
@Component
public class HiveDriverLoader {

    private final DwmProperties properties;
    private volatile ClassLoader isolatedLoader;

    public HiveDriverLoader(DwmProperties properties) {
        this.properties = properties;
    }

    public Driver newDriver() throws Exception {
        Class<?> driverClass = Class.forName("org.apache.hive.jdbc.HiveDriver", true, isolatedLoader());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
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
}
