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
 * Validates: Requirement 3.1
 * 
 * @param {{
 *   operation: { id: string, type: string, config: object },
 *   onUpdateConfig: (config: object) => void
 * }} props
 */
export default function ConfigurationPanel({ operation, onUpdateConfig }) {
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
          />
        );
      
      case 'filter':
        return (
          <FilterConfig
            config={operation.config}
            onChange={onUpdateConfig}
          />
        );
      
      case 'count':
        return (
          <CountConfig
            config={operation.config}
            onChange={onUpdateConfig}
          />
        );
      
      case 'min':
        return (
          <MinConfig
            config={operation.config}
            onChange={onUpdateConfig}
          />
        );
      
      case 'max':
        return (
          <MaxConfig
            config={operation.config}
            onChange={onUpdateConfig}
          />
        );
      
      case 'average':
        return (
          <AverageConfig
            config={operation.config}
            onChange={onUpdateConfig}
          />
        );
      
      case 'orderBy':
        return (
          <OrderByConfig
            config={operation.config}
            onChange={onUpdateConfig}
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
