# Tray Application Frontend

This directory contains the React frontend for the Tray Application.

## Purpose

- When the user wants to submit a job, the tray application opens this frontend in the browser.
- The frontend communicates with the local backend through REST APIs.
- The user can create jobs and monitor their progress.
- The user can update registry URL, display name, network interface, and port settings.
- The tray app overview lives in `../README.md`.

## Setup

Copy the example environment file and fill in your values:

```bash
cp .env.example .env
```

The repository root README contains the frontend install and run commands.

## Documentation

- Frontend structure: `docs/STRUCTURE.md`
- Frontend API contract: `docs/API_CONTRACT.md`

## Verification

From this directory:

```bash
npm test
npm run lint
npm run build
```
