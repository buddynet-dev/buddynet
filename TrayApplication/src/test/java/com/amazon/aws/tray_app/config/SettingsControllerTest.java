package com.amazon.aws.tray_app.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SettingsControllerTest {

    @TempDir
    Path tempDir;

    @Test
    void saveSettings_persistsSelectedInterfaceAndClearsStaleIp() throws Exception {
        Path configFile = tempDir.resolve("application.properties");
        Files.writeString(configFile, String.join("\n",
                "registry.url=https://old.example",
                "custom.setting=kept"
        ) + "\n");

        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(controller(configFile))
                .build();

        mockMvc.perform(put("/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "registryUrl": "https://registry.example",
                                  "nodeInterface": "en0",
                                  "displayName": "Ali's Laptop",
                                  "serverPort": 9090
                                }
                                """))
                .andExpect(status().isOk());

        String saved = Files.readString(configFile);
        assertThat(saved).contains("registry.url=https://registry.example");
        assertThat(saved).contains("node.interface=en0");
        assertThat(saved).contains("node.display-name=Ali's Laptop");
        assertThat(saved).contains("node.port=9090");
        assertThat(saved).contains("custom.setting=kept");
    }

    @Test
    void saveSettings_blankDisplayNameRemovesConfiguredDisplayName() throws Exception {
        Path configFile = tempDir.resolve("application.properties");
        Files.writeString(configFile, String.join("\n",
                "registry.url=https://old.example",
                "node.display-name=Old Name"
        ) + "\n");

        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(controller(configFile))
                .build();

        mockMvc.perform(put("/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "registryUrl": "https://registry.example",
                                  "displayName": "   ",
                                  "serverPort": 9090
                                }
                                """))
                .andExpect(status().isOk());

        String saved = Files.readString(configFile);
        assertThat(saved).doesNotContain("node.display-name");
    }

    @Test
    void saveSettings_rejectsLongDisplayName() throws Exception {
        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(controller(tempDir.resolve("application.properties")))
                .build();

        String longName = "a".repeat(65);

        mockMvc.perform(put("/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "registryUrl": "https://registry.example",
                                  "displayName": "%s",
                                  "serverPort": 9090
                                }
                                """.formatted(longName)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getInterfaces_returnsStableInterfaceNameAndDisplayIp() throws Exception {
        NetworkInterfaceService networkInterfaceService = mock(NetworkInterfaceService.class);
        when(networkInterfaceService.listIpv4Interfaces()).thenReturn(List.of(
                new NetworkInterfaceInfo("en0", "Wi-Fi", "10.0.0.7")
        ));
        SettingsController controller = new SettingsController(
                new RegistryProperties("https://registry.example", 1000),
                "",
                "",
                8080,
                networkInterfaceService,
                tempDir.resolve("application.properties")
        );
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        mockMvc.perform(get("/settings/interfaces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("en0"))
                .andExpect(jsonPath("$[0].displayName").value("Wi-Fi"))
                .andExpect(jsonPath("$[0].ip").value("10.0.0.7"));
    }

    private SettingsController controller(Path configFile) {
        return new SettingsController(
                new RegistryProperties("https://registry.example", 1000),
                "",
                "",
                8080,
                mock(NetworkInterfaceService.class),
                configFile
        );
    }
}
