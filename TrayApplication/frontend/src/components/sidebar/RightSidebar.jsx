import ActiveNodesTable from './nodes/ActiveNodesTable.jsx';
import LocalNodeStatus from './status/LocalNodeStatus.jsx';
import RegistryStatus from './status/RegistryStatus.jsx';
import WorkerActivityPanel from './worker/WorkerActivityPanel.jsx';
import '../../css/sidebar/RightSidebar.css';

/**
 * RightSidebar - Collapsible sidebar showing system status
 * 
 * Contains node, registry, and worker status components.
 * Hidden by default, slides open/closed with smooth CSS transition.
 * Validates: Requirements 1.5, 2.9
 */
export default function RightSidebar({ isOpen, onToggle }) {
  return (
    <>
      {/* Toggle button - always visible */}
      <button 
        className="right-sidebar-toggle"
        onClick={onToggle}
        aria-label={isOpen ? 'Close sidebar' : 'Open sidebar'}
        title={isOpen ? 'Close sidebar' : 'Open sidebar'}
      >
        <svg 
          width="20" 
          height="20" 
          viewBox="0 0 24 24" 
          fill="none" 
          stroke="currentColor" 
          strokeWidth="2"
          style={{ transform: isOpen ? 'rotate(180deg)' : 'rotate(0deg)', transition: 'transform 0.3s' }}
        >
          <polyline points="15 18 9 12 15 6" />
        </svg>
      </button>

      {/* Sidebar panel */}
      <aside className={`right-sidebar ${isOpen ? 'open' : ''}`}>
        <div className="sidebar-content">
          <div className="sidebar-section">
            <h3 className="sidebar-section-title">Local Node</h3>
            <LocalNodeStatus />
          </div>

          <div className="sidebar-section">
            <h3 className="sidebar-section-title">Active Nodes</h3>
            <ActiveNodesTable />
          </div>

          <div className="sidebar-section">
            <h3 className="sidebar-section-title">Registry Status</h3>
            <RegistryStatus />
          </div>

          <div className="sidebar-section">
            <h3 className="sidebar-section-title">Worker Activity</h3>
            <WorkerActivityPanel />
          </div>
        </div>
      </aside>
    </>
  );
}
