// Shows local TrayApplication node identity.

import SectionCard from "../../SectionCard.jsx";
import { useNodeStatus } from "../../../hooks/useNodeStatus.js";
import { formatDate } from "../../../utils/formatDate.js";

export default function LocalNodeStatus() {
  const { status, loading, error } = useNodeStatus();

  return (
    <SectionCard title="Local Node Status">
      {loading && !status && <p>Loading local node status...</p>}

      {status && (
        <>
          <p>Node ID: <strong>{status.nodeId ?? "-"}</strong></p>
          <p>IP Address: <strong>{status.ip ?? "-"}</strong></p>
          <p>Port: <strong>{status.port ?? "-"}</strong></p>
          <p>State: <strong>{formatLifecycleState(status.lifecycleState)}</strong></p>
          <p>Registered at: <strong>{formatDate(status.registeredAt)}</strong></p>
        </>
      )}

      {error && <p className="error">{error}</p>}
    </SectionCard>
  );
}

function formatLifecycleState(state) {
  if (!state) {
    return "-";
  }
  var replaced = state.replaceAll("_", " ");
  return replaced.charAt(0) + replaced.slice(1).toLowerCase();
}
