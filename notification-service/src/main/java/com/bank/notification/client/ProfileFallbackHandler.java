package com.bank.notification.client;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.faulttolerance.ExecutionContext;
import org.eclipse.microprofile.faulttolerance.FallbackHandler;
import org.jboss.logging.Logger;

/**
 * Fallback для {@link ProfileServiceClient#getById(long)}.
 *
 * <p>Раньше fallback молча возвращал null, и ошибка вида «profile ответил 401» нигде не
 * была видна (№101). Теперь причина пишется в лог, а результат прежний: null,
 * {@code ClientService} вернёт null, и email-уведомление будет пропущено.
 */
@ApplicationScoped
public class ProfileFallbackHandler implements FallbackHandler<ProfileServiceClient.ProfileDto> {

    private static final Logger LOG = Logger.getLogger(ProfileFallbackHandler.class);

    @Override
    public ProfileServiceClient.ProfileDto handle(ExecutionContext context) {
        Object[] params = context.getParameters();
        Object id = params != null && params.length > 0 ? params[0] : "?";
        Throwable failure = context.getFailure();
        String reason = failure == null
                ? "unknown"
                : failure.getClass().getSimpleName() + ": " + failure.getMessage();
        LOG.warnf("profile-service getById(%s) failed, email будет пропущен: %s", id, reason);
        return null;
    }
}
