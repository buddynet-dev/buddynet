package com.amazon.aws.tray_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "worker")
public class WorkerProperties {

    private Presorting presorting = new Presorting();
    private Results results = new Results();

    public Presorting getPresorting() { return presorting; }
    public void setPresorting(Presorting presorting) { this.presorting = presorting; }
    public Results getResults() { return results; }
    public void setResults(Results results) { this.results = results; }

    public static class Presorting {
        private boolean enabled = false;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class Results {
        private int arrowBatchRows = 8192;
        private int reporterThreads = 4;

        public int getArrowBatchRows() { return arrowBatchRows; }
        public void setArrowBatchRows(int arrowBatchRows) { this.arrowBatchRows = arrowBatchRows; }
        public int getReporterThreads() { return reporterThreads; }
        public void setReporterThreads(int reporterThreads) { this.reporterThreads = reporterThreads; }
    }
}
