package com.bank.publicinfo;

import com.bank.security.testing.TestTokens;

/**
 * Значения заголовка {@code Authorization} для тестов public-info (B12). Токены — только {@link TestTokens}
 * (bank-security-core): настоящие JWT, которые проходят весь фильтр {@code bank-security-quarkus}.
 *
 * <p>Существующие тесты ресурсов добавляют {@link #operator()} к мутациям справочников и к чтению аудита; GET
 * справочников остаются без токена — это и есть проверка их публичности. Матрица ролей — в
 * {@code PublicInfoAccessMatrixTest}.
 */
public final class TestAuth {

    private TestAuth() {
    }

    public static String operator() {
        return TestTokens.bearer(TestTokens.operator());
    }

    public static String admin() {
        return TestTokens.bearer(TestTokens.admin());
    }

    public static String user() {
        return TestTokens.bearer(TestTokens.user(1L));
    }
}


