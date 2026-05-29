import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * CountConfig - Configuration component for count operations
 * Allows specifying an optional column (empty for COUNT(*))
 * 
 * Validates: Requirement 3.4
 * 
 * @param {{
 *   config: { column?: string },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function CountConfig({ config, onChange, columnOptions = [] }) {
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
        label="Column (optional)"
        value={column}
        onChange={(newColumn) => handleColumnChange({ target: { value: newColumn } })}
        columnOptions={columnOptions}
        placeholder="Leave empty for COUNT(*)"
        allowEmpty
      />

      <p className="config-hint">
        {column ? `Count non-null values in ${column}` : 'Count all rows (COUNT(*))'}
      </p>
    </div>
  );
}
