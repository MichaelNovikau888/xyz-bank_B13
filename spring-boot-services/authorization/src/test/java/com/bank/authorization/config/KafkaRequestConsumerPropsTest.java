package com.bank.authorization.config;

import com.bank.authorization.dto.KafkaRequest;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.SerializationUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Регрессия: одно неразбираемое сообщение в {@code user.*} не должно ни зацикливать потребителя
 * (бесконечный лог, остановка партиции), ни быть принятым за команду.
 */
class KafkaRequestConsumerPropsTest {

    private ErrorHandlingDeserializer<KafkaRequest> deserializer() {
        Map<String, Object> props = KafkaConfig.requestConsumerProps("localhost:9092", "g", "com.bank.*");
        ErrorHandlingDeserializer<KafkaRequest> d = new ErrorHandlingDeserializer<>();
        d.configure(props, false);
        return d;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void validJsonWithoutTypeHeader_isDeserializedToKafkaRequest() {
        // продюсер не на Spring: заголовка __TypeId__ нет
        KafkaRequest request = deserializer().deserialize("user.create", new RecordHeaders(),
                bytes("{\"requestId\":\"r-1\",\"jwtToken\":\"t\",\"payload\":\"{}\"}"));

        assertThat(request).isNotNull();
        assertThat(request.getRequestId()).isEqualTo("r-1");
    }

    @Test
    void garbage_doesNotThrow_andIsMarkedAsUndeserializable() {
        RecordHeaders headers = new RecordHeaders();

        KafkaRequest request = deserializer().deserialize("user.create", headers, bytes("это не json"));

        // исключения нет (иначе poll() зациклится), значение пустое, ошибка передана контейнеру заголовком
        assertThat(request).isNull();
        assertThat(headers.lastHeader(SerializationUtils.VALUE_DESERIALIZER_EXCEPTION_HEADER)).isNotNull();
    }

    @Test
    void foreignTypeHeader_isIgnored() {
        RecordHeaders headers = new RecordHeaders();
        headers.add("__TypeId__", bytes("evil.Gadget"));

        KafkaRequest request = deserializer().deserialize("user.create", headers,
                bytes("{\"requestId\":\"r-2\"}"));

        assertThat(request).isNotNull();
        assertThat(request.getRequestId()).isEqualTo("r-2");
        assertThat(headers.lastHeader(SerializationUtils.VALUE_DESERIALIZER_EXCEPTION_HEADER)).isNull();
    }
}

