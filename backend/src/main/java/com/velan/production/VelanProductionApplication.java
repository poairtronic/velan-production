package com.velan.production;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Velan Production Backend Starter Application.
 * Entry point for the modular monolith manufacturing execution system.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableAsync
public class VelanProductionApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(VelanProductionApplication.class, args);
    }
}
