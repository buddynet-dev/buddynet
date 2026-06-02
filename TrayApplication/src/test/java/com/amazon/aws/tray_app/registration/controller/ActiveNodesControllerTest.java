package com.amazon.aws.tray_app.registration.controller;

import com.amazon.aws.tray_app.registration.client.RegistryClient;
import com.amazon.aws.tray_app.registration.dto.ActiveNodeResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ActiveNodesControllerTest {

    @Test
    void getActiveNodes_returnsNodesFromRegistryClient() throws Exception {
        RegistryClient registryClient = mock(RegistryClient.class);
        UUID nodeId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        when(registryClient.getActiveNodes()).thenReturn(List.of(
                new ActiveNodeResponse(nodeId, "192.168.1.5", 8080, Instant.parse("2026-06-02T10:00:00Z"))
        ));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ActiveNodesController(registryClient)).build();

        mockMvc.perform(get("/nodes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nodeId").value(nodeId.toString()))
                .andExpect(jsonPath("$[0].ip").value("192.168.1.5"))
                .andExpect(jsonPath("$[0].port").value(8080))
                .andExpect(jsonPath("$[0].lastSeen").exists());
    }
}
