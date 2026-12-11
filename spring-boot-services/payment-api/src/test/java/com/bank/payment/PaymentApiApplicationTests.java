package com.bank.payment;

import com.bank.payment.integration.AbstractIntegrationTest;
import com.bank.payment.service.PaymentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Проверка, что контекст приложения поднимается целиком.
 *
 * <p>Раньше это был голый {@code @SpringBootTest}: ему нужны были PostgreSQL на localhost:5433 и
 * {@code JWT_SECRET_KEY} в окружении. Теперь тест наследует {@link AbstractIntegrationTest}: контейнеры
 * (Postgres, Kafka) и JWT-настройки из {@code TestTokens} общие со всеми интеграционными тестами,
 * контекст Spring тот же (кешируется), второй не запускается.
 */
@DisplayName("Контекст payment-api поднимается")
class PaymentApiApplicationTests extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getBean(PaymentService.class)).isNotNull();
    }
}
