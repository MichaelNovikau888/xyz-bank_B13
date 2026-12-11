package com.bank.security.spring;

import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import jakarta.annotation.security.PermitAll;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Тестовый контроллер: у каждого метода явная аннотация доступа — как требует {@code SecurityCoverage}. */
@RestController
class DemoController {

    private final BankAccess bankAccess;

    DemoController(BankAccess bankAccess) {
        this.bankAccess = bankAccess;
    }

    @GetMapping("/api/v1/demo/admin")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, String> adminOnly() {
        return Map.of("ok", "admin");
    }

    @GetMapping("/api/v1/demo/me")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> me(@AuthenticationPrincipal BankPrincipal principal) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", principal.userId());
        body.put("profileId", principal.profileId());
        body.put("roles", principal.roles().stream().map(Role::name).sorted().toList());
        return body;
    }

    @GetMapping("/api/v1/clients/{profileId}/data")
    @PreAuthorize("@bankAccess.selfOrStaff(#profileId)")
    public Map<String, Object> clientData(@PathVariable Long profileId) {
        return Map.of("profileId", profileId);
    }

    /** Обращение по id объекта: владелец известен после загрузки, аудит — вручную через {@code auditIfStaff}. */
    @GetMapping("/api/v1/demo/objects/{id}")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> objectById(@PathVariable Long id) {
        bankAccess.auditIfStaff(7L);
        return Map.of("id", id, "ownerProfileId", 7L);
    }

    @GetMapping("/api/v1/demo/boom")
    @PreAuthorize("isAuthenticated()")
    public Map<String, String> boom() {
        throw new IllegalStateException("boom");
    }

    // ── публичные пути: bank.security.public-paths = /api/v1/open/**,GET:/api/v1/public-info/** ──

    @GetMapping("/api/v1/open/ping")
    @PermitAll
    public Map<String, String> ping() {
        return Map.of("ok", "ping");
    }

    /** Путь публичный, но метод требует ADMIN: анонимному — 401, USER — 403. */
    @GetMapping("/api/v1/open/guarded")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, String> guardedOnPublicPath() {
        return Map.of("ok", "guarded");
    }

    @GetMapping("/api/v1/public-info/{id}")
    @PermitAll
    public Map<String, String> publicInfo(@PathVariable Long id) {
        return Map.of("id", String.valueOf(id));
    }

    @PostMapping("/api/v1/public-info/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, String> updatePublicInfo(@PathVariable Long id) {
        return Map.of("updated", String.valueOf(id));
    }

    // ── встроенный список публичных путей ──

    @GetMapping("/actuator/health")
    @PermitAll
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }

    @GetMapping("/actuator/env")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, String> env() {
        return Map.of("secret", "no");
    }

    @GetMapping("/v3/api-docs")
    @PermitAll
    public Map<String, String> apiDocs() {
        return Map.of("openapi", "3");
    }
}

