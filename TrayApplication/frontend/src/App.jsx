import { useState, useCallback } from "react";
import "./css/App.css";

import CreateJobForm from "./components/jobs/CreateJobForm.jsx";
import MeshPanel from "./components/mesh/MeshPanel.jsx";
import SettingsGear from "./components/settings/SettingsGear.jsx";
import SettingsPanel from "./components/settings/SettingsPanel.jsx";

export default function App() {
  const [appState, setAppState] = useState('idle'); // 'idle' | 'running' | 'done'
  const [jobId, setJobId] = useState(null);
  const [settingsOpen, setSettingsOpen] = useState(false);

  const handleJobCreated = useCallback((id) => {
    setJobId(id);
    setAppState('running');
  }, []);

  const handleJobComplete = useCallback(() => {
    setAppState('done');
  }, []);

  const handleRunAnother = useCallback(() => {
    setJobId(null);
    setAppState('idle');
  }, []);

  return (
    <div className="app-shell">
      <header className="app-header">
        <span className="app-header__name">BUDDYNET</span>
        <span className="app-header__sep">//</span>
        <span className="app-header__subtitle">distributed csv processor</span>
        <SettingsGear onClick={() => setSettingsOpen(true)} />
      </header>

      <SettingsPanel open={settingsOpen} onClose={() => setSettingsOpen(false)} />

      <div className={`dashboard-grid dashboard-grid--${appState}`}>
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
        />
      </div>
    </div>
  );
}
