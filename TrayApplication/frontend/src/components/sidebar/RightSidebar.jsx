import ActiveNodesTable from './nodes/ActiveNodesTable.jsx';
import LocalNodeStatus from './status/LocalNodeStatus.jsx';
import RegistryStatus from './status/RegistryStatus.jsx';
import WorkerActivityPanel from './worker/WorkerActivityPanel.jsx';
import { useNodeStatus } from '../../hooks/useNodeStatus.js';
import '../../css/sidebar/RightSidebar.css';

export default function NodePanel() {
  const { status } = useNodeStatus();
  const localNodeId = status?.nodeId ?? null;

  return (
    <aside className="node-panel">
      <div className="sidebar-section">
        <div className="sidebar-section-label">Local Node</div>
        <LocalNodeStatus />
      </div>

      <div className="sidebar-section">
        <div className="sidebar-section-label">Peer Nodes</div>
        <ActiveNodesTable localNodeId={localNodeId} />
      </div>

      <div className="sidebar-section">
        <div className="sidebar-section-label">Registry</div>
        <RegistryStatus />
      </div>

      <div className="sidebar-section">
        <div className="sidebar-section-label">Worker</div>
        <WorkerActivityPanel />
      </div>
    </aside>
  );
}
