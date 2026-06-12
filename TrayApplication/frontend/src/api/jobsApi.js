// Jobs API — POST /jobs, GET /jobs/{id}
import { apiGet, apiPost, BASE_URL } from "./apiClient";

export async function createJob({ fileId, pipeline, chunkSizeBytes }) {
  const formData = new FormData();
  formData.append("fileId", fileId);
  formData.append("pipeline", typeof pipeline === "string" ? pipeline : JSON.stringify(pipeline));
  if (chunkSizeBytes != null) {
    formData.append("chunkSizeBytes", String(chunkSizeBytes));
  }
  const response = await apiPost("/jobs", formData);
  return response.jobId;
}

export async function getJobProgress(jobId) {
  return apiGet("/jobs/" + jobId);
}

export async function cancelJob(jobId) {
  return apiPost(`/jobs/${jobId}/cancel`, {});
}

export function getJobResultUrl(jobId) {
  return `${BASE_URL}/jobs/${jobId}/result`;
}
