import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function MaxConfig({ config, onChange, columnOptions = [] }) {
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
      <p className="config-hint">Find the maximum value in the specified column</p>
    </div>
  );
}
