package com.bank.publicinfo.consumer;

import com.bank.publicinfo.metrics.PublicInfoMetrics;
import com.bank.publicinfo.service.ATMService;
import com.bank.publicinfo.service.BankDetailsService;
import com.bank.publicinfo.service.BranchService;
import com.bank.publicinfo.service.CertificateService;
import com.bank.publicinfo.service.LicenseService;
import io.micrometer.core.instrument.Counter;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты Kafka-консьюмеров public-info.
 *
 * <p>Паттерн: CDI-контекст поднимается через {@code @QuarkusTest},
 * сервисы и метрики — {@code @InjectMock} (Mockito),
 * консьюмеры инжектируются и вызываются <b>напрямую</b> как обычные бины.
 * Kafka, InMemoryConnector и Awaitility не нужны — все методы синхронные.
 *
 * <p>Покрытие:
 * <ul>
 *   <li>BankDetailsConsumer — create/update/delete: happy path, invalid JSON, null id</li>
 *   <li>BranchConsumer      — create/update/delete: happy path, null id, invalid JSON</li>
 *   <li>ATMConsumer         — create/update/delete: happy path, null id, invalid JSON</li>
 *   <li>CertificateConsumer — create/update/delete: happy path, null id, invalid JSON</li>
 *   <li>LicenseConsumer     — create/update/delete: happy path, null id, invalid JSON</li>
 *   <li>ErrorLogsConsumer   — happy path, null, invalid JSON — никогда не бросает</li>
 * </ul>
 */
@QuarkusTest
@DisplayName("Kafka Consumers — Direct-call Tests")
class KafkaConsumersIntegrationTest {

    // ── Моки сервисов ─────────────────────────────────────────────────────────

    @InjectMock BankDetailsService  bankDetailsService;
    @InjectMock BranchService       branchService;
    @InjectMock ATMService          atmService;
    @InjectMock CertificateService  certificateService;
    @InjectMock LicenseService      licenseService;
    @InjectMock PublicInfoMetrics   metrics;

    // ── Консьюмеры под тестом ─────────────────────────────────────────────────

    @Inject BankDetailsConsumer  bankConsumer;
    @Inject BranchConsumer       branchConsumer;
    @Inject ATMConsumer          atmConsumer;
    @Inject CertificateConsumer  certConsumer;
    @Inject LicenseConsumer      licenseConsumer;
    @Inject ErrorLogsConsumer    errorConsumer;

    private Counter okCounter;
    private Counter errCounter;

    @BeforeEach
    void setUpCounters() {
        okCounter  = mock(Counter.class);
        errCounter = mock(Counter.class);

        when(metrics.getBankDetailsCreated()).thenReturn(okCounter);
        when(metrics.getBankDetailsUpdated()).thenReturn(okCounter);
        when(metrics.getBankDetailsDeleted()).thenReturn(okCounter);
        when(metrics.getBranchCreated()).thenReturn(okCounter);
        when(metrics.getBranchUpdated()).thenReturn(okCounter);
        when(metrics.getBranchDeleted()).thenReturn(okCounter);
        when(metrics.getAtmCreated()).thenReturn(okCounter);
        when(metrics.getAtmUpdated()).thenReturn(okCounter);
        when(metrics.getAtmDeleted()).thenReturn(okCounter);
        when(metrics.getCertificateCreated()).thenReturn(okCounter);
        when(metrics.getLicenseCreated()).thenReturn(okCounter);
        when(metrics.getKafkaErrors()).thenReturn(errCounter);
    }

    // ── BankDetailsConsumer ───────────────────────────────────────────────────

    @Nested
    @DisplayName("BankDetailsConsumer")
    class BankDetailsConsumerTests {

        private static final String VALID_BANK = """
                {"bik":555555555,"inn":1234567890,"kpp":"123456789",
                 "corAccount":"30101810400000000555","city":"Екатеринбург",
                 "jointStockCompany":"ПАО","name":"УралБанк"}
                """;

        @Test
        @DisplayName("bank-create: валидный JSON → create() вызван, метрика ++")
        void bankCreate_valid_callsServiceAndIncrements() {
            bankConsumer.onCreate(VALID_BANK);

            verify(bankDetailsService).create(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("bank-create: невалидный JSON → kafkaErrors++, исключение не пробрасывается")
        void bankCreate_invalidJson_noExceptionAndErrorMetric() {
            assertThatCode(() -> bankConsumer.onCreate("{invalid json}"))
                    .doesNotThrowAnyException();

            verify(bankDetailsService, never()).create(any());
            verify(errCounter).increment();
        }

        @Test
        @DisplayName("bank-update: валидный JSON → update() вызван, метрика ++")
        void bankUpdate_valid_callsService() {
            bankConsumer.onUpdate("""
                    {"id":1,"bik":555555555,"inn":1234567890,"kpp":"123456789",
                     "corAccount":"30101810400000000555","city":"Казань",
                     "jointStockCompany":"ПАО","name":"УралБанк"}
                    """);

            verify(bankDetailsService).update(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("bank-update: невалидный JSON → kafkaErrors++, update не вызывается")
        void bankUpdate_invalidJson_errorMetric() {
            bankConsumer.onUpdate("NOT_JSON");

            verify(errCounter).increment();
            verify(bankDetailsService, never()).update(any());
        }

        @Test
        @DisplayName("bank-delete: валидный JSON с id → deleteById(id) вызван")
        void bankDelete_validId_callsDeleteById() {
            bankConsumer.onDelete("{\"id\":7}");

            verify(bankDetailsService).deleteById(7L);
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("bank-delete: id отсутствует в JSON → deleteById НЕ вызывается")
        void bankDelete_nullId_skips() {
            bankConsumer.onDelete("{\"city\":\"Москва\"}");

            verify(bankDetailsService, never()).deleteById(any());
        }
    }

    // ── BranchConsumer ────────────────────────────────────────────────────────

    @Nested
    @DisplayName("BranchConsumer")
    class BranchConsumerTests {

        private static final String VALID_BRANCH = """
                {"address":"ул. Малышева, 1","phoneNumber":"73432123456",
                 "city":"Екатеринбург","startOfWork":"09:00:00","endOfWork":"18:00:00"}
                """;

        @Test
        @DisplayName("branch-create: валидный JSON → create() вызван, метрика ++")
        void branchCreate_valid_callsServiceAndIncrements() {
            branchConsumer.onCreate(VALID_BRANCH);

            verify(branchService).create(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("branch-create: невалидный JSON → kafkaErrors++, без исключения")
        void branchCreate_invalidJson_noExceptionAndErrorMetric() {
            assertThatCode(() -> branchConsumer.onCreate("NOT_JSON_AT_ALL"))
                    .doesNotThrowAnyException();

            verify(errCounter).increment();
            verify(branchService, never()).create(any());
        }

        @Test
        @DisplayName("branch-update: JSON с id → update(id, dto) вызывается, метрика ++")
        void branchUpdate_withId_callsUpdate() {
            branchConsumer.onUpdate("""
                    {"id":3,"address":"ул. Мира, 5","city":"Казань",
                     "startOfWork":"10:00:00","endOfWork":"19:00:00"}
                    """);

            // BranchConsumer вызывает service.update(dto.getId(), dto)
            verify(branchService).update(eq(3L), any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("branch-update: id отсутствует → update НЕ вызывается")
        void branchUpdate_nullId_skips() {
            branchConsumer.onUpdate("{\"city\":\"Москва\"}");

            verify(branchService, never()).update(any(), any());
        }

        @Test
        @DisplayName("branch-delete: JSON с id → deleteById(id) вызывается, метрика ++")
        void branchDelete_withId_callsDeleteById() {
            branchConsumer.onDelete("{\"id\":9}");

            verify(branchService).deleteById(9L);
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("branch-delete: id отсутствует → deleteById НЕ вызывается")
        void branchDelete_nullId_skips() {
            branchConsumer.onDelete("{\"city\":\"СПб\"}");

            verify(branchService, never()).deleteById(any());
        }
    }

    // ── ATMConsumer ───────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ATMConsumer")
    class ATMConsumerTests {

        @Test
        @DisplayName("atm-create: валидный JSON → create() вызван, метрика ++")
        void atmCreate_valid_callsService() {
            atmConsumer.onCreate("{\"address\":\"ул. Мира, 1\",\"allHours\":true,\"branchId\":2}");

            verify(atmService).create(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("atm-create: невалидный JSON → kafkaErrors++, без исключения")
        void atmCreate_invalidJson_errorMetric() {
            assertThatCode(() -> atmConsumer.onCreate("{{broken"))
                    .doesNotThrowAnyException();

            verify(errCounter).increment();
            verify(atmService, never()).create(any());
        }

        @Test
        @DisplayName("atm-update: JSON с id → update(dto) вызывается, метрика ++")
        void atmUpdate_withId_callsService() {
            // ATMConsumer вызывает service.update(dto) — не (id, dto)
            atmConsumer.onUpdate("{\"id\":4,\"allHours\":false,\"branchId\":1}");

            verify(atmService).update(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("atm-update: id отсутствует → update НЕ вызывается")
        void atmUpdate_nullId_skips() {
            atmConsumer.onUpdate("{\"allHours\":true}");

            verify(atmService, never()).update(any());
        }

        @Test
        @DisplayName("atm-delete: JSON с id → deleteById(id) вызывается, метрика ++")
        void atmDelete_withId_callsDeleteById() {
            atmConsumer.onDelete("{\"id\":11}");

            verify(atmService).deleteById(11L);
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("atm-delete: id отсутствует → deleteById НЕ вызывается")
        void atmDelete_nullId_skips() {
            atmConsumer.onDelete("{\"allHours\":false}");

            verify(atmService, never()).deleteById(any());
        }
    }

    // ── CertificateConsumer ───────────────────────────────────────────────────

    @Nested
    @DisplayName("CertificateConsumer")
    class CertificateConsumerTests {

        @Test
        @DisplayName("certificate-create: валидный JSON → create() вызван, метрика ++")
        void certCreate_valid_callsService() {
            certConsumer.onCreate("{\"id\":1,\"bankDetailsId\":2}");

            verify(certificateService).create(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("certificate-create: невалидный JSON → kafkaErrors++, без исключения")
        void certCreate_invalidJson_errorMetric() {
            assertThatCode(() -> certConsumer.onCreate("NOT_JSON"))
                    .doesNotThrowAnyException();

            verify(errCounter).increment();
            verify(certificateService, never()).create(any());
        }

        @Test
        @DisplayName("certificate-update: валидный JSON → update(dto) вызывается")
        void certUpdate_valid_callsService() {
            // CertificateConsumer вызывает service.update(dto) — не (id, dto)
            certConsumer.onUpdate("{\"id\":1,\"bankDetailsId\":2}");

            verify(certificateService).update(any());
        }

        @Test
        @DisplayName("certificate-delete: JSON с id → deleteById(id) вызывается")
        void certDelete_withId_callsDeleteById() {
            certConsumer.onDelete("{\"id\":5}");

            verify(certificateService).deleteById(5L);
        }

        @Test
        @DisplayName("certificate-delete: id отсутствует → deleteById НЕ вызывается")
        void certDelete_nullId_skips() {
            certConsumer.onDelete("{\"bankDetailsId\":2}");

            verify(certificateService, never()).deleteById(any());
        }
    }

    // ── LicenseConsumer ───────────────────────────────────────────────────────

    @Nested
    @DisplayName("LicenseConsumer")
    class LicenseConsumerTests {

        @Test
        @DisplayName("license-create: валидный JSON → create() вызван, метрика ++")
        void licenseCreate_valid_callsService() {
            licenseConsumer.onCreate("{\"id\":1,\"bankDetailsId\":3}");

            verify(licenseService).create(any());
            verify(okCounter).increment();
        }

        @Test
        @DisplayName("license-create: невалидный JSON → kafkaErrors++, без исключения")
        void licenseCreate_invalidJson_errorMetric() {
            assertThatCode(() -> licenseConsumer.onCreate("BROKEN"))
                    .doesNotThrowAnyException();

            verify(errCounter).increment();
            verify(licenseService, never()).create(any());
        }

        @Test
        @DisplayName("license-update: валидный JSON → update(dto) вызывается")
        void licenseUpdate_valid_callsService() {
            // LicenseConsumer вызывает service.update(dto) — не (id, dto)
            licenseConsumer.onUpdate("{\"id\":1,\"bankDetailsId\":3}");

            verify(licenseService).update(any());
        }

        @Test
        @DisplayName("license-delete: JSON с id → deleteById(id) вызывается")
        void licenseDelete_withId_callsDeleteById() {
            licenseConsumer.onDelete("{\"id\":8}");

            verify(licenseService).deleteById(8L);
        }

        @Test
        @DisplayName("license-delete: id отсутствует → deleteById НЕ вызывается")
        void licenseDelete_nullId_skips() {
            licenseConsumer.onDelete("{\"bankDetailsId\":3}");

            verify(licenseService, never()).deleteById(any());
        }
    }

    // ── ErrorLogsConsumer ─────────────────────────────────────────────────────

    @Nested
    @DisplayName("ErrorLogsConsumer")
    class ErrorLogsConsumerTests {

        @Test
        @DisplayName("handleErrorLog: валидный JSON → не бросает исключений")
        void handleErrorLog_validJson_noException() {
            assertThatCode(() ->
                    errorConsumer.handleErrorLog("{\"error\":\"NullPointerException\",\"service\":\"payment-api\"}")
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("handleErrorLog: null → не бросает исключений")
        void handleErrorLog_null_noException() {
            assertThatCode(() -> errorConsumer.handleErrorLog(null))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("handleErrorLog: невалидный JSON → не бросает исключений")
        void handleErrorLog_invalidJson_noException() {
            assertThatCode(() -> errorConsumer.handleErrorLog("NOT_JSON"))
                    .doesNotThrowAnyException();
        }
    }
}


