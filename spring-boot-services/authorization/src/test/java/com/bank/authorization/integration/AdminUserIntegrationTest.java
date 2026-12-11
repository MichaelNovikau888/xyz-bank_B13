package com.bank.authorization.integration;

import com.bank.authorization.entity.Audit;
import com.bank.authorization.entity.User;
import com.bank.authorization.outbox.OutboxEvent;
import com.bank.authorization.outbox.OutboxRepository;
import com.bank.authorization.repository.AuditRepository;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.ProfileActivationService;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Администрирование учётных записей (B5): создание сотрудников, список, смена роли и статуса, правила
 * «себе» и «последний ADMIN», аудит с актором, отсутствие хэшей.
 *
 * <p>Общая БД и общий Spring-контекст: у каждого теста свои email (UUID); таблицы не чистятся
 * (outbox-реле работает). Токен «любого администратора» — {@link TestTokens#admin()} (его {@code sub} не id
 * пользователя БД); токен администратора с настоящим {@code users.id} — через {@code POST /auth/login}.
 */
@DisplayName("AdminUserController — персонал, роли, статусы (B5)")
class AdminUserIntegrationTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/admin/users";
    private static final String PASSWORD = "Correct-pass-1@";
    private static final String HASH_MARK = "$2";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AuditRepository auditRepository;
    @Autowired
    private OutboxRepository outboxRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private ProfileActivationService profileActivationService;

    private final String anyAdmin = TestTokens.bearer(TestTokens.admin());

    // ── создание сотрудника ───────────────────────────────────────────────────

    @Test
    @DisplayName("Создание OPERATOR и ADMIN: ACTIVE, без профиля; сотрудник входит, токен с нужной ролью и без profileId")
    void createStaff_canLogin() throws Exception {
        for (Role role : new Role[]{Role.OPERATOR, Role.ADMIN}) {
            String email = uniqueEmail("staff");

            MvcResult created = send(post(BASE), anyAdmin, createBody(email, role.name()))
                    .andExpect(status().isCreated())
                    .andReturn();
            JsonNode body = json(created);

            assertThat(body.get("role").asText()).isEqualTo(role.name());
            assertThat(body.get("status").asText()).isEqualTo("ACTIVE");
            assertThat(body.hasNonNull("profileId")).isFalse();
            assertThat(created.getResponse().getContentAsString()).doesNotContain(HASH_MARK).doesNotContain("password");

            BankPrincipal principal = TestTokens.verifier().verify(loginToken(email));
            assertThat(principal.roles()).containsExactly(role);
            assertThat(principal.profileId()).isNull();
            assertThat(principal.userId()).isEqualTo(body.get("id").asText());
        }
    }

    @Test
    @DisplayName("Роль USER, неизвестная роль и ROLE_-префикс → 400, пользователь не создаётся")
    void createStaff_nonStaffRole_returns400() throws Exception {
        for (String role : new String[]{"USER", "ROOT", "ROLE_ADMIN"}) {
            String email = uniqueEmail("badrole");

            send(post(BASE), anyAdmin, createBody(email, role))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

            assertThat(userRepository.existsByEmail(email)).isFalse();
        }
    }

    @Test
    @DisplayName("Email нормализуется (нижний регистр); тот же email в другом регистре и email клиента → 409 CONFLICT")
    void createStaff_duplicateEmail_returns409() throws Exception {
        String email = uniqueEmail("dup");
        send(post(BASE), anyAdmin, createBody(email.toUpperCase(), "OPERATOR"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email));
        assertThat(userRepository.existsByEmail(email)).isTrue();

        send(post(BASE), anyAdmin, createBody(email, "ADMIN"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        User client = saveUser("ROLE_USER", 15L, "ACTIVE");
        send(post(BASE), anyAdmin, createBody(client.getEmail(), "OPERATOR"))
                .andExpect(status().isConflict());
        assertThat(userRepository.findById(client.getId()).orElseThrow().getRole()).isEqualTo("ROLE_USER");
    }

    @Test
    @DisplayName("Нет email/password/fullName, пустой пароль, email не адрес, неизвестное поле → 400 ApiError; "
            + "значения в ответе не повторяются; запись не создаётся")
    void createStaff_invalidBody_returns400() throws Exception {
        String email = uniqueEmail("blankpass");
        String blankPassword = send(post(BASE), anyAdmin, createBody(email, "OPERATOR", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andReturn().getResponse().getContentAsString();
        assertThat(blankPassword).contains("password").doesNotContain(email);
        assertThat(userRepository.existsByEmail(email)).isFalse();

        send(post(BASE), anyAdmin, createBody("not-an-email", "OPERATOR")).andExpect(status().isBadRequest());

        // нет email / password / fullName
        for (String missing : new String[]{"email", "password", "fullName"}) {
            Map<String, Object> body = new java.util.HashMap<>(Map.of("email", uniqueEmail("missing"),
                    "password", PASSWORD, "fullName", "Missing Field", "role", "OPERATOR"));
            body.remove(missing);
            send(post(BASE), anyAdmin, objectMapper.writeValueAsString(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        }

        Map<String, Object> withStatus = Map.of("email", uniqueEmail("extra"), "password", PASSWORD,
                "fullName", "Extra Field", "role", "OPERATOR", "status", "BLOCKED");
        send(post(BASE), anyAdmin, objectMapper.writeValueAsString(withStatus))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    @DisplayName("Гонка: два одновременных запроса с одним email → один 201, другой 409 CONFLICT")
    void createStaff_parallelSameEmail_oneCreatedOneConflict() throws Exception {
        String email = uniqueEmail("race");
        String body = createBody(email, "OPERATOR");
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    MvcResult result = send(post(BASE), anyAdmin, body).andReturn();
                    if (result.getResponse().getStatus() == 409) {
                        assertThat(result.getResponse().getContentAsString()).contains("\"code\":\"CONFLICT\"");
                    }
                    return result.getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new java.util.ArrayList<>();
            for (java.util.concurrent.Future<Integer> future : results) {
                statuses.add(future.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(userRepository.findByEmail(email)).isPresent();
    }

    // ── список ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Список: формат §4.3, сортировка по id, фильтры role и status, без хэшей")
    void list_filtersAndFormat() throws Exception {
        User first = saveUser("ROLE_OPERATOR", null, "ACTIVE");
        User second = saveUser("ROLE_OPERATOR", null, "BLOCKED");
        User third = saveUser("ROLE_OPERATOR", null, "ACTIVE");

        MvcResult firstPage = send(get(BASE + "?role=OPERATOR&status=ACTIVE&page=0&size=100"), anyAdmin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.total").isNumber())
                .andReturn();
        assertThat(firstPage.getResponse().getContentAsString()).doesNotContain(HASH_MARK).doesNotContain("password");

        // В общей БД много сотрудников от других тестов: проходим все страницы, сортировка по id сквозная.
        List<Long> ids = new java.util.ArrayList<>();
        for (int page = 0; ; page++) {
            JsonNode content = json(send(get(BASE + "?role=OPERATOR&status=ACTIVE&page=" + page + "&size=100"),
                    anyAdmin, null).andExpect(status().isOk()).andReturn()).get("content");
            if (content.isEmpty()) {
                break;
            }
            content.forEach(node -> {
                assertThat(node.get("role").asText()).isEqualTo("OPERATOR");
                assertThat(node.get("status").asText()).isEqualTo("ACTIVE");
                ids.add(node.get("id").asLong());
            });
        }
        assertThat(ids).contains(first.getId(), third.getId()).doesNotContain(second.getId());
        assertThat(ids).isSorted();
    }

    @Test
    @DisplayName("Список: size = 1 даёт одну запись и total не меньше числа созданных; страница за пределами пуста")
    void list_paging() throws Exception {
        saveUser("ROLE_OPERATOR", null, "ACTIVE");
        saveUser("ROLE_OPERATOR", null, "ACTIVE");

        send(get(BASE), anyAdmin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));

        MvcResult one = send(get(BASE + "?role=OPERATOR&page=0&size=1"), anyAdmin, null)
                .andExpect(status().isOk()).andReturn();
        assertThat(json(one).get("content")).hasSize(1);
        assertThat(json(one).get("total").asLong()).isGreaterThanOrEqualTo(2);

        send(get(BASE + "?role=OPERATOR&page=100000&size=100"), anyAdmin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    @DisplayName("Список: page < 0, size 0 и 101, неизвестные role и status → 400")
    void list_invalidParameters_return400() throws Exception {
        for (String query : new String[]{"page=-1", "size=0", "size=101", "role=BOSS", "status=SLEEPING", "size=abc"}) {
            send(get(BASE + "?" + query), anyAdmin, null).andExpect(status().isBadRequest());
        }
    }

    // ── смена роли ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Смена роли staff ↔ staff: ответ, БД и вход с новой ролью")
    void changeRole_staffToStaff() throws Exception {
        saveUser("ROLE_ADMIN", null, "ACTIVE"); // «другой» активный администратор: цель не последняя
        User target = saveUser("ROLE_OPERATOR", null, "ACTIVE");

        send(patch(BASE + "/" + target.getId() + "/role"), anyAdmin, "{\"role\":\"ADMIN\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));
        assertThat(userRepository.findById(target.getId()).orElseThrow().getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(TestTokens.verifier().verify(loginToken(target.getEmail())).roles()).containsExactly(Role.ADMIN);

        send(patch(BASE + "/" + target.getId() + "/role"), anyAdmin, "{\"role\":\"OPERATOR\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("OPERATOR"));
        assertThat(userRepository.findById(target.getId()).orElseThrow().getRole()).isEqualTo("ROLE_OPERATOR");
    }

    @Test
    @DisplayName("Клиента повысить нельзя (409), роль USER в запросе → 400, неизвестный id → 404")
    void changeRole_clientAndInvalidCases() throws Exception {
        User client = saveUser("ROLE_USER", 21L, "ACTIVE");

        send(patch(BASE + "/" + client.getId() + "/role"), anyAdmin, "{\"role\":\"ADMIN\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        assertThat(userRepository.findById(client.getId()).orElseThrow().getRole()).isEqualTo("ROLE_USER");

        send(patch(BASE + "/" + client.getId() + "/role"), anyAdmin, "{\"role\":\"USER\"}")
                .andExpect(status().isBadRequest());
        send(patch(BASE + "/" + Long.MAX_VALUE + "/role"), anyAdmin, "{\"role\":\"ADMIN\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        send(patch(BASE + "/" + Long.MAX_VALUE + "/status"), anyAdmin, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // отклонённые запросы не оставляют записи аудита об успешной смене
        assertThat(auditRepository.findFirstByEntityId(client.getId())).isEmpty();
    }

    // ── смена статуса ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("BLOCKED закрывает вход (403 ACCOUNT_BLOCKED), ACTIVE открывает; PENDING_PROFILE как статус → 400")
    void changeStatus_blocksAndUnblocksLogin() throws Exception {
        User target = saveUser("ROLE_OPERATOR", null, "ACTIVE");
        login(target.getEmail()).andExpect(status().isOk());

        send(patch(BASE + "/" + target.getId() + "/status"), anyAdmin, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"));
        login(target.getEmail())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_BLOCKED"));

        send(patch(BASE + "/" + target.getId() + "/status"), anyAdmin, "{\"status\":\"ACTIVE\"}")
                .andExpect(status().isOk());
        login(target.getEmail()).andExpect(status().isOk());

        send(patch(BASE + "/" + target.getId() + "/status"), anyAdmin, "{\"status\":\"PENDING_PROFILE\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Клиент без профиля: ACTIVE не открывает вход (409 PROFILE_PENDING)")
    void changeStatus_activeClientWithoutProfile_stillPending() throws Exception {
        User client = saveUser("ROLE_USER", null, "PENDING_PROFILE");

        send(patch(BASE + "/" + client.getId() + "/status"), anyAdmin, "{\"status\":\"ACTIVE\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        login(client.getEmail())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFILE_PENDING"));
    }

    @Test
    @DisplayName("Блок клиента до profile.created переживает активацию B4: статус BLOCKED, профиль не записан")
    void blockedClient_isNotActivatedByProfileCreated() throws Exception {
        User client = saveUser("ROLE_USER", null, "PENDING_PROFILE");
        send(patch(BASE + "/" + client.getId() + "/status"), anyAdmin, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isOk());

        ProfileActivationService.Result result = profileActivationService.activate(client.getId(), 321L);

        assertThat(result).isEqualTo(ProfileActivationService.Result.NOT_APPLICABLE);
        User after = userRepository.findById(client.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo("BLOCKED");
        assertThat(after.getProfileId()).isNull();
    }

    // ── «себе» и «последний ADMIN» ────────────────────────────────────────────

    @Test
    @DisplayName("Администратор не меняет собственную роль и статус (токен с настоящим users.id) → 409")
    void changeOwnRoleAndStatus_returns409() throws Exception {
        saveUser("ROLE_ADMIN", null, "ACTIVE"); // другой администратор есть — отказ именно из-за «себе»
        User me = saveUser("ROLE_ADMIN", null, "ACTIVE");
        String myToken = TestTokens.bearer(loginToken(me.getEmail()));

        send(patch(BASE + "/" + me.getId() + "/role"), myToken, "{\"role\":\"OPERATOR\"}")
                .andExpect(status().isConflict());
        send(patch(BASE + "/" + me.getId() + "/status"), myToken, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isConflict());

        User after = userRepository.findById(me.getId()).orElseThrow();
        assertThat(after.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(after.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("Последний активный ADMIN: роль не снять и не заблокировать; появился второй — можно; "
            + "после этого последним стал другой")
    void lastActiveAdmin_isProtected_sequentialScenario() throws Exception {
        User last = saveUser("ROLE_ADMIN", null, "ACTIVE");
        blockAllActiveAdminsExcept(last.getId());

        send(patch(BASE + "/" + last.getId() + "/role"), anyAdmin, "{\"role\":\"OPERATOR\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        send(patch(BASE + "/" + last.getId() + "/status"), anyAdmin, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isConflict());
        assertThat(userRepository.findById(last.getId()).orElseThrow().getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(userRepository.findById(last.getId()).orElseThrow().getStatus()).isEqualTo("ACTIVE");

        User second = saveUser("ROLE_ADMIN", null, "ACTIVE");
        send(patch(BASE + "/" + last.getId() + "/role"), anyAdmin, "{\"role\":\"OPERATOR\"}")
                .andExpect(status().isOk());

        send(patch(BASE + "/" + second.getId() + "/status"), anyAdmin, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isConflict());
        assertThat(userRepository.findById(second.getId()).orElseThrow().getStatus()).isEqualTo("ACTIVE");
    }

    // ── аудит и хэши ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("Аудит: создание и смена роли записаны с актором из токена, без пароля и хэша")
    void audit_recordsActorFromToken() throws Exception {
        saveUser("ROLE_ADMIN", null, "ACTIVE");
        User actorUser = saveUser("ROLE_ADMIN", null, "ACTIVE");
        String actorId = String.valueOf(actorUser.getId());
        String actorToken = TestTokens.bearer(loginToken(actorUser.getEmail()));

        long createdId = json(send(post(BASE), actorToken, createBody(uniqueEmail("audited"), "OPERATOR"))
                .andExpect(status().isCreated()).andReturn()).get("id").asLong();

        Audit created = auditRepository.findFirstByEntityId(createdId).orElseThrow();
        assertThat(created.getOperationType()).isEqualTo("CREATE");
        assertThat(created.getCreatedBy()).isEqualTo(actorId).isNotEqualTo("SYSTEM");
        assertThat(created.getEntityJson()).contains("OPERATOR").doesNotContain(HASH_MARK).doesNotContain("password");

        send(patch(BASE + "/" + createdId + "/role"), actorToken, "{\"role\":\"ADMIN\"}").andExpect(status().isOk());

        Audit changed = auditRepository.findFirstByEntityId(createdId).orElseThrow();
        assertThat(changed.getOperationType()).isEqualTo("UPDATE");
        assertThat(changed.getModifiedBy()).isEqualTo(actorId);
        assertThat(changed.getNewEntityJson()).contains("ADMIN").doesNotContain(HASH_MARK).doesNotContain("password");
    }

    @Test
    @DisplayName("Аудит: у клиента из регистрации записи не было — смена статуса создаёт её с актором")
    void audit_statusChangeOfClientWithoutAuditRow() throws Exception {
        User client = saveUser("ROLE_USER", 77L, "ACTIVE");
        assertThat(auditRepository.findFirstByEntityId(client.getId())).isEmpty();

        send(patch(BASE + "/" + client.getId() + "/status"), anyAdmin, "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isOk());

        Audit audit = auditRepository.findFirstByEntityId(client.getId()).orElseThrow();
        assertThat(audit.getOperationType()).isEqualTo("UPDATE");
        assertThat(audit.getCreatedBy()).isEqualTo("admin-9000");
        assertThat(audit.getEntityJson()).contains("BLOCKED");
    }

    @Test
    @DisplayName("В payload outbox (auth.user.events) и в JSON аудита нет признака bcrypt")
    void noHashInOutboxAndAudit() throws Exception {
        long id = json(send(post(BASE), anyAdmin, createBody(uniqueEmail("nohash"), "ADMIN"))
                .andExpect(status().isCreated()).andReturn()).get("id").asLong();

        List<OutboxEvent> events = outboxRepository.findAll().stream()
                .filter(e -> "auth.user.events".equals(e.getTopic()) && String.valueOf(id).equals(e.getPartitionKey()))
                .toList();
        assertThat(events).isNotEmpty();
        events.forEach(e -> assertThat(e.getPayload()).doesNotContain(HASH_MARK).doesNotContain("password"));

        Audit audit = auditRepository.findFirstByEntityId(id).orElseThrow();
        assertThat(audit.getEntityJson()).doesNotContain(HASH_MARK);
        // сам хэш в БД есть — иначе вход был бы невозможен
        assertThat(userRepository.findById(id).orElseThrow().getPassword()).startsWith(HASH_MARK);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                               String bearer, String body) throws Exception {
        builder.header("Authorization", bearer);
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(builder);
    }

    private String createBody(String email, String role) throws Exception {
        return createBody(email, role, PASSWORD);
    }

    private String createBody(String email, String role, String password) throws Exception {
        return objectMapper.writeValueAsString(Map.of("email", email, "password", password,
                "fullName", "Staff Member", "role", role));
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private ResultActions login(String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))));
    }

    private String loginToken(String email) throws Exception {
        return json(login(email).andExpect(status().isOk()).andReturn()).get("accessToken").asText();
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.test";
    }

    private User saveUser(String role, Long profileId, String status) {
        User user = new User();
        user.setEmail(uniqueEmail("admin-it"));
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setRole(role);
        user.setProfileId(profileId);
        user.setStatus(status);
        return userRepository.save(user);
    }

    /** Условие «последнего администратора»: все остальные активные ADMIN блокируются (учётки других тестов не нужны). */
    private void blockAllActiveAdminsExcept(Long keepId) {
        for (User user : userRepository.findAll()) {
            if ("ROLE_ADMIN".equals(user.getRole()) && "ACTIVE".equals(user.getStatus())
                    && !keepId.equals(user.getId())) {
                user.setStatus("BLOCKED");
                userRepository.save(user);
            }
        }
    }
}

