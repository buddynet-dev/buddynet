// Jobs API — POST /jobs, GET /jobs/{id}
// TODO: implement using apiClient

export async function createJob({ file, pipeline }) {
  // TODO: send multipart/form-data with file and JSON.stringify(pipeline)
  console.log("createJob", { file, pipeline });
  return { jobId: "placeholder-job-id" };
}

export async function getJobProgress(jobId) {
  // TODO: GET /jobs/{jobId}
  console.log("getJobProgress", jobId);
  return {
    jobId,
    status: "PENDING",
    totalTasks: 0,
    pending: 0,
    assigned: 0,
    completed: 0,
    failed: 0,
  };
}

export function getJobResultUrl(jobId) {
  // TODO: return download URL for /jobs/{jobId}/result
  return `/jobs/${jobId}/result`;
}
