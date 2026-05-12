// Receives jobId prop. Polls job progress and shows task counts.
// TODO: wire up useJobProgress

import SectionCard from "../SectionCard.jsx";
import ProgressBar from "./ProgressBar.jsx";

/**
 * @param {{ jobId: string|null }} props
 */
export default function JobProgressPanel({ jobId }) {
  // TODO: const { progress, loading, error } = useJobProgress(jobId);
  const progress = null;
  const loading = false;
  const error = null;

  if (!jobId) {
    return (
      <SectionCard title="Job Progress">
        <p>No job running. Create a job to see progress.</p>
      </SectionCard>
    );
  }

  if (loading) {
    return <SectionCard title="Job Progress"><p>Loading…</p></SectionCard>;
  }

  if (error) {
    return <SectionCard title="Job Progress"><p className="error">{error}</p></SectionCard>;
  }

  // TODO: compute percentage from progress.completed / progress.totalTasks
  const percentage = 0;

  return (
    <SectionCard title="Job Progress">
      <ProgressBar percentage={percentage} />
      <div className="task-counts">
        <span>Pending: {progress?.pending ?? 0}</span>
        <span>Assigned: {progress?.assigned ?? 0}</span>
        <span>Completed: {progress?.completed ?? 0}</span>
        <span>Failed: {progress?.failed ?? 0}</span>
      </div>
    </SectionCard>
  );
}
