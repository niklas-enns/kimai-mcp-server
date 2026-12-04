package de.openvalue.kimai.mcp.acceptance;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.HashMap;
import java.util.Map;

/**
 * Spec 004 test helper: starts a WireMock server for the Kimai REST API and passes its base
 * URL in as {@code kimai.url}. Sets {@code kimai.api-token=secret-token} unless the init
 * argument {@code withToken} is {@code false}.
 */
public class Spec004WireMockResource implements QuarkusTestResourceLifecycleManager {

    public static final String API_TOKEN = "secret-token";

    /** Marks the field that receives the Kimai WireMock server. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface Kimai {
    }

    private WireMockServer kimai;
    private boolean withToken = true;

    @Override
    public void init(Map<String, String> initArgs) {
        if ("false".equals(initArgs.get("withToken"))) {
            withToken = false;
        }
    }

    @Override
    public Map<String, String> start() {
        kimai = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        kimai.start();

        Map<String, String> config = new HashMap<>();
        config.put("kimai.url", kimai.baseUrl());
        if (withToken) {
            config.put("kimai.api-token", API_TOKEN);
        }
        return config;
    }

    @Override
    public void inject(TestInjector testInjector) {
        testInjector.injectIntoFields(kimai,
                new TestInjector.AnnotatedAndMatchesType(Kimai.class, WireMockServer.class));
    }

    @Override
    public void stop() {
        if (kimai != null) {
            kimai.stop();
        }
    }
}
