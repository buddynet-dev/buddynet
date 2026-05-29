import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import { operatorLabel } from '../../../../utils/pipelineToSql.js';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * FilterConfig - Configuration component for filter operations
 * Allows specifying column, operator, and value
 * 
 * Validates: Requirement 3.3
 * 
 * @param {{
 *   config: { column?: string, operator?: string, value?: string },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function FilterConfig({ config, onChange, columnOptions = [] }) {
  const [column, setColumn] = useState(config.column || '');
  const [operator, setOperator] = useState(config.operator || 'gt');
  const [value, setValue] = useState(config.value || '');

  useEffect(() => {
    // Update local state if config changes externally
    setColumn(config.column || '');
    setOperator(config.operator || 'gt');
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
      <ColumnSelect
        label="Column"
        value={column}
        onChange={(newColumn) => handleColumnChange({ target: { value: newColumn } })}
        columnOptions={columnOptions}
        placeholder="e.g., age"
      />

      <label>
        Operator
        <select
          value={operator}
          onChange={handleOperatorChange}
          className="config-select"
        >
          <option value="gt">Greater than (&gt;)</option>
          <option value="lt">Less than (&lt;)</option>
          <option value="eq">Equal to (=)</option>
          <option value="ne">Not equal to (!=)</option>
          <option value="gte">Greater than or equal (&gt;=)</option>
          <option value="lte">Less than or equal (&lt;=)</option>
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
        Filter rows where {column || 'column'} {operatorLabel(operator)} {value || 'value'}
      </p>
    </div>
  );
}
