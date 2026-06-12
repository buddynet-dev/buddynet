import { useState, useEffect } from 'react';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * ConcatColumnConfig - Configuration component for concat column operations.
 * Uses chip toggle pattern (like SelectConfig) for multi-select of string columns,
 * plus a text input for the output column name. Separator is always a space.
 *
 * @param {{
 *   config: { columns?: string[], outputColumn?: string },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
function ConcatColumnConfig({ config, onChange, columnOptions = [] }) {
  const selectedColumns = config.columns || [];
  const [outputColumn, setOutputColumn] = useState(config.outputColumn || '');

  useEffect(() => {
    setOutputColumn(config.outputColumn || '');
  }, [config]);

  const toggle = (col) => {
    const next = selectedColumns.includes(col)
      ? selectedColumns.filter((c) => c !== col)
      : [...selectedColumns, col];
    onChange({ columns: next, separator: ' ', outputColumn });
  };

  const handleOutputColumnChange = (e) => {
    const value = e.target.value;
    setOutputColumn(value);
    onChange({ columns: selectedColumns, separator: ' ', outputColumn: value });
  };

  const isValid = selectedColumns.length >= 2 && outputColumn.trim() !== '';

  return (
    <div className="config-card">
      <span className="config-label">String Columns</span>
      <div className="config-chip-row">
        {columnOptions.map((col) => (
          <button
            key={col}
            type="button"
            className={`config-chip${selectedColumns.includes(col) ? ' config-chip--selected' : ''}`}
            onClick={() => toggle(col)}
          >
            {col}
          </button>
        ))}
      </div>
      <p className="config-hint">
        {selectedColumns.length > 0
          ? `${selectedColumns.length} column${selectedColumns.length !== 1 ? 's' : ''} selected`
          : 'select at least 2 string columns to concatenate'}
      </p>

      <label>
        Output Column Name <span className="required">*</span>
        <input
          type="text"
          value={outputColumn}
          onChange={handleOutputColumnChange}
          placeholder="e.g., full_name"
          className="config-input"
        />
      </label>

      {!isValid && (
        <p className="config-hint config-hint--warning">
          {selectedColumns.length < 2 && outputColumn.trim() === ''
            ? 'Select at least 2 columns and provide an output column name.'
            : selectedColumns.length < 2
              ? 'Select at least 2 columns to concatenate.'
              : 'Output column name is required.'}
        </p>
      )}

      {isValid && (
        <p className="config-hint">
          {selectedColumns.join(` + `)} → {outputColumn}
        </p>
      )}
    </div>
  );
}

export default ConcatColumnConfig;
