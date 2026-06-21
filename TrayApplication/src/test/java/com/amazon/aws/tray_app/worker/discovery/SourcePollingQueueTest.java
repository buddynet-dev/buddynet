package com.amazon.aws.tray_app.worker.discovery;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SourcePollingQueueTest {

    @Test
    void refresh_addsHeartbeatSourcesToQueue() {
        SourcePollingQueue queue = new SourcePollingQueue();

        boolean changed = queue.merge(List.of("http://source:8080"), null);

        assertThat(changed).isTrue();
        assertThat(queue.advertisedSourceUrls())
                .containsExactly("http://source:8080");
        assertThat(queue.hasQueuedSources()).isTrue();
        assertThat(queue.poll()).isEqualTo("http://source:8080");
    }

    @Test
    void merge_preservesKnownSourcesMissingFromLatestHeartbeat() {
        SourcePollingQueue queue = new SourcePollingQueue();

        queue.merge(List.of("http://old:8080"), null);
        queue.merge(List.of("http://new:8080"), null);

        assertThat(queue.isAdvertisedSource("http://old:8080")).isTrue();
        assertThat(queue.isAdvertisedSource("http://new:8080")).isTrue();
        assertThat(queue.advertisedSourceUrls())
                .containsExactlyInAnyOrder(
                        "http://old:8080",
                        "http://new:8080");
    }

    @Test
    void refresh_doesNotQueueActiveSource() {
        SourcePollingQueue queue = new SourcePollingQueue();

        queue.merge(List.of("http://source:8080"), "http://source:8080");

        assertThat(queue.isAdvertisedSource("http://source:8080")).isTrue();
        assertThat(queue.hasQueuedSources()).isFalse();
    }

    @Test
    void requeueIfAdvertisedSource_onlyRequeuesLatestSourcesOnce() {
        SourcePollingQueue queue = new SourcePollingQueue();
        String sourceUrl = "http://source:8080";

        queue.merge(List.of(sourceUrl), null);
        assertThat(queue.poll()).isEqualTo(sourceUrl);

        assertThat(queue.requeueIfAdvertisedSource(sourceUrl)).isTrue();
        assertThat(queue.requeueIfAdvertisedSource(sourceUrl)).isFalse();
        assertThat(queue.poll()).isEqualTo(sourceUrl);
        assertThat(queue.hasQueuedSources()).isFalse();
    }

    @Test
    void requeueKnownSources_restoresConsumedSourceAfterHeartbeatGap() {
        SourcePollingQueue queue = new SourcePollingQueue();
        String sourceUrl = "http://source:8080";

        queue.merge(List.of(sourceUrl), null);
        assertThat(queue.poll()).isEqualTo(sourceUrl);

        assertThat(queue.requeueKnownSources(null)).isTrue();
        assertThat(queue.poll()).isEqualTo(sourceUrl);
    }

    @Test
    void remove_retiresSourceAfterDirectTerminalResponse() {
        SourcePollingQueue queue = new SourcePollingQueue();
        String sourceUrl = "http://source:8080";
        queue.merge(List.of(sourceUrl), null);

        queue.remove(sourceUrl);

        assertThat(queue.isAdvertisedSource(sourceUrl)).isFalse();
        assertThat(queue.hasQueuedSources()).isFalse();
    }
}
