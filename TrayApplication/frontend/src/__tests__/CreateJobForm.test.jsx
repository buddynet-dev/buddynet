import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import CreateJobForm from "../components/jobs/CreateJobForm.jsx";

vi.mock("../api/jobsApi");
import { createJob } from "../api/jobsApi";

/** A minimal valid CSV File object. */
function makeCsvFile(name = "data.csv") {
  return new File(["col1,col2\n1,2"], name, { type: "text/csv" });
}

/** A valid pipeline JSON string. */
const VALID_PIPELINE = JSON.stringify({ operations: [] });

test("file input only accepts .csv files", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  const input = screen.getByLabelText(/csv file/i);
  expect(input).toBeTruthy();
  expect(input.getAttribute("accept")).toBe(".csv");
});

test("pipeline textarea is rendered", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  const textarea = screen.getByRole("textbox");
  expect(textarea).toBeTruthy();
});

test("submit button is labelled Create Job", () => {
  render(<CreateJobForm onJobCreated={() => {}} />);
  expect(screen.getByRole("button", { name: /create job/i })).toBeTruthy();
});

test("submitting without a file shows a validation error and does not call the API", async () => {
  const user = userEvent.setup();
  render(<CreateJobForm onJobCreated={() => {}} />);

  await user.click(screen.getByRole("button", { name: /create job/i }));

  expect(screen.getByText("Please select a CSV file.")).toBeTruthy();
  expect(createJob).not.toHaveBeenCalled();
});

test("submitting with an empty pipeline shows a validation error and does not call the API", async () => {
  const user = userEvent.setup();
  render(<CreateJobForm onJobCreated={() => {}} />);

  const fileInput = screen.getByLabelText(/csv file/i);
  await user.upload(fileInput, makeCsvFile());

  await user.click(screen.getByRole("button", { name: /create job/i }));

  expect(screen.getByText("Pipeline JSON is required.")).toBeTruthy();
  expect(createJob).not.toHaveBeenCalled();
});

test("button is disabled and shows Submitting while the request is in flight", async () => {
  const user = userEvent.setup();

  // Promise that never resolves — keeps the request in-flight indefinitely
  let resolveRequest;
  const neverResolves = new Promise((resolve) => {
    resolveRequest = resolve;
  });
  createJob.mockReturnValue(neverResolves);

  render(<CreateJobForm onJobCreated={() => {}} />);

  const fileInput = screen.getByLabelText(/csv file/i);
  await user.upload(fileInput, makeCsvFile());

  const textarea = screen.getByRole("textbox");
  await user.clear(textarea);
  await user.type(textarea, VALID_PIPELINE);

  await user.click(screen.getByRole("button", { name: /create job/i }));

  const button = screen.getByRole("button", { name: /submitting/i });
  expect(button).toBeTruthy();
  expect(button.disabled).toBe(true);

  // Clean up — resolve the dangling promise so React doesn't warn
  resolveRequest("job-123");
});

test("button is re-enabled and shows Create Job after the request completes", async () => {
  const user = userEvent.setup();
  createJob.mockResolvedValue("job-abc");

  render(<CreateJobForm onJobCreated={() => {}} />);

  const fileInput = screen.getByLabelText(/csv file/i);
  await user.upload(fileInput, makeCsvFile());

  const textarea = screen.getByRole("textbox");
  await user.clear(textarea);
  await user.type(textarea, VALID_PIPELINE);

  await user.click(screen.getByRole("button", { name: /create job/i }));

  await waitFor(() => {
    expect(screen.getByRole("button", { name: /create job/i })).toBeTruthy();
  });

  const button = screen.getByRole("button", { name: /create job/i });
  expect(button.disabled).toBe(false);
});

test("a server error response shows a generic error message", async () => {
  const user = userEvent.setup();
  createJob.mockRejectedValue(new Error("Server error. Please try again."));

  render(<CreateJobForm onJobCreated={() => {}} />);

  const fileInput = screen.getByLabelText(/csv file/i);
  await user.upload(fileInput, makeCsvFile());

  const textarea = screen.getByRole("textbox");
  await user.clear(textarea);
  await user.type(textarea, VALID_PIPELINE);

  await user.click(screen.getByRole("button", { name: /create job/i }));

  await waitFor(() => {
    expect(screen.getByText("Server error. Please try again.")).toBeTruthy();
  });
});

test("a network failure shows a connection error message", async () => {
  const user = userEvent.setup();
  createJob.mockRejectedValue(new TypeError("Failed to fetch"));

  render(<CreateJobForm onJobCreated={() => {}} />);

  const fileInput = screen.getByLabelText(/csv file/i);
  await user.upload(fileInput, makeCsvFile());

  const textarea = screen.getByRole("textbox");
  await user.clear(textarea);
  await user.type(textarea, VALID_PIPELINE);

  await user.click(screen.getByRole("button", { name: /create job/i }));

  await waitFor(() => {
    expect(
      screen.getByText("Network error. Please check your connection.")
    ).toBeTruthy();
  });
});
