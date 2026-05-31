package com.amazon.aws.tray_app.source.task;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/jobs/tasks")
public class TaskController {

    private final TaskAssignmentService taskAssignmentService;

    public TaskController(TaskAssignmentService taskAssignmentService) {
        this.taskAssignmentService = taskAssignmentService;
    }

    @GetMapping("/poll")
    public ResponseEntity<TaskAssignmentResponse> pollTask(@RequestParam UUID workerId) {
        return taskAssignmentService.assignNextTask(workerId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/{taskId}/complete")
    public ResponseEntity<Void> completeTask(@PathVariable UUID taskId,
                                             @RequestParam UUID workerId,
                                             @RequestBody QueryResult result) {
        if (!taskAssignmentService.recordTaskResult(taskId, workerId, result)) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok().build();
    }

}
