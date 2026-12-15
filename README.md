# AndroidHarness Web

React + TypeScript + Vite rewrite of **AndroidHarness** — an AI workspace agent, interactive terminal, code editor & diff viewer, build/test runner, scheduled automation console, connectors hub, and marketing intelligence dashboard.

## Features

- **Agent Chat & Planning**: Multi-turn workspace agent supporting Build & Plan modes, configurable thinking levels, slash commands, `@file` mentions, skill attachments, tool execution cards, subagent inspection, and approval dialogs.
- **Workspaces, File Browser & Code Editor**: Virtual workspace filesystem with directory navigation, multi-select batch operations, syntax-highlighted code editor with line numbers and line jump, and per-session diff tracking (`+N -M`).
- **Interactive Terminal & Build/Test Runner**: Workspace-bound interactive terminal with command history, saved build/test commands, live run status/timer, parsed clickable error links, and one-click "Fix with Agent".
- **Automation Console**: Scheduled and manual agent tasks with prompt/command configuration, run history, and session linking.
- **Marketing Intelligence**: 10-tab analytics & operations console (Overview, Campaigns, Leads, SEO, Creative, Reports, Agents, Approvals, Integrations, Settings) with strict real-vs-demo data separation and approval-gated external writes.
- **Connectors & Integrations Hub**: Gmail, Google Chrome, Meta Ads, Facebook Pages & Graph, Google Sheets, and Google Drive capability inspection and credential configuration.
- **Providers, Skills, Usage Stats & Settings**: Multi-provider LLM configuration (Gemini, OpenAI, Anthropic, Local Harness), bundled & custom skills manager, token/latency telemetry, AMOLED/Dark/Light/System themes, and JSON backup/restore.

## Development

```bash
npm install
npm run dev
```
