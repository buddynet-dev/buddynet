import { useState } from 'react';
import EmptyState from './EmptyState';
import OperationBlock from './OperationBlock';
import '../../../css/jobs/pipeline/PipelineCanvas.css';

/**
 * PipelineCanvas - Central workspace for arranging operations
 * 
 * Accepts drops from the left sidebar to add operations.
 * Renders operation blocks in sequence with visual connectors.
 * Supports reordering operations via drag-and-drop.
 * 
 * @param {{
 *   operations: Array<{ id: string, type: string, config: object }>,
 *   selectedOperationId: string | null,
 *   onAddOperation: (type: string) => void,
 *   onRemoveOperation: (id: string) => void,
 *   onSelectOperation: (id: string) => void,
 *   onUpdateOperationConfig: (id: string, config: object) => void,
 *   onReorderOperation: (fromIndex: number, toIndex: number) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function PipelineCanvas({
  operations,
  selectedOperationId,
  onAddOperation,
  onRemoveOperation,
  onSelectOperation,
  onUpdateOperationConfig,
  onReorderOperation,
  columnOptions = []
}) {
  const [draggedIndex, setDraggedIndex] = useState(null);
  const [isDragOver, setIsDragOver] = useState(false);

  const handleDragOver = (e) => {
    e.preventDefault();
    e.dataTransfer.dropEffect = 'copy';
    setIsDragOver(true);
  };

  const handleDragLeave = (e) => {
    // Only set to false if leaving the canvas itself, not child elements
    if (e.currentTarget === e.target) {
      setIsDragOver(false);
    }
  };

  const handleDrop = (e) => {
    e.preventDefault();
    setIsDragOver(false);
    
    // Check if this is a new operation from the sidebar
    const operationType = e.dataTransfer.getData('application/x-operation-type');
    
    if (operationType) {
      // Adding new operation from sidebar
      onAddOperation(operationType);
    }
  };

  const handleOperationDragStart = (index) => {
    setDraggedIndex(index);
  };

  const handleOperationDrop = (dropIndex) => {
    if (draggedIndex !== null && draggedIndex !== dropIndex) {
      onReorderOperation(draggedIndex, dropIndex);
    }
    setDraggedIndex(null);
  };

  const handleOperationDragEnd = () => {
    setDraggedIndex(null);
  };

  return (
    <div 
      className={`pipeline-canvas ${isDragOver ? 'drag-over' : ''}`}
      onDragOver={handleDragOver}
      onDragLeave={handleDragLeave}
      onDrop={handleDrop}
    >
      {operations.length === 0 ? (
        <EmptyState />
      ) : (
        <div className="operations-sequence">
          {operations.map((operation, index) => (
            <div key={operation.id} className="operation-wrapper">
              <OperationBlock
                operation={operation}
                isSelected={operation.id === selectedOperationId}
                onSelect={() => onSelectOperation(operation.id)}
                onRemove={() => onRemoveOperation(operation.id)}
                onUpdateConfig={(config) => onUpdateOperationConfig(operation.id, config)}
                index={index}
                onDragStart={handleOperationDragStart}
                onDrop={handleOperationDrop}
                onDragEnd={handleOperationDragEnd}
                isDragging={draggedIndex === index}
                columnOptions={columnOptions}
              />
              
              {/* Visual connector between consecutive blocks */}
              {index < operations.length - 1 && (
                <div className="operation-connector">
                  <div className="connector-line"></div>
                  <div className="connector-arrow">→</div>
                </div>
              )}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
