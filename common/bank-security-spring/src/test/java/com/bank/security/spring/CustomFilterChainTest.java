package com.bank.security.spring;

import com.bank.security.LoggingStaffAccessAuditor;
import com.bank.security.StaffAccessAuditor;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Сервис может заменить {@code SecurityFilterChain} своим бином; без своего аудитора работает логирующий. */
@SpringBootTest(classes = CustomFilterChainTest.CustomApp.class, properties = {
        "bank.security.jwt.secret=" + TestTokens.TEST_SECRET_BASE64
})
@AutoConfigureMockMvc
class CustomFilterChainTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(DemoController.class)
    static class CustomApp {

        @Bean
        SecurityFilterChain customChain(HttpSecurity http) throws Exception {
            http.csrf(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }

    @Autowired
    ApplicationContext context;
    @Autowired
    MockMvc mvc;

    @Test
    void serviceChainReplacesTheDefaultOne() throws Exception {
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).hasSize(1).containsKey("customChain");
        // у стандартной цепочки здесь было бы 401 (deny by default); у своей — permitAll, значит 404
        mvc.perform(get("/api/v1/does-not-exist")).andExpect(status().isNotFound());
    }

    @Test
    void jwtFilterBeanStaysAvailableForCustomChains() {
        assertThat(context.getBean(BearerJwtAuthenticationFilter.class)).isNotNull();
        assertThat(context.getBean(BankAuthenticationEntryPoint.class)).isNotNull();
        assertThat(context.getBean(BankAccessDeniedHandler.class)).isNotNull();
    }

    @Test
    void methodSecurityAndAdviceWorkWithoutTheDefaultChain() throws Exception {
        mvc.perform(get("/api/v1/demo/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void defaultStaffAccessAuditorIsTheLoggingOne() {
        assertThat(context.getBean(StaffAccessAuditor.class)).isInstanceOf(LoggingStaffAccessAuditor.class);
    }
}

