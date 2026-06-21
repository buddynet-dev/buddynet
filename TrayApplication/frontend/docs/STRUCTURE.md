# Frontend Structure

Verified against the current documentation branch on 2026-06-21.

The frontend is a Vite/React single-page dashboard for the local
TrayApplication node. It lets a user select a local CSV, compose a pipeline
with step controls, dispatch a distributed job, watch mesh/progress state, and
download the final CSV result.

The frontend talks only to the local TrayApplication backend. Registry and
worker-to-source communication stays behind backend APIs.

## Current Application Flow

```mermaid
flowchart TD
    A["App.jsx"] --> B["CreateJobForm"]
    A --> C["MeshPanel"]
    A --> D["SettingsGear"]
    D --> E["SettingsPanel"]

    B --> F["useLocalFileSelection"]
    F --> G["localFilesApi.selectLocalFile"]
    G --> H["POST /local-files/select"]
    H --> I["fileId + schema"]

    I --> J["column options"]
    B --> K["StepBuilder"]
    K --> L["config components"]
    L --> M["operations state"]
    M --> N["validatePipeline"]
    M --> O["pipelineToSql"]
    O --> P["jobsApi.createJob"]
    P --> Q["POST /jobs"]
    Q --> R["jobId"]

    R --> C
    C --> S["useJobProgress"]
    C --> T["useActiveNodes"]
    C --> U["useNodeStatus"]
    C --> V["useWorkerStatus"]
    S --> W["GET /jobs/{jobId}"]
    T --> X["GET /nodes"]
    U --> Y["GET /node/status"]
    V --> Z["GET /worker/status"]

    E --> AA["GET /settings"]
    E --> AB["GET /settings/interfaces"]
    E --> AC["PUT /settings"]
```

## Design Decisions

| Decision | Current shape |
|---|---|
| Single-page dashboard | `App.jsx` owns `jobId`, the app phase, job summary, progress percentage, and settings drawer state. |
| Local file selection | The UI calls `/local-files/select`; the backend opens the native picker and returns a registered `fileId`. |
| Step-based pipeline builder | `StepBuilder` lets the user add, configure, remove, and reorder pipeline operations. |
| Schema-aware controls | Column dropdowns come from the selected file schema. Numeric and string operations receive filtered column lists. |
| SQL submitted to backend | The UI converts operations with `pipelineToSql()` and submits the SQL string as `pipeline`. |
| Mesh-first monitoring | `MeshPanel` shows nodes, source/worker roles, progress, cancellation, and result download. |
| Local settings drawer | `SettingsPanel` reads/writes registry URL, advertised interface, and server port. |
| Persistent active job | `App.jsx` stores the active job id and phase in `localStorage` so reloads can restore the run view. |

## File Tree

```text
TrayApplication/frontend/src/
|-- main.jsx
|-- App.jsx
|-- api/
|   |-- apiClient.js
|   |-- jobsApi.js
|   |-- localFilesApi.js
|   |-- nodesApi.js
|   |-- statusApi.js
|   `-- workerApi.js
|-- hooks/
|   |-- useActiveNodes.js
|   |-- useJobProgress.js
|   |-- useLocalFileSelection.js
|   |-- useNodeStatus.js
|   |-- usePolling.js
|   |-- useRegistryStatus.js
|   `-- useWorkerStatus.js
|-- utils/
|   |-- formatDate.js
|   |-- formatError.js
|   |-- pipelineDescription.js
|   |-- pipelineSerializer.js
|   |-- pipelineToSql.js
|   `-- tabStatus.js
|-- components/
|   |-- jobs/
|   |   |-- CreateJobForm.jsx
|   |   `-- pipeline/
|   |       |-- StepBuilder.jsx
|   |       `-- config/
|   |           |-- AverageConfig.jsx
|   |           |-- ColumnSelect.jsx
|   |           |-- ComputedColumnConfig.jsx
|   |           |-- ConcatColumnConfig.jsx
|   |           |-- CountConfig.jsx
|   |           |-- FilterConfig.jsx
|   |           |-- MaxConfig.jsx
|   |           |-- MinConfig.jsx
|   |           |-- OrderByConfig.jsx
|   |           `-- SelectConfig.jsx
|   |-- mesh/
|   |   `-- MeshPanel.jsx
|   |-- settings/
|   |   |-- SettingsGear.jsx
|   |   `-- SettingsPanel.jsx
|   `-- sidebar/
|       |-- nodes/
|       |   `-- ActiveNodesTable.jsx
|       |-- status/
|       |   |-- LocalNodeStatus.jsx
|       |   `-- RegistryStatus.jsx
|       `-- worker/
|           `-- WorkerActivityPanel.jsx
`-- css/
    |-- App.css
    |-- index.css
    |-- jobs/
    |   |-- CreateJobForm.css
    |   `-- pipeline/
    |       |-- ConfigStyles.css
    |       `-- StepBuilder.css
    |-- mesh/
    |   `-- MeshPanel.css
    |-- settings/
    |   `-- SettingsPanel.css
    `-- sidebar/
        `-- nodes/
            `-- ActiveNodesTable.css
```

The `components/sidebar` panels still exist and have tests, but the current
top-level dashboard renders `MeshPanel` rather than a collapsible right sidebar.

## Component Responsibilities

### `App.jsx`

- Owns the current `jobId`.
- Tracks app phase: `idle`, `running`, or `done`.
- Persists active job state in `localStorage`.
- Updates the browser title and favicon through `tabStatus`.
- Renders the header, settings drawer, job builder, and mesh panel.
- Resets the form after a completed or canceled job.

### `CreateJobForm.jsx`

- Owns pipeline step state:
  - `operations`;
  - `selectedOperationId`;
  - loading/error/success state.
- Uses `useLocalFileSelection()` to pick and clear a local CSV.
- Derives all, numeric, and string column options from the selected schema.
- Renders the locked/unlocked CSV and pipeline sections.
- Validates operations with `validatePipeline()`.
- Converts operations to SQL with `pipelineToSql()`.
- Calls `jobsApi.createJob({ fileId, pipeline })`.
- Passes a job summary back to `App.jsx` after dispatch.

### `StepBuilder.jsx`

- Renders the ordered list of pipeline steps.
- Opens inline config controls for the selected step.
- Adds new operation types from `OPERATION_TYPES`.
- Supports moving steps up/down and removing steps.
- Computes effective column lists so derived columns from earlier steps are
  available to later steps.

### Config Components

| Component | Purpose |
|---|---|
| `SelectConfig` | Select one or more schema columns. |
| `FilterConfig` | Select column, operator, and comparison value. |
| `CountConfig` | Configure `COUNT(*)` or `COUNT(column)`. |
| `MinConfig` | Configure `MIN(column)`. |
| `MaxConfig` | Configure `MAX(column)`. |
| `AverageConfig` | Configure `AVG(column)` using numeric columns. |
| `OrderByConfig` | Configure sort column and direction. |
| `ComputedColumnConfig` | Create a numeric derived column from two numeric columns. |
| `ConcatColumnConfig` | Create a string derived column from two or more string columns. |
| `ColumnSelect` | Shared single/multi column selector. |

### `MeshPanel.jsx`

- Polls active nodes, local node status, worker status, and job progress.
- Visualizes source and worker roles.
- Shows a job summary while a job is running or done.
- Computes overall progress from `completed / totalTasks`.
- Calls `jobsApi.cancelJob(jobId)` when the user cancels.
- Shows the result download link after completion.
- Uses worker status to show when the local node is executing work for another
  source.

### Settings Components

`SettingsGear` toggles the settings drawer and restores focus when it closes.

`SettingsPanel`:

- reads current settings from `GET /settings`;
- reads interface options from `GET /settings/interfaces`;
- writes registry URL, advertised network interface, and backend port settings
  with `PUT /settings`;
- reminds the user that restart is needed for changes to apply.

## API Layer Responsibilities

### `apiClient.js`

- Defines `BASE_URL` from `import.meta.env.VITE_API_BASE_URL ?? ""`.
- Provides `apiGet`, `apiPost`, and `apiPut`.
- Sends JSON for plain objects and leaves `FormData` untouched.
- Parses JSON only when the response content type is JSON.
- Returns text for successful text responses.
- Returns `null` for `204 No Content` or empty bodies.
- Throws readable errors for `4xx` and generic server errors for `5xx`.

### Feature API Modules

| Module | Responsibility |
|---|---|
| `localFilesApi.js` | Calls `POST /local-files/select`. |
| `jobsApi.js` | Creates jobs, polls progress, cancels jobs, and builds result URLs. |
| `nodesApi.js` | Calls TrayApplication `GET /nodes`. |
| `statusApi.js` | Calls `GET /node/status` and `GET /registry/status`. |
| `workerApi.js` | Calls `GET /worker/status` and `PUT /worker/status`. |

`SettingsPanel` currently uses direct `fetch` calls instead of an API module.

## Hooks

| Hook | Responsibility |
|---|---|
| `usePolling` | Shared interval primitive. Calls immediately, then repeatedly while enabled. |
| `useLocalFileSelection` | Selects a CSV, stores file metadata, and derives column option lists. |
| `useJobProgress` | Polls progress every second and stops on terminal job states. |
| `useActiveNodes` | Polls active nodes every two seconds and preserves stale data on transient failures. |
| `useNodeStatus` | Fetches local node status once on mount. |
| `useRegistryStatus` | Fetches registry reachability once on mount. |
| `useWorkerStatus` | Polls worker status every two seconds. |

## Pipeline State Model

Internal operation state includes frontend-only ids:

```js
{
  id: "op-1717070000000-abcd",
  type: "computedColumn",
  config: {
    leftColumn: "price",
    operator: "*",
    rightColumn: "quantity",
    outputColumn: "total"
  }
}
```

The submit path does not send this object directly:

```mermaid
flowchart LR
    A["operations[]"] --> B["validatePipeline"]
    B --> C["pipelineToSql"]
    C --> D["SQL string"]
    D --> E["FormData pipeline field"]
```

`pipelineSerializer.js` still exposes object serialization helpers for tests
or future structured pipeline submission, but current job creation sends SQL.

## Current User Journey

```text
Header
  App name
  Settings gear/drawer
Dashboard
  Create Job
    CSV selection
    Pipeline steps
    Dispatch
  Mesh Panel
    Node visualization
    Running progress and cancel action
    Result download after completion
```

## What Changed From The Older Notes

| Older notes said | Current branch does |
|---|---|
| `POST /jobs` includes `chunkSizeBytes`. | `POST /jobs` sends only `fileId` and `pipeline`. |
| Job progress/result/worker endpoints were planned. | They are implemented and used by the UI. |
| The pipeline UI used `LeftSidebar`, `PipelineCanvas`, and `OperationBlock`. | The app renders `StepBuilder` with inline config panels. |
| The main status UI was a collapsible right sidebar. | The app renders `MeshPanel` as the primary monitoring surface. |
| Pipeline operations were limited to select/filter/aggregate/sort. | Computed numeric columns and concat string columns are supported. |
| `/registry/status` used `lastChecked`. | Backend returns `lastSuccessfulHeartbeatAt` and `lastFailedCheckAt`. |
