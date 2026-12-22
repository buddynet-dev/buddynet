import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

/**
 * ComputedColumnConfig - Configuration component for custom column operations.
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
  const { leftColumn = '', rightColumn = '', operator = '+', outputColumn = '' } = config;
  const isValid = leftColumn && rightColumn && operator && outputColumn;
  const update = (changes) => onChange({ leftColumn, rightColumn, operator, outputColumn, ...changes });

  return (
    <div className="config-card">
      <ColumnSelect
        label="Left Column"
        value={leftColumn}
        onChange={(column) => update({ leftColumn: column })}
        columnOptions={columnOptions}
        placeholder="e.g., price"
        required
      />

      <label>
        Operator <span className="required">*</span>
        <select
          value={operator}
          onChange={(e) => update({ operator: e.target.value })}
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
        onChange={(column) => update({ rightColumn: column })}
        columnOptions={columnOptions}
        placeholder="e.g., quantity"
        required
      />

      <label>
        Output Column Name <span className="required">*</span>
        <input
          type="text"
          value={outputColumn}
          onChange={(e) => update({ outputColumn: e.target.value })}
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
