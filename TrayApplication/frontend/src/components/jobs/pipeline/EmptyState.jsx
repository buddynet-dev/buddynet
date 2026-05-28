export default function EmptyState() {
  return (
    <div className="empty-state">
      <div className="empty-state-icon">📋</div>
      <p className="empty-state-text">Drag operations from the sidebar to build your pipeline</p>
      <p className="empty-state-hint">Start by dragging Select, Filter, or any operation</p>
    </div>
  );
}
