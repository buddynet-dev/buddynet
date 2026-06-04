package com.amazon.aws.tray_app.worker.status;

import com.amazon.aws.tray_app.worker.WorkerService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WorkerStatusControllerTest {

    private final WorkerService workerService = mock(WorkerService.class);
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new WorkerStatusController(workerService))
            .build();

    @Test
    void getStatus_serializesWorkerStateAsFrontendStringValue() throws Exception {
        when(workerService.status()).thenReturn(workerStatus(true, WorkerState.IDLE));

        mockMvc.perform(get("/worker/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.state").value("IDLE"));
    }

    @Test
    void updateStatus_togglesWorkerAndReturnsUpdatedStatus() throws Exception {
        when(workerService.status()).thenReturn(workerStatus(false, WorkerState.IDLE));

        mockMvc.perform(put("/worker/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.state").value("IDLE"));

        verify(workerService).setWorkerEnabled(false);
    }

    private WorkerStatus workerStatus(boolean enabled, WorkerState state) {
        return new WorkerStatus(enabled, state, null, null, null, null);
    }
}
