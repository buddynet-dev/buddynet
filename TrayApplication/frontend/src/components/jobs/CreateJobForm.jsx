// CSV file input + pipeline JSON textarea + submit.

import { useState } from "react";
import SectionCard from "../SectionCard.jsx";
import { createJob } from "../../api/jobsApi.js";

/**
 * @param {{ onJobCreated: (jobId: string) => void }} props
 */
export default function CreateJobForm({ onJobCreated }) {
  const [file, setFile] = useState(null);
  const [pipeline, setPipeline] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  const handleSubmit = async (e) => {
    e.preventDefault();

    if (!file) {
      setError("Please select a CSV file.");
      return;
    }

    if (!pipeline.trim()) {
      setError("Pipeline JSON is required.");
      return;
    }

    let parsed;
    try {
      parsed = JSON.parse(pipeline);
    } catch {
      setError("Pipeline must be valid JSON.");
      return;
    }

    if (!parsed || !Array.isArray(parsed.operations)) {
      setError("Pipeline must contain an operations array.");
      return;
    }

    setLoading(true);
    setError(null);

    try {
      const jobId = await createJob({ file, pipeline: parsed });
      onJobCreated(jobId);
    } catch (err) {
      if (err instanceof TypeError) {
        setError("Network error. Please check your connection.");
      } else {
        setError(err.message);
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <SectionCard title="Create Job">
      <form onSubmit={handleSubmit}>
        <label>
          CSV File
          <input
            type="file"
            accept=".csv"
            onChange={(e) => setFile(e.target.files[0] ?? null)}
          />
        </label>

        <label>
          Pipeline JSON
          <textarea
            rows={6}
            placeholder='{
  "operations": [
    { "type": "select", "columns": ["name", "age"] },
    { "type": "filter", "column": "age", "operator": ">", "value": 18 }
  ]
}'
            value={pipeline}
            onChange={(e) => setPipeline(e.target.value)}
          />
        </label>

        {error && <p className="error">{error}</p>}

        <button type="submit" disabled={loading}>
          {loading ? "Submitting…" : "Create Job"}
        </button>
      </form>
    </SectionCard>
  );
}
