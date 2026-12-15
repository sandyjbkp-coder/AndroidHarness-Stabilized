import React, { useMemo, useState } from 'react';
import {
  AlertCircle,
  ArrowLeft,
  ArrowRight,
  Check,
  Copy,
  Globe,
  Home,
  MessageSquarePlus,
  Monitor,
  Plus,
  RefreshCw,
  Smartphone,
  Tablet,
  X,
} from 'lucide-react';
import { WorkspaceProject } from '../types/harness';
import {
  buildWorkspacePreviewHtml,
  normalizeBrowserUrl,
} from '../services/linuxEnvService';

interface BrowserTab {
  id: string;
  title: string;
  kind: 'workspace' | 'http';
  url: string;
  history: { kind: 'workspace' | 'http'; url: string }[];
  historyIndex: number;
  reloadKey: number;
}

type ViewportPreset = 'desktop' | 'tablet' | 'mobile';

interface LocalBrowserModalProps {
  workspace: WorkspaceProject;
  onClose: () => void;
  onSendUrlToChat?: (url: string) => void;
}

const BOOKMARKS = [
  { label: 'Workspace Preview', url: 'workspace://preview' },
  { label: 'Example.com', url: 'https://example.com' },
  { label: 'Wikipedia', url: 'https://en.m.wikipedia.org' },
  { label: 'MDN Docs', url: 'https://developer.mozilla.org' },
];

function labelFromUrl(url: string, kind: 'workspace' | 'http', workspaceName: string): string {
  if (kind === 'workspace') return `${workspaceName} Preview`;
  try {
    const parsed = new URL(url);
    return parsed.hostname.replace(/^www\./, '');
  } catch {
    return url.slice(0, 24);
  }
}

export const LocalBrowserModal: React.FC<LocalBrowserModalProps> = ({
  workspace,
  onClose,
  onSendUrlToChat,
}) => {
  const [tabs, setTabs] = useState<BrowserTab[]>(() => [
    {
      id: 'tab-1',
      title: `${workspace.name} Preview`,
      kind: 'workspace',
      url: 'workspace://preview',
      history: [{ kind: 'workspace', url: 'workspace://preview' }],
      historyIndex: 0,
      reloadKey: 0,
    },
  ]);
  const [activeTabId, setActiveTabId] = useState('tab-1');
  const [addressInput, setAddressInput] = useState('workspace://preview');
  const [viewport, setViewport] = useState<ViewportPreset>('desktop');
  const [urlError, setUrlError] = useState<string | null>(null);
  const [copiedUrl, setCopiedUrl] = useState(false);

  const activeTab = tabs.find((t) => t.id === activeTabId) || tabs[0];

  const workspacePreviewDoc = useMemo(
    () => buildWorkspacePreviewHtml(workspace.name, workspace.files),
    [workspace.name, workspace.files],
  );

  const navigateActiveTab = (rawUrl: string) => {
    const res = normalizeBrowserUrl(rawUrl);
    if (res.kind === 'invalid') {
      setUrlError(res.error);
      return;
    }
    setUrlError(null);
    setAddressInput(res.url);
    setTabs((prev) =>
      prev.map((tab) => {
        if (tab.id !== activeTab.id) return tab;
        const truncated = tab.history.slice(0, tab.historyIndex + 1);
        const nextHistory = [...truncated, { kind: res.kind, url: res.url }];
        return {
          ...tab,
          kind: res.kind,
          url: res.url,
          title: labelFromUrl(res.url, res.kind, workspace.name),
          history: nextHistory,
          historyIndex: nextHistory.length - 1,
          reloadKey: tab.reloadKey + 1,
        };
      }),
    );
  };

  const goHistory = (delta: -1 | 1) => {
    const nextIdx = activeTab.historyIndex + delta;
    if (nextIdx < 0 || nextIdx >= activeTab.history.length) return;
    const target = activeTab.history[nextIdx];
    setUrlError(null);
    setAddressInput(target.url);
    setTabs((prev) =>
      prev.map((tab) =>
        tab.id === activeTab.id
          ? {
              ...tab,
              kind: target.kind,
              url: target.url,
              title: labelFromUrl(target.url, target.kind, workspace.name),
              historyIndex: nextIdx,
              reloadKey: tab.reloadKey + 1,
            }
          : tab,
      ),
    );
  };

  const reloadActiveTab = () => {
    setTabs((prev) =>
      prev.map((tab) =>
        tab.id === activeTab.id ? { ...tab, reloadKey: tab.reloadKey + 1 } : tab,
      ),
    );
  };

  const createNewTab = () => {
    const id = `tab-${Date.now()}`;
    const newTab: BrowserTab = {
      id,
      title: `${workspace.name} Preview`,
      kind: 'workspace',
      url: 'workspace://preview',
      history: [{ kind: 'workspace', url: 'workspace://preview' }],
      historyIndex: 0,
      reloadKey: 0,
    };
    setTabs((prev) => [...prev, newTab]);
    setActiveTabId(id);
    setAddressInput(newTab.url);
    setUrlError(null);
  };

  const selectTab = (tab: BrowserTab) => {
    setActiveTabId(tab.id);
    setAddressInput(tab.url);
    setUrlError(null);
  };

  const closeTab = (id: string) => {
    if (tabs.length <= 1) {
      onClose();
      return;
    }
    const idx = tabs.findIndex((t) => t.id === id);
    const nextTabs = tabs.filter((t) => t.id !== id);
    setTabs(nextTabs);
    if (activeTabId === id) {
      const fallback = nextTabs[Math.max(0, idx - 1)] || nextTabs[0];
      setActiveTabId(fallback.id);
      setAddressInput(fallback.url);
    }
  };

  const canGoBack = activeTab.historyIndex > 0;
  const canGoForward = activeTab.historyIndex < activeTab.history.length - 1;

  const frameWidthClass =
    viewport === 'mobile'
      ? 'w-[390px] max-w-full'
      : viewport === 'tablet'
        ? 'w-[768px] max-w-full'
        : 'w-full';

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-2 sm:p-4"
      role="dialog"
      aria-label="Local Browser"
    >
      <div
        className="w-full max-w-6xl h-[88vh] rounded-2xl border flex flex-col overflow-hidden shadow-2xl"
        style={{
          backgroundColor: 'var(--bg-surface-container)',
          borderColor: 'var(--border-hairline)',
        }}
      >
        {/* Tab Strip */}
        <div
          className="flex items-center justify-between gap-2 px-3 pt-2.5 pb-2 border-b shrink-0"
          style={{
            backgroundColor: 'var(--bg-surface-low)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-center gap-1.5 overflow-x-auto min-w-0">
            <div className="flex items-center gap-1.5 pr-2 text-xs font-semibold shrink-0">
              <Globe className="w-4 h-4" style={{ color: 'var(--accent-primary)' }} />
              <span>Local Browser</span>
            </div>
            {tabs.map((tab) => {
              const isActive = tab.id === activeTab.id;
              return (
                <div
                  key={tab.id}
                  className="flex items-center gap-1.5 pl-2.5 pr-1.5 py-1 rounded-xl border text-xs shrink-0 max-w-[190px]"
                  style={{
                    backgroundColor: isActive
                      ? 'var(--bg-surface-container)'
                      : 'transparent',
                    borderColor: isActive
                      ? 'var(--accent-primary)'
                      : 'var(--border-hairline)',
                  }}
                >
                  <button
                    type="button"
                    onClick={() => selectTab(tab)}
                    className="truncate text-left font-medium"
                  >
                    {tab.title}
                  </button>
                  <button
                    type="button"
                    onClick={() => closeTab(tab.id)}
                    className="p-0.5 rounded hover:bg-white/10"
                    aria-label={`Close tab ${tab.title}`}
                  >
                    <X className="w-3 h-3" />
                  </button>
                </div>
              );
            })}
            <button
              type="button"
              onClick={createNewTab}
              className="p-1.5 rounded-xl border hover:bg-white/5 shrink-0"
              style={{ borderColor: 'var(--border-hairline)' }}
              title="New browser tab"
              aria-label="New browser tab"
            >
              <Plus className="w-3.5 h-3.5" />
            </button>
          </div>

          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded-xl hover:bg-white/10 shrink-0"
            aria-label="Close local browser"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Navigation & Address Toolbar */}
        <div
          className="flex flex-wrap items-center gap-2 px-3 py-2 border-b shrink-0"
          style={{ borderColor: 'var(--border-hairline)' }}
        >
          <div className="flex items-center gap-1">
            <button
              type="button"
              disabled={!canGoBack}
              onClick={() => goHistory(-1)}
              className="p-1.5 rounded-lg hover:bg-white/10 disabled:opacity-30"
              aria-label="Back"
              title="Back"
            >
              <ArrowLeft className="w-4 h-4" />
            </button>
            <button
              type="button"
              disabled={!canGoForward}
              onClick={() => goHistory(1)}
              className="p-1.5 rounded-lg hover:bg-white/10 disabled:opacity-30"
              aria-label="Forward"
              title="Forward"
            >
              <ArrowRight className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={reloadActiveTab}
              className="p-1.5 rounded-lg hover:bg-white/10"
              aria-label="Reload page"
              title="Reload"
            >
              <RefreshCw className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => navigateActiveTab('workspace://preview')}
              className="p-1.5 rounded-lg hover:bg-white/10"
              aria-label="Workspace preview home"
              title="Workspace preview home"
            >
              <Home className="w-4 h-4" />
            </button>
          </div>

          <form
            onSubmit={(e) => {
              e.preventDefault();
              navigateActiveTab(addressInput);
            }}
            className="flex-1 min-w-[200px] flex items-center gap-1.5 px-3 py-1.5 rounded-xl border"
            style={{
              backgroundColor: 'var(--bg-surface-low)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <input
              type="text"
              value={addressInput}
              onChange={(e) => setAddressInput(e.target.value)}
              placeholder="Enter URL (https://..., localhost:3000, or workspace://preview)"
              aria-label="Browser address bar"
              className="flex-1 bg-transparent font-mono text-xs outline-none"
            />
            <button
              type="submit"
              className="px-2.5 py-1 rounded-lg text-[11px] font-medium"
              style={{
                backgroundColor: 'var(--accent-primary)',
                color: 'var(--accent-on-primary)',
              }}
            >
              Go
            </button>
          </form>

          {/* Viewport Switcher & Actions */}
          <div className="flex items-center gap-1">
            {(
              [
                { id: 'desktop', icon: Monitor, label: 'Desktop viewport' },
                { id: 'tablet', icon: Tablet, label: 'Tablet viewport' },
                { id: 'mobile', icon: Smartphone, label: 'Mobile viewport' },
              ] as const
            ).map((vp) => {
              const Icon = vp.icon;
              const active = viewport === vp.id;
              return (
                <button
                  key={vp.id}
                  type="button"
                  onClick={() => setViewport(vp.id)}
                  className="p-1.5 rounded-lg border"
                  style={{
                    backgroundColor: active ? 'var(--accent-container)' : 'transparent',
                    borderColor: active ? 'var(--accent-primary)' : 'var(--border-hairline)',
                  }}
                  aria-label={vp.label}
                  title={vp.label}
                >
                  <Icon className="w-3.5 h-3.5" />
                </button>
              );
            })}

            <button
              type="button"
              onClick={() => {
                navigator.clipboard?.writeText(activeTab.url).catch(() => {});
                setCopiedUrl(true);
                setTimeout(() => setCopiedUrl(false), 1500);
              }}
              className="p-1.5 rounded-lg border hover:bg-white/5"
              style={{ borderColor: 'var(--border-hairline)' }}
              aria-label="Copy current URL"
              title="Copy URL"
            >
              {copiedUrl ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
            </button>

            {onSendUrlToChat && (
              <button
                type="button"
                onClick={() => {
                  onSendUrlToChat(activeTab.url);
                  onClose();
                }}
                className="flex items-center gap-1 px-2.5 py-1.5 rounded-lg border text-xs font-medium hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
                title="Insert current page URL into chat composer"
              >
                <MessageSquarePlus className="w-3.5 h-3.5" />
                <span className="hidden sm:inline">Send to chat</span>
              </button>
            )}
          </div>
        </div>

        {/* Bookmarks Strip */}
        <div
          className="flex items-center gap-1.5 px-3 py-1.5 border-b overflow-x-auto shrink-0"
          style={{
            backgroundColor: 'var(--bg-surface-low)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          {BOOKMARKS.map((bm) => (
            <button
              key={bm.url}
              type="button"
              onClick={() => navigateActiveTab(bm.url)}
              className="px-2.5 py-1 rounded-lg border text-[11px] font-medium whitespace-nowrap hover:bg-white/5"
              style={{
                borderColor:
                  activeTab.url === bm.url
                    ? 'var(--accent-primary)'
                    : 'var(--border-hairline)',
                backgroundColor:
                  activeTab.url === bm.url ? 'var(--accent-container)' : 'transparent',
              }}
            >
              {bm.label}
            </button>
          ))}
        </div>

        {urlError && (
          <div
            role="status"
            className="flex items-center gap-2 px-4 py-2 text-xs border-b shrink-0"
            style={{
              backgroundColor: 'rgba(186, 26, 26, 0.12)',
              borderColor: 'var(--status-error)',
              color: 'var(--status-error)',
            }}
          >
            <AlertCircle className="w-4 h-4 shrink-0" />
            <span>{urlError}</span>
          </div>
        )}

        {/* Rendered Browser Frame */}
        <div
          className="flex-1 min-h-0 flex justify-center overflow-auto p-2"
          style={{ backgroundColor: '#090b10' }}
        >
          <div
            className={`${frameWidthClass} h-full rounded-xl overflow-hidden border transition-all bg-white`}
            style={{ borderColor: 'var(--border-hairline)' }}
          >
            {activeTab.kind === 'workspace' ? (
              <iframe
                key={`${activeTab.id}-${activeTab.reloadKey}`}
                title="Local Workspace Preview"
                srcDoc={workspacePreviewDoc}
                sandbox="allow-scripts"
                className="w-full h-full border-0"
              />
            ) : (
              <iframe
                key={`${activeTab.id}-${activeTab.reloadKey}-${activeTab.url}`}
                title={`Local Browser: ${activeTab.url}`}
                src={activeTab.url}
                sandbox="allow-scripts allow-same-origin allow-forms allow-popups"
                className="w-full h-full border-0 bg-white"
              />
            )}
          </div>
        </div>

        {/* Footer Info Bar */}
        <div
          className="flex items-center justify-between gap-2 px-3 py-1.5 border-t text-[11px] shrink-0"
          style={{
            backgroundColor: 'var(--bg-surface-low)',
            borderColor: 'var(--border-hairline)',
            color: 'var(--text-secondary)',
          }}
        >
          <span className="font-mono truncate">{activeTab.url}</span>
          <span className="shrink-0">
            {activeTab.kind === 'workspace'
              ? 'Local sandbox preview'
              : 'Sites with X-Frame-Options may block embedded frames'}
          </span>
        </div>
      </div>
    </div>
  );
};
