import { useState, useCallback, useEffect } from "react";
import "./css/App.css";

import CreateJobForm from "./components/jobs/CreateJobForm.jsx";
import MeshPanel from "./components/mesh/MeshPanel.jsx";
import SettingsGear from "./components/settings/SettingsGear.jsx";
import SettingsPanel from "./components/settings/SettingsPanel.jsx";
import { tabIcon, tabTitle } from "./utils/tabStatus.js";

const ACTIVE_JOB_ID_KEY = "tray-app.activeJobId";
const ACTIVE_JOB_STATE_KEY = "tray-app.activeJobState";

export default function App() {
  // Persisting both jobId and appState means a reload can restore the exact
  // state the job was in (including 'done' and 'failed') instead of guessing 'running'
  // and flashing the progress UI until the next poll corrects it.
  const [jobId, setJobId] = useState(() => localStorage.getItem(ACTIVE_JOB_ID_KEY));
  const [appState, setAppState] = useState(() => {
    if (!localStorage.getItem(ACTIVE_JOB_ID_KEY)) return 'idle';
    const saved = localStorage.getItem(ACTIVE_JOB_STATE_KEY);
    return saved === 'done' || saved === 'failed' ? saved : 'running';
  });
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [jobSummary, setJobSummary] = useState(null);
  const [progressPct, setProgressPct] = useState(null);
  const [formResetKey, setFormResetKey] = useState(0);

  useEffect(() => {
    if (jobId) {
      localStorage.setItem(ACTIVE_JOB_ID_KEY, jobId);
      localStorage.setItem(ACTIVE_JOB_STATE_KEY, appState);
    } else {
      localStorage.removeItem(ACTIVE_JOB_ID_KEY);
      localStorage.removeItem(ACTIVE_JOB_STATE_KEY);
    }
  }, [jobId, appState]);

  useEffect(() => {
    document.title = tabTitle(appState, progressPct);
    const favicon = document.querySelector('link[rel="icon"]');
    if (favicon) favicon.href = tabIcon(appState);
  }, [appState, progressPct]);

  const handleJobCreated = useCallback((id, summary) => {
    setJobId(id);
    setAppState('running');
    setJobSummary(summary);
    setProgressPct(null);
  }, []);

  const handleJobFinished = useCallback((status) => {
    setAppState(status === 'FAILED' ? 'failed' : 'done');
    setProgressPct(null);
  }, []);

  const resetToIdle = useCallback(() => {
    setJobId(null);
    setAppState('idle');
    setJobSummary(null);
    setProgressPct(null);
    setFormResetKey((key) => key + 1);
  }, []);

  const handleProgress = useCallback((pct) => {
    setProgressPct(pct);
  }, []);

  const finished = appState === 'done' || appState === 'failed';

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
          <div className={`builder-wrap${appState !== 'idle' ? ' builder-wrap--collapsed' : ''}`}>
            <CreateJobForm key={formResetKey} onJobCreated={handleJobCreated} />
          </div>
          <div className={`run-another${finished ? ' run-another--visible' : ''}`}>
            <button type="button" onClick={resetToIdle}>
              ↺ run another query
            </button>
          </div>
        </main>

        <MeshPanel
          appState={appState}
          jobId={jobId}
          jobSummary={jobSummary}
          onFinished={handleJobFinished}
          onCanceled={resetToIdle}
          onNotFound={resetToIdle}
          onProgress={handleProgress}
        />
      </div>
    </div>
  );
}
