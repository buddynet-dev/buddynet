import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function AverageConfig({ config, onChange, columnOptions = [] }) {
  return (
    <div className="config-card">
      <ColumnSelect
        label="Column"
        value={config.column || ''}
        onChange={(column) => onChange({ column })}
        columnOptions={columnOptions}
        placeholder="e.g., salary"
        required
      />
      <p className="config-hint">Calculate the average value in the specified column</p>
    </div>
  );
}
