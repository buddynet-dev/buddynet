package com.amazon.aws.registry.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
@TestPropertySource(properties = "registry.staleness-threshold-ms=50")
class NodeControllerTest {

        static final String NODE_ID = "550e8400-e29b-41d4-a716-446655440000";
        static final String NODE_BODY = """
                        {"nodeId": "%s", "displayName": "Ali's Laptop", "ip": "192.168.1.5", "port": 8080}
                        """.formatted(NODE_ID);
        static final String HEARTBEAT_WITH_JOB_BODY = """
                        {"nodeId": "%s", "displayName": "Ali's Laptop", "ip": "192.168.1.5", "port": 8080, "hasJob": true}
                        """.formatted(NODE_ID);
        static final String HEARTBEAT_WITHOUT_JOB_BODY = """
                        {"nodeId": "%s", "displayName": "Ali's Laptop", "ip": "192.168.1.5", "port": 8080, "hasJob": false}
                        """.formatted(NODE_ID);
        static final String WORKER_ID = "550e8400-e29b-41d4-a716-446655440001";
        static final String WORKER_BODY = """
                        {"nodeId": "%s", "ip": "192.168.1.6", "port": 8081}
                        """.formatted(WORKER_ID);
        static final String WORKER_HEARTBEAT_BODY = """
                        {"nodeId": "%s", "ip": "192.168.1.6", "port": 8081, "hasJob": false}
                        """.formatted(WORKER_ID);

        @Autowired
        WebApplicationContext context;
        @Autowired
        NodeRegistry nodeRegistry;

        MockMvc mockMvc;

        @BeforeEach
        void setUp() {
                mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        }

        // --- register ---

        @Test
        void register_validRequest_returns200() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.registered").value(true))
                                .andExpect(jsonPath("$.alreadyKnown").value(false));
        }

        @Test
        void register_setsLastSeenOnEntry() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                Node node = nodeRegistry.find("192.168.1.5", 8080);
                assertThat(node).isNotNull();
                assertThat(node.lastSeen()).isNotNull();
                assertThat(node.displayName()).isEqualTo("Ali's Laptop");
        }

        @Test
        void register_reRegisterSameNode_overwritesWithoutError() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.alreadyKnown").value(false));

                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.registered").value(true))
                                .andExpect(jsonPath("$.alreadyKnown").value(true));

                assertThat(nodeRegistry.size()).isEqualTo(1);
        }

        @Test
        void register_missingIp_returns400() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "port": 8080}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isBadRequest());
        }

        @Test
        void register_blankIp_returns400() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "ip": "", "port": 8080}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isBadRequest());
        }

        @Test
        void register_missingPort_returns400() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "ip": "192.168.1.5"}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isBadRequest());
        }

        @Test
        void register_portBelowRange_returns400() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "ip": "192.168.1.5", "port": 0}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isBadRequest());
        }

        @Test
        void register_portAboveRange_returns400() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "ip": "192.168.1.5", "port": 65536}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isBadRequest());
        }

        @Test
        void register_portAtLowerBoundary_returns200() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "ip": "192.168.1.5", "port": 1}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isOk());
        }

        @Test
        void register_portAtUpperBoundary_returns200() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                                {"nodeId": "%s", "ip": "192.168.1.5", "port": 65535}
                                                """.formatted(NODE_ID)))
                                .andExpect(status().isOk());
        }

        @ParameterizedTest
        @ValueSource(strings = {"/nodes/register", "/nodes/heartbeat"})
        void displayNameAboveLimit_returns400(String endpoint) throws Exception {
                String displayName = "a".repeat(65);

                mockMvc.perform(put(endpoint)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody(displayName, endpoint.endsWith("heartbeat"))))
                                .andExpect(status().isBadRequest());
        }

        // --- heartbeat ---

        @Test
        void heartbeat_knownNode_returns200() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITHOUT_JOB_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.acknowledged").value(true))
                                .andExpect(jsonPath("$.nodeId").value(NODE_ID))
                                .andExpect(jsonPath("$.jobsAvailable").doesNotExist())
                                .andExpect(jsonPath("$.jobNodeUrls").isArray())
                                .andExpect(jsonPath("$.jobNodeUrls").isEmpty());
        }

        @Test
        void heartbeat_withJob_returnsJobNodeUrl() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITH_JOB_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.jobsAvailable").doesNotExist())
                                .andExpect(jsonPath("$.jobNodeUrls").isEmpty());

                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(WORKER_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(WORKER_HEARTBEAT_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.jobNodeUrls[0]").value("http://192.168.1.5:8080"));
        }

        @Test
        void heartbeat_withoutJob_removesNodeFromJobUrls() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITH_JOB_BODY))
                                .andExpect(status().isOk());
                assertThat(nodeRegistry.getJobNodeUrls(null)).isNotEmpty();

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITHOUT_JOB_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.jobsAvailable").doesNotExist())
                                .andExpect(jsonPath("$.jobNodeUrls").isEmpty());
        }

        @Test
        void register_existingJobNode_clearsJobNodeUrl() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITH_JOB_BODY))
                                .andExpect(status().isOk());
                assertThat(nodeRegistry.getJobNodeUrls(null)).isNotEmpty();

                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.alreadyKnown").value(true));

                assertThat(nodeRegistry.getJobNodeUrls(null)).isEmpty();
        }

        @Test
        void heartbeat_withJob_staleNodeExcludedFromJobUrls() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITH_JOB_BODY))
                                .andExpect(status().isOk());
                assertThat(nodeRegistry.getJobNodeUrls(null)).isNotEmpty();

                Thread.sleep(75);

                assertThat(nodeRegistry.getJobNodeUrls(null)).isEmpty();
        }

        @Test
        void heartbeat_unknownNode_returns404() throws Exception {
                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITHOUT_JOB_BODY))
                                .andExpect(status().isNotFound());
        }

        @Test
        void heartbeat_updatesLastSeen() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                Node before = nodeRegistry.findById(UUID.fromString(NODE_ID)).orElseThrow();
                Thread.sleep(10);

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITHOUT_JOB_BODY))
                                .andExpect(status().isOk());

                Node after = nodeRegistry.findById(UUID.fromString(NODE_ID)).orElseThrow();
                assertThat(after.lastSeen()).isAfter(before.lastSeen());
        }

        @Test
        void getActiveNodes_noNodes_returnsEmptyArray() throws Exception {
                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$").isArray())
                                .andExpect(jsonPath("$").isEmpty());
        }

        @Test
        void getActiveNodes_activeNode_returnsNode() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$[0].nodeId").value(NODE_ID))
                                .andExpect(jsonPath("$[0].displayName").value("Ali's Laptop"))
                                .andExpect(jsonPath("$[0].ip").value("192.168.1.5"))
                                .andExpect(jsonPath("$[0].port").value(8080));
        }

        @Test
        void getActiveNodes_responseExcludesRegisteredAtAndIncludesLastSeen() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$[0].registeredAt").doesNotExist())
                                .andExpect(jsonPath("$[0].lastSeen").exists());
        }

        @Test
        void getActiveNodes_staleNode_excluded() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                Thread.sleep(75);

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$").isEmpty());
        }

        @Test
        void getActiveNodes_twoDistinctNodes_bothAppear() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(WORKER_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.length()").value(2));
        }

        @Test
        void getActiveNodes_oneStaleOneActive_onlyActiveNodeAppears() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                Thread.sleep(75);

                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(WORKER_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.length()").value(1))
                                .andExpect(jsonPath("$[0].nodeId").value(WORKER_ID));
        }

        @Test
        void getActiveNodes_nodeRecovery_reappearsAfterHeartbeat() throws Exception {
                mockMvc.perform(put("/nodes/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(NODE_BODY))
                                .andExpect(status().isOk());

                Thread.sleep(75);

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$").isEmpty());

                mockMvc.perform(put("/nodes/heartbeat")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(HEARTBEAT_WITHOUT_JOB_BODY))
                                .andExpect(status().isOk());

                mockMvc.perform(get("/nodes"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$[0].nodeId").value(NODE_ID));
        }

        private static String requestBody(String displayName, boolean heartbeat) {
                String hasJob = heartbeat ? ", \"hasJob\": false" : "";
                return """
                                {"nodeId": "%s", "displayName": "%s", "ip": "192.168.1.5", "port": 8080%s}
                                """.formatted(NODE_ID, displayName, hasJob);
        }

}
