// Jobs API — POST /jobs, GET /jobs/{id}
import { apiGet, apiPost, BASE_URL } from "./apiClient";

const DEFAULT_CHUNK_SIZE_BYTES = 256 * 1024 * 1024;

export async function createJob({ fileId, pipeline, chunkSizeBytes = DEFAULT_CHUNK_SIZE_BYTES }) {
  const formData = new FormData();
  formData.append("fileId", fileId);
  formData.append("pipeline", typeof pipeline === "string" ? pipeline : JSON.stringify(pipeline));
  formData.append("chunkSizeBytes", String(chunkSizeBytes));
  const response = await apiPost("/jobs", formData);
  return response.jobId;
}

export async function getJobProgress(jobId) {
  return apiGet("/jobs/" + jobId);
}

export function getJobResultUrl(jobId) {
  return `${BASE_URL}/jobs/${jobId}/result`;
}
