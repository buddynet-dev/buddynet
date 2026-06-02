package com.amazon.aws.registry.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
@TestPropertySource(properties = "registry.staleness-threshold-ms=50")
class NodeRegistrationContractTest {

    static final String NODE_A_ID   = "660e8400-e29b-41d4-a716-446655440001";
    static final String NODE_A_IP   = "10.0.0.1";
    static final int    NODE_A_PORT = 9090;
    static final String NODE_A_BODY = body(NODE_A_ID, NODE_A_IP, NODE_A_PORT);

    static final String NODE_B_ID   = "660e8400-e29b-41d4-a716-446655440002";
    static final String NODE_B_IP   = "10.0.0.2";
    static final int    NODE_B_PORT = 9091;
    static final String NODE_B_BODY = body(NODE_B_ID, NODE_B_IP, NODE_B_PORT);

    @Autowired
    WebApplicationContext context;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    // ── port boundary values (valid edges not covered by NodeControllerTest) ─

    @Test
    void register_portAtLowerBoundary_returns200() throws Exception {
        mockMvc.perform(put("/nodes/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(NODE_A_ID, NODE_A_IP, 1)))
                .andExpect(status().isOk());
    }

    @Test
    void register_portAtUpperBoundary_returns200() throws Exception {
        mockMvc.perform(put("/nodes/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(NODE_A_ID, NODE_A_IP, 65535)))
                .andExpect(status().isOk());
    }

    // ── idempotency: same node twice produces exactly one entry ──────────────

    @Test
    void register_sameNodeTwice_appearsOnlyOnceInNodeList() throws Exception {
        register(NODE_A_BODY);
        register(NODE_A_BODY);

        mockMvc.perform(get("/nodes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    // ── heartbeat response includes nodeId ───────────────────────────────────

    @Test
    void heartbeat_knownNode_responseIncludesNodeId() throws Exception {
        register(NODE_A_BODY);

        mockMvc.perform(put("/nodes/heartbeat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heartbeatBody(NODE_A_ID, NODE_A_IP, NODE_A_PORT, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeId").value(NODE_A_ID))
                .andExpect(jsonPath("$.jobsAvailable").doesNotExist())
                .andExpect(jsonPath("$.jobNodeUrls").isArray());
    }

    // ── multi-node ───────────────────────────────────────────────────────────

    @Test
    void register_twoDistinctNodes_bothAppearInNodeList() throws Exception {
        register(NODE_A_BODY);
        register(NODE_B_BODY);

        mockMvc.perform(get("/nodes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void getActiveNodes_oneStaleOneActive_onlyActiveNodeAppears() throws Exception {
        register(NODE_A_BODY);
        Thread.sleep(75);
        register(NODE_B_BODY);

        mockMvc.perform(get("/nodes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].nodeId").value(NODE_B_ID));
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private void register(String body) throws Exception {
        mockMvc.perform(put("/nodes/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk());
    }

    private static String body(String nodeId, String ip, int port) {
        return """
                {"nodeId": "%s", "ip": "%s", "port": %d}
                """.formatted(nodeId, ip, port);
    }

    private static String heartbeatBody(String nodeId, String ip, int port, boolean hasJob) {
        return """
                {"nodeId": "%s", "ip": "%s", "port": %d, "hasJob": %s}
                """.formatted(nodeId, ip, port, hasJob);
    }
}
