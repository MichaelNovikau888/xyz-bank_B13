package com.bank.notification.client;

import com.bank.security.JwtIssuer;
import com.bank.security.JwtSettings;
import com.bank.security.Role;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.List;

/**
 * №101: notification вызывал profile-service без токена и получал 401.
 *
 * <p>Фильтр добавляет к запросу {@code GET /api/profiles/{id}} заголовок
 * {@code Authorization: Bearer ...} с токеном роли USER, у которого {@code profileId} равен
 * запрашиваемому id. Такой токен читает ровно один профиль (правило {@code requireSelfOrStaff}
 * даёт SELF) и не включает аудит персонала. Время жизни токена — одна минута,
 * токен выпускается на каждый запрос (результат всё равно кэшируется в Redis).
 *
 * <p>Секрет, issuer и audience берутся из тех же свойств {@code bank.security.jwt.*},
 * по которым notification проверяет входящие токены.
 *
 * <p>Id берётся из последнего сегмента пути. Если он не число, заголовок не добавляется
 * и в лог пишется предупреждение.
 */
public class ProfileServiceAuthFilter implements ClientRequestFilter {

    private static final Logger LOG = Logger.getLogger(ProfileServiceAuthFilter.class);

    static final String SERVICE_SUBJECT = "notification-service";
    static final Duration TTL = Duration.ofMinutes(1);

    private volatile JwtIssuer issuer;

    /** Используется Quarkus REST client (создаёт провайдер по классу). */
    public ProfileServiceAuthFilter() {
    }

    /** Только для тестов: настройки передаются явно. */
    ProfileServiceAuthFilter(JwtSettings settings) {
        this.issuer = new JwtIssuer(settings);
    }

    @Override
    public void filter(ClientRequestContext ctx) {
        String path = ctx.getUri().getPath();
        String last = path.substring(path.lastIndexOf('/') + 1);

        long profileId;
        try {
            profileId = Long.parseLong(last);
        } catch (NumberFormatException e) {
            LOG.warnf("profile-service: в пути '%s' нет числового id, запрос уйдёт без токена", path);
            return;
        }

        String token = issuer().issue(SERVICE_SUBJECT, profileId, List.of(Role.USER), TTL);
        ctx.getHeaders().putSingle("Authorization", "Bearer " + token);
    }

    private JwtIssuer issuer() {
        JwtIssuer local = issuer;
        if (local == null) {
            synchronized (this) {
                local = issuer;
                if (local == null) {
                    Config config = ConfigProvider.getConfig();
                    JwtSettings settings = new JwtSettings(
                            config.getValue("bank.security.jwt.secret", String.class),
                            config.getValue("bank.security.jwt.issuer", String.class),
                            config.getValue("bank.security.jwt.audience", String.class));
                    local = new JwtIssuer(settings);
                    issuer = local;
                }
            }
        }
        return local;
    }
}
