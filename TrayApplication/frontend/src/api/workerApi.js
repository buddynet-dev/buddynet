// Worker API — GET /worker/status, PUT /worker/status
import { apiGet, apiPut } from './apiClient.js';

export async function getWorkerStatus() {
  return apiGet('/worker/status');
}

export async function setWorkerEnabled(enabled) {
  return apiPut('/worker/status', { enabled });
}
