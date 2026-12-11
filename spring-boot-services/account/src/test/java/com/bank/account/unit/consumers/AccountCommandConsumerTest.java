package com.bank.account.unit.consumers;

import com.bank.account.config.KafkaTopicsConfig;
import com.bank.account.consumers.AccountCommandConsumer;
import com.bank.account.dto.AccountDto;
import com.bank.account.exception.KafkaErrorSender;
import com.bank.account.metrics.AccountMetrics;
import com.bank.account.producers.AccountProducer;
import com.bank.account.repository.AccountRepository;
import com.bank.account.repository.CreditCardRepository;
import com.bank.account.service.AccountService;
import com.bank.security.AccessDeniedException;
import com.bank.security.Role;
import com.bank.security.UnauthorizedException;
import com.bank.security.testing.TestTokens;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Kafka-команды над счетами (B7, D1–D3): выполняет только ADMIN, токен проверяется настоящим
 * {@code JwtVerifier} ({@code TestTokens.verifier()}). Объект собирается вручную: конструктор Lombok
 * с семью зависимостями несовместим с {@code @InjectMocks} (находка №42).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AccountCommandConsumer — токен ADMIN (B7)")
class AccountCommandConsumerTest {

    private static final String ERROR_TOPIC = "error-topic";
    private static final String EXTERNAL_CREATE = "external-account-create";
    private static final String EXTERNAL_UPDATE = "external-account-update";
    private static final String EXTERNAL_DELETE = "external-account-delete";

    @Mock private AccountService     accountService;
    @Mock private AccountRepository  accountRepository;
    @Mock private AccountProducer    accountProducer;
    @Mock private KafkaErrorSender   kafkaErrorSender;
    @Mock private KafkaTopicsConfig  kafkaTopicsConfig;

    private AccountCommandConsumer consumer;

    @BeforeEach
    void setUp() {
        AccountMetrics metrics = new AccountMetrics(new SimpleMeterRegistry(), accountRepository,
                mock(CreditCardRepository.class));
        consumer = new AccountCommandConsumer(accountService, accountRepository, accountProducer,
                kafkaErrorSender, kafkaTopicsConfig, TestTokens.verifier(), metrics);
        ReflectionTestUtils.setField(consumer, "topicError", ERROR_TOPIC);
    }

    private static String adminHeader() {
        return TestTokens.bearer(TestTokens.admin());
    }

    // ── ADMIN: команда выполняется ────────────────────────────────────────────

    @Test
    @DisplayName("create: ADMIN → счёт создан, результат отправлен, ошибок нет")
    void create_admin_executed() {
        AccountDto input = new AccountDto();
        AccountDto created = new AccountDto();
        created.setId(1L);
        when(kafkaTopicsConfig.getExternalAccountCreate()).thenReturn(EXTERNAL_CREATE);
        when(accountService.createNewAccount(input)).thenReturn(created);

        consumer.handleCreateAccount(input, adminHeader());

        verify(accountService).createNewAccount(input);
        verify(accountProducer).sendExternalEvent(EXTERNAL_CREATE, created);
        verifyNoInteractions(kafkaErrorSender);
    }

    @Test
    @DisplayName("create: токен без префикса Bearer тоже принимается")
    void create_adminWithoutBearerPrefix_executed() {
        AccountDto input = new AccountDto();
        AccountDto created = new AccountDto();
        when(kafkaTopicsConfig.getExternalAccountCreate()).thenReturn(EXTERNAL_CREATE);
        when(accountService.createNewAccount(input)).thenReturn(created);

        consumer.handleCreateAccount(input, TestTokens.admin());

        verify(accountService).createNewAccount(input);
        verifyNoInteractions(kafkaErrorSender);
    }

    @Test
    @DisplayName("update: ADMIN → счёт обновлён")
    void update_admin_executed() {
        AccountDto input = new AccountDto();
        input.setId(1L);
        AccountDto updated = new AccountDto();
        updated.setId(1L);
        when(accountRepository.existsById(1L)).thenReturn(true);
        when(kafkaTopicsConfig.getExternalAccountUpdate()).thenReturn(EXTERNAL_UPDATE);
        when(accountService.updateCurrentAccount(1L, input)).thenReturn(updated);

        consumer.handleUpdateAccount(input, adminHeader());

        verify(accountService).updateCurrentAccount(1L, input);
        verify(accountProducer).sendExternalEvent(EXTERNAL_UPDATE, updated);
        verifyNoInteractions(kafkaErrorSender);
    }

    @Test
    @DisplayName("delete: ADMIN → счёт удалён")
    void delete_admin_executed() {
        when(accountRepository.existsById(1L)).thenReturn(true);
        when(kafkaTopicsConfig.getExternalAccountDelete()).thenReturn(EXTERNAL_DELETE);

        consumer.handleDeleteAccount(1L, adminHeader());

        verify(accountService).deleteAccount(1L);
        verify(accountProducer).sendTextMessage(EXTERNAL_DELETE, "Account with id: 1 successfully deleted");
        verifyNoInteractions(kafkaErrorSender);
    }

    @Test
    @DisplayName("update: ошибка сервиса после проверки токена → одно событие об ошибке, результат не отправлен")
    void update_serviceFails_errorSent() {
        AccountDto input = new AccountDto();
        input.setId(7L);
        RuntimeException boom = new RuntimeException("Account not found");
        when(accountRepository.existsById(7L)).thenReturn(true);
        when(accountService.updateCurrentAccount(7L, input)).thenThrow(boom);

        consumer.handleUpdateAccount(input, adminHeader());

        verifyNoInteractions(accountProducer);
        verify(kafkaErrorSender).sendError(boom, ERROR_TOPIC);
    }

    // ── Отказы: нет побочных эффектов, ровно одно событие об ошибке ───────────

    @Test
    @DisplayName("create: USER → AccessDeniedException, сервис/репозиторий/продюсер не вызваны")
    void create_user_denied() {
        consumer.handleCreateAccount(new AccountDto(), TestTokens.bearer(TestTokens.user(1001L)));

        assertDeniedWith(AccessDeniedException.class);
    }

    @Test
    @DisplayName("create: OPERATOR → AccessDeniedException (персонал ≠ ADMIN)")
    void create_operator_denied() {
        consumer.handleCreateAccount(new AccountDto(), TestTokens.bearer(TestTokens.operator()));

        assertDeniedWith(AccessDeniedException.class);
    }

    @Test
    @DisplayName("create: просроченный токен → UnauthorizedException")
    void create_expired_unauthorized() {
        consumer.handleCreateAccount(new AccountDto(), TestTokens.bearer(TestTokens.expired(Role.ADMIN)));

        assertDeniedWith(UnauthorizedException.class);
    }

    @Test
    @DisplayName("create: токен с чужой подписью → UnauthorizedException")
    void create_foreignSignature_unauthorized() {
        consumer.handleCreateAccount(new AccountDto(),
                TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)));

        assertDeniedWith(UnauthorizedException.class);
    }

    @Test
    @DisplayName("create: мусор вместо токена → UnauthorizedException")
    void create_garbage_unauthorized() {
        consumer.handleCreateAccount(new AccountDto(), "Bearer not-a-jwt");

        assertDeniedWith(UnauthorizedException.class);
    }

    @Test
    @DisplayName("update: USER → отказ до проверки существования счёта (порядок D2)")
    void update_user_deniedBeforeIdempotencyCheck() {
        AccountDto input = new AccountDto();
        input.setId(1L);

        consumer.handleUpdateAccount(input, TestTokens.bearer(TestTokens.user(1001L)));

        assertDeniedWith(AccessDeniedException.class);
    }

    @Test
    @DisplayName("delete: OPERATOR → отказ, счёт не удалён")
    void delete_operator_denied() {
        consumer.handleDeleteAccount(1L, TestTokens.bearer(TestTokens.operator()));

        assertDeniedWith(AccessDeniedException.class);
    }

    @Test
    @DisplayName("delete: просроченный токен → отказ")
    void delete_expired_unauthorized() {
        consumer.handleDeleteAccount(1L, TestTokens.bearer(TestTokens.expired(Role.ADMIN)));

        assertDeniedWith(UnauthorizedException.class);
    }

    private void assertDeniedWith(Class<? extends Exception> expected) {
        verifyNoInteractions(accountService, accountRepository, accountProducer);
        ArgumentCaptor<Exception> captor = ArgumentCaptor.forClass(Exception.class);
        verify(kafkaErrorSender).sendError(captor.capture(), eq(ERROR_TOPIC));
        assertThat(captor.getValue()).isInstanceOf(expected);
        // сообщение ядра не должно содержать токен (B1)
        assertThat(captor.getValue().getMessage()).doesNotContain("eyJ");
        verifyNoMoreInteractions(kafkaErrorSender);
    }
}

