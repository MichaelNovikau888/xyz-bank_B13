package com.bank.security.quarkus;

import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.UriInfo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequestDescriptorTest {

    private static UriInfo uri(String path) {
        return Fakes.request("GET", path, null).getUriInfo();
    }

    @Test
    void template_joinsClassAndMethodPaths() {
        ResourceInfo info = Fakes.resource(SampleResource.class, "payments");

        assertThat(RequestDescriptor.template(info)).isEqualTo("/api/v1/clients/{profileId}/payments");
    }

    @Test
    void template_methodWithoutPath_isClassPath() {
        ResourceInfo info = Fakes.resource(SampleResource.class, "root");

        assertThat(RequestDescriptor.template(info)).isEqualTo("/api/v1");
    }

    @Test
    void of_actionIsMethodPlusTemplate_resourceIsActualUri() {
        RequestDescriptor d = RequestDescriptor.of(
                "GET", uri("/api/v1/clients/7/payments"), Fakes.resource(SampleResource.class, "payments"));

        assertThat(d.action()).isEqualTo("GET /api/v1/clients/{profileId}/payments");
        assertThat(d.resource()).isEqualTo("/api/v1/clients/7/payments");
    }

    @Test
    void of_withoutResourceInfo_usesActualPath() {
        RequestDescriptor d = RequestDescriptor.of("DELETE", uri("/api/v1/x/5"), null);

        assertThat(d.action()).isEqualTo("DELETE /api/v1/x/5");
        assertThat(d.resource()).isEqualTo("/api/v1/x/5");
    }

    @Test
    void of_resourceInfoThatFails_usesActualPath() {
        ResourceInfo broken = (ResourceInfo) java.lang.reflect.Proxy.newProxyInstance(
                ResourceInfo.class.getClassLoader(), new Class<?>[]{ResourceInfo.class},
                (proxy, method, args) -> {
                    throw new IllegalStateException("no resource for this request");
                });

        RequestDescriptor d = RequestDescriptor.of("GET", uri("/api/v1/x"), broken);

        assertThat(d.action()).isEqualTo("GET /api/v1/x");
    }

    @Test
    void of_classWithoutPathAnnotations_usesActualPath() {
        RequestDescriptor d = RequestDescriptor.of(
                "GET", uri("/plain/1"), Fakes.resource(String.class, "length"));

        assertThat(d.action()).isEqualTo("GET /plain/1");
    }

    @Test
    void of_missingHttpMethod_isUnknown() {
        RequestDescriptor d = RequestDescriptor.of(null, uri("/a"), null);

        assertThat(d.action()).isEqualTo("UNKNOWN /a");
    }
}

