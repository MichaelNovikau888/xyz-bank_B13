package com.bank.account.utils;

import com.bank.account.enums.CardType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class CardNumberGeneratorTest {

    private CardNumberGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new CardNumberGenerator();
    }

    @ParameterizedTest
    @EnumSource(CardType.class)
    void generate_producesExactly16Digits(CardType cardType) {
        String number = generator.generate(cardType);
        assertThat(number).hasSize(16).matches("\\d{16}");
    }

    @Test
    void generate_visaStartsWith4() {
        String number = generator.generate(CardType.VISA);
        assertThat(number).startsWith("4");
    }

    @Test
    void generate_mastercardStartsWith5() {
        String number = generator.generate(CardType.MASTERCARD);
        assertThat(number).startsWith("5");
    }

    @Test
    void generate_mirStartsWith2() {
        String number = generator.generate(CardType.MIR);
        assertThat(number).startsWith("2");
    }

    @Test
    void generate_maestroStartsWith6() {
        String number = generator.generate(CardType.MAESTRO);
        assertThat(number).startsWith("6");
    }

    @ParameterizedTest
    @EnumSource(CardType.class)
    void generate_passesLuhnCheck(CardType cardType) {
        String number = generator.generate(cardType);
        assertThat(isLuhnValid(number))
                .as("Card number %s should pass Luhn check", number)
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(CardType.class)
    void generate_producesUniqueNumbers(CardType cardType) {
        String first  = generator.generate(cardType);
        String second = generator.generate(cardType);
        String third  = generator.generate(cardType);
        // Very unlikely to collide; validates randomness is in play
        assertThat(java.util.Set.of(first, second, third)).hasSizeGreaterThanOrEqualTo(2);
    }

    // ── Luhn validation helper (mirrors the production algorithm) ────────────

    private boolean isLuhnValid(String number) {
        int sum = 0;
        boolean alternate = false;
        for (int i = number.length() - 1; i >= 0; i--) {
            int digit = Character.getNumericValue(number.charAt(i));
            if (alternate) {
                digit *= 2;
                if (digit > 9) digit -= 9;
            }
            sum += digit;
            alternate = !alternate;
        }
        return sum % 10 == 0;
    }
}


