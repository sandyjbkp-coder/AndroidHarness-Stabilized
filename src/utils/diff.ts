export interface DiffLine {
  type: 'context' | 'add' | 'remove';
  lineNumberOld: number | null;
  lineNumberNew: number | null;
  text: string;
}

export function computeLineDiff(beforeText: string, afterText: string): {
  lines: DiffLine[];
  added: number;
  removed: number;
} {
  const a = beforeText === '' ? [] : beforeText.split('\n');
  const b = afterText === '' ? [] : afterText.split('\n');

  // Simple LCS diff for clean line-by-line visualization
  const m = a.length;
  const n = b.length;
  const dp: number[][] = Array.from({ length: m + 1 }, () => Array(n + 1).fill(0));

  for (let i = m - 1; i >= 0; i--) {
    for (let j = n - 1; j >= 0; j--) {
      if (a[i] === b[j]) {
        dp[i][j] = dp[i + 1][j + 1] + 1;
      } else {
        dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
  }

  const lines: DiffLine[] = [];
  let i = 0;
  let j = 0;
  let oldLine = 1;
  let newLine = 1;
  let added = 0;
  let removed = 0;

  while (i < m && j < n) {
    if (a[i] === b[j]) {
      lines.push({
        type: 'context',
        lineNumberOld: oldLine++,
        lineNumberNew: newLine++,
        text: a[i],
      });
      i++;
      j++;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      lines.push({
        type: 'remove',
        lineNumberOld: oldLine++,
        lineNumberNew: null,
        text: a[i],
      });
      removed++;
      i++;
    } else {
      lines.push({
        type: 'add',
        lineNumberOld: null,
        lineNumberNew: newLine++,
        text: b[j],
      });
      added++;
      j++;
    }
  }

  while (i < m) {
    lines.push({
      type: 'remove',
      lineNumberOld: oldLine++,
      lineNumberNew: null,
      text: a[i],
    });
    removed++;
    i++;
  }

  while (j < n) {
    lines.push({
      type: 'add',
      lineNumberOld: null,
      lineNumberNew: newLine++,
      text: b[j],
    });
    added++;
    j++;
  }

  return { lines, added, removed };
}

export function formatRelativeTime(ts: number): string {
  const diff = Math.max(0, Date.now() - ts);
  const mins = Math.floor(diff / 60000);
  if (mins < 1) return 'just now';
  if (mins < 60) return `${mins}m ago`;
  const hours = Math.floor(mins / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  if (days < 7) return `${days}d ago`;
  return new Date(ts).toLocaleDateString();
}

export function formatDuration(ms: number): string {
  if (!ms || ms < 0) return '0ms';
  if (ms < 1000) return `${Math.round(ms)}ms`;
  const secs = ms / 1000;
  if (secs < 60) return `${secs.toFixed(1)}s`;
  const mins = Math.floor(secs / 60);
  const rem = Math.round(secs % 60);
  return `${mins}m ${rem}s`;
}

export function formatTokenCount(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return String(n);
}

export function fuzzyMatch(text: string, query: string): boolean {
  const hay = text.toLowerCase();
  const needle = query.trim().toLowerCase();
  if (!needle) return true;
  if (hay.includes(needle)) return true;
  let j = 0;
  for (let i = 0; i < hay.length && j < needle.length; i++) {
    if (hay[i] === needle[j]) j++;
  }
  return j === needle.length;
}
