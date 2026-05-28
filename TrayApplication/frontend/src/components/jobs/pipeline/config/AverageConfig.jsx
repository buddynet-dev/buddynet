import { useState, useEffect } from 'react';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * AverageConfig - Configuration component for average operations
 * Requires specifying the target column
 * 
 * Validates: Requirement 3.4
 * 
 * @param {{
 *   config: { column?: string },
 *   onChange: (config: object) => void
 * }} props
 */
export default function AverageConfig({ config, onChange }) {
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
        Column <span className="required">*</span>
        <input
          type="text"
          value={column}
          onChange={handleColumnChange}
          placeholder="e.g., salary"
          className="config-input"
          required
        />
      </label>

      <p className="config-hint">
        Calculate the average value in the specified column
      </p>
    </div>
  );
}
