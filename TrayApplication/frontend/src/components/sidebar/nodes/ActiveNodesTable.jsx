import { useActiveNodes } from '../../../hooks/useActiveNodes.js';
import { formatDate } from '../../../utils/formatDate.js';
import '../../../css/sidebar/nodes/ActiveNodesTable.css';

function shortId(uuid) {
  if (!uuid) return '—';
  return uuid.toString().substring(0, 8);
}

function nodeIcon() {
  return '/icon_green.png';
}

export default function ActiveNodesTable({ localNodeId }) {
  const { nodes, loading, error } = useActiveNodes();

  if (loading && nodes.length === 0) {
    return <p className="node-cards__empty">loading…</p>;
  }
  if (error && nodes.length === 0) {
    return <p className="node-cards__empty error">{error}</p>;
  }
  if (!loading && nodes.length === 0) {
    return <p className="node-cards__empty">no peer nodes</p>;
  }

  return (
    <div className="node-cards">
      {nodes.map((node) => {
        const isLocal = localNodeId && node.nodeId === localNodeId;
        const displayName = node.displayName || shortId(node.nodeId);
        const address = `${node.ip}:${node.port}`;
        const nodeHint = node.nodeId ? ` - ${shortId(node.nodeId)}` : '';
        return (
          <div
            key={node.nodeId}
            className={`node-card${isLocal ? ' node-card--local' : ''}`}
            title={node.nodeId ? `node-id: ${node.nodeId}` : undefined}
          >
            <div className="node-card__icon-wrap">
              <img
                className="node-card__icon"
                src={nodeIcon()}
                alt=""
                aria-hidden="true"
              />
              {isLocal && <span className="node-card__you">you</span>}
            </div>
            <div className="node-card__info">
              <span className="node-card__id">{displayName}</span>
              <span className="node-card__addr">{address}{nodeHint}</span>
              {node.lastSeen && (
                <span className="node-card__seen">{formatDate(node.lastSeen)}</span>
              )}
            </div>
          </div>
        );
      })}
      {error && <p className="error" style={{ marginTop: 'var(--space-sm)', fontSize: 'var(--font-size-xs)' }}>{error}</p>}
    </div>
  );
}
