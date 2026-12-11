package com.bank.authorization.service;

import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.User;
import com.bank.authorization.mapper.UserMapper;
import com.bank.authorization.mapper.UserMapperImpl;
import com.bank.authorization.outbox.AuthOutboxHelper;
import com.bank.authorization.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserMapper userMapper;
    @Mock
    private BCryptPasswordEncoder passwordEncoder;
    @Mock
    private AuthOutboxHelper outboxHelper;
    @InjectMocks
    private UserServiceImpl userService;
    private User user;
    private UserDto userDto;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(1L);
        user.setProfileId(100L);
        user.setPassword("encodedPassword");

        userDto = new UserDto();
        userDto.setProfileId(100L);
        userDto.setPassword("rawPassword");
    }

    @Test
    void getAllUsers_ShouldReturnUserList() {
        when(userRepository.findAll()).thenReturn(Collections.singletonList(user));
        when(userMapper.toDto(any(User.class))).thenReturn(userDto);

        List<UserDto> users = userService.getAllUsers();

        assertFalse(users.isEmpty());
        assertEquals(1, users.size());
        verify(userRepository, times(1)).findAll();
    }

    @Test
    void getAllUsers_whenRepositoryThrowsException_shouldLogErrorAndRethrow() {
        doThrow(new RuntimeException("Test exception")).when(userRepository).findAll();

        assertThrows(Exception.class, () -> userService.getAllUsers());
    }

    @Test
    void getUserById_ShouldReturnUser_WhenUserExists() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(userMapper.toDto(any(User.class))).thenReturn(userDto);

        UserDto result = userService.getUserById(1L);

        assertNotNull(result);
        assertEquals(userDto.getProfileId(), result.getProfileId());
        verify(userRepository, times(1)).findById(1L);
    }

    @Test
    void getUserById_ShouldThrowException_WhenUserNotFound() {
        when(userRepository.findById(1L)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> userService.getUserById(1L));
        verify(userRepository, times(1)).findById(1L);
    }

    @Test
    void save_ShouldEncryptPasswordAndSaveUser() {
        when(passwordEncoder.encode(anyString())).thenReturn("encodedPassword");
        when(userMapper.toEntity(any(UserDto.class))).thenReturn(user);
        when(userRepository.save(any(User.class))).thenReturn(user);
        when(userMapper.toDto(any(User.class))).thenReturn(userDto);

        UserDto savedUser = userService.save(userDto);

        assertNotNull(savedUser);
        assertEquals(userDto.getProfileId(), savedUser.getProfileId());
        verify(userRepository, times(1)).save(any(User.class));
    }

    @Test
    void save_whenRepositoryThrowsException_shouldLogErrorAndRethrow() {
        UserDto userDto = new UserDto();
        // Без этой заглушки save получал бы null, не совпадал с any(User.class), и тест проходил бы из-за NPE.
        when(userMapper.toEntity(any(UserDto.class))).thenReturn(new User());
        doThrow(new RuntimeException("Test exception")).when(userRepository).save(any(User.class));

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> userService.save(userDto));
        assertEquals("Test exception", thrown.getMessage());
        verifyNoInteractions(outboxHelper);
    }

    @Test
    void save_publishesEventWithoutPasswordHash() {
        UserServiceImpl service = new UserServiceImpl(userRepository, new UserMapperImpl(), passwordEncoder, outboxHelper);
        when(passwordEncoder.encode("rawPassword")).thenReturn("$2a$10$encodedencodedencodedencoded");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(31L);
            return saved;
        });

        UserDto result = service.save(userDto);

        ArgumentCaptor<User> persisted = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(persisted.capture());
        assertEquals("$2a$10$encodedencodedencodedencoded", persisted.getValue().getPassword());
        assertNull(result.getPassword());
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outboxHelper).enqueue(eq("auth.user.events"), eq("31"), eq("UserCreated"), payload.capture());
        assertNull(((UserDto) payload.getValue()).getPassword());
    }

    @Test
    void updateUser_ShouldUpdateExistingUser() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(userRepository.save(any(User.class))).thenReturn(user);
        when(userMapper.toDto(any(User.class))).thenReturn(userDto);

        UserDto updatedUser = userService.updateUser(1L, userDto);

        assertNotNull(updatedUser);
        assertEquals(userDto.getProfileId(), updatedUser.getProfileId());
        verify(userRepository, times(1)).save(any(User.class));
    }

    @Test
    void updateUser_doesNotWipeFieldsAbsentFromDto() {
        UserServiceImpl service = new UserServiceImpl(userRepository, new UserMapperImpl(), passwordEncoder, outboxHelper);
        User existing = new User();
        existing.setId(1L);
        existing.setRole("ROLE_OPERATOR");
        existing.setProfileId(100L);
        existing.setPassword("$2a$10$keepkeepkeepkeepkeepkeep");
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserDto result = service.updateUser(1L, UserDto.builder().role("ROLE_ADMIN").build());

        assertEquals("ROLE_ADMIN", existing.getRole());
        assertEquals(100L, existing.getProfileId());
        assertEquals("$2a$10$keepkeepkeepkeepkeepkeep", existing.getPassword());
        assertEquals("ROLE_ADMIN", result.getRole());
        assertNull(result.getPassword());
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    void updateUser_whenRepositoryThrowsException_shouldLogErrorAndRethrow() {
        long id = 456L;
        UserDto userDto = new UserDto();
        when(userRepository.findById(eq(id))).thenReturn(Optional.of(new User()));
        doThrow(new RuntimeException("Test exception")).when(userRepository).save(any(User.class));

        assertThrows(Exception.class, () -> userService.updateUser(id, userDto));
    }

    @Test
    void deleteById_ShouldDeleteUser_WhenUserExists() {
        when(userRepository.existsById(1L)).thenReturn(true);
        doNothing().when(userRepository).deleteById(1L);

        assertDoesNotThrow(() -> userService.deleteById(1L));
        verify(userRepository, times(1)).deleteById(1L);
    }

    @Test
    void deleteById_ShouldThrowException_WhenUserNotFound() {
        when(userRepository.existsById(1L)).thenReturn(false);

        assertThrows(EntityNotFoundException.class, () -> userService.deleteById(1L));
        verify(userRepository, times(0)).deleteById(1L);
    }
}




