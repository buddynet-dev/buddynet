import { useState, useEffect } from 'react';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * CountConfig - Configuration component for count operations
 * Allows specifying an optional column (empty for COUNT(*))
 * 
 * Validates: Requirement 3.4
 * 
 * @param {{
 *   config: { column?: string },
 *   onChange: (config: object) => void
 * }} props
 */
export default function CountConfig({ config, onChange }) {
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
      <label>
        Column (optional)
        <input
          type="text"
          value={column}
          onChange={handleColumnChange}
          placeholder="Leave empty for COUNT(*)"
          className="config-input"
        />
      </label>

      <p className="config-hint">
        {column ? `Count non-null values in ${column}` : 'Count all rows (COUNT(*))'}
      </p>
    </div>
  );
}
