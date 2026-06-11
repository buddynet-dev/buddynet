import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import { operatorLabel } from '../../../../utils/pipelineToSql.js';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function FilterConfig({ config, onChange, columnOptions = [] }) {
  const [column, setColumn] = useState(config.column || '');
  const [operator, setOperator] = useState(config.operator || 'gt');
  const [value, setValue] = useState(config.value || '');

  useEffect(() => {
    setColumn(config.column || '');
    setOperator(config.operator || 'gt');
    setValue(config.value || '');
  }, [config]);

  const handleColumnChange = (newColumn) => {
    setColumn(newColumn);
    onChange({ column: newColumn, operator, value });
  };

  const handleOperatorChange = (newOperator) => {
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
        onChange={handleColumnChange}
        columnOptions={columnOptions}
        placeholder="e.g., age"
      />

      <div className="config-field">
        <span className="config-label">Operator</span>
        <div className="config-chip-row">
          {[
            { value: 'gt', label: '>' },
            { value: 'gte', label: '>=' },
            { value: 'lt', label: '<' },
            { value: 'lte', label: '<=' },
            { value: 'eq', label: '=' },
            { value: 'ne', label: '!=' },
          ].map((op) => (
            <button
              key={op.value}
              type="button"
              className={`config-chip${operator === op.value ? ' config-chip--selected' : ''}`}
              onClick={() => handleOperatorChange(op.value)}
            >
              {op.label}
            </button>
          ))}
        </div>
      </div>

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
        Keep rows where {column || 'column'} {operatorLabel(operator)} {value || 'value'}
      </p>
    </div>
  );
}
