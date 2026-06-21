# Troubleshooting

This guide covers common TrayApplication setup and distributed execution
failures.

## App Exits With `registry.url is not set`

TrayApplication requires a registry URL in:

```text
~/.config/tray-app/application.properties
```

Add:

```properties
registry.url=https://your-registry.example.com
```

Then restart the app. If the app is already running and you only need to change
an existing value, you can update the registry URL from the frontend settings
drawer instead.

## Registry Status Is Unreachable

Check:

- `registry.url` points to a reachable registry instance.
- The registry process is running.
- Your machine can reach the registry over the network.
- Firewalls or VPNs are not blocking the registry host/port.

The frontend reads this through `GET /registry/status`.

## No Nodes Appear Online

Check:

- Every node uses the same `registry.url`.
- Each TrayApplication instance has started successfully.
- The local node is advertising a LAN-reachable IP address.
- `node.interface` is set when auto-detection picks the wrong interface.
- The selected `node.port` is reachable from other machines.

Machines with VPN, Docker, or multiple interfaces often need an explicit
`node.interface`. You can choose this from the frontend settings drawer; it
lists the available IPv4 network interfaces.

## Dashboard Cannot Reach Backend During Frontend Development

For Vite development, set:

```text
VITE_API_BASE_URL=http://localhost:8080
```

in `TrayApplication/frontend/.env`.

If TrayApplication selected a different backend port because `8080` was busy,
update `VITE_API_BASE_URL` to match the logged port.

## File Picker Or Local File Selection Fails

Check:

- TrayApplication is running on the same machine as the browser session.
- The selected file exists and is readable by the app process.
- The file is a CSV with a readable header.
- The frontend is calling the local TrayApplication backend, not the registry.

The frontend uses `POST /local-files/select`; it does not upload CSV bytes from
the browser.

## Worker Does Not Receive Tasks

Check:

- Worker mode is enabled in the tray menu or through `PUT /worker/status`.
- The worker sees source nodes through the registry.
- The source job has worker-visible pending tasks.
- The worker can reach the source node IP and port.
- `worker.task-claim.connect-timeout-ms` and
  `worker.task-claim.read-timeout-ms` are not too low for the network.

Useful logs include failed task claims, source assignment logs, and
`[benchmark] source chunk stream` lines.

## Job Stays Running

Check:

- Some tasks may still be assigned to workers. Wait for
  `source.task.assignment.timeout` so the source can requeue stale work.
- Workers may be timing out while downloading chunks.
- A worker may have completed local execution but failed to report the result.
- The source may still be merging partial results.

If the job should be stopped, use the dashboard cancel action or
`POST /jobs/{jobId}/cancel`.

## Result Download Is Missing Or Returns 404

Check:

- The job reached `COMPLETED`.
- The source logged that all partial results were received and merge finished.
- You are downloading from the same source node that created the job.
- The active job was not canceled or failed before result merge completed.

The frontend builds the download URL as `/jobs/{jobId}/result`.

## Port Is Already In Use

TrayApplication starts from `node.port` and searches later ports if the base
port is busy. Check startup logs for the selected port.

If you need a fixed port, stop the process currently using it or change:

```properties
node.port=8080
```

You can also change the preferred backend port from the frontend settings
drawer, then restart the app.

## System Tray Does Not Start

The tray integration is enabled by default and requires platform tray support.

For tests or headless local runs, disable it:

```properties
tray.enabled=false
```

On Linux desktops, make sure AppIndicator/system tray support is installed and
enabled.

## Where To Look Next

- Configuration reference: [`CONFIGURATION.md`](CONFIGURATION.md)
- Worker API contract: [`BACKEND_WORKER_API.md`](BACKEND_WORKER_API.md)
- Distributed workflow: [`distributed/DISTRIBUTED_EXECUTION_WORKFLOW.md`](distributed/DISTRIBUTED_EXECUTION_WORKFLOW.md)
