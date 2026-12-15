export interface LinuxPackageInfo {
  name: string;
  version: string;
  category: 'core' | 'toolchain' | 'crypto' | 'media' | 'x11' | 'runtime';
}

export const DEFAULT_LINUX_PACKAGES: string[] = [
  'libandroid-support',
  'libiconv',
  'ncurses',
  'readline',
  'libbz2',
  'bzip2',
  'pcre2',
  'libandroid-selinux',
  'libc++',
  'libgmp',
  'zlib',
  'openssl3',
  'openssl',
  'coreutils',
  'libnghttp2',
  'libnghttp3',
  'libngtcp2',
  'libssh2',
  'liblzma',
  'zstd',
  'libcurl',
  'curl',
  'dash',
  'diffutils',
  'findutils',
  'libmpfr',
  'gawk',
  'grep',
  'gzip',
  'less',
  'libandroid-glob',
  'procps',
  'psmisc',
  'sed',
  'attr',
  'libacl',
  'tar',
  'termux-am',
  'termux-am-socket',
  'termux-core',
  'termux-exec',
  'libandroid-posix-semaphore',
  'libcap-ng',
  'libsmartcols',
  'util-linux',
  'xz-utils',
  'dialog',
  'termux-tools',
  'bash',
  'busybox',
  'libexpat',
  'git',
  'gh',
  'gdbm',
  'libcrypt',
  'libffi',
  'libsqlite',
  'ncurses-ui-libs',
  'python',
  'python-pip',
  'resolv-conf',
  'c-ares',
  'libicu',
  'nodejs',
  'npm',
  'ca-certificates-java',
  'libandroid-shmem',
  'libandroid-spawn',
  'libjpeg-turbo',
  'littlecms',
  'libandroid-sysv-semaphore',
  'alsa-lib',
  'libxau',
  'libxdmcp',
  'libxcb',
  'xorg-util-macros',
  'xorgproto',
  'libx11',
  'dbus',
  'libandroid-stub',
  'libandroid-execinfo',
  'libltdl',
  'libogg',
  'libflac',
  'libmpg123',
  'libmp3lame',
  'libopus',
  'libvorbis',
  'libsndfile',
  'libsoxr',
  'abseil-cpp',
  'libwebrtc-audio-processing',
  'speexdsp',
  'pulseaudio',
  'alsa-plugins',
  'openjdk-17',
  'ca-certificates',
];

export const CORE_TOOLCHAIN_PACKAGES = [
  'bash',
  'git',
  'gh',
  'python',
  'python-pip',
  'nodejs',
  'npm',
  'curl',
  'openssl',
  'openjdk-17',
];

export function filterLinuxPackages(packages: string[], query: string): string[] {
  const q = query.trim().toLowerCase();
  if (!q) return packages;
  return packages.filter((pkg) => pkg.toLowerCase().includes(q));
}

export function checkMissingPackages(
  installedPackages: string[],
  required: string[] = CORE_TOOLCHAIN_PACKAGES,
): { missing: string[]; present: string[]; healthy: boolean } {
  const installedSet = new Set(installedPackages.map((p) => p.toLowerCase()));
  const missing: string[] = [];
  const present: string[] = [];

  for (const pkg of required) {
    if (installedSet.has(pkg.toLowerCase())) {
      present.push(pkg);
    } else {
      missing.push(pkg);
    }
  }

  return {
    missing,
    present,
    healthy: missing.length === 0,
  };
}

export type NormalizedBrowserTarget =
  | { kind: 'workspace'; url: string }
  | { kind: 'http'; url: string }
  | { kind: 'invalid'; error: string };

export function normalizeBrowserUrl(raw: string): NormalizedBrowserTarget {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { kind: 'workspace', url: 'workspace://preview' };
  }

  const lower = trimmed.toLowerCase();
  if (lower.startsWith('javascript:') || lower.startsWith('data:') || lower.startsWith('vbscript:')) {
    return {
      kind: 'invalid',
      error: 'Blocked unsafe URL scheme. Use http://, https://, or workspace://preview.',
    };
  }

  if (lower.startsWith('workspace://')) {
    return { kind: 'workspace', url: trimmed };
  }

  if (lower.startsWith('http://') || lower.startsWith('https://')) {
    try {
      const parsed = new URL(trimmed);
      return { kind: 'http', url: parsed.toString() };
    } catch {
      return { kind: 'invalid', error: `Invalid URL format: "${trimmed}".` };
    }
  }

  if (/^localhost(:\d+)?(\/.*)?$/i.test(trimmed) || /^127\.0\.0\.1(:\d+)?(\/.*)?$/.test(trimmed)) {
    return { kind: 'http', url: `http://${trimmed}` };
  }

  if (!trimmed.includes(' ') && trimmed.includes('.')) {
    try {
      const parsed = new URL(`https://${trimmed}`);
      return { kind: 'http', url: parsed.toString() };
    } catch {
      return { kind: 'invalid', error: `Could not parse address "${trimmed}".` };
    }
  }

  // Treat plain text query as a DuckDuckGo/web search URL
  return {
    kind: 'http',
    url: `https://duckduckgo.com/?q=${encodeURIComponent(trimmed)}`,
  };
}

export function buildWorkspacePreviewHtml(workspaceName: string, files: Record<string, { content: string }>): string {
  const indexHtml = files['index.html']?.content;
  const appTsx = files['src/App.tsx']?.content;
  const readme = files['README.md']?.content;
  const fileNames = Object.keys(files).sort();

  const escapeHtml = (s: string) =>
    s
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;');

  const previewSource = appTsx || indexHtml || readme || 'No entrypoint file found.';
  const entryName = appTsx ? 'src/App.tsx' : indexHtml ? 'index.html' : 'README.md';

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>${escapeHtml(workspaceName)} — Local Preview</title>
  <style>
    * { box-sizing: border-box; }
    body {
      margin: 0;
      font-family: Inter, system-ui, -apple-system, sans-serif;
      background: #0d1016;
      color: #e6ebf5;
      padding: 20px;
      line-height: 1.5;
    }
    .card {
      max-width: 820px;
      margin: 0 auto;
      background: #151922;
      border: 1px solid #262d3d;
      border-radius: 16px;
      padding: 20px;
    }
    .badge {
      display: inline-block;
      padding: 3px 10px;
      border-radius: 999px;
      background: rgba(11, 87, 208, 0.25);
      color: #a8c7fa;
      font-size: 11px;
      font-weight: 600;
      margin-bottom: 10px;
    }
    h1 { margin: 0 0 6px; font-size: 20px; }
    p { margin: 0 0 16px; font-size: 13px; color: #9aa5b8; }
    .files {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-bottom: 16px;
    }
    .file {
      font-family: ui-monospace, SFMono-Regular, monospace;
      font-size: 11px;
      padding: 4px 8px;
      border-radius: 8px;
      background: #0d1016;
      border: 1px solid #262d3d;
      color: #c7d2e8;
    }
    pre {
      margin: 0;
      padding: 14px;
      border-radius: 12px;
      background: #090b10;
      border: 1px solid #222838;
      font-family: ui-monospace, SFMono-Regular, monospace;
      font-size: 12px;
      overflow-x: auto;
      color: #d6e2ff;
    }
  </style>
</head>
<body>
  <div class="card">
    <div class="badge">Local Workspace Preview · ${escapeHtml(entryName)}</div>
    <h1>${escapeHtml(workspaceName)}</h1>
    <p>Live sandbox preview rendered inside AndroidHarness Local Browser (${fileNames.length} tracked workspace files).</p>
    <div class="files">
      ${fileNames.map((f) => `<span class="file">${escapeHtml(f)}</span>`).join('')}
    </div>
    <pre>${escapeHtml(previewSource)}</pre>
  </div>
</body>
</html>`;
}
