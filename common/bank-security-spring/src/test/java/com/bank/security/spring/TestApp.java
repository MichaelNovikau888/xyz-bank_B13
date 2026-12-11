package com.bank.security.spring;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Минимальное приложение для тестов модуля. Без component scan: тест видит ровно то, что подключено явно,
 * а {@code BankSecurityAutoConfiguration} подхватывается так же, как в настоящем сервисе — через
 * {@code AutoConfiguration.imports}.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({DemoController.class, RecordingAuditor.class})
class TestApp {
}

