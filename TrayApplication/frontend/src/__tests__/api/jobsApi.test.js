import { beforeEach, describe, expect, test, vi } from "vitest";

vi.mock("../../../src/api/apiClient", () => ({
  apiGet: vi.fn(),
  apiPost: vi.fn(),
  BASE_URL: "",
}));

import { apiPost } from "../../../src/api/apiClient";
import { cancelJob, createJob } from "../../../src/api/jobsApi";

describe("jobsApi", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    apiPost.mockResolvedValue({ jobId: "job-123" });
  });

  test("lets the server choose the chunk size by default", async () => {
    await createJob({ fileId: "file-123", pipeline: "SELECT * FROM data" });

    const formData = apiPost.mock.calls[0][1];
    expect(formData.has("chunkSizeBytes")).toBe(false);
  });

  test("sends an explicit chunk size override", async () => {
    await createJob({
      fileId: "file-123",
      pipeline: "SELECT * FROM data",
      chunkSizeBytes: 32 * 1024 * 1024,
    });

    const formData = apiPost.mock.calls[0][1];
    expect(formData.get("chunkSizeBytes")).toBe(String(32 * 1024 * 1024));
  });

  test("cancelJob posts to the job cancel endpoint", async () => {
    await cancelJob("job-123");

    expect(apiPost).toHaveBeenCalledWith("/jobs/job-123/cancel", {});
  });
});
