// CSV file input + pipeline JSON textarea + submit.
// TODO: implement form validation and jobsApi.createJob call

import { useState } from "react";
import SectionCard from "../SectionCard.jsx";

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
    // TODO: validate file selected
    // TODO: validate pipeline is valid JSON
    // TODO: call jobsApi.createJob({ file, pipeline: JSON.parse(pipeline) })
    // TODO: call onJobCreated(jobId) on success
    console.log("submit", { file, pipeline });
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
            placeholder='[{"op": "select", "columns": ["a", "b"]}]'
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
