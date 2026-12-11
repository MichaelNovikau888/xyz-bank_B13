package com.bank.security;

/**
 * Единственное место, где решается «можно ли этому субъекту смотреть данные этого клиента» (SPEC §1).
 * Статические методы бросают {@link UnauthorizedException} (субъекта нет) или
 * {@link AccessDeniedException} (прав не хватает).
 *
 * <p>Используется Kafka-слушателями и внутри {@code BankAccess} адаптеров (Spring/Quarkus).
 * В Spring HTTP-коде напрямую не вызывается.
 */
public final class AccessPolicy {

    private AccessPolicy() {
    }

    /** Требует хотя бы одну из ролей. */
    public static void requireRole(BankPrincipal principal, Role... roles) {
        requireAuthenticated(principal);
        if (roles == null || roles.length == 0) {
            throw new IllegalArgumentException("roles must not be empty");
        }
        for (Role role : roles) {
            if (principal.hasRole(role)) {
                return;
            }
        }
        throw new AccessDeniedException("Access denied");
    }

    /** Требует оператора или администратора. */
    public static void requireStaff(BankPrincipal principal) {
        requireRole(principal, Role.OPERATOR, Role.ADMIN);
    }

    /** Требует администратора. */
    public static void requireAdmin(BankPrincipal principal) {
        requireRole(principal, Role.ADMIN);
    }

    /**
     * Доступ к данным клиента {@code targetProfileId}.
     * <ul>
     *   <li>staff → {@link AccessKind#STAFF};</li>
     *   <li>USER и {@code principal.profileId() == targetProfileId} → {@link AccessKind#SELF};</li>
     *   <li>иначе → {@link AccessDeniedException}.</li>
     * </ul>
     */
    public static AccessKind requireSelfOrStaff(BankPrincipal principal, long targetProfileId) {
        requireAuthenticated(principal);
        if (principal.isStaff()) {
            return AccessKind.STAFF;
        }
        if (principal.hasRole(Role.USER)
                && principal.profileId() != null
                && principal.profileId() == targetProfileId) {
            return AccessKind.SELF;
        }
        throw new AccessDeniedException("Access denied");
    }

    private static void requireAuthenticated(BankPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException("Authentication required");
        }
    }
}

