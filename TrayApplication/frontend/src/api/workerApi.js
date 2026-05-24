// Worker API — GET /worker/status, PUT /worker/status
// TODO: implement using apiClient

export async function getWorkerStatus() {
  // TODO: GET /worker/status
  console.log("getWorkerStatus");
  return {
    enabled: false,
    state: "IDLE",
    currentTaskId: null,
    currentSourceNode: null,
    lastCompletedTaskId: null,
    lastError: null,
  };
}

export async function setWorkerEnabled(enabled) {
  // TODO: PUT /worker/status with { enabled }
  console.log("setWorkerEnabled", enabled);
  return { enabled };
}
