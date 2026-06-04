import '../../../css/jobs/pipeline/OperationButton.css';

/**
 * OperationButton - Draggable operation button in left sidebar
 * 
 * Displays an operation type with icon and readable label.
 * Implements HTML5 drag-and-drop for adding operations to canvas.
 */
export default function OperationButton({ type, label, icon }) {
  /**
   * Handle drag start - set operation type in dataTransfer
   * @param {DragEvent} event - Drag event
   */
  const handleDragStart = (event) => {
    event.dataTransfer.effectAllowed = 'copy';
    event.dataTransfer.setData('application/x-operation-type', type);
    
    // Add visual feedback class
    event.currentTarget.classList.add('dragging');
  };

  /**
   * Handle drag end - remove visual feedback
   * @param {DragEvent} event - Drag event
   */
  const handleDragEnd = (event) => {
    event.currentTarget.classList.remove('dragging');
  };

  return (
    <div
      className="operation-button"
      draggable="true"
      onDragStart={handleDragStart}
      onDragEnd={handleDragEnd}
    >
      {icon && <div className="operation-icon">{icon}</div>}
      <div className="operation-label">{label}</div>
    </div>
  );
}
