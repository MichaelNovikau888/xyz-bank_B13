package com.bank.notification.service;

import io.quarkus.redis.datasource.RedisDataSource;
import io.quarkus.redis.datasource.value.ValueCommands;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Duration;

/**
 * Общий Redis-дедупликатор для всех Kafka-консьюмеров уведомлений.
 *
 * <h2>Зачем</h2>
 * Все четыре консьюмера (NotificationConsumer, TransferNotificationConsumer,
 * CardNotificationConsumer, RegistrationNotificationConsumer) содержали
 * одинаковые методы {@code isDuplicate} и {@code markProcessed} — дублирование кода.
 * Вынесено в единый ApplicationScoped-бин.
 *
 * <h2>TTL и память</h2>
 * Каждый консьюмер передаёт свой TTL в соответствии с бизнес-логикой:
 * <ul>
 *   <li>Платежи:      24ч — уведомление о статусе уникально в рамках дня</li>
 *   <li>Переводы:      6ч — финальный статус приходит быстро после CREATED</li>
 *   <li>Карты:        24ч — события карты редки, дубль в течение дня исключён</li>
 *   <li>Регистрация:  24ч — welcome-письмо должно быть строго один раз</li>
 * </ul>
 *
 * <p>При Redis-недоступности оба метода fail-open: {@code isDuplicate} возвращает
 * {@code false} (допускаем повторную обработку), {@code markProcessed} логирует
 * и продолжает. Это соответствует стратегии at-least-once для уведомлений
 * (дубль push/email хуже, чем полный пропуск, но лучше чем падение сервиса).
 */
@ApplicationScoped
public class RedisDeduplicator {

    private static final Logger LOG = Logger.getLogger(RedisDeduplicator.class);

    @Inject
    RedisDataSource redisDataSource;

    /** Команды берутся при каждом обращении: бин живёт дольше теста, а @InjectMock подменяет RedisDataSource. */
    private ValueCommands<String, String> redis() {
        return redisDataSource.value(String.class);
    }

    /**
     * Проверяет, был ли ключ уже обработан.
     *
     * @param key уникальный dedup-ключ (например, {@code "notif:payment:42:COMPLETED"})
     * @return {@code true} если ключ уже есть в Redis; {@code false} при отсутствии или ошибке
     */
    public boolean isDuplicate(String key) {
        try {
            return redis().get(key) != null;
        } catch (Exception e) {
            LOG.warnf(e, "Redis dedup check failed for key=%s — processing anyway (fail-open)", key);
            return false;
        }
    }

    /**
     * Помечает ключ как обработанный с заданным TTL.
     *
     * @param key уникальный dedup-ключ
     * @param ttl время жизни записи в Redis
     */
    public void markProcessed(String key, Duration ttl) {
        try {
            redis().setex(key, ttl.getSeconds(), "1");
        } catch (Exception e) {
            LOG.warnf(e, "Redis dedup mark failed for key=%s — dedup skipped", key);
        }
    }
}


