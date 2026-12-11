package com.bank.authorization.integration;

import org.springframework.boot.test.context.TestConfiguration;

/**
 * Тестовая конфигурация authorization-service.
 *
 * <p>Сервис выпускает токены настоящим JwtIssuer и проверяет их JwtVerifier из bank-security-core —
 * всё тестируется без заглушек (токены в тестах — только TestTokens). Этот класс служит точкой
 * расширения для будущих test-only бинов (например, mock внешних клиентов).
 */
@TestConfiguration
public class AuthTestConfig {
    // no-op: все нужные бины поднимаются из основного контекста
}


