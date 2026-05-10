import { useState } from "react";
import "./App.css";

function App() {
  const [workerEnabled, setWorkerEnabled] = useState(false);

  return (
      <main className="app">
        <section className="card">
          <h1>Distributed CSV Processor</h1>
          <p className="subtitle">
            Local dashboard for submitting jobs and monitoring worker status.
          </p>

          <div className="status-row">
            <span>Worker mode:</span>
            <strong>{workerEnabled ? "Enabled" : "Disabled"}</strong>
          </div>

          <button onClick={() => setWorkerEnabled(!workerEnabled)}>
            {workerEnabled ? "Disable worker" : "Enable worker"}
          </button>
        </section>

        <section className="card">
          <h2>Create dummy job</h2>

          <label>
            Task count
            <input type="number" defaultValue={10} min={1} />
          </label>

          <label>
            Task duration ms
            <input type="number" defaultValue={1000} min={1} />
          </label>

          <button>Create job</button>
        </section>

        <section className="card">
          <h2>Job progress</h2>
          <p>No job running yet.</p>
        </section>
      </main>
  );
}

export default App;