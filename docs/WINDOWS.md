# Running BuddyNet On Windows

PowerShell versions of the commands in the [README](../README.md). Run each one from the
repository root.

## Registry With Docker

```powershell
cd installer; go build -o buddynet.exe ./cmd/installer
.\buddynet.exe
```

## Registry Without Docker

```powershell
cd registry; .\mvnw.cmd spring-boot:run
```

With custom settings:

```powershell
cd registry; .\mvnw.cmd package -DskipTests
java -jar target\registry-0.0.1-SNAPSHOT.jar --server.port=1881 --registry.staleness-threshold-ms=5000
```

## Tray App

Build and run:

```powershell
cd tray-app; .\mvnw.cmd package
java -jar target\tray-app-0.0.1-SNAPSHOT.jar
```

During development:

```powershell
cd tray-app; .\mvnw.cmd spring-boot:run
```

With benchmarking turned on:

```powershell
cd tray-app; .\mvnw.cmd spring-boot:run -Dspring-boot.run.arguments="--benchmark.enabled=true --benchmark.baseline=true"
```

## Frontend Dev Server

```powershell
cd tray-app\frontend; npm install; npm run dev
```

## Tests

```powershell
cd registry; .\mvnw.cmd test
cd ..\tray-app; .\mvnw.cmd test
cd frontend; npm install; npm test
cd ..\..\installer; go test ./...
```
