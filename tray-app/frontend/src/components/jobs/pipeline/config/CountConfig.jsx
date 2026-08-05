import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function CountConfig({ config, onChange, columnOptions = [] }) {
  const [column, setColumn] = useState(config.column || '');

  useEffect(() => {
    setColumn(config.column || '');
  }, [config]);

  const handleColumnChange = (newColumn) => {
    setColumn(newColumn);
    onChange({ column: newColumn });
  };

  return (
    <div className="config-card">
      <ColumnSelect
        label="Column (optional)"
        value={column}
        onChange={handleColumnChange}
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
