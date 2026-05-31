// Receives jobId prop. Polls job progress and shows task counts.

import SectionCard from "../SectionCard.jsx";
import ProgressBar from "./ProgressBar.jsx";
import { useJobProgress } from "../../hooks/useJobProgress.js";
import { getJobResultUrl } from "../../api/jobsApi.js";
import "../../css/jobs/JobProgressPanel.css";

/**
 * @param {{ jobId: string|null }} props
 */
export default function JobProgressPanel({ jobId }) {
  const { progress, loading, error } = useJobProgress(jobId);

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

  const isCompleted = progress?.status === 'COMPLETED';
  const downloadUrl = isCompleted ? getJobResultUrl(jobId) : null;

  return (
    <SectionCard title="Job Progress">
      {progress && (
        <>
          <p>Status: <strong>{progress.status}</strong></p>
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
