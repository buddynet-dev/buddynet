import { useState } from "react";
import "./App.css";

import CreateJobForm from "./components/jobs/CreateJobForm.jsx";
import JobProgressPanel from "./components/jobs/JobProgressPanel.jsx";
import LocalNodeStatus from "./components/status/LocalNodeStatus.jsx";
import RegistryStatus from "./components/status/RegistryStatus.jsx";
import WorkerActivityPanel from "./components/worker/WorkerActivityPanel.jsx";
import ActiveNodesTable from "./components/nodes/ActiveNodesTable.jsx";

export default function App() {
  // jobId is the only shared state — passed down to CreateJobForm and JobProgressPanel
  const [jobId, setJobId] = useState(null);

  return (
    <>
      <header className="app-header">
        <h1>Distributed CSV Processor</h1>
        <p className="app-header__subtitle">
          Local dashboard — create jobs, monitor progress, observe worker state.
        </p>
      </header>

      <main className="dashboard-grid">
        <section className="dashboard-main">
          <CreateJobForm onJobCreated={setJobId} />
          <JobProgressPanel jobId={jobId} />
        </section>

        <aside className="dashboard-sidebar">
          <LocalNodeStatus />
          <RegistryStatus />
          <WorkerActivityPanel />
        </aside>

        <section className="dashboard-full-width">
          <ActiveNodesTable />
        </section>
      </main>
    </>
  );
}
