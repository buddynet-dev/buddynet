// Shows local node info and worker mode toggle.
// TODO: wire up useWorkerStatus and workerApi.setWorkerEnabled

import SectionCard from "../SectionCard.jsx";

export default function LocalNodeStatus() {
  // TODO: const { status } = useWorkerStatus();

  return (
    <SectionCard title="Local Node Status">
      <p>Worker mode: <strong>—</strong></p>
      <p>Node ID: <strong>—</strong></p>
      <button disabled>Enable worker</button>
    </SectionCard>
  );
}
