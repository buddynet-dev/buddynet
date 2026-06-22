package com.amazon.aws.tray_app.registration.client;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.amazon.aws.tray_app.registration.model.LifecycleState;
import com.amazon.aws.tray_app.registration.model.NodeStatus;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.tray.TrayManager;
import com.amazon.aws.tray_app.worker.WorkerService;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "server.port=0",
                "spring.main.allow-bean-definition-overriding=true"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RegistryClientRetryTest {

    @TestConfiguration
    static class TestTrayConfiguration {
        @Bean
        @Primary
        public SystemTray systemTray() {
            return mock(SystemTray.class);
        }

        @Bean
        @Primary
        public LocalIpResolver localIpResolver() {
            LocalIpResolver resolver = mock(LocalIpResolver.class);
            when(resolver.resolve()).thenReturn("127.0.0.1");
            return resolver;
        }
    }

    @MockitoBean
    TrayManager trayManager;

    @MockitoBean
    JobService jobService;

    @MockitoBean
    WorkerService workerService;

    static WireMockServer wireMock;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
        WireMock.configureFor("localhost", wireMock.port());

        wireMock.stubFor(put(urlEqualTo("/nodes/register"))
                .inScenario("registration-retry")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("first-failure"));

        wireMock.stubFor(put(urlEqualTo("/nodes/register"))
                .inScenario("registration-retry")
                .whenScenarioStateIs("first-failure")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"registered\":true,\"alreadyKnown\":false,\"nodeId\":\"00000000-0000-0000-0000-000000000002\"}")));

        wireMock.stubFor(put(urlEqualTo("/nodes/heartbeat"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "acknowledged": true,
                                  "nodeId": "00000000-0000-0000-0000-000000000002",
                                  "lastSeen": "2026-05-29T00:00:00Z",
                                  "jobNodeUrls": []
                                }
                                """)));
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @DynamicPropertySource
    static void registryProperties(DynamicPropertyRegistry registry) {
        registry.add("registry.url", () -> "http://localhost:" + wireMock.port());
        registry.add("registry.heartbeat-interval-ms", () -> "200");
    }

    @Autowired
    RegistryClient registryClient;

    @Test
    void registrationFailure_clientRetriesUntilSuccess() throws Exception {
        Thread.sleep(1000);

        wireMock.verify(moreThanOrExactly(2),
                putRequestedFor(urlEqualTo("/nodes/register")));
    }

    @Test
    void registrationFailure_clientDoesNotCrash() throws Exception {
        Thread.sleep(200);

        NodeStatus status = registryClient.getNodeStatus();
        assertThat(status).isNotNull();
        assertThat(status.lifecycleState()).isNotNull();
    }

    @Test
    void afterRetrySucceeds_clientTransitionsToRegisteredState() throws Exception {
        Thread.sleep(1500);

        NodeStatus status = registryClient.getNodeStatus();
        assertThat(status.lifecycleState()).isEqualTo(LifecycleState.REGISTERED);
    }

    @Test
    void afterRetrySucceeds_clientBeginsHeartbeats() throws Exception {
        Thread.sleep(1500);

        wireMock.verify(moreThanOrExactly(1),
                putRequestedFor(urlEqualTo("/nodes/heartbeat")));
    }
}
