import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * ConcatColumnConfig - Configuration component for combine columns operations.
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
  const { columns: selectedColumns = [], outputColumn = '' } = config;
  const update = (changes) => onChange({ columns: selectedColumns, separator: ' ', outputColumn, ...changes });

  const toggle = (col) => {
    update({
      columns: selectedColumns.includes(col)
        ? selectedColumns.filter((c) => c !== col)
        : [...selectedColumns, col],
    });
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
          : 'select at least 2 string columns to combine'}
      </p>

      <label>
        Output Column Name <span className="required">*</span>
        <input
          type="text"
          value={outputColumn}
          onChange={(e) => update({ outputColumn: e.target.value })}
          placeholder="e.g., full_name"
          className="config-input"
        />
      </label>

      {!isValid && (
        <p className="config-hint config-hint--warning">
          {selectedColumns.length < 2 && outputColumn.trim() === ''
            ? 'Select at least 2 columns and provide an output column name.'
            : selectedColumns.length < 2
              ? 'Select at least 2 columns to combine.'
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
