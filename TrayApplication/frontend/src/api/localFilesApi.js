import { apiPost } from "./apiClient";

export async function selectLocalFile(chunkSizeBytes) {
  return apiPost("/local-files/select", { chunkSizeBytes });
}
