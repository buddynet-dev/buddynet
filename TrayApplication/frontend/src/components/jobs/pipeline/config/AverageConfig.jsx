import { useState, useEffect } from 'react';
import ColumnSelect from './ColumnSelect.jsx';
import '../../../../css/jobs/pipeline/ConfigStyles.css';

export default function AverageConfig({ config, onChange, columnOptions = [] }) {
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
        label="Column"
        value={column}
        onChange={handleColumnChange}
        columnOptions={columnOptions}
        placeholder="e.g., salary"
        required
      />
      <p className="config-hint">Calculate the average value in the specified column</p>
    </div>
  );
}
