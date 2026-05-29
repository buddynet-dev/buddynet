import SelectConfig from './config/SelectConfig.jsx';
import FilterConfig from './config/FilterConfig.jsx';
import CountConfig from './config/CountConfig.jsx';
import MinConfig from './config/MinConfig.jsx';
import MaxConfig from './config/MaxConfig.jsx';
import AverageConfig from './config/AverageConfig.jsx';
import OrderByConfig from './config/OrderByConfig.jsx';
import { isSupportedOperator, operatorLabel } from '../../../utils/pipelineToSql.js';
import '../../../css/jobs/pipeline/OperationBlock.css';

/**
 * OperationBlock - Visual representation of a pipeline operation
 * 
 * Displays operation icon, label, configuration summary, and remove button.
 * Shows red border when configuration is incomplete.
 * Supports click to select and drag to reorder.
 * When selected, displays inline configuration form.
 * 
 * @param {{
 *   operation: { id: string, type: string, config: object },
 *   isSelected: boolean,
 *   onSelect: () => void,
 *   onRemove: () => void,
 *   onUpdateConfig: (config: object) => void,
 *   index: number,
 *   onDragStart: (index: number) => void,
 *   onDrop: (index: number) => void,
 *   onDragEnd: () => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function OperationBlock({
  operation,
  isSelected,
  onSelect,
  onRemove,
  onUpdateConfig,
  index,
  onDragStart,
  onDrop,
  onDragEnd,
  isDragging,
  columnOptions = []
}) {
  const OPERATION_METADATA = {
    select: { label: 'Select', icon: '' },
    filter: { label: 'Filter', icon: '' },
    count: { label: 'Count', icon: '' },
    min: { label: 'Min', icon: '' },
    max: { label: 'Max', icon: '' },
    average: { label: 'Average', icon: '' },
    orderBy: { label: 'Order By', icon: '' }
  };

  const metadata = OPERATION_METADATA[operation.type] || { label: operation.type, icon: '❓' };
  
  // Check if configuration is complete
  const isConfigComplete = isOperationConfigured(operation);

  const handleDragStart = (e) => {
    e.dataTransfer.effectAllowed = 'move';
    e.dataTransfer.setData('text/plain', index.toString());
    onDragStart(index);
  };

  const handleDragOver = (e) => {
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
  };

  const handleDrop = (e) => {
    e.preventDefault();
    onDrop(index);
  };

  const handleRemoveClick = (e) => {
    e.stopPropagation(); // Prevent triggering onSelect
    onRemove();
  };

  const handleDoneClick = (e) => {
    e.stopPropagation(); // Prevent triggering onSelect
    onSelect(); // Deselect by calling onSelect again (parent will toggle)
  };

  const classNames = [
    'operation-block',
    isSelected && 'selected',
    !isConfigComplete && 'incomplete',
    isDragging && 'dragging'
  ].filter(Boolean).join(' ');

  const renderConfigComponent = () => {
    if (!isSelected) return null;

    switch (operation.type) {
      case 'select':
        return <SelectConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      case 'filter':
        return <FilterConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      case 'count':
        return <CountConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      case 'min':
        return <MinConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      case 'max':
        return <MaxConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      case 'average':
        return <AverageConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      case 'orderBy':
        return <OrderByConfig config={operation.config} onChange={onUpdateConfig} columnOptions={columnOptions} />;
      default:
        return null;
    }
  };

  return (
    <div
      className={classNames}
      onClick={onSelect}
      draggable
      onDragStart={handleDragStart}
      onDragOver={handleDragOver}
      onDrop={handleDrop}
      onDragEnd={onDragEnd}
    >
      <div className="operation-header">
        {metadata.icon && <span className="operation-icon">{metadata.icon}</span>}
        <span className="operation-label">{metadata.label}</span>
        <button
          type="button"
          className="remove-button"
          onClick={handleRemoveClick}
          aria-label="Remove operation"
        >
          ×
        </button>
      </div>
      
      {!isSelected && operation.config && Object.keys(operation.config).length > 0 && (
        <div className="operation-config-summary">
          {getConfigSummary(operation)}
        </div>
      )}

      {!isConfigComplete && (
        <div className="config-warning">
          Configuration incomplete
        </div>
      )}

      {isSelected && (
        <div className="operation-config-inline" onClick={(e) => e.stopPropagation()}>
          {renderConfigComponent()}
          <button
            type="button"
            className="config-done-button"
            onClick={handleDoneClick}
          >
            Done
          </button>
        </div>
      )}
    </div>
  );
}

/**
 * Check if an operation has complete configuration
 */
function isOperationConfigured(operation) {
  const { type, config } = operation;
  
  if (!config) return false;

  switch (type) {
    case 'select':
      return config.columns && config.columns.length > 0;
    
    case 'filter':
      return config.column &&
        isSupportedOperator(config.operator) &&
        config.value !== undefined &&
        config.value !== null &&
        config.value !== '';
    
    case 'count':
      // Count is always valid (column is optional)
      return true;
    
    case 'min':
    case 'max':
    case 'average':
      return config.column && config.column.trim() !== '';
    
    case 'orderBy':
      return config.column && config.column.trim() !== '' && config.direction;
    
    default:
      return false;
  }
}

/**
 * Generate human-readable configuration summary
 */
function getConfigSummary(operation) {
  const { type, config } = operation;
  
  if (!config) return '';

  switch (type) {
    case 'select':
      return config.columns ? `Columns: ${config.columns.join(', ')}` : '';
    
    case 'filter':
      return config.column && config.operator && config.value !== undefined
        ? `${config.column} ${operatorLabel(config.operator)} ${config.value}`
        : '';
    
    case 'count':
      return config.column ? `Count(${config.column})` : 'Count(*)';
    
    case 'min':
      return config.column ? `Min(${config.column})` : '';
    
    case 'max':
      return config.column ? `Max(${config.column})` : '';
    
    case 'average':
      return config.column ? `Average(${config.column})` : '';
    
    case 'orderBy':
      return config.column && config.direction
        ? `${config.column} ${config.direction.toUpperCase()}`
        : '';
    
    default:
      return '';
  }
}
