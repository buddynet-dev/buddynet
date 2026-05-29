import SelectConfig from './config/SelectConfig.jsx';
import FilterConfig from './config/FilterConfig.jsx';
import CountConfig from './config/CountConfig.jsx';
import MinConfig from './config/MinConfig.jsx';
import MaxConfig from './config/MaxConfig.jsx';
import AverageConfig from './config/AverageConfig.jsx';
import OrderByConfig from './config/OrderByConfig.jsx';
import '../../../css/jobs/pipeline/ConfigurationPanel.css';

/**
 * ConfigurationPanel - Container that renders the appropriate configuration component
 * based on the selected operation type.
 * 
 * @param {{
 *   operation: { id: string, type: string, config: object },
 *   onUpdateConfig: (config: object) => void,
 *   columnOptions?: string[]
 * }} props
 */
export default function ConfigurationPanel({ operation, onUpdateConfig, columnOptions = [] }) {
  if (!operation) {
    return null;
  }

  const renderConfigComponent = () => {
    switch (operation.type) {
      case 'select':
        return (
          <SelectConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      case 'filter':
        return (
          <FilterConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      case 'count':
        return (
          <CountConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      case 'min':
        return (
          <MinConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      case 'max':
        return (
          <MaxConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      case 'average':
        return (
          <AverageConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      case 'orderBy':
        return (
          <OrderByConfig
            config={operation.config}
            onChange={onUpdateConfig}
            columnOptions={columnOptions}
          />
        );
      
      default:
        return (
          <div className="config-error">
            Unknown operation type: {operation.type}
          </div>
        );
    }
  };

  return (
    <div className="configuration-panel">
      <h3 className="configuration-panel__title">
        Configure Operation
      </h3>
      {renderConfigComponent()}
    </div>
  );
}
