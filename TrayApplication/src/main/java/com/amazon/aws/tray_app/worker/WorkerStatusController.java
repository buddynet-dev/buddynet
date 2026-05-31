package com.amazon.aws.tray_app.worker;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
        workerService.setEnabled(request.enabled());
        return workerService.status();
    }
}
