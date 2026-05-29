// Nodes API — GET /nodes 

import { apiGet } from './apiClient.js';

export async function getActiveNodes() {
  return apiGet('/nodes');
}
