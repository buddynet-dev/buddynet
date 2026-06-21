# Registry Configuration

The registry has only a few important settings.

## Application Properties

Default settings live in:

```text
registry/src/main/resources/application.properties
```

Current defaults:

```properties
spring.application.name=registry
server.port=1881
registry.staleness-threshold-ms=5000
```

## Port

`server.port`

The HTTP port exposed by the registry.

```properties
server.port=1881
```

TrayApplication nodes should set their `registry.url` to the reachable registry
base URL, for example:

```properties
registry.url=http://localhost:1881
```

## Staleness Threshold

`registry.staleness-threshold-ms`

How long a node can go without a heartbeat before it stops appearing in active
node and job-source responses.

```properties
registry.staleness-threshold-ms=5000
```

The registry evicts very old nodes after ten times this threshold. With the
current default, nodes stop appearing as active after about five seconds and are
removed from memory after about fifty seconds.

Use a lower value for fast local tests and a higher value if nodes heartbeat
less frequently or the network is slow.

## Logging

The default properties enable detailed controller logging:

```properties
logging.level.com.amazon.aws.registry.node.NodeController=DEBUG
```

This is useful when checking registration and heartbeat traffic during local
development.

## Docker Port

The Dockerfile exposes `1881`. If you change `server.port`, also update the
container port mapping when running the image.
