package com.bank.security.spring;

import com.bank.security.spring.testing.SecurityCoverage;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;

/** {@code SecurityCoverage} на настоящем приложении — так он будет вызываться в сервисах. */
@SpringBootTest(classes = TestApp.class, properties = {
        "bank.security.jwt.secret=" + TestTokens.TEST_SECRET_BASE64
})
class SecurityCoverageOnAppTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    void everyHandlerOfTheDemoApplicationHasExplicitAccessRule() {
        // BasicErrorController (/error) пропускается как инфраструктурный
        assertThatCode(() -> SecurityCoverage.assertAllHandlersAnnotated(mapping, Set.of()))
                .doesNotThrowAnyException();
    }
}

