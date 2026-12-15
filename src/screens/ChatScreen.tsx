import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowUp,
  Bot,
  Brain,
  Check,
  ChevronDown,
  ChevronRight,
  Copy,
  FileCode2,
  FolderOpen,
  GitFork,
  Globe,
  Layers,
  Menu,
  Mic,
  MicOff,
  Paperclip,
  Plus,
  Sparkles,
  Square,
  Terminal,
  Wrench,
  X,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { AgentMode, ImageRef, ThinkingLevel } from '../types/harness';
import { formatDuration, formatTokenCount } from '../utils/diff';
import { MarkdownView } from '../components/MarkdownView';
import { LocalBrowserModal } from '../components/LocalBrowserModal';

const SLASH_COMMANDS = [
  { cmd: '/plan', desc: 'Switch turn to collaborative Plan mode' },
  { cmd: '/build', desc: 'Switch turn to workspace Build mode' },
  { cmd: '/files', desc: 'Open workspace file explorer' },
  { cmd: '/terminal', desc: 'Open interactive workspace terminal' },
  { cmd: '/skills', desc: 'Attach a skill to this message' },
  { cmd: '/compact', desc: 'Compact earlier chat history to free context' },
];

export const ChatScreen: React.FC = () => {
  const {
    setDrawerOpen,
    navigate,
    activeSession,
    activeWorkspace,
    activeProvider,
    providers,
    settings,
    updateSettings,
    runningSessionIds,
    todos,
    skills,
    sendMessage,
    stopRun,
    setSessionMode,
    approvePlan,
    forkSession,
    compactSession,
    openChat,
    routeState,
  } = useHarness();

  const [input, setInput] = useState('');
  const [localMode, setLocalMode] = useState<AgentMode>('BUILD');
  const [attachedSkill, setAttachedSkill] = useState<string | undefined>(undefined);
  const [attachedImages, setAttachedImages] = useState<ImageRef[]>([]);
  const [expandedThinking, setExpandedThinking] = useState<Record<string, boolean>>({});
  const [expandedTools, setExpandedTools] = useState<Record<string, boolean>>({});
  const [copiedMsgId, setCopiedMsgId] = useState<string | null>(null);
  const [showModelModal, setShowModelModal] = useState(false);
  const [showSkillsModal, setShowSkillsModal] = useState(false);
  const [showContextModal, setShowContextModal] = useState(false);
  const [showPreviewModal, setShowPreviewModal] = useState(false);

  const listEndRef = useRef<HTMLDivElement | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const currentMode = activeSession?.mode ?? localMode;
  const isRunning = activeSession ? runningSessionIds.includes(activeSession.id) : false;

  useEffect(() => {
    listEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [activeSession?.messages.length, isRunning]);

  const workspaceFiles = useMemo(
    () => Object.keys(activeWorkspace.files).sort(),
    [activeWorkspace.files],
  );

  // Detect @ mention at end of input
  const mentionMatch = input.match(/@([^\s]*)$/);
  const mentionSuggestions = useMemo(() => {
    if (!mentionMatch) return [];
    const q = mentionMatch[1].toLowerCase();
    return workspaceFiles.filter((f) => f.toLowerCase().includes(q)).slice(0, 6);
  }, [mentionMatch, workspaceFiles]);

  // Detect / slash command
  const showSlashMenu = input.startsWith('/') && !input.includes(' ');
  const slashMatches = useMemo(() => {
    if (!showSlashMenu) return [];
    const q = input.toLowerCase();
    return SLASH_COMMANDS.filter((c) => c.cmd.startsWith(q));
  }, [showSlashMenu, input]);

  const totalSessionTokens = useMemo(() => {
    if (!activeSession) return { input: 0, output: 0 };
    return activeSession.messages.reduce(
      (acc, m) => ({
        input: acc.input + (m.inputTokens || Math.round(m.text.length / 4)),
        output: acc.output + (m.outputTokens || 0),
      }),
      { input: 0, output: 0 },
    );
  }, [activeSession]);

  const handleModeChange = (mode: AgentMode) => {
    setLocalMode(mode);
    if (activeSession) {
      setSessionMode(activeSession.id, mode);
    }
  };

  const handleSend = async () => {
    const trimmed = input.trim();
    if (!trimmed && attachedImages.length === 0) return;

    if (trimmed === '/files') {
      setInput('');
      navigate({ route: 'files' });
      return;
    }
    if (trimmed === '/terminal') {
      setInput('');
      navigate({ route: 'terminal' });
      return;
    }
    if (trimmed === '/skills') {
      setInput('');
      setShowSkillsModal(true);
      return;
    }
    if (trimmed === '/compact' && activeSession) {
      setInput('');
      compactSession(activeSession.id);
      return;
    }
    if (trimmed === '/plan') {
      setInput('');
      handleModeChange('PLAN');
      return;
    }
    if (trimmed === '/build') {
      setInput('');
      handleModeChange('BUILD');
      return;
    }

    const msgText = trimmed || 'Attached image context';
    const chosenSkill = attachedSkill;
    const imgs = [...attachedImages];
    setInput('');
    setAttachedSkill(undefined);
    setAttachedImages([]);

    await sendMessage({
      text: msgText,
      mode: currentMode,
      skillName: chosenSkill,
      images: imgs.length > 0 ? imgs : undefined,
    });
  };

  const handleFileAttach = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      setAttachedImages((prev) => [
        ...prev,
        {
          name: file.name,
          mime: file.type || 'image/png',
          dataUrl: typeof reader.result === 'string' ? reader.result : undefined,
        },
      ]);
    };
    reader.readAsDataURL(file);
    e.target.value = '';
  };

  return (
    <div className="flex flex-col h-full min-h-0">
      {/* Top Chat Header */}
      <header
        className="flex items-center justify-between gap-4 px-4 py-3 border-b shrink-0"
        style={{
          backgroundColor: 'var(--bg-surface)',
          borderColor: 'var(--border-hairline)',
        }}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button
            type="button"
            onClick={() => setDrawerOpen(true)}
            className="lg:hidden p-2 rounded-xl hover:bg-white/5"
            aria-label="Open navigation menu"
          >
            <Menu className="w-5 h-5" />
          </button>
          <div className="min-w-0">
            <h1 className="text-sm font-semibold truncate">
              {activeSession ? activeSession.title : 'New chat'}
            </h1>
            <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
              {activeWorkspace.name} · {settings.activeModel || activeProvider.model}
            </div>
          </div>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={() => setShowModelModal(true)}
            className="hidden sm:flex items-center gap-1.5 px-3 py-1.5 rounded-xl border text-xs font-medium whitespace-nowrap shrink-0"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <Sparkles className="w-3.5 h-3.5" style={{ color: 'var(--accent-primary)' }} />
            <span>{settings.activeModel || activeProvider.model}</span>
            <ChevronDown className="w-3.5 h-3.5 opacity-60" />
          </button>

          <button
            type="button"
            onClick={() => setShowContextModal(true)}
            className="px-2.5 py-1.5 rounded-xl border text-xs font-mono tabular-nums whitespace-nowrap shrink-0"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
            title="Context usage & compaction"
          >
            {formatTokenCount(totalSessionTokens.input + totalSessionTokens.output)}
          </button>

          <button
            type="button"
            onClick={() => setShowPreviewModal(true)}
            className="p-2 rounded-xl border hover:bg-white/5"
            style={{ borderColor: 'var(--border-hairline)' }}
            title="Open Local Browser"
            aria-label="Open local browser"
          >
            <Globe className="w-4 h-4" />
          </button>

          {activeSession && (
            <button
              type="button"
              onClick={() => openChat(null)}
              className="p-2 rounded-xl border hover:bg-white/5"
              style={{ borderColor: 'var(--border-hairline)' }}
              title="New chat"
              aria-label="New chat"
            >
              <Plus className="w-4 h-4" />
            </button>
          )}
        </div>
      </header>

      {/* Active Todo Strip (when agent populates plan steps) */}
      {todos.length > 0 && (
        <div
          className="px-4 py-2 border-b text-xs flex items-center justify-between gap-3"
          style={{
            backgroundColor: 'var(--bg-surface-low)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-center gap-2 min-w-0">
            <Layers className="w-3.5 h-3.5 shrink-0" style={{ color: 'var(--accent-primary)' }} />
            <span className="font-medium truncate">
              Plan checklist: {todos.filter((t) => t.done).length}/{todos.length} completed
            </span>
          </div>
          <span className="text-[11px] shrink-0" style={{ color: 'var(--text-secondary)' }}>
            {todos.find((t) => !t.done)?.text || 'All steps complete'}
          </span>
        </div>
      )}

      {/* Messages Area */}
      <div className="flex-1 overflow-y-auto px-4 py-6">
        {!activeSession || activeSession.messages.length === 0 ? (
          <div className="max-w-2xl mx-auto pt-8 space-y-6">
            <div className="space-y-2">
              <h2 className="text-2xl font-semibold tracking-tight">
                Workspace Agent Ready
              </h2>
              <p className="text-sm leading-relaxed" style={{ color: 'var(--text-secondary)' }}>
                Operate directly on <strong>{activeWorkspace.name}</strong> ({workspaceFiles.length}{' '}
                files), run verification builds, inspect diffs, or manage marketing workflows.
              </p>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              {[
                {
                  title: 'Audit workspace files',
                  prompt: 'Audit the workspace files and summarize architecture.',
                },
                {
                  title: 'Run build verification',
                  prompt: 'Run build and check workspace files for any issues.',
                },
                {
                  title: 'Draft a collaborative plan',
                  prompt: 'Create a step-by-step plan to improve src/App.tsx.',
                  mode: 'PLAN' as AgentMode,
                },
                {
                  title: 'Create workspace documentation',
                  prompt: 'Create src/notes/architecture.md summarizing key modules.',
                },
              ].map((card) => (
                <button
                  key={card.title}
                  type="button"
                  onClick={() =>
                    sendMessage({
                      text: card.prompt,
                      mode: card.mode ?? currentMode,
                    })
                  }
                  className="text-left p-4 rounded-2xl border transition-colors hover:opacity-90"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="text-sm font-medium">{card.title}</div>
                  <div className="text-xs mt-1 line-clamp-2" style={{ color: 'var(--text-secondary)' }}>
                    {card.prompt}
                  </div>
                </button>
              ))}
            </div>

            <div className="flex flex-wrap gap-2 text-xs" style={{ color: 'var(--text-secondary)' }}>
              <button
                type="button"
                onClick={() => navigate({ route: 'files' })}
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl border hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <FolderOpen className="w-3.5 h-3.5" />
                <span>Browse Files</span>
              </button>
              <button
                type="button"
                onClick={() => navigate({ route: 'terminal' })}
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl border hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <Terminal className="w-3.5 h-3.5" />
                <span>Open Terminal</span>
              </button>
              <button
                type="button"
                onClick={() => navigate({ route: 'marketing' })}
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl border hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <span>Marketing Intelligence</span>
              </button>
            </div>
          </div>
        ) : (
          <div className="max-w-3xl mx-auto space-y-6">
            {activeSession.compactedCount && activeSession.compactedCount > 0 && (
              <div
                className="text-center text-xs py-2 rounded-xl border"
                style={{
                  backgroundColor: 'var(--bg-surface-low)',
                  borderColor: 'var(--border-hairline)',
                  color: 'var(--text-secondary)',
                }}
              >
                Compacted {activeSession.compactedCount} earlier message(s) into session summary.
              </div>
            )}

            {activeSession.messages.map((msg) => {
              const isHighlighted = routeState.highlightMessageId === msg.id;

              if (msg.role === 'USER') {
                return (
                  <div key={msg.id} className="flex justify-end">
                    <div
                      className={`max-w-[85%] rounded-2xl px-4 py-3 text-sm space-y-2 ${
                        isHighlighted ? 'ring-2 ring-[#00E5A3]' : ''
                      }`}
                      style={{
                        backgroundColor: 'var(--accent-container)',
                        color: 'var(--accent-on-container)',
                      }}
                    >
                      {msg.skillUsed && (
                        <div className="text-[11px] font-medium opacity-80">
                          Skill: /{msg.skillUsed}
                        </div>
                      )}
                      {msg.images && msg.images.length > 0 && (
                        <div className="flex flex-wrap gap-2">
                          {msg.images.map((img, i) => (
                            <div key={i} className="rounded-lg overflow-hidden border border-white/20">
                              {img.dataUrl ? (
                                <img
                                  src={img.dataUrl}
                                  alt={img.name}
                                  className="max-h-36 object-cover"
                                />
                              ) : (
                                <div className="px-2 py-1 text-xs">{img.name}</div>
                              )}
                            </div>
                          ))}
                        </div>
                      )}
                      <div className="whitespace-pre-wrap">{msg.text}</div>
                    </div>
                  </div>
                );
              }

              // ASSISTANT message
              const thinkingOpen = !!expandedThinking[msg.id];
              return (
                <div
                  key={msg.id}
                  className={`space-y-3 ${isHighlighted ? 'p-3 rounded-2xl ring-2 ring-[#00E5A3]' : ''}`}
                >
                  {/* Thinking Block */}
                  {msg.thinking && (
                    <div
                      className="rounded-xl border overflow-hidden"
                      style={{
                        backgroundColor: 'var(--bg-surface-low)',
                        borderColor: 'var(--border-hairline)',
                      }}
                    >
                      <button
                        type="button"
                        onClick={() =>
                          setExpandedThinking((p) => ({ ...p, [msg.id]: !p[msg.id] }))
                        }
                        className="w-full flex items-center justify-between px-3 py-2 text-xs"
                        style={{ color: 'var(--text-secondary)' }}
                      >
                        <span className="flex items-center gap-2 font-medium">
                          <Brain className="w-3.5 h-3.5" />
                          <span>
                            Thought process{' '}
                            {msg.thinkingMs ? `· ${formatDuration(msg.thinkingMs)}` : ''}
                          </span>
                        </span>
                        {thinkingOpen ? (
                          <ChevronDown className="w-3.5 h-3.5" />
                        ) : (
                          <ChevronRight className="w-3.5 h-3.5" />
                        )}
                      </button>
                      {thinkingOpen && (
                        <div
                          className="px-3 pb-3 text-xs leading-relaxed border-t pt-2"
                          style={{
                            borderColor: 'var(--border-hairline)',
                            color: 'var(--text-secondary)',
                          }}
                        >
                          {msg.thinking}
                        </div>
                      )}
                    </div>
                  )}

                  {/* Tool Calls / Subagents */}
                  {msg.toolCalls.length > 0 && (
                    <div className="space-y-2">
                      {msg.toolCalls.map((tc) => {
                        const isSubagent = tc.name === 'spawn_subagent';
                        const open = !!expandedTools[tc.id];
                        return (
                          <div
                            key={tc.id}
                            className="rounded-xl border overflow-hidden text-xs"
                            style={{
                              backgroundColor: 'var(--bg-surface-container)',
                              borderColor: 'var(--border-hairline)',
                            }}
                          >
                            <div className="flex items-center justify-between px-3 py-2 gap-2">
                              <button
                                type="button"
                                onClick={() =>
                                  setExpandedTools((p) => ({ ...p, [tc.id]: !p[tc.id] }))
                                }
                                className="flex items-center gap-2 flex-1 min-w-0 text-left"
                              >
                                {isSubagent ? (
                                  <Bot className="w-3.5 h-3.5 shrink-0" style={{ color: '#00E5A3' }} />
                                ) : (
                                  <Wrench
                                    className="w-3.5 h-3.5 shrink-0"
                                    style={{ color: 'var(--accent-primary)' }}
                                  />
                                )}
                                <span className="font-mono font-medium truncate">{tc.name}</span>
                                <span
                                  className="truncate opacity-70"
                                  style={{ color: 'var(--text-secondary)' }}
                                >
                                  {tc.argumentsJson}
                                </span>
                              </button>
                              <div className="flex items-center gap-2 shrink-0">
                                {tc.durationMs && (
                                  <span
                                    className="tabular-nums font-mono text-[11px]"
                                    style={{ color: 'var(--text-secondary)' }}
                                  >
                                    {tc.durationMs}ms
                                  </span>
                                )}
                                {isSubagent && activeSession && (
                                  <button
                                    type="button"
                                    onClick={() =>
                                      navigate({
                                        route: 'subagent',
                                        sessionId: activeSession.id,
                                        subagentCallId: tc.id,
                                      })
                                    }
                                    className="px-2 py-0.5 rounded-lg text-[11px] font-medium"
                                    style={{
                                      backgroundColor: 'var(--accent-container)',
                                      color: 'var(--accent-on-container)',
                                    }}
                                  >
                                    Inspect
                                  </button>
                                )}
                              </div>
                            </div>
                            {open && tc.result && (
                              <pre
                                className="px-3 py-2 border-t text-[11px] font-mono overflow-x-auto max-h-48"
                                style={{
                                  borderColor: 'var(--border-hairline)',
                                  backgroundColor: 'var(--bg-surface-low)',
                                }}
                              >
                                {tc.result}
                              </pre>
                            )}
                          </div>
                        );
                      })}
                    </div>
                  )}

                  {/* Assistant Markdown Body */}
                  <div
                    className={`rounded-2xl px-1 py-0.5 ${
                      msg.isError ? 'p-3 border' : ''
                    }`}
                    style={
                      msg.isError
                        ? {
                            borderColor: 'var(--status-error)',
                            backgroundColor: 'rgba(186, 26, 26, 0.08)',
                          }
                        : undefined
                    }
                  >
                    <MarkdownView content={msg.text} />
                  </div>

                  {/* Plan Approval Card */}
                  {msg.planProposal && activeSession && (
                    <div
                      className="rounded-2xl border p-4 space-y-3"
                      style={{
                        backgroundColor: 'var(--bg-surface-container)',
                        borderColor: 'var(--border-hairline)',
                      }}
                    >
                      <div className="flex items-center justify-between">
                        <div className="text-sm font-semibold">{msg.planProposal.title}</div>
                        <span className="text-xs font-medium" style={{ color: 'var(--text-secondary)' }}>
                          {msg.planProposal.status.toUpperCase()}
                        </span>
                      </div>
                      <ol className="space-y-1.5 text-xs pl-4 list-decimal">
                        {msg.planProposal.steps.map((step, i) => (
                          <li key={i}>{step}</li>
                        ))}
                      </ol>
                      {msg.planProposal.status === 'pending' && (
                        <div className="flex gap-2 pt-1">
                          <button
                            type="button"
                            onClick={() => approvePlan(activeSession.id, msg.id, true)}
                            className="px-4 py-2 rounded-xl text-xs font-medium"
                            style={{
                              backgroundColor: 'var(--accent-primary)',
                              color: 'var(--accent-on-primary)',
                            }}
                          >
                            Approve & Execute
                          </button>
                          <button
                            type="button"
                            onClick={() => approvePlan(activeSession.id, msg.id, false)}
                            className="px-4 py-2 rounded-xl border text-xs font-medium"
                            style={{ borderColor: 'var(--border-hairline)' }}
                          >
                            Dismiss
                          </button>
                        </div>
                      )}
                    </div>
                  )}

                  {/* Turn Telemetry & Actions */}
                  <div
                    className="flex flex-wrap items-center justify-between gap-2 text-[11px] pt-1"
                    style={{ color: 'var(--text-secondary)' }}
                  >
                    <div className="flex items-center gap-2 font-mono tabular-nums">
                      {msg.outputTokens ? (
                        <span>{formatTokenCount(msg.outputTokens)} tok</span>
                      ) : null}
                      {msg.firstTokenMs ? <span>· TTFT {msg.firstTokenMs}ms</span> : null}
                      {msg.generationMs ? (
                        <span>· {formatDuration(msg.generationMs)}</span>
                      ) : null}
                    </div>
                    <div className="flex items-center gap-1">
                      <button
                        type="button"
                        onClick={() => {
                          navigator.clipboard?.writeText(msg.text).catch(() => {});
                          setCopiedMsgId(msg.id);
                          setTimeout(() => setCopiedMsgId(null), 1500);
                        }}
                        className="p-1.5 rounded-lg hover:bg-white/5 flex items-center gap-1"
                        title="Copy message"
                      >
                        {copiedMsgId === msg.id ? (
                          <Check className="w-3.5 h-3.5" />
                        ) : (
                          <Copy className="w-3.5 h-3.5" />
                        )}
                      </button>
                      {activeSession && (
                        <button
                          type="button"
                          onClick={() => forkSession(activeSession.id, msg.id)}
                          className="p-1.5 rounded-lg hover:bg-white/5 flex items-center gap-1"
                          title="Fork chat from this message"
                        >
                          <GitFork className="w-3.5 h-3.5" />
                        </button>
                      )}
                    </div>
                  </div>
                </div>
              );
            })}

            {isRunning && (
              <div
                className="flex items-center gap-2.5 text-xs py-2"
                style={{ color: 'var(--text-secondary)' }}
              >
                <div className="w-4 h-4 rounded-full border-2 border-current border-t-transparent animate-spin" />
                <span>Agent running in {activeWorkspace.name}...</span>
              </div>
            )}
            <div ref={listEndRef} />
          </div>
        )}
      </div>

      {/* Composer */}
      <div className="px-4 pb-2 pt-1 shrink-0">
        <div className="max-w-3xl mx-auto relative">
          {/* @Mention Popup */}
          {mentionSuggestions.length > 0 && (
            <div
              className="absolute bottom-full left-0 right-0 mb-2 rounded-2xl border p-1.5 shadow-xl z-20"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="px-2.5 py-1 text-[11px] font-medium" style={{ color: 'var(--text-secondary)' }}>
                Workspace files
              </div>
              {mentionSuggestions.map((file) => (
                <button
                  key={file}
                  type="button"
                  onClick={() => {
                    setInput((prev) => prev.replace(/@([^\s]*)$/, `${file} `));
                  }}
                  className="w-full flex items-center gap-2 px-2.5 py-1.5 rounded-xl text-xs hover:bg-white/5 text-left font-mono"
                >
                  <FileCode2 className="w-3.5 h-3.5 shrink-0" />
                  <span className="truncate">{file}</span>
                </button>
              ))}
            </div>
          )}

          {/* /Slash Command Popup */}
          {slashMatches.length > 0 && (
            <div
              className="absolute bottom-full left-0 right-0 mb-2 rounded-2xl border p-1.5 shadow-xl z-20"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              {slashMatches.map((item) => (
                <button
                  key={item.cmd}
                  type="button"
                  onClick={() => setInput(`${item.cmd} `)}
                  className="w-full flex items-center justify-between px-3 py-2 rounded-xl text-xs hover:bg-white/5 text-left"
                >
                  <span className="font-mono font-semibold">{item.cmd}</span>
                  <span style={{ color: 'var(--text-secondary)' }}>{item.desc}</span>
                </button>
              ))}
            </div>
          )}

          <div
            className="rounded-2xl border p-2.5 space-y-2"
            style={{
              backgroundColor: 'var(--bg-surface-low)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            {/* Attached skill / images */}
            {(attachedSkill || attachedImages.length > 0) && (
              <div className="flex flex-wrap gap-2 px-1">
                {attachedSkill && (
                  <span
                    className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs"
                    style={{
                      backgroundColor: 'var(--accent-container)',
                      color: 'var(--accent-on-container)',
                    }}
                  >
                    <span>/{attachedSkill}</span>
                    <button type="button" onClick={() => setAttachedSkill(undefined)}>
                      <X className="w-3 h-3" />
                    </button>
                  </span>
                )}
                {attachedImages.map((img, i) => (
                  <span
                    key={i}
                    className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs border"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    <span className="truncate max-w-[140px]">{img.name}</span>
                    <button
                      type="button"
                      onClick={() =>
                        setAttachedImages((prev) => prev.filter((_, idx) => idx !== i))
                      }
                    >
                      <X className="w-3 h-3" />
                    </button>
                  </span>
                ))}
              </div>
            )}

            <textarea
              rows={2}
              value={input}
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && !e.shiftKey) {
                  e.preventDefault();
                  void handleSend();
                }
              }}
              placeholder={`Message AndroidHarness (${currentMode === 'PLAN' ? 'Plan mode' : 'Build mode'}) · type @ for files or / for commands`}
              className="w-full resize-none bg-transparent px-2 py-1 text-sm outline-none"
            />

            <div className="flex items-center justify-between gap-2 pt-1">
              <div className="flex items-center gap-1.5 flex-wrap">
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="image/*"
                  onChange={handleFileAttach}
                  className="hidden"
                />
                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  className="p-2 rounded-xl hover:bg-white/5"
                  title="Attach image"
                >
                  <Paperclip className="w-4 h-4" />
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const SpeechAPI = (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition;
                    if (!SpeechAPI) {
                      alert('Speech recognition is not supported in this browser.');
                      return;
                    }
                    const recognition = new SpeechAPI();
                    recognition.continuous = false;
                    recognition.interimResults = true;
                    recognition.lang = 'en-US';
                    recognition.onresult = (event: any) => {
                      let text = '';
                      for (let i = event.resultIndex; i < event.results.length; ++i) {
                        text += event.results[i][0].transcript;
                      }
                      setInput(text);
                    };
                    recognition.start();
                  }}
                  className="p-2 rounded-xl hover:bg-white/5 transition-colors"
                  title="Voice command (Speech-to-text)"
                >
                  <Mic className="w-4 h-4" />
                </button>
                <button
                  type="button"
                  onClick={() => setShowSkillsModal(true)}
                  className="px-2.5 py-1.5 rounded-xl border text-xs font-medium hover:bg-white/5"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  Skills
                </button>

                {/* Build / Plan segmented toggle */}
                <div
                  className="flex items-center p-0.5 rounded-xl border text-xs"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  {(['BUILD', 'PLAN'] as AgentMode[]).map((m) => (
                    <button
                      key={m}
                      type="button"
                      onClick={() => handleModeChange(m)}
                      className="px-2.5 py-1 rounded-lg font-medium transition-colors"
                      style={
                        currentMode === m
                          ? {
                              backgroundColor: 'var(--accent-primary)',
                              color: 'var(--accent-on-primary)',
                            }
                          : { color: 'var(--text-secondary)' }
                      }
                    >
                      {m === 'BUILD' ? 'Build' : 'Plan'}
                    </button>
                  ))}
                </div>

                {/* Thinking Level */}
                <select
                  value={settings.thinkingLevel}
                  onChange={(e) =>
                    updateSettings({ thinkingLevel: e.target.value as ThinkingLevel })
                  }
                  aria-label="Thinking level"
                  className="px-2 py-1.5 rounded-xl border text-xs bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <option value="OFF">Think: Off</option>
                  <option value="LOW">Think: Low</option>
                  <option value="MEDIUM">Think: Med</option>
                  <option value="HIGH">Think: High</option>
                </select>
              </div>

              {isRunning && activeSession ? (
                <button
                  type="button"
                  onClick={() => stopRun(activeSession.id)}
                  className="p-2.5 rounded-xl"
                  style={{
                    backgroundColor: 'var(--status-error)',
                    color: '#fff',
                  }}
                  aria-label="Stop generation"
                >
                  <Square className="w-4 h-4 fill-current" />
                </button>
              ) : (
                <button
                  type="button"
                  onClick={() => void handleSend()}
                  disabled={!input.trim() && attachedImages.length === 0}
                  className="p-2.5 rounded-xl disabled:opacity-40 transition-opacity"
                  style={{
                    backgroundColor: 'var(--accent-primary)',
                    color: 'var(--accent-on-primary)',
                  }}
                  aria-label="Send message"
                >
                  <ArrowUp className="w-4 h-4" />
                </button>
              )}
            </div>
          </div>
        </div>
      </div>

      {/* Model Picker Modal */}
      {showModelModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-md rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-base font-semibold">Select Model</h3>
              <button type="button" onClick={() => setShowModelModal(false)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="space-y-3 max-h-80 overflow-y-auto">
              {providers.map((prov) => (
                <div key={prov.id} className="space-y-1.5">
                  <div className="flex items-center justify-between text-xs font-semibold">
                    <span>{prov.name}</span>
                    <span style={{ color: prov.isConnected ? 'var(--status-success)' : 'var(--text-secondary)' }}>
                      {prov.isConnected ? 'Connected' : 'Needs key'}
                    </span>
                  </div>
                  <div className="space-y-1">
                    {prov.availableModels.map((m) => {
                      const active =
                        settings.activeProviderId === prov.id &&
                        settings.activeModel === m;
                      return (
                        <button
                          key={m}
                          type="button"
                          onClick={() => {
                            updateSettings({
                              activeProviderId: prov.id,
                              activeModel: m,
                            });
                            setShowModelModal(false);
                          }}
                          className="w-full flex items-center justify-between px-3 py-2 rounded-xl border text-xs text-left"
                          style={{
                            backgroundColor: active
                              ? 'var(--accent-container)'
                              : 'var(--bg-surface-low)',
                            borderColor: 'var(--border-hairline)',
                          }}
                        >
                          <span className="font-mono">{m}</span>
                          {active && <Check className="w-3.5 h-3.5" />}
                        </button>
                      );
                    })}
                  </div>
                </div>
              ))}
            </div>
            <button
              type="button"
              onClick={() => {
                setShowModelModal(false);
                navigate({ route: 'providers' });
              }}
              className="w-full py-2 rounded-xl border text-xs font-medium"
              style={{ borderColor: 'var(--border-hairline)' }}
            >
              Configure Provider Keys
            </button>
          </div>
        </div>
      )}

      {/* Skills Picker Modal */}
      {showSkillsModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-md rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-base font-semibold">Attach Skill</h3>
              <button type="button" onClick={() => setShowSkillsModal(false)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="space-y-2 max-h-72 overflow-y-auto">
              {skills
                .filter((s) => s.enabled)
                .map((s) => (
                  <button
                    key={s.id}
                    type="button"
                    onClick={() => {
                      setAttachedSkill(s.name);
                      setShowSkillsModal(false);
                    }}
                    className="w-full text-left p-3 rounded-xl border hover:opacity-90"
                    style={{
                      backgroundColor: 'var(--bg-surface-low)',
                      borderColor: 'var(--border-hairline)',
                    }}
                  >
                    <div className="text-xs font-semibold font-mono">/{s.name}</div>
                    <div className="text-xs mt-0.5" style={{ color: 'var(--text-secondary)' }}>
                      {s.description}
                    </div>
                  </button>
                ))}
            </div>
            <button
              type="button"
              onClick={() => {
                setShowSkillsModal(false);
                navigate({ route: 'skills' });
              }}
              className="w-full py-2 rounded-xl border text-xs font-medium"
              style={{ borderColor: 'var(--border-hairline)' }}
            >
              Manage Skills Library
            </button>
          </div>
        </div>
      )}

      {/* Context Panel Modal */}
      {showContextModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-sm rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-base font-semibold">Session Context</h3>
              <button type="button" onClick={() => setShowContextModal(false)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="space-y-2 text-xs">
              <div className="flex justify-between">
                <span style={{ color: 'var(--text-secondary)' }}>Input tokens</span>
                <span className="font-mono tabular-nums">{totalSessionTokens.input}</span>
              </div>
              <div className="flex justify-between">
                <span style={{ color: 'var(--text-secondary)' }}>Output tokens</span>
                <span className="font-mono tabular-nums">{totalSessionTokens.output}</span>
              </div>
              <div className="flex justify-between">
                <span style={{ color: 'var(--text-secondary)' }}>Context limit</span>
                <span className="font-mono tabular-nums">
                  {formatTokenCount(settings.contextLimitTokens)}
                </span>
              </div>
              <div className="flex justify-between">
                <span style={{ color: 'var(--text-secondary)' }}>Workspace files</span>
                <span className="font-mono tabular-nums">{workspaceFiles.length}</span>
              </div>
            </div>
            {activeSession && activeSession.messages.length > 4 && (
              <button
                type="button"
                onClick={() => {
                  compactSession(activeSession.id);
                  setShowContextModal(false);
                }}
                className="w-full py-2 rounded-xl text-xs font-medium"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Compact Session History
              </button>
            )}
          </div>
        </div>
      )}

      {/* Local Browser Modal */}
      {showPreviewModal && (
        <LocalBrowserModal
          workspace={activeWorkspace}
          onClose={() => setShowPreviewModal(false)}
          onSendUrlToChat={(url) =>
            setInput((prev) => (prev.trim() ? `${prev.trim()} ${url}` : `Inspect ${url}`))
          }
        />
      )}
    </div>
  );
};
