package com.amazon.aws.trayapp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

@ConfigurationProperties(prefix = "source")
public class SourceProperties {

    // False runs each job as one DuckDB query on this machine.
    private boolean distribute = true;
    private DataSize chunkSize = DataSize.ofMegabytes(32);
    private Task task = new Task();
    private Staging staging = new Staging();
    private Results results = new Results();

    public boolean isDistribute() { return distribute; }
    public void setDistribute(boolean distribute) { this.distribute = distribute; }
    public DataSize getChunkSize() { return chunkSize; }
    public void setChunkSize(DataSize chunkSize) { this.chunkSize = chunkSize; }
    public Task getTask() { return task; }
    public void setTask(Task task) { this.task = task; }
    public Staging getStaging() { return staging; }
    public void setStaging(Staging staging) { this.staging = staging; }
    public Results getResults() { return results; }
    public void setResults(Results results) { this.results = results; }

    public static class Task {
        private Assignment assignment = new Assignment();
        public Assignment getAssignment() { return assignment; }
        public void setAssignment(Assignment assignment) { this.assignment = assignment; }

        public static class Assignment {
            private Duration timeout = Duration.ofSeconds(120);
            private long retryDelayMs = 1000;

            public Duration getTimeout() { return timeout; }
            public void setTimeout(Duration timeout) { this.timeout = timeout; }
            public long getRetryDelayMs() { return retryDelayMs; }
            public void setRetryDelayMs(long retryDelayMs) { this.retryDelayMs = retryDelayMs; }
        }
    }

    public static class Staging {
        private Duration assignmentTimeout = Duration.ofSeconds(120);
        private Duration workerInactivityTimeout = Duration.ofSeconds(5);

        public Duration getAssignmentTimeout() { return assignmentTimeout; }
        public void setAssignmentTimeout(Duration assignmentTimeout) { this.assignmentTimeout = assignmentTimeout; }
        public Duration getWorkerInactivityTimeout() { return workerInactivityTimeout; }
        public void setWorkerInactivityTimeout(Duration workerInactivityTimeout) { this.workerInactivityTimeout = workerInactivityTimeout; }
    }

    public static class Results {
        private String spoolDirectory = "";
        public String getSpoolDirectory() { return spoolDirectory; }
        public void setSpoolDirectory(String spoolDirectory) { this.spoolDirectory = spoolDirectory; }
    }
}
