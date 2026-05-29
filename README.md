# Distributed Data Processing Platform

This project is a distributed data processing system for processing large tabular datasets, such as CSV files, across multiple machines in the same local network.

The repository currently contains two main applications:

- `registry`
- `TrayApplication`

## Prerequisites

Before running the tests locally, make sure you have the following installed:

- Java 21
- Maven
- Git

You can check your Java and Maven versions with:

```bash
java -version
mvn -version
```

## Running Tests Locally

### Registry Tests

To run the tests for the `registry` application from the repository root:

```bash
mvn -f registry/pom.xml test
```

### TrayApplication Tests

To run the tests for the `TrayApplication` from the repository root:

```bash
mvn -f TrayApplication/pom.xml test
```

### Frontend Tests

To run the frontend tests from the repository root:

```bash
cd TrayApplication/frontend && npm test
```

Or from the `TrayApplication/frontend/` directory:

```bash
npm test
```

## Full Verification

Before opening or merging a merge request, it is recommended to run:

```bash
mvn -f registry/pom.xml verify
mvn -f TrayApplication/pom.xml verify
```

The `test` command runs the test suite, while `verify` runs a more complete Maven lifecycle check.

## Test Reports

Maven generates test reports under each application's `target` directory:

```text
registry/target/surefire-reports/
TrayApplication/target/surefire-reports/
```