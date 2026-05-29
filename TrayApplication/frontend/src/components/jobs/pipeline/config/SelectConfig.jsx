import { useState, useEffect } from 'react';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * SelectConfig - Configuration component for select operations
 * Allows specifying which columns to include (comma-separated or multi-select)
 * 
 * Validates: Requirement 3.2
 * 
 * @param {{
 *   config: { columns?: string[] },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function SelectConfig({ config, onChange, columnOptions = [] }) {
  const [columnsText, setColumnsText] = useState(
    config.columns ? config.columns.join(', ') : ''
  );
  const selectedColumns = config.columns || [];
  const hasColumnOptions = columnOptions.length > 0;

  useEffect(() => {
    // Update local state if config changes externally
    if (config.columns) {
      setColumnsText(config.columns.join(', '));
    }
  }, [config.columns]);

  const handleColumnsChange = (e) => {
    const text = e.target.value;
    setColumnsText(text);

    // Parse comma-separated columns
    const columns = text
      .split(',')
      .map(col => col.trim())
      .filter(col => col.length > 0);

    onChange({ columns });
  };

  const handleSelectedColumnsChange = (e) => {
    const columns = Array.from(e.target.selectedOptions, option => option.value);
    onChange({ columns });
  };

  return (
    <div className="config-card">
      <label>
        Columns to Select
        {hasColumnOptions ? (
          <select
            multiple
            value={selectedColumns}
            onChange={handleSelectedColumnsChange}
            className="config-select config-select--multiple"
          >
            {columnOptions.map((column) => (
              <option key={column} value={column}>
                {column}
              </option>
            ))}
          </select>
        ) : (
          <input
            type="text"
            value={columnsText}
            onChange={handleColumnsChange}
            placeholder="e.g., name, age, email"
            className="config-input"
          />
        )}
      </label>
    </div>
  );
}
