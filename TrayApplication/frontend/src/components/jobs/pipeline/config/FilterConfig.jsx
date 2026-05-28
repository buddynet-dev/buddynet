import { useState, useEffect } from 'react';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * FilterConfig - Configuration component for filter operations
 * Allows specifying column, operator, and value
 * 
 * Validates: Requirement 3.3
 * 
 * @param {{
 *   config: { column?: string, operator?: string, value?: string },
 *   onChange: (config: object) => void
 * }} props
 */
export default function FilterConfig({ config, onChange }) {
  const [column, setColumn] = useState(config.column || '');
  const [operator, setOperator] = useState(config.operator || '>');
  const [value, setValue] = useState(config.value || '');

  useEffect(() => {
    // Update local state if config changes externally
    setColumn(config.column || '');
    setOperator(config.operator || '>');
    setValue(config.value || '');
  }, [config]);

  const handleColumnChange = (e) => {
    const newColumn = e.target.value;
    setColumn(newColumn);
    onChange({ column: newColumn, operator, value });
  };

  const handleOperatorChange = (e) => {
    const newOperator = e.target.value;
    setOperator(newOperator);
    onChange({ column, operator: newOperator, value });
  };

  const handleValueChange = (e) => {
    const newValue = e.target.value;
    setValue(newValue);
    onChange({ column, operator, value: newValue });
  };

  return (
    <div className="config-card">
      <label>
        Column
        <input
          type="text"
          value={column}
          onChange={handleColumnChange}
          placeholder="e.g., age"
          className="config-input"
        />
      </label>

      <label>
        Operator
        <select
          value={operator}
          onChange={handleOperatorChange}
          className="config-select"
        >
          <option value=">">Greater than (&gt;)</option>
          <option value="<">Less than (&lt;)</option>
          <option value="=">Equal to (=)</option>
          <option value="!=">Not equal to (!=)</option>
          <option value=">=">Greater than or equal (&gt;=)</option>
          <option value="<=">Less than or equal (&lt;=)</option>
        </select>
      </label>

      <label>
        Value
        <input
          type="text"
          value={value}
          onChange={handleValueChange}
          placeholder="e.g., 18"
          className="config-input"
        />
      </label>

      <p className="config-hint">
        Filter rows where {column || 'column'} {operator} {value || 'value'}
      </p>
    </div>
  );
}
