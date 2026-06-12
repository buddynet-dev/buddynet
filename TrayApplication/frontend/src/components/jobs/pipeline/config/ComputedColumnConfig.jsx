import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * ComputedColumnConfig - Configuration component for computed column operations.
 * Renders two column pickers (intended for numeric columns), an operator dropdown,
 * and an output column name input.
 *
 * @param {{
 *   config: { leftColumn?: string, rightColumn?: string, operator?: string, outputColumn?: string },
 *   onChange: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function ComputedColumnConfig({ config, onChange, columnOptions = [] }) {
  const [leftColumn, setLeftColumn] = useState(config.leftColumn || '');
  const [rightColumn, setRightColumn] = useState(config.rightColumn || '');
  const [operator, setOperator] = useState(config.operator || '+');
  const [outputColumn, setOutputColumn] = useState(config.outputColumn || '');

  useEffect(() => {
    setLeftColumn(config.leftColumn || '');
    setRightColumn(config.rightColumn || '');
    setOperator(config.operator || '+');
    setOutputColumn(config.outputColumn || '');
  }, [config]);

  const isValid = leftColumn && rightColumn && operator && outputColumn;

  const emitChange = (updates) => {
    const newConfig = { leftColumn, rightColumn, operator, outputColumn, ...updates };
    onChange(newConfig);
  };

  const handleLeftColumnChange = (value) => {
    setLeftColumn(value);
    emitChange({ leftColumn: value });
  };

  const handleRightColumnChange = (value) => {
    setRightColumn(value);
    emitChange({ rightColumn: value });
  };

  const handleOperatorChange = (e) => {
    const value = e.target.value;
    setOperator(value);
    emitChange({ operator: value });
  };

  const handleOutputColumnChange = (e) => {
    const value = e.target.value;
    setOutputColumn(value);
    emitChange({ outputColumn: value });
  };

  return (
    <div className="config-card">
      <ColumnSelect
        label="Left Column"
        value={leftColumn}
        onChange={handleLeftColumnChange}
        columnOptions={columnOptions}
        placeholder="e.g., price"
        required
      />

      <label>
        Operator <span className="required">*</span>
        <select
          value={operator}
          onChange={handleOperatorChange}
          className="config-select"
        >
          <option value="+">Add (+)</option>
          <option value="-">Subtract (-)</option>
          <option value="*">Multiply (*)</option>
          <option value="/">Divide (/)</option>
        </select>
      </label>

      <ColumnSelect
        label="Right Column"
        value={rightColumn}
        onChange={handleRightColumnChange}
        columnOptions={columnOptions}
        placeholder="e.g., quantity"
        required
      />

      <label>
        Output Column Name <span className="required">*</span>
        <input
          type="text"
          value={outputColumn}
          onChange={handleOutputColumnChange}
          placeholder="e.g., total"
          className="config-input"
        />
      </label>

      {!isValid && (
        <p className="config-hint config-hint--warning">
          All fields are required to add this step.
        </p>
      )}

      {isValid && (
        <p className="config-hint">
          Compute {leftColumn} {operator} {rightColumn} → {outputColumn}
        </p>
      )}
    </div>
  );
}
