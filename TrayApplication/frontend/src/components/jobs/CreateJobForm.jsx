// CSV file input + visual pipeline builder + submit.

import { useState } from "react";
import SectionCard from "../SectionCard.jsx";
import LeftSidebar from "../pipeline/LeftSidebar.jsx";
import PipelineCanvas from "../pipeline/PipelineCanvas.jsx";
import RightSidebar from "../pipeline/RightSidebar.jsx";
import { createJob } from "../../api/jobsApi.js";
import { serializePipeline, validatePipeline } from "../../utils/pipelineSerializer.js";
import "./CreateJobForm.css";

/**
 * @param {{ onJobCreated: (jobId: string) => void }} props
 */
export default function CreateJobForm({ onJobCreated }) {
  const [file, setFile] = useState(null);
  const [operations, setOperations] = useState([]);
  const [selectedOperationId, setSelectedOperationId] = useState(null);
  const [isRightSidebarOpen, setIsRightSidebarOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [successMessage, setSuccessMessage] = useState(null);

  // Pipeline state management methods
  const addOperation = (type) => {
    const newOperation = {
      id: `op-${Date.now()}-${Math.random().toString(36).substr(2, 9)}`,
      type,
      config: {}
    };
    setOperations([...operations, newOperation]);
    // Auto-select the newly added operation to show config
    setSelectedOperationId(newOperation.id);
  };

  const removeOperation = (id) => {
    setOperations(operations.filter(op => op.id !== id));
    if (selectedOperationId === id) {
      setSelectedOperationId(null);
    }
  };

  const updateOperationConfig = (id, config) => {
    setOperations(operations.map(op => 
      op.id === id ? { ...op, config } : op
    ));
  };

  const selectOperation = (id) => {
    // Toggle selection: deselect if already selected
    setSelectedOperationId(selectedOperationId === id ? null : id);
  };

  const reorderOperation = (fromIndex, toIndex) => {
    const newOperations = [...operations];
    const [movedOp] = newOperations.splice(fromIndex, 1);
    newOperations.splice(toIndex, 0, movedOp);
    setOperations(newOperations);
  };

  const toggleRightSidebar = () => {
    setIsRightSidebarOpen(!isRightSidebarOpen);
  };

  // Serialize visual pipeline to backend format
  // Note: This is now handled by the utility function
  // Kept here for backwards compatibility if needed
  const serializePipelineLocal = () => {
    return serializePipeline(operations);
  };

  const handleSubmit = async (e) => {
    e.preventDefault();

    // Validate pipeline using utility function
    const validation = validatePipeline(operations, file);
    if (!validation.isValid) {
      setError(validation.error);
      setSuccessMessage(null);
      return;
    }

    setLoading(true);
    setError(null);
    setSuccessMessage(null);

    try {
      const pipeline = serializePipeline(operations);
      const jobId = await createJob({ file, pipeline });
      
      // Display success message
      setSuccessMessage(`Job created successfully! Job ID: ${jobId}`);
      
      // Clear canvas on success
      setOperations([]);
      setSelectedOperationId(null);
      setFile(null);
      
      // Notify parent component
      onJobCreated(jobId);
    } catch (err) {
      if (err instanceof TypeError) {
        setError("Network error. Please check your connection.");
      } else {
        setError(err.message);
      }
      setSuccessMessage(null);
    } finally {
      setLoading(false);
    }
  };

  // Check if an operation has complete configuration
  // Note: This is now handled by the utility function
  // Kept here for backwards compatibility if needed
  function isOperationConfigured(operation) {
    const { type, config } = operation;
    
    if (!config) return false;

    switch (type) {
      case 'select':
        return config.columns && config.columns.length > 0;
      
      case 'filter':
        return config.column && config.operator && config.value !== undefined && config.value !== '';
      
      case 'count':
        return true; // Count is always valid (column is optional)
      
      case 'min':
      case 'max':
      case 'average':
        return config.column && config.column.trim() !== '';
      
      case 'orderBy':
        return config.column && config.column.trim() !== '' && config.direction;
      
      default:
        return false;
    }
  }

  return (
    <SectionCard title="Create Job">
      <form onSubmit={handleSubmit} className="create-job-form">
        <label>
          CSV File
          <input
            type="file"
            accept=".csv"
            onChange={(e) => setFile(e.target.files[0] ?? null)}
          />
        </label>

        <div className="pipeline-builder-layout">
          <LeftSidebar />
          
          <PipelineCanvas
            operations={operations}
            selectedOperationId={selectedOperationId}
            onAddOperation={addOperation}
            onRemoveOperation={removeOperation}
            onSelectOperation={selectOperation}
            onUpdateOperationConfig={updateOperationConfig}
            onReorderOperation={reorderOperation}
          />

          <RightSidebar 
            isOpen={isRightSidebarOpen}
            onToggle={toggleRightSidebar}
          />
        </div>

        {error && <p className="error">{error}</p>}
        {successMessage && <p className="success">{successMessage}</p>}

        <button type="submit" disabled={loading}>
          {loading ? "Submitting…" : "Create Job"}
        </button>
      </form>
    </SectionCard>
  );
}
