package com.bank.authorization.handler;

import com.bank.authorization.dto.KafkaRequest;
import com.bank.authorization.dto.KafkaResponse;
import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.User;
import com.bank.authorization.mapper.UserMapperImpl;
import com.bank.authorization.metrics.AuthMetrics;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.UserService;
import com.bank.authorization.utils.JsonUtils;
import com.bank.authorization.utils.ResponseFactory;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Kafka-команды {@code user.*} (B5): доступ только у ADMIN, проверка — первой операцией; отказ — один ответ без
 * побочных эффектов; в ответах нет текста внутренних исключений и хэша пароля. Токены — только {@link TestTokens}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserCommandHandler — Kafka user.* (B5)")
class UserCommandHandlerTest {

    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234";

    @Mock
    private UserService userService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private KafkaTemplate<String, KafkaResponse> kafkaTemplate;

    private UserCommandHandler handler;

    @BeforeEach
    void setUp() {
        handler = new UserCommandHandler(new ObjectMapper(), userService, userRepository, new UserMapperImpl(),
                kafkaTemplate, new ResponseFactory(), TestTokens.verifier(),
                new AuthMetrics(new SimpleMeterRegistry(), mock(UserRepository.class)));
        ReflectionTestUtils.setField(handler, "userCreateResponseTopic", "user.create.response");
        ReflectionTestUtils.setField(handler, "userUpdateResponseTopic", "user.update.response");
        ReflectionTestUtils.setField(handler, "userDeleteResponseTopic", "user.delete.response");
        ReflectionTestUtils.setField(handler, "userGetResponseTopic", "user.get.response");
        ReflectionTestUtils.setField(handler, "userGetAllResponseTopic", "user.get.all.response");
    }

    // ── отказ в доступе: все пять команд ──────────────────────────────────────

    @Test
    @DisplayName("USER и OPERATOR → ACCESS_DENIED; просроченный, чужая подпись, мусор, пусто, null → UNAUTHORIZED; "
            + "по одному ответу, без обращений к сервису и БД")
    void nonAdminTokens_areRejectedWithoutSideEffects() {
        String payload = "{\"role\":\"ROLE_USER\",\"password\":\"x\"}";
        List<String[]> cases = List.of(
                new String[]{TestTokens.user(5), UserCommandHandler.ACCESS_DENIED},
                new String[]{TestTokens.operator(), UserCommandHandler.ACCESS_DENIED},
                new String[]{TestTokens.expired(Role.ADMIN), UserCommandHandler.UNAUTHORIZED},
                new String[]{TestTokens.signedWithOtherSecret(Role.ADMIN), UserCommandHandler.UNAUTHORIZED},
                new String[]{"obviously.invalid.token", UserCommandHandler.UNAUTHORIZED},
                new String[]{"", UserCommandHandler.UNAUTHORIZED},
                new String[]{null, UserCommandHandler.UNAUTHORIZED});
        List<BiConsumer<UserCommandHandler, KafkaRequest>> commands = List.of(
                UserCommandHandler::handleCreateUser, UserCommandHandler::handleUpdateUser,
                UserCommandHandler::handleDeleteUser, UserCommandHandler::handleGetUser,
                UserCommandHandler::handleGetAllUsers);

        int sent = 0;
        for (String[] testCase : cases) {
            for (BiConsumer<UserCommandHandler, KafkaRequest> command : commands) {
                command.accept(handler, request(testCase[0], payload));
                sent++;
            }
        }

        ArgumentCaptor<KafkaResponse> responses = ArgumentCaptor.forClass(KafkaResponse.class);
        verify(kafkaTemplate, times(sent)).send(any(String.class), responses.capture());
        int index = 0;
        for (String[] testCase : cases) {
            for (int i = 0; i < commands.size(); i++) {
                KafkaResponse response = responses.getAllValues().get(index++);
                assertThat(response.isSuccess()).isFalse();
                assertThat(response.getMessage()).isEqualTo(testCase[1]);
                assertThat(response.getData()).isNull();
            }
        }
        verifyNoInteractions(userService, userRepository);
    }

    // ── ADMIN ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("ADMIN: создание выполняется, ответ — успех; пароль в ответе отсутствует")
    void admin_canCreate() {
        UserDto created = UserDto.builder().id(1L).role("ROLE_USER").profileId(5L).build();
        when(userService.save(any(UserDto.class))).thenReturn(created);

        handler.handleCreateUser(request(TestTokens.admin(), "{\"profileId\":5,\"role\":\"ROLE_USER\",\"password\":\"x\"}"));

        KafkaResponse response = singleResponse("user.create.response");
        assertThat(response.isSuccess()).isTrue();
        assertThat(JsonUtils.toJson(response)).doesNotContain("password").doesNotContain("$2a$");
    }

    @Test
    @DisplayName("Идемпотентный CREATE возвращает DTO, а не сущность: хэша в ответе нет")
    void idempotentCreate_doesNotLeakHash() {
        User existing = new User();
        existing.setId(3L);
        existing.setRole("ROLE_USER");
        existing.setProfileId(5L);
        existing.setPassword(HASH);
        when(userRepository.findByProfileId(5L)).thenReturn(Optional.of(existing));

        handler.handleCreateUser(request(TestTokens.admin(), "{\"profileId\":5,\"role\":\"ROLE_USER\"}"));

        KafkaResponse response = singleResponse("user.create.response");
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getData()).isInstanceOf(UserDto.class);
        assertThat(JsonUtils.toJson(response)).doesNotContain("$2a$").doesNotContain("password");
        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("Ошибка внутри команды: в ответе фиксированное сообщение, текста исключения нет")
    void internalError_doesNotLeakExceptionMessage() {
        when(userService.save(any(UserDto.class)))
                .thenThrow(new RuntimeException("SECRET-DETAIL jdbc:postgresql://db key (email)=(a@b.c)"));

        handler.handleCreateUser(request(TestTokens.admin(), "{\"profileId\":9,\"role\":\"ROLE_USER\"}"));

        KafkaResponse response = singleResponse("user.create.response");
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getMessage()).isEqualTo("Error creating user");
        assertThat(response.getMessage()).doesNotContain("SECRET-DETAIL");
    }

    @Test
    @DisplayName("Битый JSON и нечисловой id — понятные фиксированные сообщения; «не найден» без текста исключения")
    void clientErrors_haveFixedMessages() {
        handler.handleCreateUser(request(TestTokens.admin(), "{not json"));
        assertThat(singleResponse("user.create.response").getMessage()).isEqualTo("Invalid JSON format");

        handler.handleGetUser(request(TestTokens.admin(), "abc"));
        assertThat(singleResponse("user.get.response").getMessage()).isEqualTo("Invalid user id");
    }

    @Test
    @DisplayName("Пользователь не найден (EntityNotFoundException) → «User not found»")
    void notFound_hasFixedMessage() {
        when(userService.getUserById(77L)).thenThrow(new EntityNotFoundException("User not found with id: 77 SECRET"));

        handler.handleGetUser(request(TestTokens.admin(), "77"));

        KafkaResponse response = singleResponse("user.get.response");
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getMessage()).isEqualTo("User not found");
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private KafkaResponse singleResponse(String topic) {
        ArgumentCaptor<KafkaResponse> captor = ArgumentCaptor.forClass(KafkaResponse.class);
        verify(kafkaTemplate).send(eq(topic), captor.capture());
        return captor.getValue();
    }

    private static KafkaRequest request(String token, String payload) {
        KafkaRequest request = new KafkaRequest();
        request.setRequestId("req-1");
        request.setJwtToken(token);
        request.setPayload(payload);
        return request;
    }
}

