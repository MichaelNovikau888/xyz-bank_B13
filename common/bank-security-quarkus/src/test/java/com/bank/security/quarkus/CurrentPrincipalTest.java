package com.bank.security.quarkus;

import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentPrincipalTest {

    @Test
    void newRequest_hasNoPrincipal() {
        CurrentPrincipal current = new CurrentPrincipal();

        assertThat(current.principal()).isNull();
        assertThat(current.action()).isEqualTo("UNKNOWN");
        assertThat(current.resource()).isEqualTo("");
    }

    @Test
    void attach_storesPrincipalAndAuditContext() {
        CurrentPrincipal current = new CurrentPrincipal();
        var principal = TestTokens.verifier().verify(TestTokens.bearer(TestTokens.user(7)));

        current.attach(principal, "GET /a/{id}", "/a/1");

        assertThat(current.principal()).isSameAs(principal);
        assertThat(current.action()).isEqualTo("GET /a/{id}");
        assertThat(current.resource()).isEqualTo("/a/1");
    }
}

