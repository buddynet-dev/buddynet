// Jobs API — POST /jobs, GET /jobs/{id}
import { apiGet, apiPost } from "./apiClient";

export async function createJob({ fileId, pipeline, chunkSizeBytes = 1048576 }) {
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
  // TODO: return download URL for /jobs/{jobId}/result
  return `/jobs/${jobId}/result`;
}
