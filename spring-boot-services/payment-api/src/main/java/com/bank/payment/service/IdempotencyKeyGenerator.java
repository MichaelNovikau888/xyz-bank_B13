package com.bank.payment.service;

import com.google.common.hash.HashFunction;
import com.google.common.hash.Hashing;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

/**
 * Генерирует защищённый детерминированный идемпотент-ключ с использованием SipHash-24.
 */
@Service
public class IdempotencyKeyGenerator {

    /** Длина временного окна: два запроса внутри окна считаются дублями. */
    private static final long WINDOW_MS = 3_000L;

    private final HashFunction sipHash;

    /**
     * Конструктор принимает строки, чтобы избежать проблем с переполнением long.
     * Поддерживает hex-числа с префиксом 0x и без него.
     */
    public IdempotencyKeyGenerator(
            @Value("${payment.idempotency.sip-hash-k0}") String k0Str,
            @Value("${payment.idempotency.sip-hash-k1}") String k1Str) {

        long k0 = parseHexToLong(k0Str);
        long k1 = parseHexToLong(k1Str);

        this.sipHash = Hashing.sipHash24(k0, k1);
    }

    /**
     * Парсит hex-строку в long, поддерживая префикс 0x.
     */
    private long parseHexToLong(String hexStr) {
        String clean = hexStr.trim().replace("0x", "").replace("0X", "");
        return new BigInteger(clean, 16).longValue();
    }

    /**
     * Генерирует защищённый идемпотент-ключ для платежа.
     */
    public String generateKey(String clientId,
                              String recipientAccount,
                              BigDecimal amount,
                              String currency) {

        long timeSlot = System.currentTimeMillis() / WINDOW_MS;

        String raw = clientId + "|" +
                recipientAccount + "|" +
                amount.toPlainString() + "|" +
                currency + "|" +
                timeSlot;

        return sipHash.hashString(raw, StandardCharsets.UTF_8).toString();
    }
}

