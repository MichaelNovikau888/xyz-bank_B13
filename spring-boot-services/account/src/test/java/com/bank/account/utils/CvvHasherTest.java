package com.bank.account.utils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CvvHasherTest {

    private CvvHasher cvvHasher;

    @BeforeEach
    void setUp() {
        cvvHasher = new CvvHasher();
    }

    @Test
    void hash_returnsNonNullNonBlankResult() {
        String hash = cvvHasher.hash("123");
        assertThat(hash).isNotNull().isNotBlank();
    }

    @Test
    void hash_doesNotReturnPlainTextCvv() {
        String cvv  = "456";
        String hash = cvvHasher.hash(cvv);
        assertThat(hash).isNotEqualTo(cvv);
    }

    @Test
    void hash_producesBcryptFormatHash() {
        // BCrypt hashes always start with $2a$ or $2b$
        String hash = cvvHasher.hash("789");
        assertThat(hash).startsWith("$2");
    }

    @Test
    void hash_producesDifferentHashesForSameCvv() {
        // BCrypt uses random salt — same input yields different hashes
        String hash1 = cvvHasher.hash("123");
        String hash2 = cvvHasher.hash("123");
        assertThat(hash1).isNotEqualTo(hash2);
    }

    @Test
    void verify_returnsTrueWhenCvvMatchesHash() {
        String cvv  = "321";
        String hash = cvvHasher.hash(cvv);
        assertThat(cvvHasher.verify(cvv, hash)).isTrue();
    }

    @Test
    void verify_returnsFalseWhenCvvDoesNotMatchHash() {
        String hash = cvvHasher.hash("111");
        assertThat(cvvHasher.verify("999", hash)).isFalse();
    }

    @Test
    void verify_returnsFalseForEmptyStringAgainstRealHash() {
        String hash = cvvHasher.hash("555");
        assertThat(cvvHasher.verify("", hash)).isFalse();
    }
}


