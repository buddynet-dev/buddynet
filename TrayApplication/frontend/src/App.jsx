import { useCallback, useEffect, useState } from "react";
import "./css/App.css";

import CreateJobForm from "./components/jobs/CreateJobForm.jsx";
import JobProgressPanel from "./components/jobs/JobProgressPanel.jsx";
import RightSidebar from "./components/sidebar/RightSidebar.jsx";

const ACTIVE_JOB_ID_KEY = "tray-app.activeJobId";

export default function App() {
  // jobId is the only shared state — passed down to CreateJobForm and JobProgressPanel
  const [jobId, setJobId] = useState(() => localStorage.getItem(ACTIVE_JOB_ID_KEY));
  const [isRightSidebarOpen, setIsRightSidebarOpen] = useState(false);

  const clearJobId = useCallback(() => setJobId(null), []);

  useEffect(() => {
    if (jobId) {
      localStorage.setItem(ACTIVE_JOB_ID_KEY, jobId);
    } else {
      localStorage.removeItem(ACTIVE_JOB_ID_KEY);
    }
  }, [jobId]);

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
          <JobProgressPanel jobId={jobId} onJobNotFound={clearJobId} />
        </section>
      </main>

      <RightSidebar
        isOpen={isRightSidebarOpen}
        onToggle={() => setIsRightSidebarOpen((isOpen) => !isOpen)}
      />
    </>
  );
}
