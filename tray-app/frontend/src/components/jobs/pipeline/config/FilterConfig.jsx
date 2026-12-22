import ColumnSelect from './ColumnSelect.jsx';
import { operatorLabel } from '../../../../utils/pipelineToSql.js';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function FilterConfig({ config, onChange, columnOptions = [] }) {
  const { column = '', operator = 'gt', value = '' } = config;
  const update = (changes) => onChange({ column, operator, value, ...changes });

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={column}
        onChange={(newColumn) => update({ column: newColumn })}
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
              onClick={() => update({ operator: op.value })}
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
          onChange={(e) => update({ value: e.target.value })}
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
