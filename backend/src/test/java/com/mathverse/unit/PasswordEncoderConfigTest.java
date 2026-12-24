package com.mathverse.unit;

import com.mathverse.config.PasswordEncoderConfig;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordEncoderConfigTest {

    @Test
    void passwordEncoder_returnsBCryptPasswordEncoderAndMatches() {
        PasswordEncoderConfig config = new PasswordEncoderConfig();
        PasswordEncoder encoder = config.passwordEncoder();

        assertThat(encoder).isInstanceOf(BCryptPasswordEncoder.class);
        String encoded = encoder.encode("MathVerse2027!");
        assertThat(encoded).isNotEqualTo("MathVerse2027!");
        assertThat(encoder.matches("MathVerse2027!", encoded)).isTrue();
        assertThat(encoder.matches("WrongPassword", encoded)).isFalse();
    }
}
