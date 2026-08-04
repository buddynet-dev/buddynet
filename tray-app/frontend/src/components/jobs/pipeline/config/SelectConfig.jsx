import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function SelectConfig({ config, onChange, columnOptions = [] }) {
  const selectedColumns = config.columns || [];

  const toggle = (col) => {
    const next = selectedColumns.includes(col)
      ? selectedColumns.filter((c) => c !== col)
      : [...selectedColumns, col];
    onChange({ columns: next });
  };

  if (columnOptions.length === 0) {
    return (
      <div className="config-card">
        <label>
          Columns
          <input
            type="text"
            value={selectedColumns.join(', ')}
            onChange={(e) => {
              const columns = e.target.value.split(',').map((c) => c.trim()).filter(Boolean);
              onChange({ columns });
            }}
            placeholder="e.g., name, age, email"
            className="config-input"
          />
        </label>
        <p className="config-hint">Comma-separated column names to keep</p>
      </div>
    );
  }

  return (
    <div className="config-card">
      <span className="config-label">Columns</span>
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
          ? `${selectedColumns.length} of ${columnOptions.length} columns selected`
          : 'click to select columns'}
      </p>
    </div>
  );
}
