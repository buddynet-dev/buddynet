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
  const [dropdownOpen, setDropdownOpen] = useState(false);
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
    const { value, checked } = e.target;
    const columns = checked
      ? [...selectedColumns, value]
      : selectedColumns.filter(column => column !== value);

    onChange({ columns });
  };

  const handleDropdownBlur = (e) => {
    if (!e.currentTarget.contains(e.relatedTarget)) {
      setDropdownOpen(false);
    }
  };

  const selectedColumnsLabel = selectedColumns.length > 0
    ? selectedColumns.join(', ')
    : 'Select columns';

  return (
    <div className="config-card">
      {hasColumnOptions ? (
        <div className="config-field">
          <span className="config-label">Columns to Select</span>
          <div className="config-multi-select" onBlur={handleDropdownBlur}>
            <button
              type="button"
              className="config-multi-select__trigger"
              onClick={() => setDropdownOpen(open => !open)}
              aria-expanded={dropdownOpen}
            >
              <span>{selectedColumnsLabel}</span>
              <span className="config-multi-select__chevron">v</span>
            </button>

            {dropdownOpen && (
              <div className="config-multi-select__menu">
                {columnOptions.map((column) => (
                  <label key={column} className="config-checkbox-option">
                    <input
                      type="checkbox"
                      value={column}
                      checked={selectedColumns.includes(column)}
                      onChange={handleSelectedColumnsChange}
                    />
                    {column}
                  </label>
                ))}
              </div>
            )}
          </div>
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
