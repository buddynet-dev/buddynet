import { useState } from "react";
import "./css/App.css";

import CreateJobForm from "./components/jobs/CreateJobForm.jsx";
import JobProgressPanel from "./components/jobs/JobProgressPanel.jsx";
import RightSidebar from "./components/sidebar/RightSidebar.jsx";

export default function App() {
  // jobId is the only shared state — passed down to CreateJobForm and JobProgressPanel
  const [jobId, setJobId] = useState(null);
  const [isRightSidebarOpen, setIsRightSidebarOpen] = useState(false);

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
      </main>

      <RightSidebar
        isOpen={isRightSidebarOpen}
        onToggle={() => setIsRightSidebarOpen((isOpen) => !isOpen)}
      />
    </>
  );
}
