import React, { useMemo, useState } from 'react';
import {
  ArrowLeft,
  Check,
  FileCode2,
  FileDiff,
  FilePlus2,
  Folder,
  Pencil,
  Save,
  Search,
  Trash2,
  X,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { computeLineDiff, formatRelativeTime } from '../utils/diff';

export const FilesScreen: React.FC = () => {
  const {
    activeWorkspace,
    activeSession,
    sessionChanges,
    navigate,
    goBack,
    writeWorkspaceFile,
    deleteWorkspaceFiles,
    renameWorkspaceFile,
  } = useHarness();

  const [filter, setFilter] = useState('');
  const [selectedPaths, setSelectedPaths] = useState<string[]>([]);
  const [creatingFile, setCreatingFile] = useState(false);
  const [newFilePath, setNewFilePath] = useState('');
  const [renamingPath, setRenamingPath] = useState<string | null>(null);
  const [renameTarget, setRenameTarget] = useState('');

  React.useEffect(() => {
    setSelectedPaths([]);
  }, [activeWorkspace.id]);

  const files = useMemo(
    () =>
      Object.values(activeWorkspace.files)
        .filter((f) => f.path.toLowerCase().includes(filter.trim().toLowerCase()))
        .sort((a, b) => a.path.localeCompare(b.path)),
    [activeWorkspace.files, filter],
  );

  const sid = activeSession?.id;
  const changes = sid ? sessionChanges[sid] || [] : [];
  const totalAdds = changes.reduce((s, c) => s + c.added, 0);
  const totalDels = changes.reduce((s, c) => s + c.removed, 0);

  const toggleSelect = (path: string) => {
    setSelectedPaths((prev) =>
      prev.includes(path) ? prev.filter((p) => p !== path) : [...prev, path],
    );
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
            <h1 className="text-sm font-semibold truncate">Files · {activeWorkspace.name}</h1>
            <div className="text-xs truncate font-mono" style={{ color: 'var(--text-secondary)' }}>
              {activeWorkspace.displayPath}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-2 shrink-0">
          {selectedPaths.length > 0 && (
            <button
              type="button"
              onClick={() => {
                deleteWorkspaceFiles(selectedPaths, sid);
                setSelectedPaths([]);
              }}
              className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-medium"
              style={{ backgroundColor: 'var(--status-error)', color: '#fff' }}
            >
              <Trash2 className="w-3.5 h-3.5" />
              <span>Delete ({selectedPaths.length})</span>
            </button>
          )}
          <button
            type="button"
            onClick={() => setCreatingFile(true)}
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-medium"
            style={{
              backgroundColor: 'var(--accent-primary)',
              color: 'var(--accent-on-primary)',
            }}
          >
            <FilePlus2 className="w-3.5 h-3.5" />
            <span>New File</span>
          </button>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-3">
        {/* Search Filter */}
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
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder="Filter workspace files..."
            className="flex-1 bg-transparent text-xs outline-none"
          />
        </div>

        {/* Session Changes Strip */}
        {sid && changes.length > 0 && (
          <button
            type="button"
            onClick={() => navigate({ route: 'changes', sessionId: sid })}
            className="w-full flex items-center justify-between px-4 py-3 rounded-2xl border text-xs"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <span className="flex items-center gap-2 font-medium">
              <FileDiff className="w-4 h-4" style={{ color: 'var(--accent-primary)' }} />
              <span>{changes.length} file(s) modified in active chat</span>
            </span>
            <span className="font-mono tabular-nums">
              <span style={{ color: 'var(--status-success)' }}>+{totalAdds}</span>{' '}
              <span style={{ color: 'var(--status-error)' }}>-{totalDels}</span>
            </span>
          </button>
        )}

        {/* File Rows */}
        {files.length === 0 ? (
          <div
            className="rounded-2xl border p-8 text-center text-xs"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
              color: 'var(--text-secondary)',
            }}
          >
            No files match your filter.
          </div>
        ) : (
          <div
            className="rounded-2xl border divide-y overflow-hidden"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            {files.map((file) => {
              const checked = selectedPaths.includes(file.path);
              const change = changes.find((c) => c.path === file.path);
              return (
                <div
                  key={file.path}
                  className="flex items-center gap-3 px-4 py-3 hover:bg-white/5"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={() => toggleSelect(file.path)}
                    className="accent-[#0B57D0]"
                    aria-label={`Select ${file.path}`}
                  />
                  <button
                    type="button"
                    onClick={() =>
                      navigate({ route: 'viewer', viewerPath: file.path, viewerLine: 1 })
                    }
                    className="flex items-center gap-3 flex-1 min-w-0 text-left"
                  >
                    {file.isDirectory ? (
                      <Folder className="w-4 h-4 shrink-0" style={{ color: 'var(--accent-primary)' }} />
                    ) : (
                      <FileCode2 className="w-4 h-4 shrink-0" style={{ color: 'var(--accent-primary)' }} />
                    )}
                    <div className="min-w-0 flex-1">
                      <div className="text-xs font-mono font-medium truncate">{file.path}</div>
                      <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                        {file.size} B · {formatRelativeTime(file.updatedAt)}
                      </div>
                    </div>
                  </button>
                  {change && !change.isDeleted && (
                    <span className="text-[11px] font-mono tabular-nums shrink-0">
                      <span style={{ color: 'var(--status-success)' }}>+{change.added}</span>{' '}
                      <span style={{ color: 'var(--status-error)' }}>-{change.removed}</span>
                    </span>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      setRenamingPath(file.path);
                      setRenameTarget(file.path);
                    }}
                    className="p-1.5 rounded-lg hover:bg-white/10"
                    title="Rename file"
                  >
                    <Pencil className="w-3.5 h-3.5" />
                  </button>
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Create File Modal */}
      {creatingFile && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-sm rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-sm font-semibold">Create File</h3>
              <button type="button" onClick={() => setCreatingFile(false)}>
                <X className="w-4 h-4" />
              </button>
            </div>
            <input
              type="text"
              value={newFilePath}
              onChange={(e) => setNewFilePath(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && newFilePath.trim()) {
                  const p = newFilePath.trim();
                  writeWorkspaceFile(p, `// ${p}\n`, sid);
                  setCreatingFile(false);
                  setNewFilePath('');
                  navigate({ route: 'viewer', viewerPath: p, viewerLine: 1 });
                } else if (e.key === 'Escape') {
                  setCreatingFile(false);
                }
              }}
              placeholder="e.g. src/utils/helper.ts"
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
              autoFocus
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCreatingFile(false)}
                className="px-4 py-2 rounded-xl text-xs"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={!newFilePath.trim()}
                onClick={() => {
                  const p = newFilePath.trim();
                  writeWorkspaceFile(p, `// ${p}\n`, sid);
                  setCreatingFile(false);
                  setNewFilePath('');
                  navigate({ route: 'viewer', viewerPath: p, viewerLine: 1 });
                }}
                className="px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Create & Edit
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Rename File Modal */}
      {renamingPath && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div
            className="w-full max-w-sm rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <h3 className="text-sm font-semibold">Rename File</h3>
            <input
              type="text"
              value={renameTarget}
              onChange={(e) => setRenameTarget(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && renameTarget.trim()) {
                  renameWorkspaceFile(renamingPath, renameTarget.trim());
                  setRenamingPath(null);
                } else if (e.key === 'Escape') {
                  setRenamingPath(null);
                }
              }}
              className="w-full px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
              style={{ borderColor: 'var(--border-hairline)' }}
              autoFocus
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRenamingPath(null)}
                className="px-4 py-2 rounded-xl text-xs"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  renameWorkspaceFile(renamingPath, renameTarget);
                  setRenamingPath(null);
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
    </div>
  );
};

export const CodeEditorScreen: React.FC = () => {
  const {
    routeState,
    activeWorkspace,
    activeSession,
    writeWorkspaceFile,
    goBack,
  } = useHarness();

  const filePath = routeState.viewerPath || '';
  const file = activeWorkspace.files[filePath];
  const [content, setContent] = useState(file?.content ?? '');
  const [savedNotice, setSavedNotice] = useState(false);

  const lines = content.split('\n');
  const dirty = file ? content !== file.content : false;

  const handleSave = () => {
    if (!file) return;
    writeWorkspaceFile(filePath, content, activeSession?.id);
    setSavedNotice(true);
    setTimeout(() => setSavedNotice(false), 1600);
  };

  return (
    <div
      className="flex flex-col h-full min-h-0"
      onKeyDown={(e) => {
        if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's') {
          e.preventDefault();
          handleSave();
        }
      }}
    >
      <header
        className="flex items-center justify-between gap-3 px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
            <ArrowLeft className="w-5 h-5" />
          </button>
          <div className="min-w-0">
            <div className="text-sm font-mono font-semibold truncate">
              {filePath || 'Editor'} {dirty ? '•' : ''}
            </div>
            <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
              {lines.length} lines · {content.length} chars
              {routeState.viewerLine ? ` · Line ${routeState.viewerLine}` : ''}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-2">
          {dirty && file && (
            <button
              type="button"
              onClick={() => setContent(file.content)}
              className="px-3 py-2 rounded-xl border text-xs font-medium hover:bg-white/5"
              style={{ borderColor: 'var(--border-hairline)' }}
            >
              Revert
            </button>
          )}
          <button
            type="button"
            onClick={handleSave}
            disabled={!file}
            className="flex items-center gap-1.5 px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
            style={{
              backgroundColor: 'var(--accent-primary)',
              color: 'var(--accent-on-primary)',
            }}
          >
            {savedNotice ? <Check className="w-3.5 h-3.5" /> : <Save className="w-3.5 h-3.5" />}
            <span>{savedNotice ? 'Saved' : 'Save'}</span>
          </button>
        </div>
      </header>

      {!file ? (
        <div className="p-6 text-sm" style={{ color: 'var(--text-secondary)' }}>
          File &ldquo;{filePath}&rdquo; not found in {activeWorkspace.name}.
        </div>
      ) : (
        <div className="flex-1 flex min-h-0 overflow-hidden">
          {/* Line number gutter */}
          <div
            className="py-4 px-3 text-right font-mono text-xs select-none border-r overflow-hidden tabular-nums"
            style={{
              backgroundColor: 'var(--bg-surface-low)',
              borderColor: 'var(--border-hairline)',
              color: 'var(--text-secondary)',
            }}
          >
            {lines.map((_, idx) => (
              <div
                key={idx}
                className="leading-6"
                style={
                  routeState.viewerLine === idx + 1
                    ? { color: 'var(--accent-primary)', fontWeight: 700 }
                    : undefined
                }
              >
                {idx + 1}
              </div>
            ))}
          </div>
          <textarea
            value={content}
            onChange={(e) => setContent(e.target.value)}
            spellCheck={false}
            className="flex-1 p-4 font-mono text-xs leading-6 bg-transparent outline-none resize-none overflow-auto"
          />
        </div>
      )}
    </div>
  );
};

export const ChangesScreen: React.FC = () => {
  const { routeState, sessionChanges, goBack, navigate } = useHarness();
  const sid = routeState.sessionId || '';
  const changes = sessionChanges[sid] || [];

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
          <h1 className="text-sm font-semibold">Files Changed</h1>
          <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
            {changes.length} file(s) touched in this session
          </div>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto p-4 space-y-4">
        {changes.length === 0 ? (
          <div
            className="rounded-2xl border p-8 text-center text-xs"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
              color: 'var(--text-secondary)',
            }}
          >
            No files modified in this session yet.
          </div>
        ) : (
          changes.map((chg) => {
            const diff = computeLineDiff(chg.beforeContent, chg.afterContent);
            return (
              <div
                key={chg.path}
                className="rounded-2xl border overflow-hidden"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div
                  className="flex items-center justify-between px-4 py-2.5 border-b text-xs"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  <button
                    type="button"
                    onClick={() => navigate({ route: 'viewer', viewerPath: chg.path, viewerLine: 1 })}
                    className="font-mono font-semibold hover:underline"
                  >
                    {chg.path} {chg.isDeleted ? '(deleted)' : ''}
                  </button>
                  <span className="font-mono tabular-nums">
                    <span style={{ color: 'var(--status-success)' }}>+{chg.added}</span>{' '}
                    <span style={{ color: 'var(--status-error)' }}>-{chg.removed}</span>
                  </span>
                </div>
                <div className="overflow-x-auto text-xs font-mono leading-5 py-2">
                  {diff.lines.map((line, i) => (
                    <div
                      key={i}
                      className="px-4 flex gap-3"
                      style={{
                        backgroundColor:
                          line.type === 'add'
                            ? 'rgba(0, 229, 163, 0.10)'
                            : line.type === 'remove'
                              ? 'rgba(255, 180, 171, 0.12)'
                              : 'transparent',
                      }}
                    >
                      <span className="w-6 text-right opacity-50 select-none tabular-nums">
                        {line.lineNumberOld ?? ''}
                      </span>
                      <span className="w-6 text-right opacity-50 select-none tabular-nums">
                        {line.lineNumberNew ?? ''}
                      </span>
                      <span className="w-3 select-none">
                        {line.type === 'add' ? '+' : line.type === 'remove' ? '-' : ' '}
                      </span>
                      <span className="whitespace-pre">{line.text}</span>
                    </div>
                  ))}
                </div>
              </div>
            );
          })
        )}
      </div>
    </div>
  );
};
