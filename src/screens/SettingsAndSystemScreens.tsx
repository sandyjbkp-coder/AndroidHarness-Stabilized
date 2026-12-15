import React, { useMemo, useState } from 'react';
import {
  ArrowLeft,
  BarChart3,
  Bot,
  Check,
  Cloud,
  Cpu,
  Download,
  HelpCircle,
  Key,
  Layers,
  Megaphone,
  MessageSquare,
  Mic,
  Palette,
  Plus,
  Search,
   Shield,
  Sparkles,
  Terminal,
  Trash2,
  Upload,
  Workflow,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { PermissionMode, ProviderKind, ThemeMode, ThinkingLevel } from '../types/harness';
import { formatDuration, formatTokenCount } from '../utils/diff';

export const ProvidersScreen: React.FC = () => {
  const {
    providers,
    settings,
    updateSettings,
    updateProvider,
    addCustomProvider,
    deleteProvider,
    goBack,
  } = useHarness();

  const [adding, setAdding] = useState(false);
  const [name, setName] = useState('');
  const [baseUrl, setBaseUrl] = useState('https://api.openai.com/v1');
  const [model, setModel] = useState('');
  const [apiKey, setApiKey] = useState('');

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center justify-between px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <div className="flex items-center gap-3">
          <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
            <ArrowLeft className="w-5 h-5" />
          </button>
          <div>
            <h1 className="text-sm font-semibold">Model Providers</h1>
            <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
              Active: {settings.activeModel}
            </div>
          </div>
        </div>
        <button
          type="button"
          onClick={() => setAdding(!adding)}
          className="flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-medium"
          style={{
            backgroundColor: 'var(--accent-primary)',
            color: 'var(--accent-on-primary)',
          }}
        >
          <Plus className="w-3.5 h-3.5" />
          <span>Custom</span>
        </button>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-3">
        {adding && (
          <div
            className="rounded-2xl border p-4 space-y-2.5"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="text-xs font-semibold">Add OpenAI-Compatible Provider</div>
            <input
              type="text"
              placeholder="Provider Name (e.g. Groq / OpenRouter)"
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <input
              type="text"
              placeholder="Base URL"
              value={baseUrl}
              onChange={(e) => setBaseUrl(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <input
              type="text"
              placeholder="Model ID"
              value={model}
              onChange={(e) => setModel(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <input
              type="password"
              placeholder="API Key"
              value={apiKey}
              onChange={(e) => setApiKey(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <button
              type="button"
              disabled={!name.trim() || !model.trim()}
              onClick={() => {
                addCustomProvider({
                  name: name.trim(),
                  kind: 'OPENAI_COMPAT' as ProviderKind,
                  baseUrl: baseUrl.trim(),
                  model: model.trim(),
                  availableModels: [model.trim()],
                  apiKey: apiKey.trim(),
                  isConnected: apiKey.trim().length > 0,
                });
                setAdding(false);
                setName('');
                setModel('');
                setApiKey('');
              }}
              className="px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
              style={{
                backgroundColor: 'var(--accent-primary)',
                color: 'var(--accent-on-primary)',
              }}
            >
              Add Provider
            </button>
          </div>
        )}

        {providers.map((p) => {
          const isActive = settings.activeProviderId === p.id;
          return (
            <div
              key={p.id}
              className="rounded-2xl border p-4 space-y-3"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: isActive ? 'var(--accent-primary)' : 'var(--border-hairline)',
              }}
            >
              <div className="flex items-center justify-between gap-2">
                <div>
                  <div className="text-sm font-semibold">{p.name}</div>
                  <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                    {p.kind === 'HARNESS'
                      ? 'HARNESS · Free Built-in Kit · Ready (no API key needed)'
                      : `${p.kind} · ${p.isConnected ? 'Ready' : 'Key not set'}`}
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() =>
                      updateSettings({
                        activeProviderId: p.id,
                        activeModel: p.model,
                      })
                    }
                    className="px-3 py-1.5 rounded-xl text-xs font-medium"
                    style={
                      isActive
                        ? {
                            backgroundColor: 'var(--accent-primary)',
                            color: 'var(--accent-on-primary)',
                          }
                        : {
                            border: '1px solid var(--border-hairline)',
                          }
                    }
                  >
                    {isActive ? 'Active' : 'Use'}
                  </button>
                  {p.id !== 'harness-local' && (
                    <button
                      type="button"
                      onClick={() => deleteProvider(p.id)}
                      className="p-1.5 rounded-lg hover:bg-white/10"
                    >
                      <Trash2 className="w-4 h-4" />
                    </button>
                  )}
                </div>
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                    Default Model
                  </label>
                  <select
                    value={p.model}
                    onChange={(e) => {
                      updateProvider(p.id, { model: e.target.value });
                      if (isActive) updateSettings({ activeModel: e.target.value });
                    }}
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    {p.availableModels.map((m) => (
                      <option key={m} value={m}>
                        {m}
                      </option>
                    ))}
                  </select>
                </div>

                {p.kind !== 'HARNESS' && (
                  <div>
                    <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                      API Key
                    </label>
                    <input
                      type="password"
                      value={p.apiKey || ''}
                      onChange={(e) => updateProvider(p.id, { apiKey: e.target.value })}
                      placeholder="Paste API key..."
                      className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                      style={{ borderColor: 'var(--border-hairline)' }}
                    />
                  </div>
                )}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};

export const SkillsScreen: React.FC = () => {
  const { skills, toggleSkillEnabled, addCustomSkill, deleteSkill, goBack } = useHarness();
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState('');
  const [desc, setDesc] = useState('');
  const [body, setBody] = useState('');

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center justify-between px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <div className="flex items-center gap-3">
          <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
            <ArrowLeft className="w-5 h-5" />
          </button>
          <div>
            <h1 className="text-sm font-semibold">Agent Skills</h1>
            <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
              {skills.filter((s) => s.enabled).length} of {skills.length} enabled
            </div>
          </div>
        </div>
        <button
          type="button"
          onClick={() => setCreating(!creating)}
          className="flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-medium"
          style={{
            backgroundColor: 'var(--accent-primary)',
            color: 'var(--accent-on-primary)',
          }}
        >
          <Plus className="w-3.5 h-3.5" />
          <span>New Skill</span>
        </button>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-3">
        {creating && (
          <div
            className="rounded-2xl border p-4 space-y-2.5"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <input
              type="text"
              placeholder="Skill slug (e.g. api-audit)"
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <input
              type="text"
              placeholder="Short description"
              value={desc}
              onChange={(e) => setDesc(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <textarea
              rows={3}
              placeholder="Skill markdown instructions..."
              value={body}
              onChange={(e) => setBody(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
            />
            <button
              type="button"
              disabled={!name.trim()}
              onClick={() => {
                addCustomSkill(name, desc || 'Custom user skill', body || `# ${name}`);
                setCreating(false);
                setName('');
                setDesc('');
                setBody('');
              }}
              className="px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
              style={{
                backgroundColor: 'var(--accent-primary)',
                color: 'var(--accent-on-primary)',
              }}
            >
              Save Skill
            </button>
          </div>
        )}

        {skills.map((skill) => (
          <div
            key={skill.id}
            className="rounded-2xl border p-4 space-y-2"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between gap-3">
              <div>
                <div className="text-sm font-mono font-semibold">/{skill.name}</div>
                <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                  {skill.source} · {skill.description}
                </div>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="checkbox"
                  checked={skill.enabled}
                  onChange={() => toggleSkillEnabled(skill.id)}
                  className="w-4 h-4 accent-[#0B57D0]"
                />
                {skill.source !== 'BUNDLED' && (
                  <button
                    type="button"
                    onClick={() => deleteSkill(skill.id)}
                    className="p-1.5 rounded-lg hover:bg-white/10"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                )}
              </div>
            </div>
            <pre
              className="p-3 rounded-xl text-[11px] font-mono whitespace-pre-wrap"
              style={{ backgroundColor: 'var(--bg-surface-low)' }}
            >
              {skill.content}
            </pre>
          </div>
        ))}
      </div>
    </div>
  );
};

export const StatsScreen: React.FC = () => {
  const { sessions, goBack } = useHarness();

  const stats = useMemo(() => {
    let totalMessages = 0;
    let totalInput = 0;
    let totalOutput = 0;
    let totalTools = 0;
    let totalGenMs = 0;
    let assistantTurns = 0;

    for (const s of sessions) {
      totalMessages += s.messages.length;
      for (const m of s.messages) {
        totalInput += m.inputTokens || 0;
        totalOutput += m.outputTokens || 0;
        totalTools += m.toolCalls.length;
        if (m.role === 'ASSISTANT' && m.generationMs) {
          totalGenMs += m.generationMs;
          assistantTurns++;
        }
      }
    }

    return {
      sessions: sessions.length,
      totalMessages,
      totalInput,
      totalOutput,
      totalTools,
      avgGenMs: assistantTurns > 0 ? Math.round(totalGenMs / assistantTurns) : 0,
    };
  }, [sessions]);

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
          <h1 className="text-sm font-semibold">Usage & Performance Stats</h1>
          <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
            Token throughput & tool execution summary
          </div>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto p-4">
        <div className="grid grid-cols-2 md:grid-cols-3 gap-3 max-w-3xl">
          {[
            { label: 'Chat Sessions', value: String(stats.sessions) },
            { label: 'Total Messages', value: String(stats.totalMessages) },
            { label: 'Input Tokens', value: formatTokenCount(stats.totalInput) },
            { label: 'Output Tokens', value: formatTokenCount(stats.totalOutput) },
            { label: 'Tool Invocations', value: String(stats.totalTools) },
            { label: 'Avg Turn Latency', value: formatDuration(stats.avgGenMs) },
          ].map((item) => (
            <div
              key={item.label}
              className="rounded-2xl border p-4"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                {item.label}
              </div>
              <div className="text-2xl font-semibold font-mono tabular-nums mt-1">
                {item.value}
              </div>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
};

export const SettingsScreen: React.FC = () => {
  const {
    settings,
    updateSettings,
    navigate,
    goBack,
    exportBackupJson,
    importBackupJson,
    resetAllData,
  } = useHarness();

  const [query, setQuery] = useState('');
  const [backupMsg, setBackupMsg] = useState('');
  const [confirmReset, setConfirmReset] = useState(false);

  const handleExport = () => {
    const json = exportBackupJson();
    const blob = new Blob([json], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `androidharness-backup-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
    setBackupMsg('Backup downloaded.');
  };

  const handleImport = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const res = importBackupJson(String(reader.result || ''));
      setBackupMsg(res.ok ? 'Backup restored successfully.' : res.error || 'Import failed.');
    };
    reader.readAsText(file);
    e.target.value = '';
  };

  const showSection = (keywords: string) =>
    !query.trim() || keywords.toLowerCase().includes(query.trim().toLowerCase());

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
          <h1 className="text-sm font-semibold">Settings</h1>
          <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
            Agent, workspace, appearance and backup
          </div>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-4 max-w-3xl">
        {/* Search */}
        <div
          className="flex items-center gap-2 px-3 py-2 rounded-xl border"
          style={{
            backgroundColor: 'var(--bg-surface-low)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <Search className="w-4 h-4 shrink-0" style={{ color: 'var(--text-secondary)' }} />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Search settings..."
            className="flex-1 bg-transparent text-xs outline-none"
          />
        </div>

        {/* Appearance */}
        {showSection('appearance theme amoled dark light') && (
          <section
            className="rounded-2xl border p-4 space-y-3"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center gap-2 text-xs font-semibold">
              <Palette className="w-4 h-4" />
              <span>Theme Mode</span>
            </div>
            <div className="grid grid-cols-4 gap-2">
              {(['AMOLED', 'DARK', 'LIGHT', 'SYSTEM'] as ThemeMode[]).map((mode) => (
                <button
                  key={mode}
                  type="button"
                  onClick={() => updateSettings({ themeMode: mode })}
                  className="py-2 px-2 rounded-xl border text-xs font-medium flex items-center justify-center gap-1"
                  style={{
                    backgroundColor:
                      settings.themeMode === mode
                        ? 'var(--accent-container)'
                        : 'var(--bg-surface-low)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  {settings.themeMode === mode && <Check className="w-3 h-3" />}
                  <span>{mode}</span>
                </button>
              ))}
            </div>
          </section>
        )}

        {/* Agent & Reasoning */}
        {showSection('agent reasoning thinking caveman permissions context') && (
          <section
            className="rounded-2xl border p-4 space-y-3"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center gap-2 text-xs font-semibold">
              <Shield className="w-4 h-4" />
              <span>Agent Execution & Reasoning</span>
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
              <div>
                <label style={{ color: 'var(--text-secondary)' }}>Thinking Level</label>
                <select
                  value={settings.thinkingLevel}
                  onChange={(e) =>
                    updateSettings({ thinkingLevel: e.target.value as ThinkingLevel })
                  }
                  className="w-full mt-1 px-3 py-2 rounded-xl border bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <option value="OFF">Off</option>
                  <option value="LOW">Low</option>
                  <option value="MEDIUM">Medium</option>
                  <option value="HIGH">High</option>
                </select>
              </div>
              <div>
                <label style={{ color: 'var(--text-secondary)' }}>Permission Policy</label>
                <select
                  value={settings.permissionMode}
                  onChange={(e) =>
                    updateSettings({ permissionMode: e.target.value as PermissionMode })
                  }
                  className="w-full mt-1 px-3 py-2 rounded-xl border bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <option value="ASK">Ask before sensitive actions</option>
                  <option value="AUTO_WORKSPACE">Auto-approve workspace edits</option>
                  <option value="FULL_ACCESS">Full Access</option>
                </select>
              </div>
            </div>
            <label className="flex items-center justify-between text-xs pt-1 cursor-pointer">
              <span>Caveman concise response policy</span>
              <input
                type="checkbox"
                checked={settings.cavemanMode}
                onChange={(e) => updateSettings({ cavemanMode: e.target.checked })}
                className="w-4 h-4 accent-[#0B57D0]"
              />
            </label>
            <label className="flex items-center justify-between text-xs cursor-pointer">
              <span>Resume last active chat on launch</span>
              <input
                type="checkbox"
                checked={settings.resumeLastChat}
                onChange={(e) => updateSettings({ resumeLastChat: e.target.checked })}
                className="w-4 h-4 accent-[#0B57D0]"
              />
            </label>
          </section>
        )}

        {/* Workspace & device (matching AndroidHarness settings) */}
        {showSection('workspaces terminal device linux root storage background') && (
          <section className="space-y-2">
            <div className="text-xs font-medium px-1" style={{ color: 'var(--text-secondary)' }}>
              Workspace &amp; device
            </div>
            <div
              className="rounded-2xl border divide-y overflow-hidden"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <button
                type="button"
                onClick={() => navigate({ route: 'files' })}
                className="w-full flex items-center justify-between px-4 py-3.5 text-left hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <span className="flex items-center gap-3 min-w-0">
                  <Cloud className="w-4 h-4 shrink-0" />
                  <span className="min-w-0">
                    <div className="text-xs font-semibold">Workspaces</div>
                    <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                      Choose, add and manage your project folders
                    </div>
                  </span>
                </span>
                <span style={{ color: 'var(--text-secondary)' }}>›</span>
              </button>
              <button
                type="button"
                onClick={() => navigate({ route: 'terminal-device' })}
                className="w-full flex items-center justify-between px-4 py-3.5 text-left hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <span className="flex items-center gap-3 min-w-0">
                  <Terminal className="w-4 h-4 shrink-0" />
                  <span className="min-w-0">
                    <div className="text-xs font-semibold">Terminal &amp; device</div>
                    <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                      Linux tools, root access, storage permissions and background access
                    </div>
                  </span>
                </span>
                <span style={{ color: 'var(--text-secondary)' }}>›</span>
              </button>
            </div>
          </section>
        )}

        {/* Quick Links */}
        {showSection('providers skills stats usage setup voice subagent telegram troubleshooting marketing web search connected tools') && (
          <section
            className="rounded-2xl border divide-y overflow-hidden"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            {[
              { label: 'Web search (Search provider & API credentials)', icon: Search, route: 'settings' as const },
              { label: 'Connected tools (Add and configure MCP servers)', icon: Key, route: 'connectors' as const },
              { label: 'Marketing (Meta Ads, Google Sheets and CRM credentials)', icon: Megaphone, route: 'marketing' as const },
              { label: 'Models & providers (Connections & API keys)', icon: Cpu, route: 'providers' as const },
              { label: 'Sub-agent settings & action tools', icon: Bot, route: 'skills' as const },
              { label: 'Local models & device runtimes', icon: Terminal, route: 'terminal-device' as const },
              { label: 'Voice input & speech preferences', icon: Mic, route: 'chat' as const },
              { label: 'Skills library & playbooks', icon: Sparkles, route: 'skills' as const },
              { label: 'Connected accounts & ChatGPT tools', icon: Key, route: 'providers' as const },
              { label: 'Telegram bot & automated chats', icon: MessageSquare, route: 'automation' as const },
              { label: 'Troubleshooting & device tools', icon: HelpCircle, route: 'build-test' as const },
              { label: 'Usage & Token Stats', icon: BarChart3, route: 'stats' as const },
              { label: 'Run Setup Wizard', icon: Workflow, route: 'setup' as const },
            ].map((item, idx) => {
              const Icon = item.icon;
              return (
                <button
                  key={idx}
                  type="button"
                  onClick={() => navigate({ route: item.route })}
                  className="w-full flex items-center justify-between px-4 py-3 text-xs font-medium hover:bg-white/5"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <span className="flex items-center gap-2.5">
                    <Icon className="w-4 h-4" />
                    <span>{item.label}</span>
                  </span>
                  <span>→</span>
                </button>
              );
            })}
          </section>
        )}

        {/* Backup & Restore */}
        {showSection('backup restore export import reset') && (
          <section
            className="rounded-2xl border p-4 space-y-3"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="text-xs font-semibold">Backup & Restore</div>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                onClick={handleExport}
                className="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-medium"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                <Download className="w-3.5 h-3.5" />
                <span>Export JSON</span>
              </button>
              <label
                className="flex items-center gap-1.5 px-3.5 py-2 rounded-xl border text-xs font-medium cursor-pointer"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                <Upload className="w-3.5 h-3.5" />
                <span>Restore JSON</span>
                <input
                  type="file"
                  accept="application/json"
                  onChange={handleImport}
                  className="hidden"
                />
              </label>
              {!confirmReset ? (
                <button
                  type="button"
                  onClick={() => setConfirmReset(true)}
                  className="px-3.5 py-2 rounded-xl border text-xs font-medium"
                  style={{
                    borderColor: 'var(--status-error)',
                    color: 'var(--status-error)',
                  }}
                >
                  Reset Local State
                </button>
              ) : (
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => {
                      resetAllData();
                      setConfirmReset(false);
                      setBackupMsg('Local workspace state reset to defaults.');
                    }}
                    className="px-3.5 py-2 rounded-xl text-xs font-medium"
                    style={{
                      backgroundColor: 'var(--status-error)',
                      color: '#fff',
                    }}
                  >
                    Confirm Reset
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmReset(false)}
                    className="px-3 py-2 rounded-xl border text-xs font-medium"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    Cancel
                  </button>
                </div>
              )}
            </div>
            {backupMsg && (
              <div className="text-xs" style={{ color: 'var(--status-success)' }}>
                {backupMsg}
              </div>
            )}
          </section>
        )}
      </div>
    </div>
  );
};
