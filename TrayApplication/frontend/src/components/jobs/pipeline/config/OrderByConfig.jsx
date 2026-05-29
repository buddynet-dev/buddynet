import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * OrderByConfig - Configuration component for orderBy operations
 * Allows specifying column and direction (ascending or descending)
 * 
 * Validates: Requirement 3.5
 * 
 * @param {{
 *   config: { column?: string, direction?: string },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function OrderByConfig({ config, onChange, columnOptions = [] }) {
  const [column, setColumn] = useState(config.column || '');
  const [direction, setDirection] = useState(config.direction || 'asc');

  useEffect(() => {
    // Update local state if config changes externally
    setColumn(config.column || '');
    setDirection(config.direction || 'asc');
  }, [config]);

  const handleColumnChange = (e) => {
    const newColumn = e.target.value;
    setColumn(newColumn);
    onChange({ column: newColumn, direction });
  };

  const handleDirectionChange = (e) => {
    const newDirection = e.target.value;
    setDirection(newDirection);
    onChange({ column, direction: newDirection });
  };

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={column}
        onChange={(newColumn) => handleColumnChange({ target: { value: newColumn } })}
        columnOptions={columnOptions}
        placeholder="e.g., name"
        required
      />

      <label>
        Direction
        <div className="radio-group">
          <label className="radio-label">
            <input
              type="radio"
              name="direction"
              value="asc"
              checked={direction === 'asc'}
              onChange={handleDirectionChange}
            />
            Ascending
          </label>
          <label className="radio-label">
            <input
              type="radio"
              name="direction"
              value="desc"
              checked={direction === 'desc'}
              onChange={handleDirectionChange}
            />
            Descending
          </label>
        </div>
      </label>

      <p className="config-hint">
        Sort rows by {column || 'column'} in {direction === 'asc' ? 'ascending' : 'descending'} order
      </p>
    </div>
  );
}
