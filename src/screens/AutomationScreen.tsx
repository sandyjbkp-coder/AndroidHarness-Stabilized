import React, { useState } from 'react';
import {
  ArrowLeft,
  ExternalLink,
  History,
  Pencil,
  Play,
  Plus,
  Trash2,
  Workflow,
  X,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { AutomationSchedule, AutomationTask } from '../types/harness';
import { formatDuration, formatRelativeTime } from '../utils/diff';

export const AutomationScreen: React.FC = () => {
  const {
    automations,
    automationHistory,
    activeWorkspace,
    saveAutomation,
    deleteAutomation,
    runAutomationNow,
    openChat,
    goBack,
  } = useHarness();

  const [tab, setTab] = useState<'tasks' | 'history'>('tasks');
  const [editing, setEditing] = useState<Partial<AutomationTask> | null>(null);

  const scheduledCount = automations.filter(
    (a) => a.enabled && a.schedule !== 'MANUAL',
  ).length;

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center gap-3 px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
          <ArrowLeft className="w-5 h-5" />
        </button>
        <div>
          <h1 className="text-sm font-semibold">Automation</h1>
          <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
            Run agent tasks on your schedule
          </div>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-4">
        {/* Summary Card */}
        <div
          className="rounded-2xl border p-4 flex flex-wrap items-center justify-between gap-4"
          style={{
            backgroundColor: 'var(--bg-surface-low)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div>
            <div className="text-sm font-semibold">{activeWorkspace.name}</div>
            <div className="text-xs tabular-nums mt-0.5" style={{ color: 'var(--text-secondary)' }}>
              {automations.length} tasks · {scheduledCount} scheduled · {automationHistory.length} runs
            </div>
          </div>
          <button
            type="button"
            onClick={() =>
              setEditing({
                title: '',
                prompt: '',
                checkCommand: '',
                projectId: activeWorkspace.id,
                projectName: activeWorkspace.name,
                schedule: 'MANUAL',
                hour: 9,
                minute: 0,
                enabled: true,
              })
            }
            className="flex items-center gap-1.5 px-4 py-2 rounded-xl text-xs font-medium"
            style={{
              backgroundColor: 'var(--accent-primary)',
              color: 'var(--accent-on-primary)',
            }}
          >
            <Plus className="w-4 h-4" />
            <span>New Task</span>
          </button>
        </div>

        {/* Segmented Toggle */}
        <div
          className="grid grid-cols-2 p-1 rounded-xl border"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <button
            type="button"
            onClick={() => setTab('tasks')}
            className="flex items-center justify-center gap-2 py-2 rounded-lg text-xs font-medium"
            style={
              tab === 'tasks'
                ? {
                    backgroundColor: 'var(--accent-primary)',
                    color: 'var(--accent-on-primary)',
                  }
                : { color: 'var(--text-secondary)' }
            }
          >
            <Workflow className="w-3.5 h-3.5" />
            <span>Tasks</span>
          </button>
          <button
            type="button"
            onClick={() => setTab('history')}
            className="flex items-center justify-center gap-2 py-2 rounded-lg text-xs font-medium"
            style={
              tab === 'history'
                ? {
                    backgroundColor: 'var(--accent-primary)',
                    color: 'var(--accent-on-primary)',
                  }
                : { color: 'var(--text-secondary)' }
            }
          >
            <History className="w-3.5 h-3.5" />
            <span>History</span>
          </button>
        </div>

        {tab === 'tasks' ? (
          <div className="space-y-3">
            {automations.map((task) => (
              <div
                key={task.id}
                className="rounded-2xl border p-4 space-y-2.5"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold">{task.title}</div>
                    <div className="text-xs mt-0.5" style={{ color: 'var(--text-secondary)' }}>
                      {task.projectName} · {task.schedule}
                      {task.schedule === 'DAILY'
                        ? ` at ${String(task.hour).padStart(2, '0')}:${String(task.minute).padStart(2, '0')}`
                        : ''}
                      {' · '}Status: {task.status}
                    </div>
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    <button
                      type="button"
                      onClick={() =>
                        saveAutomation({
                          ...task,
                          enabled: !task.enabled,
                        })
                      }
                      className="px-2.5 py-1.5 rounded-xl border text-[11px] font-medium"
                      style={{
                        borderColor: 'var(--border-hairline)',
                        color: task.enabled ? 'var(--status-success)' : 'var(--text-secondary)',
                      }}
                      title={task.enabled ? 'Disable schedule' : 'Enable schedule'}
                    >
                      {task.enabled ? 'Enabled' : 'Paused'}
                    </button>
                    <button
                      type="button"
                      onClick={() => void runAutomationNow(task.id)}
                      disabled={task.status === 'RUNNING'}
                      className="flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-medium disabled:opacity-50"
                      style={{
                        backgroundColor: 'var(--accent-primary)',
                        color: 'var(--accent-on-primary)',
                      }}
                    >
                      <Play className="w-3.5 h-3.5" />
                      <span>{task.status === 'RUNNING' ? 'Running' : 'Run'}</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => setEditing(task)}
                      className="p-1.5 rounded-lg hover:bg-white/10"
                      title="Edit task"
                    >
                      <Pencil className="w-3.5 h-3.5" />
                    </button>
                    <button
                      type="button"
                      onClick={() => deleteAutomation(task.id)}
                      className="p-1.5 rounded-lg hover:bg-white/10"
                      title="Delete task"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>
                <p className="text-xs leading-relaxed" style={{ color: 'var(--text-secondary)' }}>
                  {task.prompt}
                </p>
                {task.lastSessionId && (
                  <button
                    type="button"
                    onClick={() => openChat(task.lastSessionId!)}
                    className="inline-flex items-center gap-1 text-xs underline"
                    style={{ color: 'var(--accent-primary)' }}
                  >
                    <span>Open last run chat</span>
                    <ExternalLink className="w-3 h-3" />
                  </button>
                )}
              </div>
            ))}
          </div>
        ) : (
          <div className="space-y-2.5">
            {automationHistory.map((entry) => (
              <div
                key={entry.id}
                className="rounded-2xl border p-4 flex items-center justify-between gap-3"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div className="min-w-0">
                  <div className="text-xs font-semibold">{entry.taskTitle}</div>
                  <div className="text-[11px] mt-0.5" style={{ color: 'var(--text-secondary)' }}>
                    {entry.status} · {formatDuration(entry.durationMs)} ·{' '}
                    {formatRelativeTime(entry.startedAt)}
                  </div>
                  <div className="text-xs mt-1">{entry.summary}</div>
                </div>
                {entry.sessionId && (
                  <button
                    type="button"
                    onClick={() => openChat(entry.sessionId!)}
                    className="px-3 py-1.5 rounded-xl border text-xs shrink-0"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    View Chat
                  </button>
                )}
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Create / Edit Task Modal */}
      {editing && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-md rounded-2xl border p-5 space-y-3"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-sm font-semibold">
                {editing.id ? 'Edit Automation Task' : 'New Automation Task'}
              </h3>
              <button type="button" onClick={() => setEditing(null)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <input
              type="text"
              placeholder="Task title"
              value={editing.title || ''}
              onChange={(e) => setEditing({ ...editing, title: e.target.value })}
              className="w-full px-3 py-2 rounded-xl border text-xs bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <textarea
              rows={3}
              placeholder="Agent prompt"
              value={editing.prompt || ''}
              onChange={(e) => setEditing({ ...editing, prompt: e.target.value })}
              className="w-full px-3 py-2 rounded-xl border text-xs bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <input
              type="text"
              placeholder="Optional check command (e.g. npm run build)"
              value={editing.checkCommand || ''}
              onChange={(e) => setEditing({ ...editing, checkCommand: e.target.value })}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <div className="flex gap-2">
              <select
                value={editing.schedule || 'MANUAL'}
                onChange={(e) =>
                  setEditing({ ...editing, schedule: e.target.value as AutomationSchedule })
                }
                className="flex-1 px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <option value="MANUAL">Manual</option>
                <option value="DAILY">Daily</option>
                <option value="ONCE">Once</option>
                <option value="INTERVAL">Interval</option>
              </select>
              {editing.schedule === 'DAILY' && (
                <div className="flex items-center gap-1 text-xs">
                  <input
                    type="number"
                    min={0}
                    max={23}
                    value={editing.hour ?? 9}
                    onChange={(e) =>
                      setEditing({ ...editing, hour: Number(e.target.value) })
                    }
                    className="w-14 px-2 py-2 rounded-xl border bg-transparent text-center"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                  <span>:</span>
                  <input
                    type="number"
                    min={0}
                    max={59}
                    value={editing.minute ?? 0}
                    onChange={(e) =>
                      setEditing({ ...editing, minute: Number(e.target.value) })
                    }
                    className="w-14 px-2 py-2 rounded-xl border bg-transparent text-center"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
              )}
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setEditing(null)}
                className="px-4 py-2 rounded-xl text-xs"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={!editing.title?.trim() || !editing.prompt?.trim()}
                onClick={() => {
                  saveAutomation({
                    id: editing.id,
                    title: editing.title!.trim(),
                    prompt: editing.prompt!.trim(),
                    checkCommand: editing.checkCommand?.trim() || undefined,
                    projectId: activeWorkspace.id,
                    projectName: activeWorkspace.name,
                    schedule: editing.schedule || 'MANUAL',
                    hour: editing.hour ?? 9,
                    minute: editing.minute ?? 0,
                    enabled: true,
                  });
                  setEditing(null);
                }}
                className="px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Save Task
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
