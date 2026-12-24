package com.mathverse;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

/**
 * Entry point for the MathVerse backend application.
 *
 * <p>{@link UserDetailsServiceAutoConfiguration} is excluded so Spring Boot never
 * generates its default development {@code user} account. Authentication is provided
 * exclusively through the explicit {@code SecurityFilterChain} in
 * {@code com.mathverse.security.SecurityConfig}.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class MathVerseApplication {

    public static void main(String[] args) {
        SpringApplication.run(MathVerseApplication.class, args);
    }
}
