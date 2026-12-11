package com.bank.security.quarkus;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorTest {

    @Test
    void json_hasContractFields() {
        String json = new ApiError("ACCESS_DENIED", "Access denied", "2026-12-01T10:00:00Z").toJson();

        assertThat(json).isEqualTo(
                "{\"code\":\"ACCESS_DENIED\",\"message\":\"Access denied\",\"timestamp\":\"2026-12-01T10:00:00Z\"}");
    }

    @Test
    void json_escapesSpecialCharacters() {
        String json = new ApiError("C", "a\"b\\c\nd\u0001", "t").toJson();

        assertThat(json).contains("a\\\"b\\\\c\\nd\\u0001");
    }

    @Test
    void of_setsTimestampWithoutFraction() {
        ApiError error = ApiError.of(ApiError.UNAUTHORIZED, "x");

        assertThat(error.timestamp()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z");
    }
}

