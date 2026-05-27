// Status API — GET /node/status, GET /registry/status

import { apiGet } from "./apiClient.js";

export function getNodeStatus() {
  return apiGet("/node/status");
}

export function getRegistryStatus() {
  return apiGet("/registry/status");
}