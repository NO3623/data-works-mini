package com.dwm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DwmApplication {

    public static void main(String[] args) {
        SpringApplication.run(DwmApplication.class, args);
    }
}
