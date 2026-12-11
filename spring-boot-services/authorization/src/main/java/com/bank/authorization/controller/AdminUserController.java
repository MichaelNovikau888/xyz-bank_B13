package com.bank.authorization.controller;

import com.bank.authorization.dto.ChangeRoleRequest;
import com.bank.authorization.dto.ChangeStatusRequest;
import com.bank.authorization.dto.CreateStaffRequest;
import com.bank.authorization.dto.StaffUserPage;
import com.bank.authorization.dto.StaffUserResponse;
import com.bank.authorization.service.AdminUserService;
import com.bank.security.BankPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Администрирование учётных записей (B5): создание сотрудников, список, смена роли и статуса.
 *
 * <p>Один доступ на весь класс — {@code ROLE_ADMIN} (аннотация на классе: {@code SecurityCoverage} засчитывает её
 * для каждого метода). Роль, статус и правила «себе» / «последний ADMIN» — в {@link AdminUserService}.
 * Хэш пароля в ответах отсутствует по построению ({@link StaffUserResponse}).
 */
@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Administration", description = "Staff accounts: create, list, change role and status (ADMIN only)")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService adminUserService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create staff account",
            description = "Creates an OPERATOR or ADMIN with status ACTIVE and no client profile. "
                    + "Role USER is rejected: clients register themselves.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Staff account created"),
            @ApiResponse(responseCode = "400", description = "Validation error or role is not OPERATOR/ADMIN"),
            @ApiResponse(responseCode = "401", description = "No or invalid token"),
            @ApiResponse(responseCode = "403", description = "Not an administrator"),
            @ApiResponse(responseCode = "409", description = "Email already registered")
    })
    public StaffUserResponse create(@Valid @RequestBody CreateStaffRequest request,
                                    @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal) {
        return adminUserService.createStaff(request, principal);
    }

    @GetMapping
    @Operation(summary = "List users",
            description = "Page of users sorted by id. Optional filters: role (USER|OPERATOR|ADMIN), status. "
                    + "page starts at 0, size is 1..100 (default 20).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page {content,total,page,size}"),
            @ApiResponse(responseCode = "400", description = "Invalid page, size, role or status"),
            @ApiResponse(responseCode = "401", description = "No or invalid token"),
            @ApiResponse(responseCode = "403", description = "Not an administrator")
    })
    public StaffUserPage list(@RequestParam(required = false) String role,
                              @RequestParam(required = false) String status,
                              @RequestParam(defaultValue = "0") int page,
                              @RequestParam(defaultValue = "20") int size) {
        return adminUserService.list(role, status, page, size);
    }

    @PatchMapping("/{id}/role")
    @Operation(summary = "Change role of a staff account",
            description = "OPERATOR <-> ADMIN only. Clients cannot be promoted; own role cannot be changed; "
                    + "the last active ADMIN cannot lose the role.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Role changed"),
            @ApiResponse(responseCode = "400", description = "Role is not OPERATOR/ADMIN"),
            @ApiResponse(responseCode = "401", description = "No or invalid token"),
            @ApiResponse(responseCode = "403", description = "Not an administrator"),
            @ApiResponse(responseCode = "404", description = "User not found"),
            @ApiResponse(responseCode = "409", description = "Own account, client account or last active ADMIN")
    })
    public StaffUserResponse changeRole(@PathVariable long id,
                                        @Valid @RequestBody ChangeRoleRequest request,
                                        @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal) {
        return adminUserService.changeRole(id, request.role(), principal);
    }

    @PatchMapping("/{id}/status")
    @Operation(summary = "Change status of an account",
            description = "ACTIVE or BLOCKED for any account. Own status cannot be changed; "
                    + "the last active ADMIN cannot be blocked. A client without a profile stays unable to log in "
                    + "(409 PROFILE_PENDING) even when ACTIVE.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Status changed"),
            @ApiResponse(responseCode = "400", description = "Status is not ACTIVE/BLOCKED"),
            @ApiResponse(responseCode = "401", description = "No or invalid token"),
            @ApiResponse(responseCode = "403", description = "Not an administrator"),
            @ApiResponse(responseCode = "404", description = "User not found"),
            @ApiResponse(responseCode = "409", description = "Own account or last active ADMIN")
    })
    public StaffUserResponse changeStatus(@PathVariable long id,
                                          @Valid @RequestBody ChangeStatusRequest request,
                                          @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal) {
        return adminUserService.changeStatus(id, request.status(), principal);
    }
}

