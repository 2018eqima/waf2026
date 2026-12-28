package com.eqima.normalizer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * EQIMA AI Shield — Phase 2
 * Reads Fluent Bit output files from /var/log/eqima/, normalizes log lines
 * into structured CanonicalEvents, and persists them to PostgreSQL.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class EqimaNormalizerApplication {

    public static void main(String[] args) {
        SpringApplication.run(EqimaNormalizerApplication.class, args);
    }
}