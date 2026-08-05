import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function ColumnSelect({
  label,
  value,
  onChange,
  columnOptions = [],
  placeholder = 'e.g., column',
  required = false,
  allowEmpty = false
}) {
  if (columnOptions.length === 0) {
    return (
      <label>
        {label} {required && <span className="required">*</span>}
        <input
          type="text"
          value={value || ''}
          onChange={(e) => onChange(e.target.value)}
          placeholder={placeholder}
          className="config-input"
          required={required}
        />
      </label>
    );
  }

  const handleClick = (col) => {
    if (allowEmpty && value === col) onChange('');
    else onChange(col);
  };

  return (
    <div className="config-field">
      <span className="config-label">
        {label} {required && <span className="required">*</span>}
      </span>
      <div className="config-chip-row">
        {allowEmpty && (
          <button
            type="button"
            className={`config-chip${value === '' ? ' config-chip--selected' : ''}`}
            onClick={() => onChange('')}
          >
            all rows
          </button>
        )}
        {columnOptions.map((col) => (
          <button
            key={col}
            type="button"
            className={`config-chip${value === col ? ' config-chip--selected' : ''}`}
            onClick={() => handleClick(col)}
          >
            {col}
          </button>
        ))}
      </div>
    </div>
  );
}
