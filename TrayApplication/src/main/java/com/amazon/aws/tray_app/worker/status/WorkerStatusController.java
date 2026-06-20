package com.amazon.aws.tray_app.worker.status;

import com.amazon.aws.tray_app.worker.WorkerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes worker status and allows the UI to toggle worker mode.
 */
@RestController
@RequestMapping("/worker/status")
public class WorkerStatusController {

    private final WorkerService workerService;

    public WorkerStatusController(WorkerService workerService) {
        this.workerService = workerService;
    }

    @GetMapping
    public WorkerStatus getStatus() {
        return workerService.status();
    }

    @PutMapping
    public WorkerStatus updateStatus(@RequestBody WorkerStatusUpdateRequest request) {
        workerService.setWorkerEnabled(request.enabled());
        return workerService.status();
    }
}
