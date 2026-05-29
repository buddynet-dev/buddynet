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
  const hasColumnOptions = columnOptions.length > 0;

  return (
    <label>
      {label} {required && <span className="required">*</span>}
      {hasColumnOptions ? (
        <select
          value={value || ''}
          onChange={(e) => onChange(e.target.value)}
          className="config-select"
          required={required}
        >
          {allowEmpty && <option value="">All rows</option>}
          {!allowEmpty && <option value="">Select a column</option>}
          {columnOptions.map((column) => (
            <option key={column} value={column}>
              {column}
            </option>
          ))}
        </select>
      ) : (
        <input
          type="text"
          value={value || ''}
          onChange={(e) => onChange(e.target.value)}
          placeholder={placeholder}
          className="config-input"
          required={required}
        />
      )}
    </label>
  );
}
