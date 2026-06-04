// Shows whether the local TrayApplication backend can reach the registry.

import SectionCard from "../../SectionCard.jsx";
import { useRegistryStatus } from "../../../hooks/useRegistryStatus.js";
import { formatDate } from "../../../utils/formatDate.js";

export default function RegistryStatus() {
  const { status, loading, error } = useRegistryStatus();

  return (
    <SectionCard title="Registry Status">
      {loading && !status && <p>Loading registry status...</p>}

      {status && (
        <>
          <p>
            Registry:{" "}
            <strong>{status.reachable ? "Reachable" : "Unreachable"}</strong>
          </p>
          <p>URL: <strong>{status.registryUrl ?? "-"}</strong></p>
          {status.lastSuccessfulHeartbeatAt && (
            <p>
              Last Successful Heartbeat:{" "}
              <strong>{formatDate(status.lastSuccessfulHeartbeatAt)}</strong>
            </p>
          )}
          {status.lastFailedCheckAt && (
            <p>
              Last Failed Check: <strong>{formatDate(status.lastFailedCheckAt)}</strong>
            </p>
          )}
        </>
      )}

      {error && <p className="error">{error}</p>}
    </SectionCard>
  );
}

