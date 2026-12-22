import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function CountConfig({ config, onChange, columnOptions = [] }) {
  const column = config.column || '';

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column (optional)"
        value={column}
        onChange={(newColumn) => onChange({ column: newColumn })}
        columnOptions={columnOptions}
        placeholder="Leave empty for COUNT(*)"
        allowEmpty
      />
      <p className="config-hint">
        {column ? `Count non-null values in ${column}` : 'Count all rows (COUNT(*))'}
      </p>
    </div>
  );
}
