package com.bank.account.unit.consumers;

import com.bank.account.config.KafkaTopicsConfig;
import com.bank.account.consumers.AccountQueryConsumer;
import com.bank.account.dto.AccountDto;
import com.bank.account.exception.KafkaErrorSender;
import com.bank.account.producers.AccountProducer;
import com.bank.account.service.AccountService;
import com.bank.security.AccessDeniedException;
import com.bank.security.Role;
import com.bank.security.UnauthorizedException;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Kafka-чтение счетов (B7, D1–D3): выполняет только ADMIN, токен проверяется настоящим {@code JwtVerifier}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AccountQueryConsumer — токен ADMIN (B7)")
class AccountQueryConsumerTest {

    private static final String ERROR_TOPIC = "error-topic";
    private static final String EXTERNAL_GET = "external-account-get";
    private static final String EXTERNAL_GET_BY_ID = "external-account-get-by-id";

    @Mock private AccountService    accountService;
    @Mock private AccountProducer   accountProducer;
    @Mock private KafkaErrorSender  kafkaErrorSender;
    @Mock private KafkaTopicsConfig kafkaTopicsConfig;

    private AccountQueryConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new AccountQueryConsumer(accountService, accountProducer, kafkaErrorSender,
                kafkaTopicsConfig, TestTokens.verifier());
        ReflectionTestUtils.setField(consumer, "topicError", ERROR_TOPIC);
    }

    private static String adminHeader() {
        return TestTokens.bearer(TestTokens.admin());
    }

    // ── ADMIN ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("get: ADMIN → список счетов отправлен")
    void getAccounts_admin_executed() {
        List<AccountDto> accounts = Collections.singletonList(new AccountDto());
        when(kafkaTopicsConfig.getExternalAccountGet()).thenReturn(EXTERNAL_GET);
        when(accountService.getAllAccounts()).thenReturn(accounts);

        consumer.handleGetAccounts(adminHeader());

        verify(accountProducer).sendAccountList(EXTERNAL_GET, accounts);
        verifyNoInteractions(kafkaErrorSender);
    }

    @Test
    @DisplayName("getById: ADMIN → счёт отправлен")
    void getById_admin_executed() {
        AccountDto account = new AccountDto();
        account.setId(1L);
        when(kafkaTopicsConfig.getExternalAccountGetById()).thenReturn(EXTERNAL_GET_BY_ID);
        when(accountService.getAccountById(1L)).thenReturn(account);

        consumer.handleGetByIdAccount(1L, adminHeader());

        verify(accountProducer).sendExternalEvent(EXTERNAL_GET_BY_ID, account);
        verifyNoInteractions(kafkaErrorSender);
    }

    @Test
    @DisplayName("getById: ошибка сервиса после проверки токена → одно событие об ошибке")
    void getById_serviceFails_errorSent() {
        RuntimeException boom = new RuntimeException("Account not found");
        when(accountService.getAccountById(999L)).thenThrow(boom);

        consumer.handleGetByIdAccount(999L, adminHeader());

        verifyNoInteractions(accountProducer);
        verify(kafkaErrorSender).sendError(boom, ERROR_TOPIC);
    }

    // ── Отказы ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("get: USER → AccessDeniedException, сервис и продюсер не вызваны")
    void getAccounts_user_denied() {
        consumer.handleGetAccounts(TestTokens.bearer(TestTokens.user(1001L)));

        assertDeniedWith(AccessDeniedException.class);
    }

    @Test
    @DisplayName("get: OPERATOR → AccessDeniedException (персонал ≠ ADMIN)")
    void getAccounts_operator_denied() {
        consumer.handleGetAccounts(TestTokens.bearer(TestTokens.operator()));

        assertDeniedWith(AccessDeniedException.class);
    }

    @Test
    @DisplayName("get: просроченный токен → UnauthorizedException")
    void getAccounts_expired_unauthorized() {
        consumer.handleGetAccounts(TestTokens.bearer(TestTokens.expired(Role.ADMIN)));

        assertDeniedWith(UnauthorizedException.class);
    }

    @Test
    @DisplayName("getById: токен с чужой подписью → UnauthorizedException")
    void getById_foreignSignature_unauthorized() {
        consumer.handleGetByIdAccount(1L, TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)));

        assertDeniedWith(UnauthorizedException.class);
    }

    @Test
    @DisplayName("getById: мусор вместо токена → UnauthorizedException")
    void getById_garbage_unauthorized() {
        consumer.handleGetByIdAccount(1L, "Bearer not-a-jwt");

        assertDeniedWith(UnauthorizedException.class);
    }

    @Test
    @DisplayName("getById: USER → отказ")
    void getById_user_denied() {
        consumer.handleGetByIdAccount(1L, TestTokens.bearer(TestTokens.user(1001L)));

        assertDeniedWith(AccessDeniedException.class);
    }

    private void assertDeniedWith(Class<? extends Exception> expected) {
        verifyNoInteractions(accountService, accountProducer);
        ArgumentCaptor<Exception> captor = ArgumentCaptor.forClass(Exception.class);
        verify(kafkaErrorSender).sendError(captor.capture(), eq(ERROR_TOPIC));
        assertThat(captor.getValue()).isInstanceOf(expected);
        assertThat(captor.getValue().getMessage()).doesNotContain("eyJ");
        verifyNoMoreInteractions(kafkaErrorSender);
    }
}

