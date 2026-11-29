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
 * Spec 002 test helper: starts one WireMock server for the Kimai REST API and one for the
 * holiday API (needed by spec 001's read-only tool, see AC-40), and passes their base URLs
 * in as {@code kimai.url} and {@code kimai.holiday-api-url}. Sets
 * {@code kimai.api-token=secret-token} unless the init argument {@code withToken} is
 * {@code false} (AC-38).
 */
public class Spec002WireMockResource implements QuarkusTestResourceLifecycleManager {

    public static final String API_TOKEN = "secret-token";

    /** Marks the field that receives the Kimai WireMock server. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface Kimai {
    }

    /** Marks the field that receives the holiday API WireMock server. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface HolidayApi {
    }

    private WireMockServer kimai;
    private WireMockServer holidayApi;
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
        holidayApi = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        holidayApi.start();

        Map<String, String> config = new HashMap<>();
        config.put("kimai.url", kimai.baseUrl());
        config.put("kimai.holiday-api-url", holidayApi.baseUrl());
        if (withToken) {
            config.put("kimai.api-token", API_TOKEN);
        }
        return config;
    }

    @Override
    public void inject(TestInjector testInjector) {
        testInjector.injectIntoFields(kimai,
                new TestInjector.AnnotatedAndMatchesType(Kimai.class, WireMockServer.class));
        testInjector.injectIntoFields(holidayApi,
                new TestInjector.AnnotatedAndMatchesType(HolidayApi.class, WireMockServer.class));
    }

    @Override
    public void stop() {
        if (kimai != null) {
            kimai.stop();
        }
        if (holidayApi != null) {
            holidayApi.stop();
        }
    }
}
