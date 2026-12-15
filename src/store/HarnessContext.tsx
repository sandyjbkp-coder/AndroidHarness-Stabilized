import React, { createContext, useContext, useEffect, useMemo, useState } from 'react';
import {
  AgentMode,
  AppSettings,
  AutomationHistoryEntry,
  AutomationTask,
  BuildCommand,
  ChatMessage,
  ChatSession,
  ConnectorItem,
  ImageRef,
  LlmProvider,
  MarketingApproval,
  MarketingCampaign,
  MarketingLead,
  MarketingStateData,
  RouteId,
  SessionFileChange,
  SkillItem,
  ThemeMode,
  TodoItem,
  WorkspaceProject,
} from '../types/harness';
import {
  createDemoMarketingSample,
  DEFAULT_SETTINGS,
  EMPTY_MARKETING_STATE,
  INITIAL_AUTOMATION_HISTORY,
  INITIAL_AUTOMATIONS,
  INITIAL_BUILD_COMMANDS,
  INITIAL_CONNECTORS,
  INITIAL_PROVIDERS,
  INITIAL_SKILLS,
  INITIAL_WORKSPACES,
} from '../data/seedData';
import { computeLineDiff } from '../utils/diff';
import { executeWorkspaceCommand, runAgentTurn } from '../services/agentEngine';

const STORAGE_KEY = 'android_harness_web_state_v1';

export interface RouteState {
  route: RouteId;
  sessionId?: string | null;
  viewerPath?: string;
  viewerLine?: number;
  subagentCallId?: string;
  highlightMessageId?: string;
  settingsPage?: string;
}

interface PersistedState {
  settings: AppSettings;
  workspaces: WorkspaceProject[];
  activeWorkspaceId: string;
  sessions: ChatSession[];
  sessionChanges: Record<string, SessionFileChange[]>;
  providers: LlmProvider[];
  skills: SkillItem[];
  connectors: ConnectorItem[];
  automations: AutomationTask[];
  automationHistory: AutomationHistoryEntry[];
  buildCommands: BuildCommand[];
  marketing: MarketingStateData;
}

function createInitialSessions(): ChatSession[] {
  const now = Date.now();
  return [
    {
      id: 'session-welcome',
      title: 'Workspace agent overview & health check',
      workspaceId: 'ws-main',
      createdAt: now - 3600000 * 4,
      updatedAt: now - 3600000 * 1,
      mode: 'BUILD',
      messages: [
        {
          id: 'msg-w-1',
          role: 'USER',
          text: 'Inspect @README.md and verify the workspace build setup.',
          toolCalls: [],
          createdAt: now - 3600000 * 4,
        },
        {
          id: 'msg-w-2',
          role: 'ASSISTANT',
          text: `I inspected **AndroidHarness-Workspace** and verified \`README.md\` and \`package.json\`.\n\n- **Build script**: \`tsc -b && vite build\`\n- **Active workspace files**: 5 tracked files\n- **Status**: Ready for Build or Plan turns.\n\nUse the composer below to ask questions, attach skills, mention \`@file\`, or switch between **Build** and **Plan** mode.`,
          toolCalls: [
            {
              id: 'tc-init-1',
              name: 'read_file',
              argumentsJson: '{"path":"README.md"}',
              status: 'completed',
              durationMs: 14,
              result: '# AndroidHarness Workspace\n\nActive agent workspace...',
            },
            {
              id: 'tc-init-2',
              name: 'run_shell',
              argumentsJson: '{"command":"npm run build"}',
              status: 'completed',
              durationMs: 280,
              result: '✓ All checks passed in 280ms',
            },
          ],
          thinking: 'Checked workspace manifest and verified build scripts before replying.',
          thinkingMs: 185,
          inputTokens: 42,
          outputTokens: 96,
          firstTokenMs: 110,
          generationMs: 420,
          streamMs: 420,
          createdAt: now - 3600000 * 4 + 1200,
        },
      ],
    },
  ];
}

function loadPersistedState(): PersistedState {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<PersistedState>;
      if (parsed && parsed.settings && parsed.workspaces && parsed.sessions) {
        const harnessSeed = INITIAL_PROVIDERS[0];
        const loadedProviders = parsed.providers?.length ? parsed.providers : INITIAL_PROVIDERS;
        const hasHarness = loadedProviders.some((p) => p.id === 'harness-local');
        const mergedProviders = hasHarness
          ? loadedProviders.map((p) =>
              p.id === 'harness-local'
                ? {
                    ...harnessSeed,
                    ...p,
                    kind: 'HARNESS' as const,
                    isConnected: true,
                    availableModels: Array.from(
                      new Set([...harnessSeed.availableModels, ...(p.availableModels || [])]),
                    ),
                  }
                : p,
            )
          : [harnessSeed, ...loadedProviders];

        return {
          settings: { ...DEFAULT_SETTINGS, ...parsed.settings },
          workspaces: parsed.workspaces.length ? parsed.workspaces : INITIAL_WORKSPACES,
          activeWorkspaceId: parsed.activeWorkspaceId || parsed.workspaces[0]?.id || 'ws-main',
          sessions: parsed.sessions,
          sessionChanges: parsed.sessionChanges || {},
          providers: mergedProviders,
          skills: parsed.skills || INITIAL_SKILLS,
          connectors: parsed.connectors || INITIAL_CONNECTORS,
          automations: parsed.automations || INITIAL_AUTOMATIONS,
          automationHistory: parsed.automationHistory || INITIAL_AUTOMATION_HISTORY,
          buildCommands: parsed.buildCommands || INITIAL_BUILD_COMMANDS,
          marketing: parsed.marketing || EMPTY_MARKETING_STATE,
        };
      }
    }
  } catch {
    // ignore corrupted local storage and fall back to defaults
  }
  return {
    settings: DEFAULT_SETTINGS,
    workspaces: INITIAL_WORKSPACES,
    activeWorkspaceId: 'ws-main',
    sessions: createInitialSessions(),
    sessionChanges: {},
    providers: INITIAL_PROVIDERS,
    skills: INITIAL_SKILLS,
    connectors: INITIAL_CONNECTORS,
    automations: INITIAL_AUTOMATIONS,
    automationHistory: INITIAL_AUTOMATION_HISTORY,
    buildCommands: INITIAL_BUILD_COMMANDS,
    marketing: EMPTY_MARKETING_STATE,
  };
}

export interface TerminalState {
  lines: string[];
  cwd: string;
  busy: boolean;
  privileged: boolean;
  lastExitCode: number | null;
  history: string[];
}

interface HarnessContextValue {
  routeState: RouteState;
  navigate: (next: RouteState) => void;
  goBack: () => void;
  drawerOpen: boolean;
  setDrawerOpen: (open: boolean) => void;

  settings: AppSettings;
  updateSettings: (patch: Partial<AppSettings>) => void;

  workspaces: WorkspaceProject[];
  activeWorkspace: WorkspaceProject;
  switchWorkspace: (id: string) => void;
  addWorkspace: (ws: Omit<WorkspaceProject, 'id' | 'createdAt' | 'files'>) => void;
  deleteWorkspace: (id: string) => void;
  writeWorkspaceFile: (path: string, content: string, sessionId?: string | null) => void;
  deleteWorkspaceFiles: (paths: string[], sessionId?: string | null) => void;
  renameWorkspaceFile: (oldPath: string, newPath: string) => void;

  sessions: ChatSession[];
  activeSession: ChatSession | null;
  runningSessionIds: string[];
  sessionChanges: Record<string, SessionFileChange[]>;
  todos: TodoItem[];
  setTodos: React.Dispatch<React.SetStateAction<TodoItem[]>>;

  openChat: (sessionId: string | null, messageId?: string) => void;
  sendMessage: (params: {
    text: string;
    mode?: AgentMode;
    skillName?: string;
    images?: ImageRef[];
    overrideSessionId?: string | null;
    skipNavigate?: boolean;
  }) => Promise<string>;
  stopRun: (sessionId: string) => void;
  togglePinSession: (sessionId: string) => void;
  toggleArchiveSession: (sessionId: string) => void;
  renameSession: (sessionId: string, title: string) => void;
  deleteSession: (sessionId: string) => void;
  forkSession: (sessionId: string, upToMessageId?: string) => void;
  setSessionMode: (sessionId: string, mode: AgentMode) => void;
  approvePlan: (sessionId: string, messageId: string, approved: boolean) => void;
  compactSession: (sessionId: string) => void;

  providers: LlmProvider[];
  activeProvider: LlmProvider;
  updateProvider: (id: string, patch: Partial<LlmProvider>) => void;
  addCustomProvider: (provider: Omit<LlmProvider, 'id'>) => void;
  deleteProvider: (id: string) => void;

  skills: SkillItem[];
  toggleSkillEnabled: (id: string) => void;
  addCustomSkill: (name: string, description: string, content: string) => void;
  deleteSkill: (id: string) => void;

  connectors: ConnectorItem[];
  toggleConnector: (id: string, accountHint?: string) => void;

  terminal: TerminalState;
  runTerminalCommand: (cmd: string) => void;
  clearTerminal: () => void;
  togglePrivilegedTerminal: () => void;

  buildCommands: BuildCommand[];
  saveBuildCommand: (cmd: Omit<BuildCommand, 'id'> & { id?: string }) => void;
  deleteBuildCommand: (id: string) => void;

  automations: AutomationTask[];
  automationHistory: AutomationHistoryEntry[];
  saveAutomation: (task: Omit<AutomationTask, 'id' | 'status'> & { id?: string }) => void;
  deleteAutomation: (id: string) => void;
  runAutomationNow: (id: string) => Promise<void>;

  marketing: MarketingStateData;
  toggleMarketingDemo: (includeDemo: boolean) => void;
  loadDemoMarketingData: () => void;
  clearDemoMarketingData: () => void;
  addMarketingCampaign: (c: Omit<MarketingCampaign, 'id' | 'isDemo'>) => void;
  addMarketingLead: (l: Omit<MarketingLead, 'id' | 'createdAt' | 'isDemo'>) => void;
  updateLeadStatus: (id: string, status: MarketingLead['status']) => void;
  queueMarketingApproval: (a: Omit<MarketingApproval, 'id' | 'status' | 'createdAt' | 'isDemo'>) => void;
  decideMarketingApproval: (id: string, decision: 'APPROVED' | 'REJECTED') => void;
  runMarketingAgent: (agentName: string, objective: string) => void;
  updateMarketingCredentials: (patch: Partial<MarketingStateData['credentials']>) => void;
  syncMetaCampaigns: (
    adAccountId: string,
    campaigns: Omit<MarketingCampaign, 'id' | 'isDemo'>[],
  ) => void;

  exportBackupJson: () => string;
  importBackupJson: (jsonText: string) => { ok: boolean; error?: string };
  resetAllData: () => void;
}

const HarnessContext = createContext<HarnessContextValue | null>(null);

export const HarnessProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [state, setState] = useState<PersistedState>(() => loadPersistedState());
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [runningSessionIds, setRunningSessionIds] = useState<string[]>([]);
  const [todos, setTodos] = useState<TodoItem[]>([]);
  const cancelledRunsRef = React.useRef<Set<string>>(new Set());
  const [historyStack, setHistoryStack] = useState<RouteState[]>(() => {
    const initial: RouteState = !state.settings.onboardingDone
      ? { route: 'setup' }
      : state.settings.resumeLastChat && state.settings.lastActiveSessionId
        ? { route: 'chat', sessionId: state.settings.lastActiveSessionId }
        : { route: 'chat', sessionId: null };
    return [initial];
  });

  const activeWorkspace = useMemo(
    () =>
      state.workspaces.find((w) => w.id === state.activeWorkspaceId) ||
      state.workspaces[0],
    [state.workspaces, state.activeWorkspaceId],
  );

  const [terminal, setTerminal] = useState<TerminalState>(() => ({
    lines: [
      `AndroidHarness Shell — ${activeWorkspace.name}`,
      `cwd: ${activeWorkspace.displayPath}`,
      `Type 'help' for available workspace commands.`,
    ],
    cwd: activeWorkspace.displayPath,
    busy: false,
    privileged: false,
    lastExitCode: null,
    history: [],
  }));

  // Persist to localStorage
  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch {
      // ignore storage quota errors
    }
  }, [state]);

  // Sync theme mode classes onto <html>
  useEffect(() => {
    const root = document.documentElement;
    const mode: ThemeMode = state.settings.themeMode;
    const prefersDark =
      window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    const isDark =
      mode === 'DARK' || mode === 'AMOLED' || (mode === 'SYSTEM' && prefersDark);

    root.classList.toggle('dark', isDark);
    root.classList.toggle('amoled', mode === 'AMOLED');
  }, [state.settings.themeMode]);

  const routeState = historyStack[historyStack.length - 1];

  const navigate = (next: RouteState) => {
    setHistoryStack((prev) => [...prev.slice(-24), next]);
    if (next.route === 'chat' && next.sessionId !== undefined) {
      updateSettings({ lastActiveSessionId: next.sessionId });
    }
  };

  const goBack = () => {
    setHistoryStack((prev) => (prev.length > 1 ? prev.slice(0, -1) : [{ route: 'chat', sessionId: null }]));
  };

  const updateSettings = (patch: Partial<AppSettings>) => {
    setState((prev) => ({
      ...prev,
      settings: { ...prev.settings, ...patch },
    }));
  };

  const switchWorkspace = (id: string) => {
    const target = state.workspaces.find((w) => w.id === id);
    if (!target) return;
    setState((prev) => ({ ...prev, activeWorkspaceId: id }));
    setTerminal((t) => ({
      ...t,
      cwd: target.displayPath,
      lines: [...t.lines, '', `$ cd ${target.displayPath}`],
    }));
  };

  const addWorkspace = (ws: Omit<WorkspaceProject, 'id' | 'createdAt' | 'files'>) => {
    const id = `ws-${Date.now()}`;
    const newWs: WorkspaceProject = {
      ...ws,
      id,
      createdAt: Date.now(),
      files: {
        'README.md': {
          path: 'README.md',
          content: `# ${ws.name}\n\nInitialized in AndroidHarness (${ws.kindLabel}).\n`,
          updatedAt: Date.now(),
          size: 64,
        },
      },
    };
    setState((prev) => ({
      ...prev,
      workspaces: [...prev.workspaces, newWs],
      activeWorkspaceId: id,
    }));
  };

  const deleteWorkspace = (id: string) => {
    setState((prev) => {
      if (prev.workspaces.length <= 1) return prev;
      const remaining = prev.workspaces.filter((w) => w.id !== id);
      const nextActive = prev.activeWorkspaceId === id ? remaining[0].id : prev.activeWorkspaceId;
      return {
        ...prev,
        workspaces: remaining,
        activeWorkspaceId: nextActive,
      };
    });
  };

  const writeWorkspaceFile = (path: string, content: string, sessionId?: string | null) => {
    const cleanPath = path.replace(/^\/+/, '');
    if (!cleanPath) return;

    setState((prev) => {
      const ws = prev.workspaces.find((w) => w.id === prev.activeWorkspaceId);
      if (!ws) return prev;
      const beforeContent = ws.files[cleanPath]?.content ?? '';
      const diff = computeLineDiff(beforeContent, content);
      const nextWs: WorkspaceProject = {
        ...ws,
        files: {
          ...ws.files,
          [cleanPath]: {
            path: cleanPath,
            content,
            updatedAt: Date.now(),
            size: content.length,
          },
        },
      };

      const nextChanges = { ...prev.sessionChanges };
      if (sessionId) {
        const list = [...(nextChanges[sessionId] || [])];
        const existingIdx = list.findIndex((c) => c.path === cleanPath);
        const entry: SessionFileChange = {
          path: cleanPath,
          added: diff.added,
          removed: diff.removed,
          beforeContent: existingIdx >= 0 ? list[existingIdx].beforeContent : beforeContent,
          afterContent: content,
          isDeleted: false,
          updatedAt: Date.now(),
        };
        if (existingIdx >= 0) {
          const recomputed = computeLineDiff(entry.beforeContent, content);
          entry.added = recomputed.added;
          entry.removed = recomputed.removed;
          list[existingIdx] = entry;
        } else {
          list.push(entry);
        }
        nextChanges[sessionId] = list;
      }

      return {
        ...prev,
        workspaces: prev.workspaces.map((w) => (w.id === ws.id ? nextWs : w)),
        sessionChanges: nextChanges,
      };
    });
  };

  const deleteWorkspaceFiles = (paths: string[], sessionId?: string | null) => {
    setState((prev) => {
      const ws = prev.workspaces.find((w) => w.id === prev.activeWorkspaceId);
      if (!ws) return prev;
      const nextFiles = { ...ws.files };
      const nextChanges = { ...prev.sessionChanges };
      const list = sessionId ? [...(nextChanges[sessionId] || [])] : [];

      for (const p of paths) {
        const before = nextFiles[p]?.content ?? '';
        delete nextFiles[p];
        if (sessionId) {
          const diff = computeLineDiff(before, '');
          const idx = list.findIndex((c) => c.path === p);
          const entry: SessionFileChange = {
            path: p,
            added: 0,
            removed: diff.removed,
            beforeContent: idx >= 0 ? list[idx].beforeContent : before,
            afterContent: '',
            isDeleted: true,
            updatedAt: Date.now(),
          };
          if (idx >= 0) list[idx] = entry;
          else list.push(entry);
        }
      }
      if (sessionId) nextChanges[sessionId] = list;
      return {
        ...prev,
        workspaces: prev.workspaces.map((w) => (w.id === ws.id ? { ...ws, files: nextFiles } : w)),
        sessionChanges: nextChanges,
      };
    });
  };

  const renameWorkspaceFile = (oldPath: string, newPath: string) => {
    const cleanNew = newPath.replace(/^\/+/, '');
    if (!cleanNew || oldPath === cleanNew) return;
    setState((prev) => {
      const ws = prev.workspaces.find((w) => w.id === prev.activeWorkspaceId);
      if (!ws || !ws.files[oldPath]) return prev;
      const nextFiles = { ...ws.files };
      const existing = nextFiles[oldPath];
      delete nextFiles[oldPath];
      nextFiles[cleanNew] = {
        ...existing,
        path: cleanNew,
        updatedAt: Date.now(),
      };
      return {
        ...prev,
        workspaces: prev.workspaces.map((w) => (w.id === ws.id ? { ...ws, files: nextFiles } : w)),
      };
    });
  };

  const activeSession = useMemo(() => {
    if (routeState.route === 'chat' && routeState.sessionId) {
      return state.sessions.find((s) => s.id === routeState.sessionId) || null;
    }
    return null;
  }, [routeState, state.sessions]);

  const activeProvider = useMemo(
    () =>
      state.providers.find((p) => p.id === state.settings.activeProviderId) ||
      state.providers[0],
    [state.providers, state.settings.activeProviderId],
  );

  const openChat = (sessionId: string | null, messageId?: string) => {
    setDrawerOpen(false);
    navigate({
      route: 'chat',
      sessionId,
      highlightMessageId: messageId,
    });
  };

  const sendMessage: HarnessContextValue['sendMessage'] = async ({
    text,
    mode,
    skillName,
    images,
    overrideSessionId,
    skipNavigate,
  }) => {
    const trimmed = text.trim();
    const targetSessionId =
      overrideSessionId !== undefined
        ? overrideSessionId
        : routeState.route === 'chat'
          ? routeState.sessionId
          : null;

    let sessionId = targetSessionId;
    const now = Date.now();
    const userMsg: ChatMessage = {
      id: `msg-${now}-u`,
      role: 'USER',
      text: trimmed,
      toolCalls: [],
      images,
      skillUsed: skillName,
      createdAt: now,
    };

    let sessionSnapshot: ChatSession;

    if (!sessionId) {
      const newSessionId = `session-${now}`;
      sessionId = newSessionId;
      const newTitle = trimmed.slice(0, 52) + (trimmed.length > 52 ? '…' : '');
      sessionSnapshot = {
        id: newSessionId,
        title: newTitle || 'New conversation',
        workspaceId: activeWorkspace.id,
        createdAt: now,
        updatedAt: now,
        messages: [userMsg],
        mode: mode || 'BUILD',
      };
      setState((prev) => ({
        ...prev,
        sessions: [sessionSnapshot, ...prev.sessions],
        settings: { ...prev.settings, lastActiveSessionId: newSessionId },
      }));
      if (!skipNavigate) {
        navigate({ route: 'chat', sessionId: newSessionId });
      }
    } else {
      const existing = state.sessions.find((s) => s.id === sessionId);
      const updatedMsgs = [...(existing?.messages || []), userMsg];
      sessionSnapshot = {
        ...(existing || {
          id: sessionId,
          title: trimmed.slice(0, 48),
          workspaceId: activeWorkspace.id,
          createdAt: now,
          mode: mode || 'BUILD',
        }),
        messages: updatedMsgs,
        updatedAt: now,
        mode: mode || existing?.mode || 'BUILD',
      };
      setState((prev) => ({
        ...prev,
        sessions: prev.sessions.map((s) => (s.id === sessionId ? sessionSnapshot : s)),
      }));
    }

    const sid = sessionId;
    cancelledRunsRef.current.delete(sid);
    setRunningSessionIds((prev) => (prev.includes(sid) ? prev : [...prev, sid]));

    try {
      const reply = await runAgentTurn({
        prompt: trimmed,
        history: sessionSnapshot.messages,
        workspace: activeWorkspace,
        provider: activeProvider,
        model: state.settings.activeModel || activeProvider.model,
        mode: sessionSnapshot.mode,
        thinkingLevel: state.settings.thinkingLevel,
        skillName,
        cavemanMode: state.settings.cavemanMode,
        callbacks: {
          onWorkspaceWrite: (p, c) => writeWorkspaceFile(p, c, sid),
          onTodosUpdate: (nextTodos) => setTodos(nextTodos),
        },
      });

      if (cancelledRunsRef.current.has(sid)) {
        return sid;
      }

      setState((prev) => ({
        ...prev,
        sessions: prev.sessions.map((s) =>
          s.id === sid
            ? {
                ...s,
                updatedAt: Date.now(),
                messages: [...s.messages, reply],
              }
            : s,
        ),
      }));
    } finally {
      cancelledRunsRef.current.delete(sid);
      setRunningSessionIds((prev) => prev.filter((id) => id !== sid));
    }

    return sid;
  };

  const stopRun = (sessionId: string) => {
    cancelledRunsRef.current.add(sessionId);
    setRunningSessionIds((prev) => prev.filter((id) => id !== sessionId));
  };

  const togglePinSession = (sessionId: string) => {
    const pinned = state.settings.pinnedSessions;
    const next = pinned.includes(sessionId)
      ? pinned.filter((id) => id !== sessionId)
      : [...pinned, sessionId];
    updateSettings({ pinnedSessions: next });
  };

  const toggleArchiveSession = (sessionId: string) => {
    const archived = state.settings.archivedSessions;
    const next = archived.includes(sessionId)
      ? archived.filter((id) => id !== sessionId)
      : [...archived, sessionId];
    updateSettings({ archivedSessions: next });
  };

  const renameSession = (sessionId: string, title: string) => {
    const clean = title.trim();
    if (!clean) return;
    setState((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => (s.id === sessionId ? { ...s, title: clean } : s)),
    }));
  };

  const deleteSession = (sessionId: string) => {
    setState((prev) => ({
      ...prev,
      sessions: prev.sessions.filter((s) => s.id !== sessionId),
      settings: {
        ...prev.settings,
        pinnedSessions: prev.settings.pinnedSessions.filter((id) => id !== sessionId),
        archivedSessions: prev.settings.archivedSessions.filter((id) => id !== sessionId),
        lastActiveSessionId:
          prev.settings.lastActiveSessionId === sessionId ? null : prev.settings.lastActiveSessionId,
      },
    }));
    if (routeState.route === 'chat' && routeState.sessionId === sessionId) {
      navigate({ route: 'chat', sessionId: null });
    }
  };

  const forkSession = (sessionId: string, upToMessageId?: string) => {
    const src = state.sessions.find((s) => s.id === sessionId);
    if (!src) return;
    const idx = upToMessageId ? src.messages.findIndex((m) => m.id === upToMessageId) : -1;
    const forkedMessages = idx >= 0 ? src.messages.slice(0, idx + 1) : [...src.messages];
    const newId = `session-${Date.now()}`;
    const forked: ChatSession = {
      ...src,
      id: newId,
      title: `${src.title} (Fork)`,
      createdAt: Date.now(),
      updatedAt: Date.now(),
      messages: forkedMessages,
    };
    setState((prev) => ({
      ...prev,
      sessions: [forked, ...prev.sessions],
    }));
    openChat(newId);
  };

  const setSessionMode = (sessionId: string, mode: AgentMode) => {
    setState((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => (s.id === sessionId ? { ...s, mode } : s)),
    }));
  };

  const approvePlan = (sessionId: string, messageId: string, approved: boolean) => {
    setState((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId) return s;
        return {
          ...s,
          mode: approved ? 'BUILD' : s.mode,
          messages: s.messages.map((m) =>
            m.id === messageId && m.planProposal
              ? {
                  ...m,
                  planProposal: {
                    ...m.planProposal,
                    status: approved ? 'approved' : 'rejected',
                  },
                }
              : m,
          ),
        };
      }),
    }));
    if (approved) {
      setTodos((prev) => prev.map((t) => ({ ...t, done: true })));
      void sendMessage({
        text: 'Plan approved. Proceed with execution in Build mode.',
        mode: 'BUILD',
        overrideSessionId: sessionId,
      });
    }
  };

  const compactSession = (sessionId: string) => {
    setState((prev) => ({
      ...prev,
      sessions: prev.sessions.map((s) => {
        if (s.id !== sessionId || s.messages.length <= 4) return s;
        const kept = s.messages.slice(-4);
        const compactedCount = s.messages.length - kept.length;
        return {
          ...s,
          compactedCount: (s.compactedCount || 0) + compactedCount,
          messages: kept,
        };
      }),
    }));
  };

  const updateProvider = (id: string, patch: Partial<LlmProvider>) => {
    setState((prev) => ({
      ...prev,
      providers: prev.providers.map((p) => {
        if (p.id !== id) return p;
        const next = { ...p, ...patch };
        if (patch.apiKey !== undefined) {
          next.isConnected = next.kind === 'HARNESS' || patch.apiKey.trim().length > 0;
        }
        return next;
      }),
    }));
  };

  const addCustomProvider = (provider: Omit<LlmProvider, 'id'>) => {
    const id = `prov-${Date.now()}`;
    setState((prev) => ({
      ...prev,
      providers: [...prev.providers, { ...provider, id }],
    }));
  };

  const deleteProvider = (id: string) => {
    setState((prev) => {
      if (id === 'harness-local') return prev;
      const next = prev.providers.filter((p) => p.id !== id);
      const switchedToFallback = prev.settings.activeProviderId === id;
      const fallback = next.find((p) => p.id === 'harness-local') || next[0];
      return {
        ...prev,
        providers: next,
        settings: {
          ...prev.settings,
          activeProviderId: switchedToFallback ? fallback.id : prev.settings.activeProviderId,
          activeModel: switchedToFallback ? fallback.model : prev.settings.activeModel,
        },
      };
    });
  };

  const toggleSkillEnabled = (id: string) => {
    setState((prev) => ({
      ...prev,
      skills: prev.skills.map((s) => (s.id === id ? { ...s, enabled: !s.enabled } : s)),
    }));
  };

  const addCustomSkill = (name: string, description: string, content: string) => {
    const skill: SkillItem = {
      id: `skill-${Date.now()}`,
      name: name.trim().toLowerCase().replace(/\s+/g, '-'),
      description: description.trim(),
      source: 'USER',
      content,
      enabled: true,
    };
    setState((prev) => ({ ...prev, skills: [...prev.skills, skill] }));
  };

  const deleteSkill = (id: string) => {
    setState((prev) => ({
      ...prev,
      skills: prev.skills.filter((s) => s.id !== id || s.source === 'BUNDLED'),
    }));
  };

  const toggleConnector = (id: string, accountHint?: string) => {
    setState((prev) => ({
      ...prev,
      connectors: prev.connectors.map((c) =>
        c.id === id
          ? {
              ...c,
              isConnected: !c.isConnected,
              accountHint: accountHint !== undefined ? accountHint : c.accountHint,
            }
          : c,
      ),
    }));
  };

  const runTerminalCommand = (cmd: string) => {
    const trimmed = cmd.trim();
    if (!trimmed) return;
    if (trimmed === 'clear') {
      setTerminal((t) => ({ ...t, lines: [], lastExitCode: 0 }));
      return;
    }

    const prefix = terminal.privileged ? '# ' : '$ ';
    setTerminal((t) => ({
      ...t,
      busy: true,
      history: [...t.history.slice(-49), trimmed],
      lines: [...t.lines, `${prefix}${trimmed}`],
    }));

    const res = executeWorkspaceCommand(trimmed, activeWorkspace);
    if (res.updatedFiles) {
      for (const [path, content] of Object.entries(res.updatedFiles)) {
        if (content === null) {
          deleteWorkspaceFiles([path], activeSession?.id);
        } else {
          writeWorkspaceFile(path, content, activeSession?.id);
        }
      }
    }

    setTerminal((t) => ({
      ...t,
      busy: false,
      lastExitCode: res.exitCode,
      lines: [...t.lines, ...res.lines],
    }));
  };

  const clearTerminal = () => {
    setTerminal((t) => ({
      ...t,
      lines: [],
      lastExitCode: null,
    }));
  };

  const togglePrivilegedTerminal = () => {
    setTerminal((t) => ({ ...t, privileged: !t.privileged }));
  };

  const saveBuildCommand = (cmd: Omit<BuildCommand, 'id'> & { id?: string }) => {
    setState((prev) => {
      if (cmd.id) {
        return {
          ...prev,
          buildCommands: prev.buildCommands.map((c) => (c.id === cmd.id ? { ...c, ...cmd } : c)),
        };
      }
      return {
        ...prev,
        buildCommands: [...prev.buildCommands, { ...cmd, id: `cmd-${Date.now()}` }],
      };
    });
  };

  const deleteBuildCommand = (id: string) => {
    setState((prev) => ({
      ...prev,
      buildCommands: prev.buildCommands.filter((c) => c.id !== id),
    }));
  };

  const saveAutomation = (task: Omit<AutomationTask, 'id' | 'status'> & { id?: string }) => {
    setState((prev) => {
      if (task.id) {
        return {
          ...prev,
          automations: prev.automations.map((a) =>
            a.id === task.id ? { ...a, ...task } : a,
          ),
        };
      }
      const next: AutomationTask = {
        ...task,
        id: `auto-${Date.now()}`,
        status: 'IDLE',
      };
      return {
        ...prev,
        automations: [next, ...prev.automations],
      };
    });
  };

  const deleteAutomation = (id: string) => {
    setState((prev) => ({
      ...prev,
      automations: prev.automations.filter((a) => a.id !== id),
    }));
  };

  const runAutomationNow = async (id: string) => {
    const task = state.automations.find((a) => a.id === id);
    if (!task) return;
    const startedAt = Date.now();
    setState((prev) => ({
      ...prev,
      automations: prev.automations.map((a) =>
        a.id === id ? { ...a, status: 'RUNNING' } : a,
      ),
    }));

    let checkOk = true;
    if (task.checkCommand) {
      const checkRes = executeWorkspaceCommand(task.checkCommand, activeWorkspace);
      checkOk = checkRes.exitCode === 0;
    }

    const sessionId = await sendMessage({
      text: `[Automation: ${task.title}] ${task.prompt}`,
      mode: 'BUILD',
      overrideSessionId: null,
      skipNavigate: true,
    });

    const durationMs = Math.max(320, Date.now() - startedAt);
    const status = checkOk ? 'SUCCEEDED' : 'FAILED';
    const entry: AutomationHistoryEntry = {
      id: `hist-${Date.now()}`,
      taskId: task.id,
      taskTitle: task.title,
      status,
      summary: checkOk
        ? `Completed "${task.title}" and recorded session trace.`
        : `Check command "${task.checkCommand}" exited non-zero.`,
      startedAt,
      durationMs,
      sessionId,
    };

    setState((prev) => ({
      ...prev,
      automations: prev.automations.map((a) =>
        a.id === id
          ? {
              ...a,
              status,
              lastRunAt: Date.now(),
              lastSessionId: sessionId,
            }
          : a,
      ),
      automationHistory: [entry, ...prev.automationHistory],
    }));
  };

  const toggleMarketingDemo = (includeDemo: boolean) => {
    setState((prev) => {
      if (includeDemo && !prev.marketing.campaigns.some((c) => c.isDemo)) {
        const sample = createDemoMarketingSample();
        return {
          ...prev,
          marketing: {
            ...prev.marketing,
            includeDemo: true,
            campaigns: [...prev.marketing.campaigns, ...sample.campaigns],
            leads: [...prev.marketing.leads, ...sample.leads],
            recommendations: [...prev.marketing.recommendations, ...sample.recommendations],
            approvals: [...prev.marketing.approvals, ...sample.approvals],
            reports: [...prev.marketing.reports, ...sample.reports],
            seoItems: [...prev.marketing.seoItems, ...sample.seoItems],
            creatives: [...prev.marketing.creatives, ...sample.creatives],
          },
        };
      }
      return {
        ...prev,
        marketing: { ...prev.marketing, includeDemo },
      };
    });
  };

  const loadDemoMarketingData = () => toggleMarketingDemo(true);

  const clearDemoMarketingData = () => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        includeDemo: false,
        campaigns: prev.marketing.campaigns.filter((x) => !x.isDemo),
        leads: prev.marketing.leads.filter((x) => !x.isDemo),
        recommendations: prev.marketing.recommendations.filter((x) => !x.isDemo),
        approvals: prev.marketing.approvals.filter((x) => !x.isDemo),
        reports: prev.marketing.reports.filter((x) => !x.isDemo),
        seoItems: prev.marketing.seoItems.filter((x) => !x.isDemo),
        creatives: prev.marketing.creatives.filter((x) => !x.isDemo),
        agentRuns: prev.marketing.agentRuns.filter((x) => !x.isDemo),
      },
    }));
  };

  const addMarketingCampaign = (c: Omit<MarketingCampaign, 'id' | 'isDemo'>) => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        campaigns: [
          { ...c, id: `camp-${Date.now()}`, isDemo: false },
          ...prev.marketing.campaigns,
        ],
      },
    }));
  };

  const addMarketingLead = (l: Omit<MarketingLead, 'id' | 'createdAt' | 'isDemo'>) => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        leads: [
          { ...l, id: `lead-${Date.now()}`, createdAt: Date.now(), isDemo: false },
          ...prev.marketing.leads,
        ],
      },
    }));
  };

  const updateLeadStatus = (id: string, status: MarketingLead['status']) => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        leads: prev.marketing.leads.map((l) => (l.id === id ? { ...l, status } : l)),
      },
    }));
  };

  const queueMarketingApproval = (
    a: Omit<MarketingApproval, 'id' | 'status' | 'createdAt' | 'isDemo'>,
  ) => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        approvals: [
          {
            ...a,
            id: `app-${Date.now()}`,
            status: 'PENDING',
            createdAt: Date.now(),
            isDemo: false,
          },
          ...prev.marketing.approvals,
        ],
      },
    }));
  };

  const decideMarketingApproval = (id: string, decision: 'APPROVED' | 'REJECTED') => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        approvals: prev.marketing.approvals.map((a) =>
          a.id === id ? { ...a, status: decision } : a,
        ),
      },
    }));
  };

  const runMarketingAgent = (agentName: string, objective: string) => {
    const visibleCampaigns = state.marketing.campaigns.filter(
      (c) => state.marketing.includeDemo || !c.isDemo,
    );
    const totalSpend = visibleCampaigns.reduce((s, c) => s + c.spend, 0);
    const totalLeads = visibleCampaigns.reduce((s, c) => s + c.leads, 0);
    const output =
      visibleCampaigns.length === 0
        ? `${agentName}: No live campaigns found yet. Connect Meta Ads or enable DEMO sample data to analyze performance.`
        : `${agentName}: Analyzed ${visibleCampaigns.length} campaign(s) (spend ${totalSpend.toFixed(2)}, ${totalLeads} leads). Drafted approval request for optimization.`;

    setState((prev) => {
      const nextApprovals =
        visibleCampaigns.length > 0
          ? [
              {
                id: `app-${Date.now()}`,
                actionType: 'AGENT_OPTIMIZATION',
                target: visibleCampaigns[0].name,
                summary: `${agentName} proposal: ${objective}`,
                payloadPreview: JSON.stringify({
                  objective,
                  campaignsAnalyzed: visibleCampaigns.length,
                  totalSpend,
                }),
                status: 'PENDING' as const,
                createdAt: Date.now(),
                isDemo: false,
              },
              ...prev.marketing.approvals,
            ]
          : prev.marketing.approvals;

      return {
        ...prev,
        marketing: {
          ...prev.marketing,
          approvals: nextApprovals,
          agentRuns: [
            {
              id: `mrun-${Date.now()}`,
              agentName,
              objective,
              output,
              ranAt: Date.now(),
              isDemo: false,
            },
            ...prev.marketing.agentRuns,
          ],
        },
      };
    });
  };

  const updateMarketingCredentials = (
    patch: Partial<MarketingStateData['credentials']>,
  ) => {
    setState((prev) => ({
      ...prev,
      marketing: {
        ...prev.marketing,
        credentials: { ...prev.marketing.credentials, ...patch },
      },
    }));
  };

  const syncMetaCampaigns = (
    adAccountId: string,
    synced: Omit<MarketingCampaign, 'id' | 'isDemo'>[],
  ) => {
    const nowTs = Date.now();
    const totalSpend = synced.reduce((s, c) => s + c.spend, 0);
    const totalLeads = synced.reduce((s, c) => s + c.leads, 0);
    setState((prev) => {
      const keptNonMetaLive = prev.marketing.campaigns.filter(
        (c) => c.isDemo || c.channel !== 'Meta Ads',
      );
      const nextMetaLive: MarketingCampaign[] = synced.map((c, idx) => ({
        ...c,
        id: `meta-${adAccountId}-${nowTs}-${idx}`,
        isDemo: false,
      }));
      return {
        ...prev,
        marketing: {
          ...prev.marketing,
          campaigns: [...nextMetaLive, ...keptNonMetaLive],
          agentRuns: [
            {
              id: `mrun-${nowTs}`,
              agentName: 'Meta Graph API Sync',
              objective: `Live sync for ${adAccountId}`,
              output: `Synced ${synced.length} Meta Ads campaign(s) from ${adAccountId} (spend ${totalSpend.toFixed(2)}, ${totalLeads} leads).`,
              ranAt: nowTs,
              isDemo: false,
            },
            ...prev.marketing.agentRuns,
          ],
        },
      };
    });
  };

  const exportBackupJson = () => JSON.stringify(state, null, 2);

  const importBackupJson = (jsonText: string) => {
    try {
      const parsed = JSON.parse(jsonText) as PersistedState;
      if (!parsed.settings || !parsed.workspaces || !parsed.sessions) {
        return { ok: false, error: 'Invalid backup archive format.' };
      }
      setState(parsed);
      return { ok: true };
    } catch (e) {
      return {
        ok: false,
        error: e instanceof Error ? e.message : 'Failed to parse JSON backup.',
      };
    }
  };

  const resetAllData = () => {
    localStorage.removeItem(STORAGE_KEY);
    const fresh: PersistedState = {
      settings: DEFAULT_SETTINGS,
      workspaces: INITIAL_WORKSPACES,
      activeWorkspaceId: 'ws-main',
      sessions: createInitialSessions(),
      sessionChanges: {},
      providers: INITIAL_PROVIDERS,
      skills: INITIAL_SKILLS,
      connectors: INITIAL_CONNECTORS,
      automations: INITIAL_AUTOMATIONS,
      automationHistory: INITIAL_AUTOMATION_HISTORY,
      buildCommands: INITIAL_BUILD_COMMANDS,
      marketing: EMPTY_MARKETING_STATE,
    };
    setState(fresh);
    navigate({ route: 'chat', sessionId: 'session-welcome' });
  };

  return (
    <HarnessContext.Provider
      value={{
        routeState,
        navigate,
        goBack,
        drawerOpen,
        setDrawerOpen,
        settings: state.settings,
        updateSettings,
        workspaces: state.workspaces,
        activeWorkspace,
        switchWorkspace,
        addWorkspace,
        deleteWorkspace,
        writeWorkspaceFile,
        deleteWorkspaceFiles,
        renameWorkspaceFile,
        sessions: state.sessions,
        activeSession,
        runningSessionIds,
        sessionChanges: state.sessionChanges,
        todos,
        setTodos,
        openChat,
        sendMessage,
        stopRun,
        togglePinSession,
        toggleArchiveSession,
        renameSession,
        deleteSession,
        forkSession,
        setSessionMode,
        approvePlan,
        compactSession,
        providers: state.providers,
        activeProvider,
        updateProvider,
        addCustomProvider,
        deleteProvider,
        skills: state.skills,
        toggleSkillEnabled,
        addCustomSkill,
        deleteSkill,
        connectors: state.connectors,
        toggleConnector,
        terminal,
        runTerminalCommand,
        clearTerminal,
        togglePrivilegedTerminal,
        buildCommands: state.buildCommands,
        saveBuildCommand,
        deleteBuildCommand,
        automations: state.automations,
        automationHistory: state.automationHistory,
        saveAutomation,
        deleteAutomation,
        runAutomationNow,
        marketing: state.marketing,
        toggleMarketingDemo,
        loadDemoMarketingData,
        clearDemoMarketingData,
        addMarketingCampaign,
        addMarketingLead,
        updateLeadStatus,
        queueMarketingApproval,
        decideMarketingApproval,
        runMarketingAgent,
        updateMarketingCredentials,
        syncMetaCampaigns,
        exportBackupJson,
        importBackupJson,
        resetAllData,
      }}
    >
      {children}
    </HarnessContext.Provider>
  );
};

export function useHarness(): HarnessContextValue {
  const ctx = useContext(HarnessContext);
  if (!ctx) throw new Error('useHarness must be used inside HarnessProvider');
  return ctx;
}
