// Shows whether TrayApplication can reach the registry.
// TODO: derive from GET /registry/status or fall back to GET /nodes success/failure

import SectionCard from "../SectionCard.jsx";

export default function RegistryStatus() {
  // TODO: implement registry reachability check

  return (
    <SectionCard title="Registry Status">
      <p>Registry: <strong>—</strong></p>
    </SectionCard>
  );
}
