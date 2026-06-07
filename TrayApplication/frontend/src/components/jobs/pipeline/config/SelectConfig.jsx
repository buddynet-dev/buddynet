import { useState, useEffect } from 'react';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * SelectConfig - Configuration component for select operations
 * Allows specifying which columns to include (comma-separated text, or
 * tappable chips when the source schema is known)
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

  const toggleColumn = (column) => {
    const columns = selectedColumns.includes(column)
      ? selectedColumns.filter(c => c !== column)
      : [...selectedColumns, column];
    onChange({ columns });
  };

  return (
    <div className="config-card">
      {hasColumnOptions ? (
        <div className="config-field">
          <span className="config-label">Columns to Select</span>
          <div className="config-chip-row">
            {columnOptions.map((column) => (
              <button
                key={column}
                type="button"
                className={`config-chip${selectedColumns.includes(column) ? ' config-chip--selected' : ''}`}
                onClick={() => toggleColumn(column)}
              >
                {column}
              </button>
            ))}
          </div>
          <p className="config-hint">
            {selectedColumns.length > 0
              ? `${selectedColumns.length} column${selectedColumns.length === 1 ? '' : 's'} selected`
              : 'tap columns to include in the result'}
          </p>
        </div>
      ) : (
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
      )}
    </div>
  );
}
