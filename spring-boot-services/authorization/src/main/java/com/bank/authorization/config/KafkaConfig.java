package com.bank.authorization.config;

import com.bank.authorization.dto.KafkaRequest;
import com.bank.authorization.dto.ErrorEvent;
import com.bank.authorization.dto.KafkaResponse;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class KafkaConfig {

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id}")
    private String groupId;

    @Value("${spring.kafka.consumer.trusted-packages}")
    private String trustedPackages;

    // ── Consumer ──────────────────────────────────────────────────────────────

    /**
     * Свойства потребителя команд {@code user.*}. Вынесены в статический метод, чтобы их можно было проверить
     * юнит-тестом без брокера.
     *
     * <p>Два решения, оба про устойчивость к «чужому» сообщению в топике:
     * <ul>
     *   <li>Значение разбирает {@link ErrorHandlingDeserializer} (делегат — {@link JsonDeserializer}). Голый
     *       {@code JsonDeserializer} при нечитаемой записи бросает исключение прямо из {@code poll()}; обработчик
     *       ошибок контейнера не может её пропустить, и потребитель бесконечно перечитывает ту же позицию, заливая
     *       лог и останавливая обработку партиции. Одно такое сообщение выводило из строя весь топик.
     *       С обёрткой запись помечается как «неразбираемая», обработчик по умолчанию логирует её один раз и идёт дальше.</li>
     *   <li>Тип значения задан явно ({@link KafkaRequest}) и заголовки типа игнорируются. Продюсеры не на Spring
     *       (Quarkus-сервисы, консольные утилиты) заголовок {@code __TypeId__} не ставят, а чужой тип из
     *       заголовка нам и не нужен: десериализовать можно только в {@code KafkaRequest}.</li>
     * </ul>
     */
    static Map<String, Object> requestConsumerProps(String bootstrapServers, String groupId, String trustedPackages) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ErrorHandlingDeserializer.class);
        props.put(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS, JsonDeserializer.class);
        props.put(JsonDeserializer.VALUE_DEFAULT_TYPE, KafkaRequest.class.getName());
        props.put(JsonDeserializer.USE_TYPE_INFO_HEADERS, false);
        props.put(JsonDeserializer.TRUSTED_PACKAGES, trustedPackages);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        return props;
    }

    @Bean
    public ConsumerFactory<String, KafkaRequest> kafkaRequestConsumerFactory() {
        return new DefaultKafkaConsumerFactory<>(requestConsumerProps(bootstrapServers, groupId, trustedPackages));
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, KafkaRequest> kafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, KafkaRequest> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(kafkaRequestConsumerFactory());
        return factory;
    }

    // ── Consumer: String (profile.created) ────────────────────────────────────

    /**
     * Потребитель обычных строковых сообщений: JSON разбирает сам слушатель, поэтому типы в заголовках
     * не нужны. {@code earliest}: у новой группы нет сохранённой позиции, и события, опубликованные до
     * её первого запуска, не должны потеряться (обработка идемпотентна).
     */
    @Bean
    public ConsumerFactory<String, String> stringConsumerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(props);
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> profileCreatedListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(stringConsumerFactory());
        return factory;
    }

    // ── Producer: String (OutboxRelayScheduler) ───────────────────────────────

    @Bean
    public ProducerFactory<String, String> stringProducerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    public KafkaTemplate<String, String> stringKafkaTemplate() {
        return new KafkaTemplate<>(stringProducerFactory());
    }

    // ── Producer: KafkaResponse (UserCommandHandler) ──────────────────────────

    /**
     * KafkaTemplate для UserCommandHandler — отправляет ответы на user.*.response.
     */
    @Bean
    public ProducerFactory<String, KafkaResponse> kafkaResponseProducerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class);
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    public KafkaTemplate<String, KafkaResponse> kafkaTemplate() {
        return new KafkaTemplate<>(kafkaResponseProducerFactory());
    }

    // ── Producer: ErrorEvent (KafkaExceptionHandler → error.logs) ────────────

    @Bean
    public ProducerFactory<String, ErrorEvent> errorEventProducerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class);
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    public KafkaTemplate<String, ErrorEvent> errorEventKafkaTemplate() {
        return new KafkaTemplate<>(errorEventProducerFactory());
    }
}

