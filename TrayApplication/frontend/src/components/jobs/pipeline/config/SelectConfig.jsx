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
 *   onChange: (config: object) => void
 * }} props
 */
export default function SelectConfig({ config, onChange }) {
  const [columnsText, setColumnsText] = useState(
    config.columns ? config.columns.join(', ') : ''
  );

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

  return (
    <div className="config-card">
      <label>
        Columns to Select
        <input
          type="text"
          value={columnsText}
          onChange={handleColumnsChange}
          placeholder="e.g., name, age, email"
          className="config-input"
        />
      </label>
      <p className="config-hint">
        Enter column names separated by commas
      </p>
    </div>
  );
}
