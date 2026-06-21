# Registry Troubleshooting

## TrayApplication Cannot Reach The Registry

Check:

- The registry process is running.
- TrayApplication `registry.url` points to the registry base URL.
- The registry port is reachable from the TrayApplication machine.
- Docker or firewall rules expose the port if the registry runs in a container.

For a local registry, TrayApplication usually needs:

```properties
registry.url=http://localhost:1881
```

## Heartbeat Returns `404 Not Found`

The node is not registered in the registry's in-memory table.

Fix:

1. Send `PUT /nodes/register` first.
2. Confirm the heartbeat uses the same `nodeId`.
3. If the registry restarted, register again before heartbeating.

## Node Does Not Appear In `GET /nodes`

Check:

- The node successfully registered.
- The node is still sending heartbeats.
- `registry.staleness-threshold-ms` is not too low for the heartbeat interval.
- The node advertises a valid IP and port.

Nodes older than the staleness threshold are hidden from active-node responses.

## Worker Does Not See Source Jobs

Workers discover source nodes from heartbeat responses. A source appears in
`jobNodeUrls` only when:

- it is registered;
- it is active;
- its latest heartbeat sent `hasJob=true`.

When a source sends `hasJob=false`, the registry removes it from `jobNodeUrls`.
Re-registering a node also clears its previous job-source state.

## Active Node List Keeps Flapping

If nodes appear and disappear quickly, the staleness threshold may be too close
to the heartbeat interval.

Increase:

```properties
registry.staleness-threshold-ms=5000
```

or verify that TrayApplication is heartbeating reliably.

## Registry Restarted And Lost Nodes

The registry stores nodes in memory. After restart, nodes must register again.
This is expected behavior.

## Port Is Already In Use

The default port is:

```properties
server.port=1881
```

Stop the process using the port or start the registry with another port:

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments="--server.port=1882"
```

Then point TrayApplication `registry.url` to the new port.
