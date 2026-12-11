package com.bank.authorization.handler;

import com.bank.authorization.dto.KafkaRequest;
import com.bank.authorization.dto.KafkaResponse;
import com.bank.authorization.dto.UserDto;
import com.bank.authorization.mapper.UserMapper;
import com.bank.authorization.metrics.AuthMetrics;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.UserService;
import com.bank.authorization.utils.ResponseFactory;
import com.bank.security.AccessDeniedException;
import com.bank.security.AccessPolicy;
import com.bank.security.JwtVerifier;
import com.bank.security.UnauthorizedException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.annotation.Timed;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/**
 * Обработчик Kafka-команд управления пользователями ({@code user.*}).
 *
 * <p><b>Доступ (B5):</b> у слушателя нет HTTP-контекста, поэтому {@code @PreAuthorize} не работает — токен
 * проверяет {@link JwtVerifier}, роль — {@link AccessPolicy#requireAdmin}, и это <b>первая операция</b> в каждом
 * {@code try}: до разбора payload и любых обращений к БД. Отказ даёт ровно один ответ об ошибке
 * ({@code UNAUTHORIZED} или {@code ACCESS_DENIED}) и никаких побочных эффектов.
 *
 * <p><b>Ответы об ошибках</b> не содержат текста внутренних исключений ({@code e.getMessage()}): только
 * фиксированные сообщения. В ответах и событиях пароля/хэша нет ({@code UserDto.password} — write-only).
 *
 * <p>Idempotency (at-least-once):
 * <ul>
 *   <li>CREATE — {@code findByProfileId} перед созданием; существующий пользователь возвращается без дубля;</li>
 *   <li>UPDATE — идемпотентен; несуществующий id → ошибка «User not found», запись не создаётся;</li>
 *   <li>DELETE — защита {@code existsById} внутри {@code UserServiceImpl};</li>
 *   <li>GET / GET_ALL — всегда идемпотентны.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserCommandHandler {

    static final String UNAUTHORIZED = "UNAUTHORIZED";
    static final String ACCESS_DENIED = "ACCESS_DENIED";

    @Value("${topics.user_create_response}") private String userCreateResponseTopic;
    @Value("${topics.user_update_response}") private String userUpdateResponseTopic;
    @Value("${topics.user_delete_response}") private String userDeleteResponseTopic;
    @Value("${topics.user_get_response}")    private String userGetResponseTopic;
    @Value("${topics.user_get_all_response}") private String userGetAllResponseTopic;

    private final ObjectMapper objectMapper;
    private final UserService userService;
    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final KafkaTemplate<String, KafkaResponse> kafkaTemplate;
    private final ResponseFactory responseFactory;
    private final JwtVerifier jwtVerifier;
    private final AuthMetrics authMetrics;

    @Timed("kafka_handleCreateUser")
    public void handleCreateUser(KafkaRequest request) {
        KafkaResponse response;
        try {
            requireAdmin(request);
            UserDto userDto = objectMapper.readValue(request.getPayload(), UserDto.class);

            // ── Idempotency: CREATE ──────────────────────────────────────────
            if (userDto.getProfileId() != null) {
                var existing = userRepository.findByProfileId(userDto.getProfileId());
                if (existing.isPresent()) {
                    log.warn("Idempotency: user with profileId={} already exists, returning existing",
                            userDto.getProfileId());
                    authMetrics.getUserIdempotentSkipped().increment();
                    // Через DTO, а не сущность: в ответ не должен попасть хэш пароля.
                    response = responseFactory.createSuccessResponse(
                            request.getRequestId(), "User already exists (idempotent)",
                            userMapper.toDto(existing.get()));
                    kafkaTemplate.send(userCreateResponseTopic, response);
                    return;
                }
            }
            // ────────────────────────────────────────────────────────────────

            UserDto created = userService.save(userDto);
            authMetrics.getUserCreated().increment();
            response = responseFactory.createSuccessResponse(request.getRequestId(), "User created successfully", created);

        } catch (Exception e) {
            response = failure(request, "creating user", e);
        }
        kafkaTemplate.send(userCreateResponseTopic, response);
    }

    @Timed("kafka_handleUpdateUser")
    public void handleUpdateUser(KafkaRequest request) {
        KafkaResponse response;
        try {
            requireAdmin(request);
            UserDto userDto = objectMapper.readValue(request.getPayload(), UserDto.class);

            // ── Idempotency: UPDATE — проверяем что пользователь существует ──
            if (userDto.getId() != null && !userRepository.existsById(userDto.getId())) {
                log.warn("Idempotency: user id={} not found for update, skipping", userDto.getId());
                response = responseFactory.createErrorResponse(request.getRequestId(),
                        "User not found: " + userDto.getId());
                kafkaTemplate.send(userUpdateResponseTopic, response);
                return;
            }
            // ────────────────────────────────────────────────────────────────

            UserDto updated = userService.updateUser(userDto.getId(), userDto);
            authMetrics.getUserUpdated().increment();
            response = responseFactory.createSuccessResponse(request.getRequestId(), "User updated successfully", updated);

        } catch (Exception e) {
            response = failure(request, "updating user", e);
        }
        kafkaTemplate.send(userUpdateResponseTopic, response);
    }

    @Timed("kafka_handleDeleteUser")
    public void handleDeleteUser(KafkaRequest request) {
        KafkaResponse response;
        try {
            requireAdmin(request);
            Long userId = Long.valueOf(request.getPayload());
            // UserServiceImpl.deleteById уже содержит idempotency-guard (existsById)
            userService.deleteById(userId);
            authMetrics.getUserDeleted().increment();
            response = responseFactory.createSuccessResponse(request.getRequestId(), "User deleted successfully", null);
        } catch (Exception e) {
            response = failure(request, "deleting user", e);
        }
        kafkaTemplate.send(userDeleteResponseTopic, response);
    }

    @Timed("kafka_handleGetUser")
    public void handleGetUser(KafkaRequest request) {
        KafkaResponse response;
        try {
            requireAdmin(request);
            Long userId = Long.valueOf(request.getPayload());
            UserDto user = userService.getUserById(userId);
            response = responseFactory.createSuccessResponse(request.getRequestId(), "User retrieved successfully", user);
        } catch (Exception e) {
            response = failure(request, "retrieving user", e);
        }
        kafkaTemplate.send(userGetResponseTopic, response);
    }

    @Timed("kafka_handleGetAllUsers")
    public void handleGetAllUsers(KafkaRequest request) {
        KafkaResponse response;
        try {
            requireAdmin(request);
            response = responseFactory.createSuccessResponse(request.getRequestId(), "Users retrieved successfully",
                    userService.getAllUsers());
        } catch (Exception e) {
            response = failure(request, "retrieving all users", e);
        }
        kafkaTemplate.send(userGetAllResponseTopic, response);
    }

    /** Токен проверяет ядро, роль — {@link AccessPolicy}: единое правило с HTTP-частью (SPEC §5, п. 8). */
    private void requireAdmin(KafkaRequest request) {
        AccessPolicy.requireAdmin(jwtVerifier.verify(request.getJwtToken()));
    }

    /**
     * Единый ответ об ошибке без текста внутренних исключений. В лог попадает только тип исключения:
     * сообщение драйвера БД может содержать значения полей.
     */
    private KafkaResponse failure(KafkaRequest request, String action, Exception e) {
        final String requestId = request.getRequestId();
        if (e instanceof UnauthorizedException) {
            log.warn("Kafka command rejected while {}: missing or invalid token", action);
            return responseFactory.createErrorResponse(requestId, UNAUTHORIZED);
        }
        if (e instanceof AccessDeniedException) {
            log.warn("Kafka command rejected while {}: administrator role required", action);
            return responseFactory.createErrorResponse(requestId, ACCESS_DENIED);
        }
        if (e instanceof JsonProcessingException) {
            log.error("Invalid JSON while {}", action);
            return responseFactory.createErrorResponse(requestId, "Invalid JSON format");
        }
        if (e instanceof EntityNotFoundException) {
            log.warn("User not found while {}", action);
            return responseFactory.createErrorResponse(requestId, "User not found");
        }
        if (e instanceof NumberFormatException) {
            log.error("Invalid user id while {}", action);
            return responseFactory.createErrorResponse(requestId, "Invalid user id");
        }
        log.error("Error {}: {}", action, e.getClass().getSimpleName());
        log.debug("Details of the error while {}", action, e);
        return responseFactory.createErrorResponse(requestId, "Error " + action);
    }
}

