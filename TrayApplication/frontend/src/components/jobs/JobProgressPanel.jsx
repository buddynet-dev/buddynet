// Receives jobId prop. Polls job progress and shows task counts.

import SectionCard from "../SectionCard.jsx";
import ProgressBar from "./ProgressBar.jsx";
import { useJobProgress } from "../../hooks/useJobProgress.js";
import { getJobResultUrl } from "../../api/jobsApi.js";
import "../../css/jobs/JobProgressPanel.css";

/**
 * @param {{ jobId: string|null, onJobNotFound?: () => void }} props
 */
export default function JobProgressPanel({ jobId, onJobNotFound }) {
  const { progress, loading, error } = useJobProgress(jobId, { onNotFound: onJobNotFound });

  if (!jobId) {
    return (
      <SectionCard title="Job Progress">
        <p>No job running. Create a job to see progress.</p>
      </SectionCard>
    );
  }

  if (loading && !progress) {
    return (
      <SectionCard title="Job Progress">
        <p>Loading…</p>
      </SectionCard>
    );
  }

  if (error && !progress) {
    return (
      <SectionCard title="Job Progress">
        <p className="error">{error}</p>
      </SectionCard>
    );
  }

  const percentage = progress?.totalTasks > 0
    ? (progress.completed / progress.totalTasks) * 100
    : 0;

  const isMerging = progress?.status === 'RUNNING'
    && progress?.totalTasks > 0
    && progress?.completed === progress?.totalTasks
    && (progress?.pending ?? 0) === 0
    && (progress?.assigned ?? 0) === 0;
  const displayStatus = isMerging ? 'MERGING' : progress?.status;
  const isCompleted = progress?.status === 'COMPLETED';
  const downloadUrl = isCompleted ? getJobResultUrl(jobId) : null;

  return (
    <SectionCard title="Job Progress">
      {progress && (
        <>
          <p>Status: <strong>{displayStatus}</strong></p>
          <ProgressBar percentage={percentage} />

          <div className="task-counts">
            <span>Pending: {progress.pending ?? 0}</span>
            <span>Assigned: {progress.assigned ?? 0}</span>
            <span>Completed: {progress.completed ?? 0}</span>
            <span>Failed: {progress.failed ?? 0}</span>
          </div>

          {isCompleted && downloadUrl && (
            <a href={downloadUrl} download className="download-button">
              Download Result
            </a>
          )}
        </>
      )}

      {error && <p className="error">{error}</p>}
    </SectionCard>
  );
}
