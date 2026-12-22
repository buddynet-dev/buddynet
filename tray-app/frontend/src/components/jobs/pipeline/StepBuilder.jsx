import { useState } from 'react';
import SelectConfig from './config/SelectConfig.jsx';
import FilterConfig from './config/FilterConfig.jsx';
import CountConfig from './config/CountConfig.jsx';
import MinConfig from './config/MinConfig.jsx';
import MaxConfig from './config/MaxConfig.jsx';
import SumConfig from './config/SumConfig.jsx';
import AverageConfig from './config/AverageConfig.jsx';
import OrderByConfig from './config/OrderByConfig.jsx';
import ComputedColumnConfig from './config/ComputedColumnConfig.jsx';
import ConcatColumnConfig from './config/ConcatColumnConfig.jsx';
import { OPERATION_TYPES, configSummary, isConfigured } from '../../../utils/pipelineDescription.js';
import '../../../css/jobs/pipeline/StepBuilder.css';

/**
 * Computes the effective column options for a given step index,
 * including outputColumns from preceding computedColumn and concatColumn steps.
 */
export function getEffectiveColumnOptions(baseColumns, operations, stepIndex) {
  const effective = [...baseColumns];
  for (let i = 0; i < stepIndex; i++) {
    const op = operations[i];
    if ((op.type === 'computedColumn' || op.type === 'concatColumn') && op.config?.outputColumn?.trim()) {
      effective.push(op.config.outputColumn);
    }
  }
  return effective;
}

/**
 * Computes the effective numeric column options for a given step index,
 * including outputColumns from preceding computedColumn steps (which are always numeric).
 */
export function getEffectiveNumericColumnOptions(baseNumericColumns, operations, stepIndex) {
  const effective = [...baseNumericColumns];
  for (let i = 0; i < stepIndex; i++) {
    const op = operations[i];
    if (op.type === 'computedColumn' && op.config?.outputColumn?.trim()) {
      effective.push(op.config.outputColumn);
    }
  }
  return effective;
}

/**
 * Computes the effective string column options for a given step index,
 * including outputColumns from preceding concatColumn steps (which are always VARCHAR).
 */
export function getEffectiveStringColumnOptions(baseStringColumns, operations, stepIndex) {
  const effective = [...baseStringColumns];
  for (let i = 0; i < stepIndex; i++) {
    const op = operations[i];
    if (op.type === 'concatColumn' && op.config?.outputColumn?.trim()) {
      effective.push(op.config.outputColumn);
    }
  }
  return effective;
}

function ConfigPanel({ operation, onUpdateConfig, columnOptions, numericColumnOptions, stringColumnOptions }) {
  const props = { config: operation.config, onChange: onUpdateConfig, columnOptions };
  switch (operation.type) {
    case 'select':         return <SelectConfig {...props} />;
    case 'filter':         return <FilterConfig {...props} />;
    case 'count':          return <CountConfig {...props} />;
    case 'min':            return <MinConfig {...props} />;
    case 'max':            return <MaxConfig {...props} />;
    case 'sum':            return <SumConfig {...props} columnOptions={numericColumnOptions} />;
    case 'average':        return <AverageConfig {...props} columnOptions={numericColumnOptions} />;
    case 'orderBy':        return <OrderByConfig {...props} />;
    case 'computedColumn': return <ComputedColumnConfig {...props} columnOptions={numericColumnOptions} />;
    case 'concatColumn':   return <ConcatColumnConfig {...props} columnOptions={stringColumnOptions} />;
    default:               return null;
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
  numericColumnOptions = [],
  stringColumnOptions = [],
}) {
  const [showPicker, setShowPicker] = useState(operations.length === 0);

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
                  <div className="step-row__actions" onClick={(e) => e.stopPropagation()}>
                    <button
                      type="button"
                      className="step-row__btn"
                      disabled={index === 0}
                      onClick={() => onReorderOperation(index, index - 1)}
                      aria-label="Move up"
                    >↑</button>
                    <button
                      type="button"
                      className="step-row__btn"
                      disabled={index === operations.length - 1}
                      onClick={() => onReorderOperation(index, index + 1)}
                      aria-label="Move down"
                    >↓</button>
                    <button
                      type="button"
                      className="step-row__btn step-row__btn--remove"
                      onClick={() => onRemoveOperation(op.id)}
                      aria-label="Remove step"
                    >×</button>
                  </div>
                </div>

                {isSelected && (
                  <div className="step-row__config" onClick={(e) => e.stopPropagation()}>
                    <ConfigPanel
                      operation={op}
                      onUpdateConfig={(cfg) => onUpdateOperationConfig(op.id, cfg)}
                      columnOptions={getEffectiveColumnOptions(columnOptions, operations, index)}
                      numericColumnOptions={getEffectiveNumericColumnOptions(numericColumnOptions, operations, index)}
                      stringColumnOptions={getEffectiveStringColumnOptions(stringColumnOptions, operations, index)}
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
