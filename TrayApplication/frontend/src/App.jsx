import { useState, useCallback, useEffect } from "react";
import "./css/App.css";

import CreateJobForm from "./components/jobs/CreateJobForm.jsx";
import MeshPanel from "./components/mesh/MeshPanel.jsx";
import SettingsGear from "./components/settings/SettingsGear.jsx";
import SettingsPanel from "./components/settings/SettingsPanel.jsx";

const ACTIVE_JOB_ID_KEY = "tray-app.activeJobId";

export default function App() {
  // A persisted jobId means a job was mid-flight when the page last closed —
  // resume in 'running' and let MeshPanel's progress poll settle it into
  // 'done' (or clear it via onNotFound) on the first tick.
  const [jobId, setJobId] = useState(() => localStorage.getItem(ACTIVE_JOB_ID_KEY));
  const [appState, setAppState] = useState(() => (
    localStorage.getItem(ACTIVE_JOB_ID_KEY) ? 'running' : 'idle'
  ));
  const [settingsOpen, setSettingsOpen] = useState(false);

  useEffect(() => {
    if (jobId) {
      localStorage.setItem(ACTIVE_JOB_ID_KEY, jobId);
    } else {
      localStorage.removeItem(ACTIVE_JOB_ID_KEY);
    }
  }, [jobId]);

  const handleJobCreated = useCallback((id) => {
    setJobId(id);
    setAppState('running');
  }, []);

  const handleJobComplete = useCallback(() => {
    setAppState('done');
  }, []);

  const handleJobNotFound = useCallback(() => {
    setJobId(null);
    setAppState('idle');
  }, []);

  const handleRunAnother = useCallback(() => {
    setJobId(null);
    setAppState('idle');
  }, []);

  return (
    <div className="app-shell">
      <header className="app-header">
        <img src="/icon_blue.png" alt="" className="app-header__logo" aria-hidden="true" />
        <span className="app-header__name">BUDDYNET</span>
        <span className="app-header__sep">//</span>
        <span className="app-header__subtitle">distributed csv processor</span>
        <SettingsGear onClick={() => setSettingsOpen((v) => !v)} active={settingsOpen} />
        <SettingsPanel open={settingsOpen} onClose={() => setSettingsOpen(false)} />
      </header>

      <div className="dashboard-stack">
        <main className="dashboard-main">
          <div className={`builder-wrap${appState !== 'idle' ? ' builder-wrap--dim' : ''}`}>
            <CreateJobForm onJobCreated={handleJobCreated} />
          </div>
          <div className={`run-another${appState === 'done' ? ' run-another--visible' : ''}`}>
            <button type="button" onClick={handleRunAnother}>
              ↺ run another query
            </button>
          </div>
        </main>

        <MeshPanel
          appState={appState}
          jobId={jobId}
          onComplete={handleJobComplete}
          onNotFound={handleJobNotFound}
        />
      </div>
    </div>
  );
}
