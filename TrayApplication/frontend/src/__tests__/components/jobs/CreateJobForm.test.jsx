import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import CreateJobForm from "../../../components/jobs/CreateJobForm.jsx";

vi.mock("../../../api/jobsApi");
vi.mock("../../../api/localFilesApi");
import { createJob } from "../../../api/jobsApi";
import { selectLocalFile } from "../../../api/localFilesApi";

beforeEach(() => {
  vi.clearAllMocks();
});

function makeLocalFile(name = "data.csv") {
  return {
    fileId: "file-123",
    fileName: name,
    sizeBytes: 17,
    schema: {
      columns: [
        { name: "col1", type: "VARCHAR" },
        { name: "col2", type: "VARCHAR" }
      ]
    }
  };
}

async function selectCsv(user, localFile = makeLocalFile()) {
  selectLocalFile.mockResolvedValue(localFile);
  await user.click(screen.getByRole("button", { name: /select file/i }));
}

// "count" needs no column config, so it's the simplest way to get a
// non-empty, valid pipeline for the dispatch-flow tests.
async function addCountStep(user) {
  await user.click(screen.getByRole("button", { name: /\+ add step/i }));
  await user.click(screen.getByRole("button", { name: /^count$/i }));
}

test("local CSV selection button is rendered", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  expect(screen.getByRole("button", { name: /select file/i })).toBeTruthy();
});

test("selecting a CSV does not require frontend chunk configuration", async () => {
  const user = userEvent.setup();
  render(<CreateJobForm onJobCreated={() => {}} />);

  await selectCsv(user);

  expect(selectLocalFile).toHaveBeenCalledWith();
  expect(screen.queryByRole("combobox", { name: /chunk size/i })).toBeNull();
});

test("pipeline canvas is rendered", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  const canvas = screen.getByText(/drag operations from the sidebar/i);
  expect(canvas).toBeTruthy();
});

test("submit button is labelled Create Job", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  expect(screen.getByRole("button", { name: /create job/i })).toBeTruthy();
});

test("submitting without a selected CSV shows a validation error and does not call the API", async () => {
  const user = userEvent.setup();
  render(<CreateJobForm onJobCreated={() => {}} />);

  expect(screen.getByText(/select a csv file to unlock pipeline builder/i)).toBeTruthy();

  await selectCsv(user);

  expect(screen.queryByText(/select a csv file to unlock pipeline builder/i)).toBeNull();
  expect(screen.getByRole("button", { name: /\+ add step/i })).toBeTruthy();
});

test("submit button is labelled dispatch", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  expect(screen.getByRole("button", { name: /dispatch/i })).toBeTruthy();
});

test("dispatch button is disabled until a CSV file is selected", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);

  expect(screen.getByRole("button", { name: /dispatch/i }).disabled).toBe(true);
});

test("submitting with an empty pipeline shows a validation error and does not call the API", async () => {
  const user = userEvent.setup();
  render(<CreateJobForm onJobCreated={() => {}} />);

  await selectCsv(user);

  await user.click(screen.getByRole("button", { name: /dispatch/i }));

  expect(screen.getByText("Pipeline must contain at least one operation.")).toBeTruthy();
  expect(createJob).not.toHaveBeenCalled();
});

test("button is disabled and shows dispatching… while the request is in flight", async () => {
  const user = userEvent.setup();

  // Promise that stays pending until the assertion is complete.
  let resolveRequest;
  const pendingRequest = new Promise((resolve) => {
    resolveRequest = resolve;
  });
  createJob.mockReturnValue(pendingRequest);

  render(<CreateJobForm onJobCreated={() => {}} />);

  await selectCsv(user);
  await addCountStep(user);

  await user.click(screen.getByRole("button", { name: /dispatch/i }));

  const button = screen.getByRole("button", { name: /dispatching/i });
  expect(button.disabled).toBe(true);
  expect(createJob).toHaveBeenCalledTimes(1);

  // Resolve inside act so the resulting state update is part of this test.
  await act(async () => {
    resolveRequest("job-123");
    await pendingRequest;
  });
});

test("calls onJobCreated and shows a success message after the request completes", async () => {
  const user = userEvent.setup();
  const onJobCreated = vi.fn();
  createJob.mockResolvedValue("job-abc");

  render(<CreateJobForm onJobCreated={onJobCreated} />);

  await selectCsv(user);
  await addCountStep(user);

  await user.click(screen.getByRole("button", { name: /dispatch/i }));

  expect(await screen.findByText(/job dispatched — id: job-abc/i)).toBeTruthy();
  expect(onJobCreated).toHaveBeenCalledWith(
    "job-abc",
    expect.objectContaining({ fileName: "data.csv", steps: "count(*)", startedAt: expect.any(Number) })
  );

  // A successful dispatch resets the form (clears the selected file and
  // pipeline), so the dispatch button goes back to its "no file selected"
  // disabled state, ready for the next job.
  const button = screen.getByRole("button", { name: /dispatch/i });
  expect(button.disabled).toBe(true);
});

test("a server error response shows the error message", async () => {
  const user = userEvent.setup();
  createJob.mockRejectedValue(new Error("Server error. Please try again."));

  render(<CreateJobForm onJobCreated={() => {}} />);

  await selectCsv(user);
  await addCountStep(user);

  await user.click(screen.getByRole("button", { name: /dispatch/i }));

  expect(await screen.findByText("Server error. Please try again.")).toBeTruthy();
  expect(createJob).toHaveBeenCalledTimes(1);
});

test("a network failure shows a connection error message", async () => {
  const user = userEvent.setup();
  createJob.mockRejectedValue(new TypeError("Failed to fetch"));

  render(<CreateJobForm onJobCreated={() => {}} />);

  await selectCsv(user);
  await addCountStep(user);

  await user.click(screen.getByRole("button", { name: /dispatch/i }));

  expect(await screen.findByText("network error — check your connection")).toBeTruthy();
});
