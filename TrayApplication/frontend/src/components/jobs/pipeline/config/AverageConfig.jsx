import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * AverageConfig - Configuration component for average operations
 * Requires specifying the target column
 * 
 * Validates: Requirement 3.4
 * 
 * @param {{
 *   config: { column?: string },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function AverageConfig({ config, onChange, columnOptions = [] }) {
  const [column, setColumn] = useState(config.column || '');

  useEffect(() => {
    // Update local state if config changes externally
    setColumn(config.column || '');
  }, [config]);

  const handleColumnChange = (e) => {
    const newColumn = e.target.value;
    setColumn(newColumn);
    onChange({ column: newColumn });
  };

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={column}
        onChange={(newColumn) => handleColumnChange({ target: { value: newColumn } })}
        columnOptions={columnOptions}
        placeholder="e.g., salary"
        required
      />

      <p className="config-hint">
        Calculate the average value in the specified column
      </p>
    </div>
  );
}
