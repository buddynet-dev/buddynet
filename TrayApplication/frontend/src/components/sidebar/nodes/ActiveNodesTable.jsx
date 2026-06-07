// Displays active nodes returned by the local TrayApplication backend.
import SectionCard from '../../SectionCard.jsx';
import { useActiveNodes } from '../../../hooks/useActiveNodes.js';
import { formatDate } from '../../../utils/formatDate.js';
import '../../../css/sidebar/nodes/ActiveNodesTable.css';

export default function ActiveNodesTable() {
  const { nodes, loading, error } = useActiveNodes();

  return (
    <SectionCard title="Active Nodes">
      {loading && nodes.length === 0 && <p>Loading active nodes…</p>}

      {/* Error state (no stale data) */}
      {error && nodes.length === 0 && <p className="error">{error}</p>}

      {/* Empty state */}
      {!loading && !error && nodes.length === 0 && <p>No active nodes found.</p>}

      {/* Success state: render table */}
      {nodes.length > 0 && (
        <>
          <table className="nodes-table">
            <thead>
              <tr>
                <th>Node ID</th>
                <th>IP Address</th>
                <th>Port</th>
                <th>Last Seen</th>
              </tr>
            </thead>
            <tbody>
              {nodes.map((node) => (
                <tr key={node.nodeId} title={node.nodeId}>
                  <td>{node.nodeId}</td>
                  <td>{node.ip}</td>
                  <td>{node.port}</td>
                  <td>{formatDate(node.lastSeen)}</td>
                </tr>
              ))}
            </tbody>
          </table>

          {error && <p className="error">{error}</p>}
        </>
      )}
    </SectionCard>
  );
}
