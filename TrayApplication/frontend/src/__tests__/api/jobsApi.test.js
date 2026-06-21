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

  test("posts the file and pipeline", async () => {
    await createJob({ fileId: "file-123", pipeline: "SELECT * FROM data" });

    const formData = apiPost.mock.calls[0][1];
    expect(formData.get("fileId")).toBe("file-123");
    expect(formData.get("pipeline")).toBe("SELECT * FROM data");
  });

  test("cancelJob posts to the job cancel endpoint", async () => {
    await cancelJob("job-123");

    expect(apiPost).toHaveBeenCalledWith("/jobs/job-123/cancel", {});
  });
});
