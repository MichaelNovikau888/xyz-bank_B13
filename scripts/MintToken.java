import com.bank.security.JwtIssuer;
import com.bank.security.JwtSettings;
import com.bank.security.Role;

import java.time.Duration;
import java.util.List;

/**
 * Выпускает по одному токену ADMIN, OPERATOR и USER для ручного смоука.
 *
 * <p>Секрет берётся из переменной окружения JWT_SECRET_KEY: она должна совпадать с той, с которой запущен
 * проверяемый сервис. issuer и audience те же, что в application.yml сервисов.
 *
 * <p>Запуск (из корня проекта): java -cp "&lt;classpath&gt;" scripts/MintToken.java [profileId]
 * Вывод: три строки вида «РОЛЬ токен».
 */
public class MintToken {

    public static void main(String[] args) {
        String secret = System.getenv("JWT_SECRET_KEY");
        long profileId = args.length > 0 ? Long.parseLong(args[0]) : 1001L;

        JwtSettings settings = new JwtSettings(secret, "xyzbank-authorization", "xyzbank");
        JwtIssuer issuer = new JwtIssuer(settings);
        Duration ttl = Duration.ofMinutes(10);

        System.out.println("ADMIN " + issuer.issue("9001", null, List.of(Role.ADMIN), ttl));
        System.out.println("OPERATOR " + issuer.issue("9002", null, List.of(Role.OPERATOR), ttl));
        System.out.println("USER " + issuer.issue("9003", profileId, List.of(Role.USER), ttl));
    }
}

