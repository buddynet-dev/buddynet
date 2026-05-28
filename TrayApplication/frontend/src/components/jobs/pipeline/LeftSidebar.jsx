import OperationButton from './OperationButton';
import '../../../css/jobs/pipeline/LeftSidebar.css';

/**
 * Operation metadata with icons and readable labels
 * Validates: Requirements 2.7, 2.8
 */
const OPERATIONS = [
  {
    type: 'select',
    label: 'Select',
    icon: ''
  },
  {
    type: 'filter',
    label: 'Filter',
    icon: ''
  },
  {
    type: 'count',
    label: 'Count',
    icon: ''
  },
  {
    type: 'min',
    label: 'Min',
    icon: ''
  },
  {
    type: 'max',
    label: 'Max',
    icon: ''
  },
  {
    type: 'average',
    label: 'Average',
    icon: ''
  },
  {
    type: 'orderBy',
    label: 'Order By',
    icon: ''
  }
];

/**
 * LeftSidebar - Fixed sidebar with draggable operation types
 * 
 * Displays all supported operations as draggable buttons.
 * Validates: Requirements 1.3, 2.7, 2.8
 */
export default function LeftSidebar() {
  return (
    <aside className="left-sidebar">
      <div className="sidebar-header">
        <h3>Operations</h3>
        <p className="sidebar-subtitle">Drag to canvas</p>
      </div>
      
      <div className="operations-list">
        {OPERATIONS.map((operation) => (
          <OperationButton
            key={operation.type}
            type={operation.type}
            label={operation.label}
            icon={operation.icon}
          />
        ))}
      </div>
    </aside>
  );
}
