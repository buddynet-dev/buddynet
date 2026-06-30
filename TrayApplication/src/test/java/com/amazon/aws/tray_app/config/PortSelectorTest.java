package com.amazon.aws.tray_app.config;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.server.ConfigurableWebServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.ServerSocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PortSelectorTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Configuration
    @EnableConfigurationProperties(NodeProperties.class)
    static class TestConfiguration {
        @Bean
        PortSelector portSelector(NodeProperties nodeProperties) {
            return new PortSelector(nodeProperties);
        }
    }

    @Test
    void customize_basePortFree_setsBasePort() throws Exception {
        int basePort = findFreePort();

        contextRunner
                .withPropertyValues("node.port=" + basePort)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PortSelector selector = context.getBean(PortSelector.class);
                    ConfigurableWebServerFactory factory = mock(ConfigurableWebServerFactory.class);

                    selector.customize(factory);

                    ArgumentCaptor<Integer> captor = ArgumentCaptor.forClass(Integer.class);
                    verify(factory).setPort(captor.capture());
                    assertThat(captor.getValue()).isEqualTo(basePort);
                });
    }

    @Test
    void customize_basePortInUse_setsNextAvailablePort() throws Exception {
        int basePort = findFreePort();

        try (ServerSocket occupied = new ServerSocket(basePort)) {
            contextRunner
                    .withPropertyValues("node.port=" + basePort)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PortSelector selector = context.getBean(PortSelector.class);
                        ConfigurableWebServerFactory factory = mock(ConfigurableWebServerFactory.class);

                        selector.customize(factory);

                        ArgumentCaptor<Integer> captor = ArgumentCaptor.forClass(Integer.class);
                        verify(factory).setPort(captor.capture());
                        assertThat(captor.getValue()).isGreaterThan(basePort);
                    });
        }
    }

    @Test
    void customize_basePortInUse_startsSearchFromBaseAndMovesUpSequentially() throws Exception {
        int basePort = findFreePort();

        try (ServerSocket occupied = new ServerSocket(basePort)) {
            contextRunner
                    .withPropertyValues("node.port=" + basePort)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PortSelector selector = context.getBean(PortSelector.class);
                        ConfigurableWebServerFactory factory = mock(ConfigurableWebServerFactory.class);

                        selector.customize(factory);

                        ArgumentCaptor<Integer> captor = ArgumentCaptor.forClass(Integer.class);
                        verify(factory).setPort(captor.capture());
                        assertThat(captor.getValue()).isEqualTo(basePort + 1);
                    });
        }
    }

    @Test
    void customize_multiplePortsInUse_picksFirstAvailableAboveBase() throws Exception {
        int basePort = findFreePort();

        try (ServerSocket first = new ServerSocket(basePort);
             ServerSocket second = new ServerSocket(basePort + 1)) {
            contextRunner
                    .withPropertyValues("node.port=" + basePort)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PortSelector selector = context.getBean(PortSelector.class);
                        ConfigurableWebServerFactory factory = mock(ConfigurableWebServerFactory.class);

                        selector.customize(factory);

                        ArgumentCaptor<Integer> captor = ArgumentCaptor.forClass(Integer.class);
                        verify(factory).setPort(captor.capture());
                        assertThat(captor.getValue()).isEqualTo(basePort + 2);
                    });
        }
    }

    @Test
    void customize_noPortAvailableInRange_throwsIllegalStateException() throws Exception {
        int basePort = findFreePortBlock(21);
        ServerSocket[] occupied = new ServerSocket[21];
        try {
            for (int i = 0; i <= 20; i++) {
                occupied[i] = new ServerSocket(basePort + i);
            }

            contextRunner
                    .withPropertyValues("node.port=" + basePort)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PortSelector selector = context.getBean(PortSelector.class);
                        ConfigurableWebServerFactory factory = mock(ConfigurableWebServerFactory.class);

                        org.assertj.core.api.Assertions.assertThatThrownBy(() -> selector.customize(factory))
                                .isInstanceOf(IllegalStateException.class);
                    });
        } finally {
            for (ServerSocket s : occupied) {
                if (s != null) s.close();
            }
        }
    }

    @Test
    void customize_noPortAvailableInRange_doesNotSetPortZeroOnFactory() throws Exception {
        int basePort = findFreePortBlock(21);
        ServerSocket[] occupied = new ServerSocket[21];
        try {
            for (int i = 0; i <= 20; i++) {
                occupied[i] = new ServerSocket(basePort + i);
            }

            contextRunner
                    .withPropertyValues("node.port=" + basePort)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PortSelector selector = context.getBean(PortSelector.class);
                        ConfigurableWebServerFactory factory = mock(ConfigurableWebServerFactory.class);

                        try {
                            selector.customize(factory);
                        } catch (IllegalStateException expected) {
                            // correct contract behaviour — verify no port was set
                        }

                        ArgumentCaptor<Integer> captor = ArgumentCaptor.forClass(Integer.class);
                        try {
                            verify(factory).setPort(captor.capture());
                            assertThat(captor.getValue()).isNotEqualTo(0);
                        } catch (org.mockito.exceptions.verification.WantedButNotInvoked ignored) {
                            // also acceptable — no setPort call at all when exception thrown
                        }
                    });
        } finally {
            for (ServerSocket s : occupied) {
                if (s != null) s.close();
            }
        }
    }

    private int findFreePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private int findFreePortBlock(int blockSize) throws Exception {
        for (int candidate = 20000; candidate < 60000; candidate++) {
            ServerSocket[] probes = new ServerSocket[blockSize];
            boolean allFree = true;
            try {
                for (int i = 0; i < blockSize; i++) {
                    probes[i] = new ServerSocket(candidate + i);
                }
            } catch (Exception e) {
                allFree = false;
            } finally {
                for (ServerSocket s : probes) {
                    if (s != null) {
                        try { s.close(); } catch (Exception ignored) {}
                    }
                }
            }
            if (allFree) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not find a free port block of size " + blockSize);
    }
}
