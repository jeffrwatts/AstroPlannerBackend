# 0001. Record architecture decisions

- **Status:** Accepted
- **Date:** 2026-12-21

## Context

The backend is designed and built in small steps, by people and agents, alongside the app
repository (jeffrwatts/AstroPlanner), which records its decisions the same way.

## Decision

Significant decisions are recorded as short, numbered ADRs in `docs/adr/`, using
`0000-template.md`. An ADR is not edited once accepted; a later ADR supersedes it.

## Consequences

Each decision has a place, a date and its reasons. Decisions about the app itself stay in the
app repository's ADRs; this repository links to them where they meet.
