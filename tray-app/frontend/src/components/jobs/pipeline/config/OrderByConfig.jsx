import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function OrderByConfig({ config, onChange, columnOptions = [] }) {
  const { column = '', direction = 'asc' } = config;
  const update = (changes) => onChange({ column, direction, ...changes });

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={column}
        onChange={(newColumn) => update({ column: newColumn })}
        columnOptions={columnOptions}
        placeholder="e.g., name"
        required
      />

      <div className="config-field">
        <span className="config-label">Direction</span>
        <div className="config-chip-row">
          {[{ value: 'asc', label: 'ascending' }, { value: 'desc', label: 'descending' }].map((d) => (
            <button
              key={d.value}
              type="button"
              className={`config-chip${direction === d.value ? ' config-chip--selected' : ''}`}
              onClick={() => update({ direction: d.value })}
            >
              {d.label}
            </button>
          ))}
        </div>
      </div>

      <p className="config-hint">
        Sort rows by {column || 'column'} in {direction === 'asc' ? 'ascending' : 'descending'} order
      </p>
    </div>
  );
}
