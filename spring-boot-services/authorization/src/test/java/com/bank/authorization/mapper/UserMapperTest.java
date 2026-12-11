package com.bank.authorization.mapper;

import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.User;
import com.bank.authorization.utils.JsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** B5: хэш не уходит наружу из маппера и сериализации; частичное обновление не затирает поля. */
@DisplayName("UserMapper — хэш и частичное обновление (B5)")
class UserMapperTest {

    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234";

    private final UserMapper mapper = new UserMapperImpl();

    @Test
    @DisplayName("toDto не копирует password")
    void toDto_doesNotCopyPassword() {
        User user = user(5L, "ROLE_ADMIN", 7L, HASH);

        UserDto dto = mapper.toDto(user);

        assertThat(dto.getPassword()).isNull();
        assertThat(dto.getId()).isEqualTo(5L);
        assertThat(dto.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(dto.getProfileId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("Даже если хэш попал в DTO, в JSON его нет (WRITE_ONLY), а на входе поле читается")
    void passwordIsWriteOnly() throws Exception {
        UserDto dto = UserDto.builder().id(1L).role("ROLE_USER").profileId(2L).password(HASH).build();

        String json = JsonUtils.toJson(dto);

        assertThat(json).doesNotContain("password").doesNotContain("$2a$");
        UserDto parsed = JsonUtils.fromJson("{\"role\":\"ROLE_USER\",\"password\":\"plain\"}", UserDto.class);
        assertThat(parsed.getPassword()).isEqualTo("plain");
    }

    @Test
    @DisplayName("Частичное обновление: null в DTO не затирает роль, профиль и пароль")
    void updateEntityFromDto_ignoresNulls() {
        User existing = user(9L, "ROLE_OPERATOR", 11L, HASH);
        UserDto patch = UserDto.builder().build(); // только пустые поля

        mapper.updateEntityFromDto(patch, existing);

        assertThat(existing.getId()).isEqualTo(9L);
        assertThat(existing.getRole()).isEqualTo("ROLE_OPERATOR");
        assertThat(existing.getProfileId()).isEqualTo(11L);
        assertThat(existing.getPassword()).isEqualTo(HASH);
    }

    @Test
    @DisplayName("Частичное обновление меняет только присланные поля, id не меняется")
    void updateEntityFromDto_changesOnlyProvidedFields() {
        User existing = user(9L, "ROLE_OPERATOR", 11L, HASH);
        UserDto patch = UserDto.builder().id(777L).role("ROLE_ADMIN").build();

        mapper.updateEntityFromDto(patch, existing);

        assertThat(existing.getId()).isEqualTo(9L);
        assertThat(existing.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(existing.getProfileId()).isEqualTo(11L);
        assertThat(existing.getPassword()).isEqualTo(HASH);
    }

    @Test
    @DisplayName("toString сущности не содержит хэш")
    void userToString_hasNoHash() {
        assertThat(user(1L, "ROLE_USER", 1L, HASH).toString()).doesNotContain("$2a$");
    }

    private static User user(Long id, String role, Long profileId, String password) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        user.setProfileId(profileId);
        user.setPassword(password);
        return user;
    }
}

