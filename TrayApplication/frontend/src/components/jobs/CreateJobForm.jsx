// Local CSV selection + visual pipeline builder + submit.

import { useState } from "react";
import SectionCard from "../SectionCard.jsx";
import LeftSidebar from "./pipeline/LeftSidebar.jsx";
import PipelineCanvas from "./pipeline/PipelineCanvas.jsx";
import { createJob } from "../../api/jobsApi.js";
import { useLocalFileSelection } from "../../hooks/useLocalFileSelection.js";
import { validatePipeline } from "../../utils/pipelineSerializer.js";
import { pipelineToSql } from "../../utils/pipelineToSql.js";
import "../../css/jobs/CreateJobForm.css";

/**
 * @param {{ onJobCreated: (jobId: string) => void }} props
 */
const CHUNK_SIZE_PRESETS = [
  { label: "32 MB", bytes: 32 * 1024 * 1024 },
  { label: "64 MB", bytes: 64 * 1024 * 1024 },
  { label: "128 MB", bytes: 128 * 1024 * 1024 },
  { label: "256 MB (default)", bytes: 256 * 1024 * 1024 }
];
const DEFAULT_CHUNK_SIZE_BYTES = 256 * 1024 * 1024;

export default function CreateJobForm({ onJobCreated }) {
  const [operations, setOperations] = useState([]);
  const [selectedOperationId, setSelectedOperationId] = useState(null);
  const [chunkSizeBytes, setChunkSizeBytes] = useState(DEFAULT_CHUNK_SIZE_BYTES);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [successMessage, setSuccessMessage] = useState(null);
  const {
    selectedLocalFile,
    selectingLocalFile,
    localFileError,
    columnOptions,
    selectFile,
    clearSelectedFile,
    clearLocalFileError
  } = useLocalFileSelection();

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

  const handleSelectLocalFile = async () => {
    setError(null);
    setSuccessMessage(null);
    await selectFile(chunkSizeBytes);
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    clearLocalFileError();

    // Validate pipeline using utility function
    const validation = validatePipeline(operations, selectedLocalFile);
    if (!validation.isValid) {
      setError(validation.error);
      setSuccessMessage(null);
      return;
    }

    setLoading(true);
    setError(null);
    setSuccessMessage(null);

    try {
      const pipeline = pipelineToSql(operations);
      const jobId = await createJob({
        fileId: selectedLocalFile.fileId,
        pipeline,
        chunkSizeBytes
      });
      
      // Display success message
      setSuccessMessage(`Job created successfully! Job ID: ${jobId}`);
      
      // Clear canvas on success
      setOperations([]);
      setSelectedOperationId(null);
      clearSelectedFile();
      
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

  return (
    <SectionCard title="Create Job">
      <form onSubmit={handleSubmit} className="create-job-form">
        <div className="chunk-size-panel">
          <label htmlFor="chunk-size-select" className="chunk-size-panel__label">
            Chunk size
          </label>
          <select
            id="chunk-size-select"
            className="chunk-size-panel__select"
            value={chunkSizeBytes}
            onChange={(event) => setChunkSizeBytes(Number(event.target.value))}
            disabled={selectingLocalFile || selectedLocalFile !== null}
          >
            {CHUNK_SIZE_PRESETS.map(({ label, bytes }) => (
              <option key={bytes} value={bytes}>{label}</option>
            ))}
          </select>
          <span className="chunk-size-panel__hint">
            Choose before selecting a CSV. The selected file is prepared using this chunk size.
          </span>
        </div>

        <div className="csv-source-panel">
          <label className="csv-source-label">CSV File</label>
          <div className="csv-file-control">
            <button
              type="button"
              className="csv-file-control__button"
              onClick={handleSelectLocalFile}
              disabled={selectingLocalFile}
            >
              {selectingLocalFile ? "Selecting..." : "Select CSV"}
            </button>
            <span className="csv-file-control__name">
              {selectedLocalFile
                ? `${selectedLocalFile.fileName} - ${formatBytes(selectedLocalFile.sizeBytes)}`
                : "No file selected"}
            </span>
          </div>

          {selectedLocalFile && (
            <div className="csv-source-panel__schema">
              {columnOptions.map(column => (
                <span key={column}>{column}</span>
              ))}
            </div>
          )}
        </div>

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
            columnOptions={columnOptions}
          />
        </div>

        {(error || localFileError) && <p className="error">{error || localFileError}</p>}
        {successMessage && <p className="success">{successMessage}</p>}

        <button type="submit" disabled={loading}>
          {loading ? "Submitting…" : "Create Job"}
        </button>
      </form>
    </SectionCard>
  );
}

function formatBytes(bytes) {
  if (typeof bytes !== 'number' || !Number.isFinite(bytes)) {
    return '';
  }

  if (bytes < 1024) {
    return `${bytes} B`;
  }

  const kilobytes = bytes / 1024;
  if (kilobytes < 1024) {
    return `${kilobytes.toFixed(1)} KB`;
  }

  return `${(kilobytes / 1024).toFixed(1)} MB`;
}
