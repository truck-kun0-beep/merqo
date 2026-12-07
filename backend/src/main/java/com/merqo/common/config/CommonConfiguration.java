package com.merqo.common.config;

import java.time.Clock;

import jakarta.annotation.PostConstruct;

import tools.jackson.core.StreamReadConstraints;

import org.springframework.boot.jackson.autoconfigure.JsonFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the shared infrastructure beans and parser safety limits of the common module. */
@Configuration
public class CommonConfiguration {

    /** Maximum JSON nesting depth accepted across all Jackson mappers. */
    public static final int MAX_JSON_NESTING_DEPTH = 100;

    /** Maximum JSON payload bytes accepted across all Jackson mappers (1 MB). */
    public static final long MAX_JSON_DOCUMENT_BYTES = 1_048_576L;

    private static final StreamReadConstraints STREAM_READ_CONSTRAINTS =
            StreamReadConstraints.builder()
                    .maxNestingDepth(MAX_JSON_NESTING_DEPTH)
                    .maxDocumentLength(MAX_JSON_DOCUMENT_BYTES)
                    .maxStringLength(1_000_000)
                    .build();

    @PostConstruct
    void configureJacksonLimits() {
        StreamReadConstraints.overrideDefaultStreamReadConstraints(STREAM_READ_CONSTRAINTS);
    }

    /**
     * Applies parser depth and size bounds directly to Spring Boot's auto-configured {@code
     * JsonFactory} so HTTP deserialization enforces the 100-level nesting limit before binding.
     */
    @Bean
    public JsonFactoryBuilderCustomizer merqoJsonFactoryLimitsCustomizer() {
        return builder -> builder.streamReadConstraints(STREAM_READ_CONSTRAINTS);
    }

    /**
     * The system clock, in UTC.
     *
     * @return the clock bean
     */
    @Bean
    public Clock systemClock() {
        return Clock.systemUTC();
    }
}
