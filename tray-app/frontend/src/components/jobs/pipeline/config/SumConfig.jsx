import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function SumConfig({ config, onChange, columnOptions = [] }) {
  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={config.column || ''}
        onChange={(column) => onChange({ column })}
        columnOptions={columnOptions}
        placeholder="e.g., sales"
        required
      />
      <p className="config-hint">Add up the values in the specified column</p>
    </div>
  );
}
