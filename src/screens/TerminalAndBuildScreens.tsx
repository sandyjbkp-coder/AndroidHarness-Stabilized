import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  CheckCircle2,
  Hammer,
  Pencil,
  Play,
  Plus,
  Send,
  Shield,
  Terminal as TerminalIcon,
  Trash2,
  Wrench,
  X,
  XCircle,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { executeWorkspaceCommand } from '../services/agentEngine';
import { BuildCommand } from '../types/harness';
import { formatDuration } from '../utils/diff';

export const TerminalScreen: React.FC = () => {
  const {
    terminal,
    runTerminalCommand,
    clearTerminal,
    togglePrivilegedTerminal,
    activeWorkspace,
    goBack,
  } = useHarness();
  const [cmd, setCmd] = useState('');
  const [histIdx, setHistIdx] = useState(-1);
  const bottomRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [terminal.lines.length]);

  const submit = () => {
    if (!cmd.trim()) return;
    runTerminalCommand(cmd);
    setCmd('');
    setHistIdx(-1);
  };

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center justify-between gap-3 px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
            <ArrowLeft className="w-5 h-5" />
          </button>
          <div className="min-w-0">
            <h1 className="text-sm font-semibold">Terminal</h1>
            <div className="text-xs truncate" style={{ color: 'var(--text-secondary)' }}>
              {activeWorkspace.kind === 'SSH'
                ? 'SSH workspace'
                : terminal.privileged
                  ? 'Root (uid 0)'
                  : 'App user'}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={togglePrivilegedTerminal}
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl border text-xs font-medium"
            style={{
              backgroundColor: terminal.privileged
                ? 'var(--accent-container)'
                : 'transparent',
              borderColor: 'var(--border-hairline)',
            }}
            title="Toggle privileged mode"
          >
            <Shield className="w-3.5 h-3.5" />
            <span>{terminal.privileged ? 'Root' : 'User'}</span>
          </button>
          <button
            type="button"
            onClick={clearTerminal}
            className="p-2 rounded-xl hover:bg-white/5"
            title="Clear output"
          >
            <Trash2 className="w-4 h-4" />
          </button>
        </div>
      </header>

      <div
        className="flex-1 overflow-y-auto p-4 font-mono text-xs space-y-1"
        style={{ backgroundColor: 'var(--bg-surface-low)' }}
      >
        {terminal.lines.map((line, idx) => (
          <div
            key={idx}
            className="whitespace-pre-wrap break-all leading-5"
            style={
              line.startsWith('$ ') || line.startsWith('# ')
                ? { color: 'var(--accent-primary)', fontWeight: 600 }
                : undefined
            }
          >
            {line}
          </div>
        ))}
        <div ref={bottomRef} />
      </div>

      <div className="px-4 py-2 border-t space-y-2 shrink-0" style={{ borderColor: 'var(--border-hairline)' }}>
        <div className="text-[11px] font-mono truncate" style={{ color: 'var(--text-secondary)' }}>
          {terminal.cwd}
        </div>
        <div
          className="flex items-center gap-2 px-3 py-2 rounded-2xl border"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <span className="font-mono text-xs font-semibold" style={{ color: 'var(--accent-primary)' }}>
            {terminal.privileged ? '#' : '$'}
          </span>
          <input
            type="text"
            value={cmd}
            onChange={(e) => setCmd(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                e.preventDefault();
                submit();
              } else if (e.key === 'ArrowUp' && terminal.history.length > 0) {
                e.preventDefault();
                const nextIdx = histIdx < 0 ? terminal.history.length - 1 : Math.max(0, histIdx - 1);
                setHistIdx(nextIdx);
                setCmd(terminal.history[nextIdx]);
              } else if (e.key === 'ArrowDown' && histIdx >= 0) {
                e.preventDefault();
                if (histIdx >= terminal.history.length - 1) {
                  setHistIdx(-1);
                  setCmd('');
                } else {
                  const nextIdx = histIdx + 1;
                  setHistIdx(nextIdx);
                  setCmd(terminal.history[nextIdx]);
                }
              }
            }}
            placeholder="command… (try ls, git status, npm run build, help)"
            className="flex-1 bg-transparent font-mono text-xs outline-none"
          />
          <button
            type="button"
            onClick={submit}
            className="p-1.5 rounded-xl"
            style={{
              backgroundColor: 'var(--accent-primary)',
              color: 'var(--accent-on-primary)',
            }}
            aria-label="Run command"
          >
            <Send className="w-3.5 h-3.5" />
          </button>
        </div>
      </div>
    </div>
  );
};

export const BuildTestScreen: React.FC = () => {
  const {
    activeWorkspace,
    buildCommands,
    saveBuildCommand,
    deleteBuildCommand,
    navigate,
    sendMessage,
    goBack,
  } = useHarness();

  const workspaceCommands = useMemo(
    () => buildCommands.filter((c) => c.workspaceId === activeWorkspace.id),
    [buildCommands, activeWorkspace.id],
  );

  const [activeCommand, setActiveCommand] = useState<BuildCommand | null>(null);
  const [status, setStatus] = useState<'IDLE' | 'RUNNING' | 'PASSED' | 'FAILED'>('IDLE');
  const [exitCode, setExitCode] = useState<number | null>(null);
  const [elapsedMs, setElapsedMs] = useState(0);
  const [outputLines, setOutputLines] = useState<string[]>([]);
  const [editingCmd, setEditingCmd] = useState<Partial<BuildCommand> | null>(null);

  const parsedErrors = useMemo(() => {
    const errs: { path: string; line: number; text: string }[] = [];
    for (const line of outputLines) {
      const match = line.match(/^([^\s:]+):(\d+):?\d*\s*-\s*(.+)$/);
      if (match) {
        errs.push({
          path: match[1],
          line: parseInt(match[2], 10) || 1,
          text: match[3],
        });
      }
    }
    return errs;
  }, [outputLines]);

  const runCommand = async (cmd: BuildCommand) => {
    setActiveCommand(cmd);
    setStatus('RUNNING');
    setOutputLines([`$ cd ${activeWorkspace.displayPath} && ${cmd.command}`]);
    const t0 = performance.now();
    await new Promise((r) => setTimeout(r, 280));
    const res = executeWorkspaceCommand(cmd.command, activeWorkspace);
    const dt = Math.round(performance.now() - t0);
    setElapsedMs(dt);
    setExitCode(res.exitCode);
    setOutputLines((prev) => [...prev, ...res.lines]);
    setStatus(res.exitCode === 0 ? 'PASSED' : 'FAILED');
  };

  const fixWithAgent = async () => {
    const errorSummary = outputLines.slice(-10).join('\n');
    await sendMessage({
      text: `Fix the build/test failure for "${activeCommand?.name || 'command'}":\n\n\`\`\`\n${errorSummary}\n\`\`\``,
      mode: 'BUILD',
      overrideSessionId: null,
    });
  };

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center justify-between gap-3 px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
            <ArrowLeft className="w-5 h-5" />
          </button>
          <div>
            <h1 className="text-sm font-semibold">Build & Test</h1>
            <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
              {activeWorkspace.name} · Project checks
            </div>
          </div>
        </div>
        <button
          type="button"
          onClick={() => navigate({ route: 'terminal' })}
          className="p-2 rounded-xl border hover:bg-white/5"
          style={{ borderColor: 'var(--border-hairline)' }}
          title="Open terminal"
        >
          <TerminalIcon className="w-4 h-4" />
        </button>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-4">
        {/* Run Status Hero Card */}
        <div
          className="rounded-2xl border p-4 flex flex-wrap items-center justify-between gap-4"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-center gap-3">
            {status === 'PASSED' ? (
              <CheckCircle2 className="w-7 h-7" style={{ color: 'var(--status-success)' }} />
            ) : status === 'FAILED' ? (
              <XCircle className="w-7 h-7" style={{ color: 'var(--status-error)' }} />
            ) : (
              <Hammer className="w-7 h-7" style={{ color: 'var(--accent-primary)' }} />
            )}
            <div>
              <div className="text-sm font-semibold">
                {activeCommand ? `${activeCommand.name} · ${status}` : 'Ready to run checks'}
              </div>
              <div className="text-xs font-mono tabular-nums" style={{ color: 'var(--text-secondary)' }}>
                {workspaceCommands.length} saved commands · Exit {exitCode ?? '—'} ·{' '}
                {formatDuration(elapsedMs)} · {parsedErrors.length} error(s)
              </div>
            </div>
          </div>
          {status === 'FAILED' && (
            <button
              type="button"
              onClick={() => void fixWithAgent()}
              className="flex items-center gap-1.5 px-4 py-2 rounded-xl text-xs font-medium"
              style={{
                backgroundColor: 'var(--accent-primary)',
                color: 'var(--accent-on-primary)',
              }}
            >
              <Wrench className="w-3.5 h-3.5" />
              <span>Fix with Agent</span>
            </button>
          )}
        </div>

        {/* Saved Commands */}
        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <h2 className="text-xs font-semibold">Saved Commands</h2>
            <button
              type="button"
              onClick={() =>
                setEditingCmd({ workspaceId: activeWorkspace.id, name: '', command: '' })
              }
              className="flex items-center gap-1 px-3 py-1.5 rounded-xl border text-xs font-medium"
              style={{ borderColor: 'var(--border-hairline)' }}
            >
              <Plus className="w-3.5 h-3.5" />
              <span>Add Command</span>
            </button>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
            {workspaceCommands.map((c) => (
              <div
                key={c.id}
                className="rounded-2xl border p-3.5 flex items-center justify-between gap-3"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div className="min-w-0">
                  <div className="text-xs font-semibold truncate">{c.name}</div>
                  <div className="text-[11px] font-mono truncate" style={{ color: 'var(--text-secondary)' }}>
                    {c.command}
                  </div>
                </div>
                <div className="flex items-center gap-1.5 shrink-0">
                  <button
                    type="button"
                    onClick={() => void runCommand(c)}
                    className="flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-medium"
                    style={{
                      backgroundColor: 'var(--accent-primary)',
                      color: 'var(--accent-on-primary)',
                    }}
                  >
                    <Play className="w-3 h-3" />
                    <span>Run</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setEditingCmd(c)}
                    className="p-1.5 rounded-lg hover:bg-white/10"
                    title="Edit command"
                  >
                    <Pencil className="w-3.5 h-3.5" />
                  </button>
                  <button
                    type="button"
                    onClick={() => deleteBuildCommand(c.id)}
                    className="p-1.5 rounded-lg hover:bg-white/10"
                    title="Delete command"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>
              </div>
            ))}
          </div>
        </div>

        {/* Parsed Errors */}
        {parsedErrors.length > 0 && (
          <div className="space-y-2">
            <h2 className="text-xs font-semibold">Detected Errors</h2>
            <div className="space-y-1.5">
              {parsedErrors.map((err, i) => (
                <button
                  key={i}
                  type="button"
                  onClick={() =>
                    navigate({ route: 'viewer', viewerPath: err.path, viewerLine: err.line })
                  }
                  className="w-full text-left p-3 rounded-xl border text-xs"
                  style={{
                    borderColor: 'var(--status-error)',
                    backgroundColor: 'rgba(186, 26, 26, 0.08)',
                  }}
                >
                  <div className="font-mono font-semibold">
                    {err.path}:{err.line}
                  </div>
                  <div className="mt-0.5 opacity-90">{err.text}</div>
                </button>
              ))}
            </div>
          </div>
        )}

        {/* Output Log */}
        {outputLines.length > 0 && (
          <div
            className="rounded-2xl border p-4 font-mono text-xs space-y-1 overflow-x-auto"
            style={{
              backgroundColor: 'var(--bg-surface-low)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            {outputLines.map((line, i) => (
              <div key={i} className="whitespace-pre-wrap leading-5">
                {line}
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Add Command Modal */}
      {editingCmd && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-sm rounded-2xl border p-5 space-y-3"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-sm font-semibold">Add Build / Test Command</h3>
              <button type="button" onClick={() => setEditingCmd(null)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <input
              type="text"
              placeholder="Label (e.g. Run Integration Suite)"
              value={editingCmd.name || ''}
              onChange={(e) => setEditingCmd({ ...editingCmd, name: e.target.value })}
              className="w-full px-3 py-2 rounded-xl border text-xs bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <input
              type="text"
              placeholder="Command (e.g. npm test)"
              value={editingCmd.command || ''}
              onChange={(e) => setEditingCmd({ ...editingCmd, command: e.target.value })}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setEditingCmd(null)}
                className="px-4 py-2 rounded-xl text-xs"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={!editingCmd.name?.trim() || !editingCmd.command?.trim()}
                onClick={() => {
                  saveBuildCommand({
                    id: editingCmd.id,
                    workspaceId: activeWorkspace.id,
                    name: editingCmd.name!.trim(),
                    command: editingCmd.command!.trim(),
                  });
                  setEditingCmd(null);
                }}
                className="px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Save
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
