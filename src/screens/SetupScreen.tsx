import React from 'react';
import { Check, Cpu, Folder, Palette } from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { ThemeMode } from '../types/harness';
import { HarnessMark } from '../components/HarnessMark';

export const SetupScreen: React.FC = () => {
  const {
    settings,
    updateSettings,
    providers,
    workspaces,
    activeWorkspace,
    switchWorkspace,
    navigate,
  } = useHarness();

  const finishSetup = () => {
    updateSettings({ onboardingDone: true });
    navigate({ route: 'chat', sessionId: settings.lastActiveSessionId });
  };

  return (
    <div className="h-full overflow-y-auto p-6 flex items-center justify-center">
      <div
        className="w-full max-w-xl rounded-2xl border p-6 space-y-6"
        style={{
          backgroundColor: 'var(--bg-surface-container)',
          borderColor: 'var(--border-hairline)',
        }}
      >
        <div className="flex items-center gap-3.5">
          <HarnessMark size={44} />
          <div>
            <h1 className="text-xl font-semibold">Welcome to AndroidHarness</h1>
            <p className="text-xs" style={{ color: 'var(--text-secondary)' }}>
              Workspace agent, developer terminal, automation & marketing intelligence
            </p>
          </div>
        </div>

        {/* Theme selection */}
        <div className="space-y-2">
          <div className="flex items-center gap-2 text-xs font-semibold">
            <Palette className="w-4 h-4" />
            <span>Appearance</span>
          </div>
          <div className="grid grid-cols-4 gap-2">
            {(['AMOLED', 'DARK', 'LIGHT', 'SYSTEM'] as ThemeMode[]).map((m) => (
              <button
                key={m}
                type="button"
                onClick={() => updateSettings({ themeMode: m })}
                className="py-2.5 px-3 rounded-xl border text-xs font-medium"
                style={{
                  backgroundColor:
                    settings.themeMode === m
                      ? 'var(--accent-container)'
                      : 'var(--bg-surface-low)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                {m}
              </button>
            ))}
          </div>
        </div>

        {/* Provider */}
        <div className="space-y-2">
          <div className="flex items-center justify-between text-xs font-semibold">
            <span className="flex items-center gap-2">
              <Cpu className="w-4 h-4" />
              <span>Model Provider</span>
            </span>
            <button
              type="button"
              onClick={() => navigate({ route: 'providers' })}
              className="underline"
              style={{ color: 'var(--accent-primary)' }}
            >
              Configure keys
            </button>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
            {providers.map((p) => (
              <button
                key={p.id}
                type="button"
                onClick={() =>
                  updateSettings({ activeProviderId: p.id, activeModel: p.model })
                }
                className="flex items-center justify-between p-3 rounded-xl border text-left text-xs"
                style={{
                  backgroundColor:
                    settings.activeProviderId === p.id
                      ? 'var(--accent-container)'
                      : 'var(--bg-surface-low)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div>
                  <div className="font-semibold">{p.name}</div>
                  <div className="opacity-75 font-mono text-[11px]">{p.model}</div>
                </div>
                {settings.activeProviderId === p.id && <Check className="w-4 h-4" />}
              </button>
            ))}
          </div>
        </div>

        {/* Workspace */}
        <div className="space-y-2">
          <div className="flex items-center gap-2 text-xs font-semibold">
            <Folder className="w-4 h-4" />
            <span>Active Workspace</span>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
            {workspaces.map((ws) => (
              <button
                key={ws.id}
                type="button"
                onClick={() => switchWorkspace(ws.id)}
                className="flex items-center justify-between p-3 rounded-xl border text-left text-xs"
                style={{
                  backgroundColor:
                    activeWorkspace.id === ws.id
                      ? 'var(--accent-container)'
                      : 'var(--bg-surface-low)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div className="min-w-0">
                  <div className="font-semibold truncate">{ws.name}</div>
                  <div className="opacity-75 truncate">{ws.kindLabel}</div>
                </div>
                {activeWorkspace.id === ws.id && <Check className="w-4 h-4" />}
              </button>
            ))}
          </div>
        </div>

        <div className="flex items-center justify-end gap-3 pt-2">
          <button
            type="button"
            onClick={finishSetup}
            className="px-4 py-2 rounded-xl border text-xs font-medium"
            style={{ borderColor: 'var(--border-hairline)' }}
          >
            Skip
          </button>
          <button
            type="button"
            onClick={finishSetup}
            className="px-5 py-2.5 rounded-xl text-xs font-semibold"
            style={{
              backgroundColor: 'var(--accent-primary)',
              color: 'var(--accent-on-primary)',
            }}
          >
            Start Harness
          </button>
        </div>
      </div>
    </div>
  );
};
