import { apiPost } from "./apiClient";

export async function selectLocalFile() {
  return apiPost("/local-files/select", {});
}
