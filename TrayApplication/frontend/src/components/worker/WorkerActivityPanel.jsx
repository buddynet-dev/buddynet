// Shows worker mode, current task, source node, last completed task, last error.
// TODO: wire up useWorkerStatus and workerApi.setWorkerEnabled

import SectionCard from "../SectionCard.jsx";

export default function WorkerActivityPanel() {
  // TODO: const { status, refetch } = useWorkerStatus();

  const status = {
    enabled: false,
    state: "IDLE",
    currentTaskId: null,
    currentSourceNode: null,
    lastCompletedTaskId: null,
    lastError: null,
  };

  const handleToggle = async () => {
    // TODO: call workerApi.setWorkerEnabled(!status.enabled) then refetch
    console.log("toggle worker", !status.enabled);
  };

  return (
    <SectionCard title="Worker Activity">
      <p>Mode: <strong>{status.enabled ? "Enabled" : "Disabled"}</strong></p>
      <p>State: <strong>{status.state}</strong></p>
      <p>Current task: <strong>{status.currentTaskId ?? "—"}</strong></p>
      <p>Source node: <strong>{status.currentSourceNode ?? "—"}</strong></p>
      <p>Last completed: <strong>{status.lastCompletedTaskId ?? "—"}</strong></p>
      {status.lastError && <p className="error">Error: {status.lastError}</p>}
      <button onClick={handleToggle}>
        {status.enabled ? "Disable worker" : "Enable worker"}
      </button>
    </SectionCard>
  );
}
