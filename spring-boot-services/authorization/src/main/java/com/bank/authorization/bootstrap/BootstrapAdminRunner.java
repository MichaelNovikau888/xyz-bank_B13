package com.bank.authorization.bootstrap;

import com.bank.authorization.entity.Role;
import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.security.CustomUserDetailsService;
import com.bank.authorization.service.UserRegistrationService.UserStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Создаёт первого администратора из переменных окружения {@code BOOTSTRAP_ADMIN_EMAIL} и
 * {@code BOOTSTRAP_ADMIN_PASSWORD} (в коде нет ни паролей, ни email по умолчанию).
 *
 * <ul>
 *   <li>Переменные заданы и в БД нет ни одного {@code ROLE_ADMIN} → создаёт ADMIN
 *       ({@code status=ACTIVE}, {@code profileId=null}, пароль — BCrypt).</li>
 *   <li>Переменные не заданы → WARN, сервис стартует (админ мог быть создан вручную или через B5).</li>
 *   <li>Идемпотентен: проверяется «есть ли хоть один ADMIN», а не «есть ли этот email».</li>
 * </ul>
 * Email и пароль в лог не пишутся.
 */
@Slf4j
@Component
public class BootstrapAdminRunner implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String email;
    private final String password;

    public BootstrapAdminRunner(UserRepository userRepository,
                                PasswordEncoder passwordEncoder,
                                @Value("${bootstrap.admin.email:}") String email,
                                @Value("${bootstrap.admin.password:}") String password) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(String... args) {
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            log.warn("BOOTSTRAP_ADMIN_EMAIL / BOOTSTRAP_ADMIN_PASSWORD are not set: "
                    + "the first administrator is not created automatically");
            return;
        }
        if (userRepository.existsByRole(Role.ROLE_ADMIN.getValue())) {
            log.info("Administrator already exists, bootstrap skipped");
            return;
        }

        final String normalizedEmail = CustomUserDetailsService.normalizeEmail(email);
        if (userRepository.existsByEmail(normalizedEmail)) {
            // Не «повышаем» чужую учётную запись до администратора.
            log.warn("Bootstrap administrator was not created: "
                    + "the configured email is already taken by a non-admin user");
            return;
        }

        User admin = new User();
        admin.setEmail(normalizedEmail);
        admin.setPassword(passwordEncoder.encode(password));
        admin.setRole(Role.ROLE_ADMIN.getValue());
        admin.setStatus(UserStatus.ACTIVE.name());
        admin.setProfileId(null);
        try {
            userRepository.save(admin);
            log.info("Bootstrap administrator created");
        } catch (DataIntegrityViolationException e) {
            // Параллельный старт другого инстанса успел раньше — это нормально.
            log.warn("Bootstrap administrator was created concurrently by another instance");
        }
    }
}


