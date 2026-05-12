// Table of active nodes: nodeId, ip, port, lastSeen.
// TODO: wire up useActiveNodes

import SectionCard from "../SectionCard.jsx";

export default function ActiveNodesTable() {
  // TODO: const { nodes, loading, error } = useActiveNodes();
  const nodes = [];

  return (
    <SectionCard title="Active Nodes">
      {nodes.length === 0 ? (
        <p>No active nodes found.</p>
      ) : (
        <table>
          <thead>
            <tr>
              <th>Node ID</th>
              <th>IP</th>
              <th>Port</th>
              <th>Last Seen</th>
            </tr>
          </thead>
          <tbody>
            {nodes.map((node) => (
              <tr key={node.nodeId}>
                <td>{node.nodeId}</td>
                <td>{node.ip}</td>
                <td>{node.port}</td>
                <td>{node.lastSeen}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </SectionCard>
  );
}
