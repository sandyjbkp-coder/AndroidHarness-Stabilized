import React, { useEffect, useMemo, useState } from 'react';
import {
  Activity,
  Archive,
  ArrowLeft,
  CheckCircle2,
  HardDrive,
  Plus,
  Search,
  Shield,
  Terminal as TerminalIcon,
  Trash2,
  X,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import {
  checkMissingPackages,
  CORE_TOOLCHAIN_PACKAGES,
  DEFAULT_LINUX_PACKAGES,
  filterLinuxPackages,
} from '../services/linuxEnvService';

const DEVICE_STORAGE_KEY = 'android_harness_terminal_device_v1';

interface TerminalDevicePrefs {
  linuxInstalled: boolean;
  packages: string[];
  sharedStorageGranted: boolean;
  backgroundUnrestricted: boolean;
}

function loadDevicePrefs(): TerminalDevicePrefs {
  try {
    const raw = localStorage.getItem(DEVICE_STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<TerminalDevicePrefs>;
      if (Array.isArray(parsed.packages)) {
        return {
          linuxInstalled: parsed.linuxInstalled ?? true,
          packages: parsed.packages,
          sharedStorageGranted: parsed.sharedStorageGranted ?? true,
          backgroundUnrestricted: parsed.backgroundUnrestricted ?? true,
        };
      }
    }
  } catch {
    // ignore storage errors
  }
  return {
    linuxInstalled: true,
    packages: DEFAULT_LINUX_PACKAGES,
    sharedStorageGranted: true,
    backgroundUnrestricted: true,
  };
}

export const TerminalDeviceScreen: React.FC = () => {
  const { goBack, navigate, terminal, togglePrivilegedTerminal } = useHarness();
  const [prefs, setPrefs] = useState<TerminalDevicePrefs>(() => loadDevicePrefs());
  const [showPackagesModal, setShowPackagesModal] = useState(false);
  const [pkgQuery, setPkgQuery] = useState('');
  const [newPkgName, setNewPkgName] = useState('');
  const [checkResult, setCheckResult] = useState<{
    healthy: boolean;
    missing: string[];
    presentCount: number;
  } | null>(null);
  const [confirmUninstall, setConfirmUninstall] = useState(false);
  const [statusNotice, setStatusNotice] = useState<string | null>(null);

  useEffect(() => {
    try {
      localStorage.setItem(DEVICE_STORAGE_KEY, JSON.stringify(prefs));
    } catch {
      // ignore storage quota errors
    }
  }, [prefs]);

  const filteredPackages = useMemo(
    () => filterLinuxPackages(prefs.packages, pkgQuery),
    [prefs.packages, pkgQuery],
  );

  const handleCheckMissing = () => {
    const res = checkMissingPackages(
      prefs.linuxInstalled ? prefs.packages : [],
      CORE_TOOLCHAIN_PACKAGES,
    );
    setCheckResult({
      healthy: res.healthy,
      missing: res.missing,
      presentCount: res.present.length,
    });
    setStatusNotice(
      res.healthy
        ? `All ${res.present.length} core Linux toolchain packages verified (${prefs.packages.length} total installed).`
        : `Missing ${res.missing.length} core package(s): ${res.missing.join(', ')}.`,
    );
  };

  const handleInstallMissing = () => {
    setPrefs((prev) => {
      const merged = Array.from(new Set([...prev.packages, ...DEFAULT_LINUX_PACKAGES]));
      return { ...prev, linuxInstalled: true, packages: merged };
    });
    setCheckResult({
      healthy: true,
      missing: [],
      presentCount: CORE_TOOLCHAIN_PACKAGES.length,
    });
    setStatusNotice('Restored all missing core Linux packages.');
  };

  const handleAddPackage = () => {
    const clean = newPkgName.trim().toLowerCase().replace(/[^a-z0-9.+_-]/g, '');
    if (!clean) return;
    setPrefs((prev) => ({
      ...prev,
      linuxInstalled: true,
      packages: prev.packages.includes(clean) ? prev.packages : [...prev.packages, clean],
    }));
    setNewPkgName('');
    setStatusNotice(`Installed package "${clean}".`);
  };

  const handleRemovePackage = (pkg: string) => {
    setPrefs((prev) => ({
      ...prev,
      packages: prev.packages.filter((p) => p !== pkg),
    }));
  };

  const handleUninstallConfirm = () => {
    setPrefs((prev) => ({
      ...prev,
      linuxInstalled: false,
      packages: [],
    }));
    setConfirmUninstall(false);
    setCheckResult(null);
    setStatusNotice('Linux environment uninstalled. Click Install to restore packages.');
  };

  const handleReinstallAll = () => {
    setPrefs((prev) => ({
      ...prev,
      linuxInstalled: true,
      packages: DEFAULT_LINUX_PACKAGES,
    }));
    setCheckResult(null);
    setStatusNotice(`Linux environment installed (${DEFAULT_LINUX_PACKAGES.length} packages ready).`);
  };

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center gap-3 px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <button
          type="button"
          onClick={goBack}
          className="p-2 rounded-xl hover:bg-white/5"
          aria-label="Back to settings"
        >
          <ArrowLeft className="w-5 h-5" />
        </button>
        <h1 className="text-base font-semibold">Terminal &amp; device</h1>
      </header>

      <div className="flex-1 overflow-y-auto px-4 py-5 space-y-5 max-w-2xl w-full mx-auto">
        {/* Hero Description Row */}
        <div className="flex items-center gap-4">
          <div
            className="w-12 h-12 rounded-2xl flex items-center justify-center shrink-0"
            style={{ backgroundColor: '#1a56db', color: '#ffffff' }}
          >
            <TerminalIcon className="w-6 h-6" />
          </div>
          <p className="text-sm leading-snug" style={{ color: 'var(--text-secondary)' }}>
            Linux tools, root access, storage permissions and background access
          </p>
        </div>

        {/* Section Title */}
        <div className="text-xs font-medium pt-1" style={{ color: 'var(--text-secondary)' }}>
          Terminal &amp; environment
        </div>

        {/* Linux Environment Card */}
        <section
          className="rounded-3xl border p-4 space-y-3.5"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-start justify-between gap-3">
            <div className="flex items-start gap-3 min-w-0">
              <TerminalIcon className="w-5 h-5 mt-0.5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
              <div className="min-w-0">
                <div className="text-sm font-semibold">Linux environment</div>
                <div className="text-xs mt-0.5" style={{ color: 'var(--text-secondary)' }}>
                  bash, git, gh, python, pip, node, npm
                </div>
              </div>
            </div>
            <span
              className="text-xs font-semibold shrink-0"
              style={{ color: prefs.linuxInstalled ? '#34d399' : 'var(--status-error)' }}
            >
              {prefs.linuxInstalled ? 'Installed' : 'Not installed'}
            </span>
          </div>

          <p
            className="text-xs leading-relaxed break-words"
            style={{ color: 'var(--text-secondary)' }}
          >
            {prefs.linuxInstalled
              ? `Packages (${prefs.packages.length}): ${prefs.packages.join(', ')}`
              : 'Linux toolchain packages are currently uninstalled. Reinstall to restore bash, git, python, node, and 97 system packages.'}
          </p>

          <div className="flex flex-wrap items-center gap-2 pt-1">
            <button
              type="button"
              onClick={() => setShowPackagesModal(true)}
              className="flex items-center gap-1.5 px-4 py-2 rounded-full text-xs font-medium hover:opacity-90"
              style={{
                backgroundColor: 'rgba(138, 180, 248, 0.16)',
                color: '#d2e3fc',
              }}
            >
              <Archive className="w-3.5 h-3.5" />
              <span>Packages</span>
            </button>

            <button
              type="button"
              onClick={handleCheckMissing}
              className="px-4 py-2 rounded-full border text-xs font-medium hover:bg-white/5"
              style={{ borderColor: 'var(--border-hairline)' }}
            >
              Check missing
            </button>

            {prefs.linuxInstalled ? (
              !confirmUninstall ? (
                <button
                  type="button"
                  onClick={() => setConfirmUninstall(true)}
                  className="px-4 py-2 rounded-full border text-xs font-medium hover:bg-white/5"
                  style={{ borderColor: 'var(--border-hairline)' }}
                >
                  Uninstall
                </button>
              ) : (
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={handleUninstallConfirm}
                    className="px-3.5 py-2 rounded-full text-xs font-medium"
                    style={{ backgroundColor: 'var(--status-error)', color: '#fff' }}
                  >
                    Confirm uninstall
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmUninstall(false)}
                    className="px-3 py-2 rounded-full border text-xs font-medium"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    Cancel
                  </button>
                </div>
              )
            ) : (
              <button
                type="button"
                onClick={handleReinstallAll}
                className="px-4 py-2 rounded-full text-xs font-medium"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Install Linux env
              </button>
            )}
          </div>

          {statusNotice && (
            <div
              role="status"
              className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border px-3 py-2 text-xs"
              style={{
                backgroundColor: 'var(--bg-surface-low)',
                borderColor:
                  checkResult && !checkResult.healthy
                    ? 'var(--status-error)'
                    : 'var(--border-hairline)',
              }}
            >
              <div className="flex items-center gap-2 min-w-0">
                <CheckCircle2
                  className="w-4 h-4 shrink-0"
                  style={{
                    color:
                      checkResult && !checkResult.healthy ? 'var(--status-error)' : '#34d399',
                  }}
                />
                <span>{statusNotice}</span>
              </div>
              {checkResult && !checkResult.healthy && (
                <button
                  type="button"
                  onClick={handleInstallMissing}
                  className="px-3 py-1 rounded-full text-xs font-medium"
                  style={{
                    backgroundColor: 'var(--accent-primary)',
                    color: 'var(--accent-on-primary)',
                  }}
                >
                  Restore missing
                </button>
              )}
            </div>
          )}
        </section>

        {/* Capabilities Group Card */}
        <section
          className="rounded-3xl border divide-y overflow-hidden"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <button
            type="button"
            onClick={() => navigate({ route: 'terminal' })}
            className="w-full flex items-center justify-between gap-3 px-4 py-3.5 text-left hover:bg-white/5"
            style={{ borderColor: 'var(--border-hairline)' }}
          >
            <div className="flex items-center gap-3 min-w-0">
              <TerminalIcon className="w-5 h-5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
              <div className="min-w-0">
                <div className="text-sm font-medium">App workspace shell</div>
                <div className="text-xs truncate" style={{ color: 'var(--text-secondary)' }}>
                  Full Linux toolchain in the private workspace
                </div>
              </div>
            </div>
            <span
              className="text-xs font-semibold shrink-0"
              style={{ color: prefs.linuxInstalled ? '#34d399' : 'var(--text-secondary)' }}
            >
              {prefs.linuxInstalled ? 'Ready' : 'Offline'}
            </span>
          </button>

          <button
            type="button"
            onClick={() =>
              setPrefs((prev) => ({
                ...prev,
                sharedStorageGranted: !prev.sharedStorageGranted,
              }))
            }
            className="w-full flex items-center justify-between gap-3 px-4 py-3.5 text-left hover:bg-white/5"
            style={{ borderColor: 'var(--border-hairline)' }}
          >
            <div className="flex items-center gap-3 min-w-0">
              <HardDrive className="w-5 h-5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
              <div className="min-w-0">
                <div className="text-sm font-medium">Shared storage</div>
                <div className="text-xs truncate" style={{ color: 'var(--text-secondary)' }}>
                  Read/write any folder on the device
                </div>
              </div>
            </div>
            <span
              className="text-xs font-semibold shrink-0"
              style={{ color: prefs.sharedStorageGranted ? '#34d399' : 'var(--text-secondary)' }}
            >
              {prefs.sharedStorageGranted ? 'All files ✓' : 'Workspace only'}
            </span>
          </button>

          <button
            type="button"
            onClick={togglePrivilegedTerminal}
            className="w-full flex items-center justify-between gap-3 px-4 py-3.5 text-left hover:bg-white/5"
            style={{ borderColor: 'var(--border-hairline)' }}
          >
            <div className="flex items-center gap-3 min-w-0">
              <Shield className="w-5 h-5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
              <div className="min-w-0">
                <div className="text-sm font-medium">System paths &amp; any folder</div>
                <div className="text-xs truncate" style={{ color: 'var(--text-secondary)' }}>
                  Elevated shell access via root
                </div>
              </div>
            </div>
            <span
              className="text-xs font-semibold shrink-0"
              style={{ color: terminal.privileged ? '#34d399' : 'var(--text-secondary)' }}
            >
              {terminal.privileged ? 'Root ✓' : 'Standard'}
            </span>
          </button>
        </section>

        {/* Storage Access Card */}
        <button
          type="button"
          onClick={() =>
            setPrefs((prev) => ({
              ...prev,
              sharedStorageGranted: !prev.sharedStorageGranted,
            }))
          }
          className="w-full rounded-3xl border px-4 py-3.5 flex items-center justify-between gap-3 text-left hover:bg-white/5"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-center gap-3 min-w-0">
            <HardDrive className="w-5 h-5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
            <div className="min-w-0">
              <div className="text-sm font-medium">Storage access</div>
              <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                {prefs.sharedStorageGranted
                  ? 'Granted: the shell and file tools can use real paths anywhere.'
                  : 'Restricted: limited to the active workspace folder.'}
              </div>
            </div>
          </div>
          <span
            className="text-xs font-semibold shrink-0"
            style={{ color: prefs.sharedStorageGranted ? '#34d399' : 'var(--text-secondary)' }}
          >
            {prefs.sharedStorageGranted ? 'Granted' : 'Restricted'}
          </span>
        </button>

        {/* Root Access Card */}
        <button
          type="button"
          onClick={togglePrivilegedTerminal}
          className="w-full rounded-3xl border px-4 py-3.5 flex items-center justify-between gap-3 text-left hover:bg-white/5"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-center gap-3 min-w-0">
            <Shield className="w-5 h-5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
            <div className="min-w-0">
              <div className="text-sm font-medium">Root access</div>
              <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                {terminal.privileged
                  ? 'Granted: system paths unlocked.'
                  : 'Tap to unlock elevated root shell mode (uid 0).'}
              </div>
            </div>
          </div>
          <span
            className="text-xs font-semibold shrink-0"
            style={{ color: terminal.privileged ? '#34d399' : 'var(--text-secondary)' }}
          >
            {terminal.privileged ? 'Granted' : 'Off'}
          </span>
        </button>

        {/* Background Access Card */}
        <button
          type="button"
          onClick={() =>
            setPrefs((prev) => ({
              ...prev,
              backgroundUnrestricted: !prev.backgroundUnrestricted,
            }))
          }
          className="w-full rounded-3xl border px-4 py-3.5 flex items-center justify-between gap-3 text-left hover:bg-white/5"
          style={{
            backgroundColor: 'var(--bg-surface-container)',
            borderColor: 'var(--border-hairline)',
          }}
        >
          <div className="flex items-center gap-3 min-w-0">
            <Activity className="w-5 h-5 shrink-0" style={{ color: 'var(--text-secondary)' }} />
            <div className="min-w-0">
              <div className="text-sm font-medium">Background access</div>
              <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                {prefs.backgroundUnrestricted
                  ? 'Unrestricted: agent tasks and terminal sessions stay active in background.'
                  : 'Optimized: system may pause idle terminal jobs.'}
              </div>
            </div>
          </div>
          <span
            className="text-xs font-semibold shrink-0"
            style={{ color: prefs.backgroundUnrestricted ? '#34d399' : 'var(--text-secondary)' }}
          >
            {prefs.backgroundUnrestricted ? 'Active' : 'Limited'}
          </span>
        </button>
      </div>

      {/* Interactive Linux Packages Manager Modal */}
      {showPackagesModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4">
          <div
            className="w-full max-w-lg rounded-3xl border flex flex-col max-h-[82vh] overflow-hidden"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div
              className="flex items-center justify-between px-4 py-3.5 border-b shrink-0"
              style={{ borderColor: 'var(--border-hairline)' }}
            >
              <div>
                <h2 className="text-sm font-semibold">Linux Packages ({prefs.packages.length})</h2>
                <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                  Search, install, or remove toolchain packages
                </div>
              </div>
              <button
                type="button"
                onClick={() => setShowPackagesModal(false)}
                className="p-1.5 rounded-xl hover:bg-white/10"
                aria-label="Close packages manager"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="p-4 space-y-3 border-b shrink-0" style={{ borderColor: 'var(--border-hairline)' }}>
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
                  value={pkgQuery}
                  onChange={(e) => setPkgQuery(e.target.value)}
                  placeholder="Filter installed packages (e.g. python, git, node)..."
                  aria-label="Filter installed packages"
                  className="flex-1 bg-transparent text-xs outline-none"
                />
              </div>

              <div className="flex items-center gap-2">
                <input
                  type="text"
                  value={newPkgName}
                  onChange={(e) => setNewPkgName(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      handleAddPackage();
                    }
                  }}
                  placeholder="Install package (e.g. ripgrep, jq, tmux)..."
                  aria-label="Install package name"
                  className="flex-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                />
                <button
                  type="button"
                  disabled={!newPkgName.trim()}
                  onClick={handleAddPackage}
                  className="flex items-center gap-1 px-3.5 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                  style={{
                    backgroundColor: 'var(--accent-primary)',
                    color: 'var(--accent-on-primary)',
                  }}
                >
                  <Plus className="w-3.5 h-3.5" />
                  <span>Install</span>
                </button>
              </div>
            </div>

            <div className="flex-1 overflow-y-auto p-3 space-y-1.5">
              {filteredPackages.length === 0 ? (
                <div className="text-center py-6 text-xs" style={{ color: 'var(--text-secondary)' }}>
                  No installed packages match &ldquo;{pkgQuery}&rdquo;.
                </div>
              ) : (
                filteredPackages.map((pkg) => (
                  <div
                    key={pkg}
                    className="flex items-center justify-between px-3 py-2 rounded-xl border text-xs"
                    style={{
                      backgroundColor: 'var(--bg-surface-low)',
                      borderColor: 'var(--border-hairline)',
                    }}
                  >
                    <span className="font-mono">{pkg}</span>
                    <button
                      type="button"
                      onClick={() => handleRemovePackage(pkg)}
                      className="p-1 rounded-lg hover:bg-white/10"
                      title={`Remove ${pkg}`}
                      aria-label={`Remove ${pkg}`}
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                ))
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
