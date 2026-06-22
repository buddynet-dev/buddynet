package com.amazon.aws.tray_app.registration.client;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.amazon.aws.tray_app.registration.model.LifecycleState;
import com.amazon.aws.tray_app.registration.model.NodeStatus;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "server.port=0",
                "spring.main.allow-bean-definition-overriding=true"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RegistryClientIntegrationTest {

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
    PreparedCsvChunkService preparedCsvChunkService;

    @MockitoBean
    WorkerService workerService;

    static WireMockServer wireMock;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
        WireMock.configureFor("localhost", wireMock.port());

        wireMock.stubFor(put(urlEqualTo("/nodes/register"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"registered\":true,\"alreadyKnown\":false,\"nodeId\":\"00000000-0000-0000-0000-000000000001\"}")));

        wireMock.stubFor(put(urlEqualTo("/nodes/heartbeat"))
                .atPriority(10)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "acknowledged": true,
                                  "nodeId": "00000000-0000-0000-0000-000000000001",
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
    void onStartup_clientSendsRegistrationRequest() throws Exception {
        Thread.sleep(500);

        wireMock.verify(moreThanOrExactly(1),
                putRequestedFor(urlEqualTo("/nodes/register")));
    }

    @Test
    void onStartup_registrationRequestContainsRequiredFields() throws Exception {
        Thread.sleep(500);

        wireMock.verify(moreThanOrExactly(1),
                putRequestedFor(urlEqualTo("/nodes/register"))
                        .withRequestBody(matchingJsonPath("$.nodeId"))
                        .withRequestBody(matchingJsonPath("$.displayName"))
                        .withRequestBody(matchingJsonPath("$.ip"))
                        .withRequestBody(matchingJsonPath("$.port"))
                        .withRequestBody(WireMock.not(matchingJsonPath("$.hasJob"))));
    }

    @Test
    void afterSuccessfulRegistration_clientSendsPeriodicHeartbeats() throws Exception {
        Thread.sleep(1000);

        wireMock.verify(moreThanOrExactly(2),
                putRequestedFor(urlEqualTo("/nodes/heartbeat")));
    }

    @Test
    void heartbeatRequest_containsCurrentJobAvailability() throws Exception {
        when(jobService.hasRunningJob()).thenReturn(true);

        Thread.sleep(500);

        wireMock.verify(moreThanOrExactly(1),
                putRequestedFor(urlEqualTo("/nodes/heartbeat"))
                        .withRequestBody(matchingJsonPath("$.displayName"))
                        .withRequestBody(matchingJsonPath("$.hasJob", equalTo("true"))));
    }

    @Test
    void heartbeatRequest_keepsSourceVisibleAfterPreparationCompletes()
            throws Exception {
        when(jobService.hasRunningJob()).thenReturn(false);
        when(preparedCsvChunkService.hasWorkerVisibleWork()).thenReturn(true);

        Thread.sleep(500);

        wireMock.verify(moreThanOrExactly(1),
                putRequestedFor(urlEqualTo("/nodes/heartbeat"))
                        .withRequestBody(matchingJsonPath(
                                "$.hasJob",
                                equalTo("true"))));
    }

    @Test
    void heartbeatResponse_isPassedToWorkerService() {
        verify(workerService, timeout(1500).atLeastOnce()).handleHeartbeat(any());
    }


    @Test
    void afterSuccessfulRegistration_lifecycleStateIsRegistered() throws Exception {
        Thread.sleep(500);

        NodeStatus status = registryClient.getNodeStatus();
        assertThat(status.lifecycleState()).isEqualTo(LifecycleState.REGISTERED);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void onShutdown_heartbeatLoopStops() throws Exception {
        Thread.sleep(500);

        registryClient.destroy();

        wireMock.resetRequests();
        Thread.sleep(600);

        wireMock.verify(0, putRequestedFor(urlEqualTo("/nodes/heartbeat")));
    }

    @Test
    void registrationRequest_ipFieldMatchesAdvertisedIp() throws Exception {
        Thread.sleep(500);

        wireMock.verify(moreThanOrExactly(1),
                putRequestedFor(urlEqualTo("/nodes/register"))
                        .withRequestBody(matchingJsonPath("$.ip", equalTo("127.0.0.1"))));
    }
}
