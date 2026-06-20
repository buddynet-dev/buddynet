import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function OrderByConfig({ config, onChange, columnOptions = [] }) {
  const [column, setColumn] = useState(config.column || '');
  const [direction, setDirection] = useState(config.direction || 'asc');

  useEffect(() => {
    setColumn(config.column || '');
    setDirection(config.direction || 'asc');
  }, [config]);

  const handleColumnChange = (newColumn) => {
    setColumn(newColumn);
    onChange({ column: newColumn, direction });
  };

  const handleDirectionChange = (newDirection) => {
    setDirection(newDirection);
    onChange({ column, direction: newDirection });
  };

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={column}
        onChange={handleColumnChange}
        columnOptions={columnOptions}
        placeholder="e.g., name"
        required
      />

      <div className="config-field">
        <span className="config-label">Direction</span>
        <div className="config-chip-row">
          {[{ value: 'asc', label: 'ascending' }, { value: 'desc', label: 'descending' }].map((d) => (
            <button
              key={d.value}
              type="button"
              className={`config-chip${direction === d.value ? ' config-chip--selected' : ''}`}
              onClick={() => handleDirectionChange(d.value)}
            >
              {d.label}
            </button>
          ))}
        </div>
      </div>

      <p className="config-hint">
        Sort rows by {column || 'column'} in {direction === 'asc' ? 'ascending' : 'descending'} order
      </p>
    </div>
  );
}
