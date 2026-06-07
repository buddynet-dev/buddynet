import { useState } from 'react';
import SelectConfig from './config/SelectConfig.jsx';
import FilterConfig from './config/FilterConfig.jsx';
import CountConfig from './config/CountConfig.jsx';
import MinConfig from './config/MinConfig.jsx';
import MaxConfig from './config/MaxConfig.jsx';
import AverageConfig from './config/AverageConfig.jsx';
import OrderByConfig from './config/OrderByConfig.jsx';
import { isSupportedOperator, operatorLabel } from '../../../utils/pipelineToSql.js';
import '../../../css/jobs/pipeline/StepBuilder.css';

const OPERATION_TYPES = [
  { type: 'select', label: 'select' },
  { type: 'filter', label: 'filter' },
  { type: 'count', label: 'count' },
  { type: 'min', label: 'min' },
  { type: 'max', label: 'max' },
  { type: 'average', label: 'average' },
  { type: 'orderBy', label: 'order by' },
];

function configSummary(op) {
  const { type, config } = op;
  if (!config) return '';
  switch (type) {
    case 'select': return config.columns?.length ? config.columns.join(', ') : '';
    case 'filter':
      return config.column && config.operator && config.value !== undefined
        ? `${config.column} ${operatorLabel(config.operator)} ${config.value}`
        : '';
    case 'count': return config.column ? `count(${config.column})` : 'count(*)';
    case 'min': return config.column ? `min(${config.column})` : '';
    case 'max': return config.column ? `max(${config.column})` : '';
    case 'average': return config.column ? `avg(${config.column})` : '';
    case 'orderBy':
      return config.column && config.direction ? `${config.column} ${config.direction}` : '';
    default: return '';
  }
}

function isConfigured(op) {
  const { type, config } = op;
  if (!config) return false;
  switch (type) {
    case 'select': return config.columns && config.columns.length > 0;
    case 'filter':
      return config.column && isSupportedOperator(config.operator) &&
        config.value !== undefined && config.value !== null && config.value !== '';
    case 'count': return true;
    case 'min': case 'max': case 'average': return !!(config.column && config.column.trim() !== '');
    case 'orderBy': return !!(config.column && config.column.trim() !== '') && !!config.direction;
    default: return false;
  }
}

function ConfigPanel({ operation, onUpdateConfig, columnOptions }) {
  const props = { config: operation.config, onChange: onUpdateConfig, columnOptions };
  switch (operation.type) {
    case 'select':  return <SelectConfig {...props} />;
    case 'filter':  return <FilterConfig {...props} />;
    case 'count':   return <CountConfig {...props} />;
    case 'min':     return <MinConfig {...props} />;
    case 'max':     return <MaxConfig {...props} />;
    case 'average': return <AverageConfig {...props} />;
    case 'orderBy': return <OrderByConfig {...props} />;
    default:        return null;
  }
}

export default function StepBuilder({
  operations,
  selectedOperationId,
  onAddOperation,
  onRemoveOperation,
  onSelectOperation,
  onUpdateOperationConfig,
  onReorderOperation,
  columnOptions = [],
}) {
  const [showPicker, setShowPicker] = useState(false);

  const handleAdd = (type) => {
    onAddOperation(type);
    setShowPicker(false);
  };

  return (
    <div className="step-builder">
      {operations.length > 0 && (
        <ol className="step-list">
          {operations.map((op, index) => {
            const isSelected = op.id === selectedOperationId;
            const ok = isConfigured(op);
            const summary = configSummary(op);
            const typeLabel = OPERATION_TYPES.find(t => t.type === op.type)?.label ?? op.type;

            return (
              <li
                key={op.id}
                className={`step-row${isSelected ? ' step-row--open' : ''}${!ok ? ' step-row--incomplete' : ''}`}
              >
                <div
                  className="step-row__bar"
                  role="button"
                  tabIndex={0}
                  aria-expanded={isSelected}
                  onClick={() => onSelectOperation(op.id)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault();
                      onSelectOperation(op.id);
                    }
                  }}
                >
                  <span className="step-row__num">{index + 1}</span>
                  <span className="step-row__type">{typeLabel}</span>
                  {!isSelected && summary && (
                    <span className="step-row__summary">{summary}</span>
                  )}
                  {!ok && !isSelected && <span className="step-row__warn">!</span>}
                  <div className="step-row__actions">
                    <button
                      type="button"
                      className="step-row__btn"
                      disabled={index === 0}
                      onClick={(e) => { e.stopPropagation(); onReorderOperation(index, index - 1); }}
                      aria-label="Move up"
                    >↑</button>
                    <button
                      type="button"
                      className="step-row__btn"
                      disabled={index === operations.length - 1}
                      onClick={(e) => { e.stopPropagation(); onReorderOperation(index, index + 1); }}
                      aria-label="Move down"
                    >↓</button>
                    <button
                      type="button"
                      className="step-row__btn step-row__btn--remove"
                      onClick={(e) => { e.stopPropagation(); onRemoveOperation(op.id); }}
                      aria-label="Remove step"
                    >×</button>
                  </div>
                </div>

                {isSelected && (
                  <div className="step-row__config" onClick={(e) => e.stopPropagation()}>
                    <ConfigPanel
                      operation={op}
                      onUpdateConfig={(cfg) => onUpdateOperationConfig(op.id, cfg)}
                      columnOptions={columnOptions}
                    />
                    <button
                      type="button"
                      className="step-row__done"
                      onClick={() => onSelectOperation(op.id)}
                    >
                      done
                    </button>
                  </div>
                )}
              </li>
            );
          })}
        </ol>
      )}

      {!showPicker ? (
        <button
          type="button"
          className="step-add-btn"
          onClick={() => setShowPicker(true)}
        >
          + add step
        </button>
      ) : (
        <div className="step-picker">
          {OPERATION_TYPES.map((t) => (
            <button
              key={t.type}
              type="button"
              className="step-picker__opt"
              onClick={() => handleAdd(t.type)}
            >
              {t.label}
            </button>
          ))}
          <button
            type="button"
            className="step-picker__cancel"
            onClick={() => setShowPicker(false)}
          >
            ✕
          </button>
        </div>
      )}
    </div>
  );
}
