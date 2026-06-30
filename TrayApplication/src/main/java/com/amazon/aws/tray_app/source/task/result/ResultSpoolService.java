package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import com.amazon.aws.tray_app.config.SourceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

@Service
public class ResultSpoolService {

    private static final Logger log = LoggerFactory.getLogger(ResultSpoolService.class);

    private final Path spoolDirectory;

    @Autowired
    public ResultSpoolService(SourceProperties sourceProperties) {
        this(sourceProperties.getResults().getSpoolDirectory());
    }

    public ResultSpoolService(String spoolDirectory) {
        this.spoolDirectory = spoolDirectory == null || spoolDirectory.isBlank()
                ? null
                : Path.of(spoolDirectory).toAbsolutePath();
    }

    public QueryResultArtifact spool(InputStream input) throws IOException {
        Path artifactPath = createArtifactPath();
        long spoolStart = System.nanoTime();
        try {
            long sizeBytes = Files.copy(
                    input,
                    artifactPath,
                    StandardCopyOption.REPLACE_EXISTING);
            log.info("[result-spool] spooled Arrow result bytes={} time={}ms path={}",
                    sizeBytes,
                    (System.nanoTime() - spoolStart) / 1_000_000,
                    artifactPath);
            return new QueryResultArtifact(artifactPath, sizeBytes);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(artifactPath);
            throw e;
        }
    }

    private Path createArtifactPath() throws IOException {
        if (spoolDirectory == null) {
            return Files.createTempFile("tray-source-result-", ".arrow");
        }
        Files.createDirectories(spoolDirectory);
        return Files.createTempFile(spoolDirectory, "tray-source-result-", ".arrow");
    }
}
