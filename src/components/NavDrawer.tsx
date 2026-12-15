import React, { useMemo, useState } from 'react';
import {
  Archive,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  Cpu,
  FileDiff,
  Folder,
  GitFork,
  Hammer,
  MoreVertical,
  Pencil,
  Pin,
  PlugZap,
  Plus,
  Search,
  Settings,
  Terminal,
  Trash2,
  Workflow,
  X,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { ChatSession } from '../types/harness';
import { formatRelativeTime, fuzzyMatch } from '../utils/diff';
import { HarnessMark } from './HarnessMark';

type SessionGroup = 'Pinned' | 'Today' | 'Yesterday' | 'This week' | 'Older' | 'Archived';

function getSessionGroup(
  session: ChatSession,
  pinnedIds: string[],
  archivedIds: string[],
): SessionGroup {
  if (archivedIds.includes(session.id)) return 'Archived';
  if (pinnedIds.includes(session.id)) return 'Pinned';
  const now = new Date();
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const startOfYesterday = startOfToday - 86400000;
  const startOfWeek = startOfToday - 86400000 * 6;
  if (session.updatedAt >= startOfToday) return 'Today';
  if (session.updatedAt >= startOfYesterday) return 'Yesterday';
  if (session.updatedAt >= startOfWeek) return 'This week';
  return 'Older';
}

export const NavDrawer: React.FC = () => {
  const {
    drawerOpen,
    setDrawerOpen,
    routeState,
    navigate,
    openChat,
    sessions,
    activeSession,
    runningSessionIds,
    sessionChanges,
    settings,
    activeWorkspace,
    workspaces,
    switchWorkspace,
    addWorkspace,
    deleteWorkspace,
    activeProvider,
    togglePinSession,
    toggleArchiveSession,
    renameSession,
    deleteSession,
    forkSession,
  } = useHarness();

  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [fuzzySearch, setFuzzySearch] = useState(false);
  const [collapsedGroups, setCollapsedGroups] = useState<Record<string, boolean>>({
    Older: true,
    Archived: true,
  });
  const [menuSessionId, setMenuSessionId] = useState<string | null>(null);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameText, setRenameText] = useState('');
  const [workspaceModal, setWorkspaceModal] = useState(false);
  const [newWsName, setNewWsName] = useState('');
  const [newWsKind, setNewWsKind] = useState<'LOCAL' | 'SSH'>('LOCAL');
  const [newWsHost, setNewWsHost] = useState('');

  React.useEffect(() => {
    if (!menuSessionId) return;
    const handleOutside = () => setMenuSessionId(null);
    window.addEventListener('click', handleOutside);
    return () => window.removeEventListener('click', handleOutside);
  }, [menuSessionId]);

  const currentSessionId = routeState.route === 'chat' ? routeState.sessionId : null;
  const activeChanges = currentSessionId ? sessionChanges[currentSessionId] || [] : [];
  const totalAdds = activeChanges.reduce((sum, c) => sum + c.added, 0);
  const totalDels = activeChanges.reduce((sum, c) => sum + c.removed, 0);

  const filteredSessions = useMemo(() => {
    const q = searchQuery.trim();
    if (!q) return sessions;
    return sessions.filter((s) =>
      fuzzySearch ? fuzzyMatch(s.title, q) : s.title.toLowerCase().includes(q.toLowerCase()),
    );
  }, [sessions, searchQuery, fuzzySearch]);

  const messageHits = useMemo(() => {
    const q = searchQuery.trim();
    if (!q) return [];
    const hits: { sessionId: string; sessionTitle: string; messageId: string; snippet: string }[] = [];
    for (const s of sessions) {
      for (const m of s.messages) {
        const matched = fuzzySearch
          ? fuzzyMatch(m.text, q)
          : m.text.toLowerCase().includes(q.toLowerCase());
        if (matched && m.text.trim()) {
          hits.push({
            sessionId: s.id,
            sessionTitle: s.title,
            messageId: m.id,
            snippet: m.text.slice(0, 96).replace(/\n/g, ' '),
          });
        }
      }
    }
    return hits.slice(0, 12);
  }, [sessions, searchQuery, fuzzySearch]);

  const grouped = useMemo(() => {
    const order: SessionGroup[] = ['Pinned', 'Today', 'Yesterday', 'This week', 'Older', 'Archived'];
    const map: Record<SessionGroup, ChatSession[]> = {
      Pinned: [],
      Today: [],
      Yesterday: [],
      'This week': [],
      Older: [],
      Archived: [],
    };
    for (const s of filteredSessions) {
      const g = getSessionGroup(s, settings.pinnedSessions, settings.archivedSessions);
      map[g].push(s);
    }
    return order.map((group) => ({ group, items: map[group] })).filter((g) => g.items.length > 0);
  }, [filteredSessions, settings.pinnedSessions, settings.archivedSessions]);

  const goTo = (route: typeof routeState) => {
    setDrawerOpen(false);
    navigate(route);
  };

  return (
    <>
      {/* Mobile backdrop */}
      {drawerOpen && (
        <div
          className="fixed inset-0 z-40 bg-black/60 lg:hidden"
          onClick={() => setDrawerOpen(false)}
        />
      )}

      <aside
        className={`fixed inset-y-0 left-0 z-50 w-[300px] flex flex-col border-r transition-transform duration-200 lg:static lg:translate-x-0 ${
          drawerOpen ? 'translate-x-0' : '-translate-x-full'
        }`}
        style={{
          backgroundColor: 'var(--bg-surface-low)',
          borderColor: 'var(--border-hairline)',
        }}
      >
        {/* Wordmark header */}
        <div className="flex items-center gap-3 px-5 pt-5 pb-3.5">
          <HarnessMark size={36} />
          <div className="flex-1 min-w-0">
            <div className="text-sm font-semibold truncate">AndroidHarness</div>
            <div className="text-xs truncate" style={{ color: 'var(--text-secondary)' }}>
              Workspace agent
            </div>
          </div>
          <button
            type="button"
            onClick={() => setDrawerOpen(false)}
            className="lg:hidden p-1.5 rounded-lg hover:bg-white/10"
            aria-label="Close navigation drawer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Search */}
        <div className="px-4">
          {!searchOpen ? (
            <button
              type="button"
              onClick={() => setSearchOpen(true)}
              className="w-full flex items-center gap-2.5 px-3.5 py-2.5 rounded-xl text-sm text-left transition-colors"
              style={{
                backgroundColor: 'var(--bg-surface-high)',
                color: 'var(--text-secondary)',
              }}
            >
              <Search className="w-4 h-4 shrink-0" />
              <span className="truncate">Search chats and messages</span>
            </button>
          ) : (
            <div className="space-y-1.5">
              <div
                className="flex items-center gap-2 px-3 py-2 rounded-xl border"
                style={{
                  backgroundColor: 'var(--bg-surface-high)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <Search className="w-4 h-4 shrink-0" style={{ color: 'var(--text-secondary)' }} />
                <input
                  type="text"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder="Search chats..."
                  autoFocus
                  className="flex-1 bg-transparent text-sm outline-none min-w-0"
                />
                <button
                  type="button"
                  onClick={() => {
                    setSearchOpen(false);
                    setSearchQuery('');
                  }}
                  aria-label="Clear search"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>
              <label className="flex items-center justify-between px-1 text-xs cursor-pointer" style={{ color: 'var(--text-secondary)' }}>
                <span>Fuzzy match</span>
                <input
                  type="checkbox"
                  checked={fuzzySearch}
                  onChange={(e) => setFuzzySearch(e.target.checked)}
                  className="accent-[#0B57D0]"
                />
              </label>
            </div>
          )}
        </div>

        {/* New Chat */}
        <div className="px-4 py-2.5">
          <button
            type="button"
            onClick={() => openChat(null)}
            className="w-full flex items-center justify-center gap-2 py-2.5 px-4 rounded-xl text-sm font-medium transition-opacity hover:opacity-90"
            style={{
              backgroundColor: 'var(--accent-primary)',
              color: 'var(--accent-on-primary)',
            }}
          >
            <Plus className="w-4 h-4" />
            <span>New chat</span>
          </button>
        </div>

        {/* Workspace Switcher */}
        <div className="px-4 pb-1.5">
          <button
            type="button"
            onClick={() => setWorkspaceModal(true)}
            className="w-full flex items-center gap-2.5 px-3 py-2 rounded-xl text-left border transition-colors hover:opacity-95"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div
              className="w-8 h-8 rounded-lg flex items-center justify-center shrink-0"
              style={{
                backgroundColor: 'var(--accent-container)',
                color: 'var(--accent-on-container)',
              }}
            >
              <Folder className="w-4 h-4" />
            </div>
            <div className="flex-1 min-w-0">
              <div className="text-xs font-semibold truncate">{activeWorkspace.name}</div>
              <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                {activeWorkspace.kindLabel}
              </div>
            </div>
            <ChevronDown className="w-4 h-4 shrink-0" style={{ color: 'var(--text-secondary)' }} />
          </button>
        </div>

        {/* Files changed indicator */}
        {currentSessionId && activeChanges.length > 0 && (
          <div className="px-4 pb-1.5">
            <button
              type="button"
              onClick={() => goTo({ route: 'changes', sessionId: currentSessionId })}
              className="w-full flex items-center gap-2 px-3 py-2 rounded-xl text-xs font-medium"
              style={{ backgroundColor: 'var(--bg-surface-high)' }}
            >
              <FileDiff className="w-4 h-4 shrink-0" style={{ color: 'var(--accent-primary)' }} />
              <span className="flex-1 text-left truncate">
                {activeChanges.length} files changed
              </span>
              <span className="tabular-nums font-mono text-[11px]">
                <span style={{ color: 'var(--status-success)' }}>+{totalAdds}</span>{' '}
                <span style={{ color: 'var(--status-error)' }}>-{totalDels}</span>
              </span>
            </button>
          </div>
        )}

        {/* Session List */}
        <div className="flex-1 overflow-y-auto px-2 py-1 space-y-2">
          {searchQuery.trim() ? (
            <div className="space-y-3 px-2">
              {filteredSessions.length > 0 && (
                <div>
                  <div className="text-[11px] font-semibold px-2 py-1" style={{ color: 'var(--text-secondary)' }}>
                    Chats
                  </div>
                  {filteredSessions.map((s) => (
                    <button
                      key={s.id}
                      type="button"
                      onClick={() => openChat(s.id)}
                      className="w-full text-left px-2.5 py-2 rounded-lg text-xs hover:bg-white/5 truncate"
                    >
                      {s.title}
                    </button>
                  ))}
                </div>
              )}
              {messageHits.length > 0 && (
                <div>
                  <div className="text-[11px] font-semibold px-2 py-1" style={{ color: 'var(--text-secondary)' }}>
                    Messages
                  </div>
                  {messageHits.map((hit) => (
                    <button
                      key={`${hit.sessionId}-${hit.messageId}`}
                      type="button"
                      onClick={() => openChat(hit.sessionId, hit.messageId)}
                      className="w-full text-left px-2.5 py-2 rounded-lg hover:bg-white/5"
                    >
                      <div className="text-xs font-medium truncate">{hit.sessionTitle}</div>
                      <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                        {hit.snippet}
                      </div>
                    </button>
                  ))}
                </div>
              )}
              {filteredSessions.length === 0 && messageHits.length === 0 && (
                <div className="text-xs px-3 py-4" style={{ color: 'var(--text-secondary)' }}>
                  Nothing matches &ldquo;{searchQuery}&rdquo;.
                </div>
              )}
            </div>
          ) : (
            grouped.map(({ group, items }) => {
              const collapsible = group === 'Older' || group === 'Archived';
              const isCollapsed = !!collapsedGroups[group];
              return (
                <div key={group}>
                  <button
                    type="button"
                    onClick={() =>
                      collapsible &&
                      setCollapsedGroups((prev) => ({ ...prev, [group]: !prev[group] }))
                    }
                    className="w-full flex items-center justify-between px-3 py-1 text-[11px] font-semibold"
                    style={{ color: 'var(--text-secondary)' }}
                  >
                    <span>{group}</span>
                    {collapsible &&
                      (isCollapsed ? (
                        <ChevronRight className="w-3.5 h-3.5" />
                      ) : (
                        <ChevronDown className="w-3.5 h-3.5" />
                      ))}
                  </button>
                  {!isCollapsed && (
                    <div className="space-y-0.5 mt-0.5">
                      {items.map((s) => {
                        const selected = s.id === activeSession?.id;
                        const running = runningSessionIds.includes(s.id);
                        const pinned = settings.pinnedSessions.includes(s.id);
                        return (
                          <div
                            key={s.id}
                            className="relative group flex items-center rounded-xl px-2 py-1.5 transition-colors"
                            style={{
                              backgroundColor: selected ? 'var(--bg-surface-high)' : 'transparent',
                            }}
                          >
                            <button
                              type="button"
                              onClick={() => openChat(s.id)}
                              className="flex-1 min-w-0 text-left px-1.5"
                            >
                              <div className="flex items-center gap-1.5">
                                {pinned && (
                                  <Pin className="w-3 h-3 shrink-0" style={{ color: 'var(--accent-primary)' }} />
                                )}
                                <span className="text-xs font-medium truncate">{s.title}</span>
                                {running && (
                                  <span
                                    className="w-2 h-2 rounded-full animate-pulse shrink-0"
                                    style={{ backgroundColor: '#00E5A3' }}
                                  />
                                )}
                              </div>
                              <div className="text-[10px] mt-0.5" style={{ color: 'var(--text-secondary)' }}>
                                {s.messages.length} msgs · {formatRelativeTime(s.updatedAt)}
                              </div>
                            </button>
                            <button
                              type="button"
                              onClick={(e) => {
                                e.stopPropagation();
                                setMenuSessionId(menuSessionId === s.id ? null : s.id);
                              }}
                              className="p-1 rounded-lg opacity-70 hover:opacity-100"
                              aria-label="Session actions"
                            >
                              <MoreVertical className="w-3.5 h-3.5" />
                            </button>

                            {menuSessionId === s.id && (
                              <div
                                onClick={(e) => e.stopPropagation()}
                                className="absolute right-2 top-9 z-30 w-40 rounded-xl border shadow-xl py-1 text-xs"
                                style={{
                                  backgroundColor: 'var(--bg-surface-container)',
                                  borderColor: 'var(--border-hairline)',
                                }}
                              >
                                <button
                                  type="button"
                                  onClick={() => {
                                    togglePinSession(s.id);
                                    setMenuSessionId(null);
                                  }}
                                  className="w-full flex items-center gap-2 px-3 py-1.5 hover:bg-white/5 text-left"
                                >
                                  <Pin className="w-3.5 h-3.5" />
                                  <span>{pinned ? 'Unpin' : 'Pin'}</span>
                                </button>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setRenamingId(s.id);
                                    setRenameText(s.title);
                                    setMenuSessionId(null);
                                  }}
                                  className="w-full flex items-center gap-2 px-3 py-1.5 hover:bg-white/5 text-left"
                                >
                                  <Pencil className="w-3.5 h-3.5" />
                                  <span>Rename</span>
                                </button>
                                <button
                                  type="button"
                                  onClick={() => {
                                    forkSession(s.id);
                                    setMenuSessionId(null);
                                  }}
                                  className="w-full flex items-center gap-2 px-3 py-1.5 hover:bg-white/5 text-left"
                                >
                                  <GitFork className="w-3.5 h-3.5" />
                                  <span>Fork chat</span>
                                </button>
                                <button
                                  type="button"
                                  onClick={() => {
                                    toggleArchiveSession(s.id);
                                    setMenuSessionId(null);
                                  }}
                                  className="w-full flex items-center gap-2 px-3 py-1.5 hover:bg-white/5 text-left"
                                >
                                  <Archive className="w-3.5 h-3.5" />
                                  <span>
                                    {settings.archivedSessions.includes(s.id)
                                      ? 'Unarchive'
                                      : 'Archive'}
                                  </span>
                                </button>
                                <button
                                  type="button"
                                  onClick={() => {
                                    deleteSession(s.id);
                                    setMenuSessionId(null);
                                  }}
                                  className="w-full flex items-center gap-2 px-3 py-1.5 hover:bg-white/5 text-left"
                                  style={{ color: 'var(--status-error)' }}
                                >
                                  <Trash2 className="w-3.5 h-3.5" />
                                  <span>Delete</span>
                                </button>
                              </div>
                            )}
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>
              );
            })
          )}
        </div>

        {/* Bottom Tools & Destinations */}
        <div
          className="border-t px-3 pt-2.5 pb-3 space-y-1.5"
          style={{ borderColor: 'var(--border-hairline)' }}
        >
          <div className="px-2 text-[11px] font-semibold" style={{ color: 'var(--text-secondary)' }}>
            Tools
          </div>
          <div className="grid grid-cols-3 gap-1.5 px-1">
            <button
              type="button"
              onClick={() => goTo({ route: 'build-test' })}
              className="flex flex-col items-center justify-center py-2 px-1 rounded-xl text-[11px] font-medium border transition-colors"
              style={{
                backgroundColor:
                  routeState.route === 'build-test'
                    ? 'var(--accent-container)'
                    : 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <Hammer className="w-4 h-4 mb-1" />
              <span>Build & Test</span>
            </button>
            <button
              type="button"
              onClick={() => goTo({ route: 'automation' })}
              className="flex flex-col items-center justify-center py-2 px-1 rounded-xl text-[11px] font-medium border transition-colors"
              style={{
                backgroundColor:
                  routeState.route === 'automation'
                    ? 'var(--accent-container)'
                    : 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <Workflow className="w-4 h-4 mb-1" />
              <span>Automation</span>
            </button>
            <button
              type="button"
              onClick={() => goTo({ route: 'terminal' })}
              className="flex flex-col items-center justify-center py-2 px-1 rounded-xl text-[11px] font-medium border transition-colors"
              style={{
                backgroundColor:
                  routeState.route === 'terminal'
                    ? 'var(--accent-container)'
                    : 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <Terminal className="w-4 h-4 mb-1" />
              <span>Terminal</span>
            </button>
          </div>

          <button
            type="button"
            onClick={() => goTo({ route: 'providers' })}
            className="w-full flex items-center gap-2.5 px-2.5 py-2 rounded-xl text-left hover:bg-white/5"
          >
            <Cpu className="w-4 h-4 shrink-0" style={{ color: 'var(--accent-primary)' }} />
            <div className="flex-1 min-w-0">
              <div className="text-xs font-medium">Model Providers</div>
              <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                {activeProvider.name} · {settings.activeModel || activeProvider.model}
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => goTo({ route: 'marketing' })}
            className="w-full flex items-center gap-2.5 px-2.5 py-2 rounded-xl text-left hover:bg-white/5"
            style={{
              backgroundColor:
                routeState.route === 'marketing' ? 'var(--bg-surface-high)' : 'transparent',
            }}
          >
            <CheckCircle2 className="w-4 h-4 shrink-0" style={{ color: '#00E5A3' }} />
            <div className="flex-1 min-w-0">
              <div className="text-xs font-medium">Marketing Intelligence</div>
              <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                Campaigns, leads, SEO, approvals
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => goTo({ route: 'connectors' })}
            className="w-full flex items-center gap-2.5 px-2.5 py-2 rounded-xl text-left hover:bg-white/5"
            style={{
              backgroundColor:
                routeState.route === 'connectors' ? 'var(--bg-surface-high)' : 'transparent',
            }}
          >
            <PlugZap className="w-4 h-4 shrink-0" style={{ color: '#38BDF8' }} />
            <div className="flex-1 min-w-0">
              <div className="text-xs font-medium">Connectors & Integrations</div>
              <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                Gmail, Chrome, Meta Ads, Sheets, Drive
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => goTo({ route: 'settings' })}
            className="w-full flex items-center gap-2.5 px-2.5 py-2 rounded-xl text-left hover:bg-white/5"
            style={{
              backgroundColor:
                routeState.route === 'settings' ? 'var(--bg-surface-high)' : 'transparent',
            }}
          >
            <Settings className="w-4 h-4 shrink-0" />
            <div className="flex-1 min-w-0">
              <div className="text-xs font-medium">Settings</div>
              <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                Agent, workspace and appearance
              </div>
            </div>
          </button>
        </div>
      </aside>

      {/* Rename Session Modal */}
      {renamingId && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-sm rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <h3 className="text-base font-semibold">Rename chat</h3>
            <input
              type="text"
              value={renameText}
              onChange={(e) => setRenameText(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && renameText.trim()) {
                  renameSession(renamingId, renameText);
                  setRenamingId(null);
                } else if (e.key === 'Escape') {
                  setRenamingId(null);
                }
              }}
              className="w-full px-3 py-2 rounded-xl border text-sm bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
              autoFocus
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRenamingId(null)}
                className="px-4 py-2 rounded-xl text-xs font-medium"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  renameSession(renamingId, renameText);
                  setRenamingId(null);
                }}
                className="px-4 py-2 rounded-xl text-xs font-medium"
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

      {/* Workspace Switcher Modal */}
      {workspaceModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-md rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-base font-semibold">Workspaces</h3>
              <button type="button" onClick={() => setWorkspaceModal(false)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="space-y-2 max-h-60 overflow-y-auto">
              {workspaces.map((ws) => (
                <div
                  key={ws.id}
                  className="flex items-center justify-between gap-2 p-3 rounded-xl border"
                  style={{
                    backgroundColor:
                      ws.id === activeWorkspace.id
                        ? 'var(--accent-container)'
                        : 'var(--bg-surface-low)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <button
                    type="button"
                    onClick={() => {
                      switchWorkspace(ws.id);
                      setWorkspaceModal(false);
                    }}
                    className="flex-1 min-w-0 text-left"
                  >
                    <div className="text-sm font-medium truncate">{ws.name}</div>
                    <div className="text-xs truncate opacity-75">
                      {ws.kindLabel} · {Object.keys(ws.files).length} files
                    </div>
                  </button>
                  <div className="flex items-center gap-2 shrink-0">
                    {ws.id === activeWorkspace.id && (
                      <span className="text-xs font-semibold">Active</span>
                    )}
                    {workspaces.length > 1 && (
                      <button
                        type="button"
                        onClick={() => deleteWorkspace(ws.id)}
                        className="p-1.5 rounded-lg hover:bg-white/10"
                        title="Delete workspace"
                        aria-label={`Delete ${ws.name}`}
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
            <div className="border-t pt-3 space-y-2.5" style={{ borderColor: 'var(--border-hairline)' }}>
              <div className="text-xs font-semibold">Add workspace</div>
              <div className="flex gap-2">
                <input
                  type="text"
                  placeholder="Workspace name"
                  value={newWsName}
                  onChange={(e) => setNewWsName(e.target.value)}
                  className="flex-1 px-3 py-2 rounded-xl border text-xs bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                />
                <select
                  value={newWsKind}
                  onChange={(e) => setNewWsKind(e.target.value as 'LOCAL' | 'SSH')}
                  className="px-2.5 py-2 rounded-xl border text-xs bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <option value="LOCAL">Local</option>
                  <option value="SSH">SSH</option>
                </select>
              </div>
              {newWsKind === 'SSH' && (
                <input
                  type="text"
                  placeholder="SSH host (e.g. prod-01.internal)"
                  value={newWsHost}
                  onChange={(e) => setNewWsHost(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border text-xs bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                />
              )}
              <button
                type="button"
                disabled={!newWsName.trim()}
                onClick={() => {
                  addWorkspace({
                    name: newWsName.trim(),
                    kind: newWsKind,
                    kindLabel:
                      newWsKind === 'SSH'
                        ? `SSH · ${newWsHost || 'remote'}`
                        : 'Local Workspace',
                    displayPath:
                      newWsKind === 'SSH'
                        ? `ssh://deploy@${newWsHost || 'remote'}/srv/${newWsName.trim().toLowerCase()}`
                        : `/workspace/${newWsName.trim()}`,
                    sshHost: newWsKind === 'SSH' ? newWsHost : undefined,
                  });
                  setNewWsName('');
                  setNewWsHost('');
                  setWorkspaceModal(false);
                }}
                className="w-full py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Create & switch
              </button>
            </div>
          </div>
        </div>
      )}
    </>
  );
};
