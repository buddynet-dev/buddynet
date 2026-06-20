import { useState } from "react";
import StepBuilder from "./pipeline/StepBuilder.jsx";
import { createJob } from "../../api/jobsApi.js";
import { useLocalFileSelection } from "../../hooks/useLocalFileSelection.js";
import { validatePipeline } from "../../utils/pipelineSerializer.js";
import { pipelineToSql } from "../../utils/pipelineToSql.js";
import { describePipeline, isConfigured } from "../../utils/pipelineDescription.js";
import "../../css/jobs/CreateJobForm.css";

export default function CreateJobForm({ onJobCreated }) {
  const [operations, setOperations] = useState([]);
  const [selectedOperationId, setSelectedOperationId] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [successMessage, setSuccessMessage] = useState(null);
  const {
    selectedLocalFile,
    selectingLocalFile,
    localFileError,
    columnOptions,
    numericColumnOptions,
    stringColumnOptions,
    selectFile,
    clearSelectedFile,
    clearLocalFileError,
  } = useLocalFileSelection();

  const addOperation = (type) => {
    const newOperation = {
      id: `op-${Date.now()}-${Math.random().toString(36).substr(2, 9)}`,
      type,
      config: {},
    };
    setOperations((prev) => [...prev, newOperation]);
    setSelectedOperationId(newOperation.id);
  };

  const removeOperation = (id) => {
    setOperations((prev) => prev.filter((op) => op.id !== id));
    if (selectedOperationId === id) setSelectedOperationId(null);
  };

  const updateOperationConfig = (id, config) => {
    setOperations((prev) => prev.map((op) => (op.id === id ? { ...op, config } : op)));
  };

  const selectOperation = (id) => {
    setSelectedOperationId((prev) => (prev === id ? null : id));
  };

  const reorderOperation = (fromIndex, toIndex) => {
    setOperations((prev) => {
      const next = [...prev];
      const [moved] = next.splice(fromIndex, 1);
      next.splice(toIndex, 0, moved);
      return next;
    });
  };

  const handleSelectLocalFile = async () => {
    setError(null);
    setSuccessMessage(null);
    setOperations([]);
    setSelectedOperationId(null);
    await selectFile();
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    clearLocalFileError();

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
        pipeline
      });

      const summary = {
        fileName: selectedLocalFile.fileName,
        steps: describePipeline(operations),
        startedAt: Date.now()
      };
      setSuccessMessage(`job dispatched \u2014 id: ${jobId}`);

      setOperations([]);
      setSelectedOperationId(null);
      clearSelectedFile();
      onJobCreated(jobId, summary);
    } catch (err) {
      setError(err instanceof TypeError ? "network error — check your connection" : err.message);
      setSuccessMessage(null);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="create-job-panel">
      <h2 className="section-card__title create-job-panel__title">Create Job</h2>
      <form onSubmit={handleSubmit} className="create-job-form">

        {/* ── Step 1: CSV file ── */}
        <div className="csv-source-panel">
          <div className="workflow-step">
            <span className="workflow-step__label">CSV File</span>
          </div>
          <div className="csv-file-control">
            <button
              type="button"
              className="csv-file-control__button"
              onClick={handleSelectLocalFile}
              disabled={selectingLocalFile}
            >
              {selectingLocalFile ? "selecting…" : "select file"}
            </button>
            <span className="csv-file-control__name">
              {selectedLocalFile
                ? `${selectedLocalFile.fileName} — ${formatBytes(selectedLocalFile.sizeBytes)}`
                : "no file selected"}
            </span>
          </div>

          {selectedLocalFile && columnOptions.length > 0 && (
            <div className="csv-source-panel__schema">
              {columnOptions.map((col) => (
                <span key={col}>{col}</span>
              ))}
            </div>
          )}
        </div>

        {/* ── Step 2: Pipeline ── */}
        <div className={`pipeline-section${!selectedLocalFile ? ' pipeline-section--locked' : ''}`}>
          <div className="workflow-step">
            <span className="workflow-step__label">Pipeline Steps</span>
          </div>

          {!selectedLocalFile ? (
            <div className="pipeline-locked-hint">
              select a csv file to unlock pipeline builder
            </div>
          ) : (
            <StepBuilder
              operations={operations}
              selectedOperationId={selectedOperationId}
              onAddOperation={addOperation}
              onRemoveOperation={removeOperation}
              onSelectOperation={selectOperation}
              onUpdateOperationConfig={updateOperationConfig}
              onReorderOperation={reorderOperation}
              columnOptions={columnOptions}
              numericColumnOptions={numericColumnOptions}
              stringColumnOptions={stringColumnOptions}
            />
          )}
        </div>

        {/* ── Step 3: Submit ── */}
        <div className="submit-section">
          <div className="workflow-step">
            <span className="workflow-step__label">Dispatch</span>
          </div>

          {(error || localFileError) && (
            <p className="error">{error || localFileError}</p>
          )}
          {successMessage && <p className="success">{successMessage}</p>}

          <button type="submit" disabled={loading || !selectedLocalFile || operations.length === 0 || !operations.every(isConfigured)}>
            {loading ? "dispatching…" : "› dispatch"}
          </button>
        </div>

      </form>
    </div>
  );
}

function formatBytes(bytes) {
  if (typeof bytes !== "number" || !Number.isFinite(bytes)) return "";
  if (bytes < 1024) return `${bytes} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb.toFixed(1)} KB`;
  return `${(kb / 1024).toFixed(1)} MB`;
}
