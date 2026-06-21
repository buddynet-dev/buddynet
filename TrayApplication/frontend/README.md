# Tray Application Frontend

This directory contains the React frontend for the Tray Application.

## Purpose

- When the user wants to submit a job, the tray application opens this frontend in the browser.
- The frontend communicates with the local backend through REST APIs.
- The user can create jobs and monitor their progress.
- The user can update registry URL, network interface, and port settings.
- The TrayApplication overview lives in `../README.md`.

## Setup

Copy the example environment file and fill in your values:

```bash
cp .env.example .env
```

## Install dependencies:

```bash
npm install
```

## Start the development server:

```bash
npm run dev
```

## Documentation

- Frontend structure: `docs/STRUCTURE.md`
- Frontend API contract: `docs/API_CONTRACT.md`
