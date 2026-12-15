import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildWorkspacePreviewHtml,
  checkMissingPackages,
  DEFAULT_LINUX_PACKAGES,
  filterLinuxPackages,
  normalizeBrowserUrl,
} from './linuxEnvService';

test('DEFAULT_LINUX_PACKAGES contains all 97 expected packages', () => {
  assert.equal(DEFAULT_LINUX_PACKAGES.length, 97);
  assert.ok(DEFAULT_LINUX_PACKAGES.includes('bash'));
  assert.ok(DEFAULT_LINUX_PACKAGES.includes('python'));
  assert.ok(DEFAULT_LINUX_PACKAGES.includes('nodejs'));
  assert.ok(DEFAULT_LINUX_PACKAGES.includes('openjdk-17'));
  assert.ok(DEFAULT_LINUX_PACKAGES.includes('ca-certificates'));
});

test('filterLinuxPackages filters case-insensitively', () => {
  const pythonPkgs = filterLinuxPackages(DEFAULT_LINUX_PACKAGES, 'PYTHON');
  assert.deepEqual(pythonPkgs, ['python', 'python-pip']);
  assert.equal(filterLinuxPackages(DEFAULT_LINUX_PACKAGES, '').length, 97);
});

test('checkMissingPackages detects missing and healthy toolchains', () => {
  const full = checkMissingPackages(DEFAULT_LINUX_PACKAGES);
  assert.equal(full.healthy, true);
  assert.equal(full.missing.length, 0);

  const partial = checkMissingPackages(DEFAULT_LINUX_PACKAGES.filter((p) => p !== 'python' && p !== 'gh'));
  assert.equal(partial.healthy, false);
  assert.deepEqual(partial.missing, ['gh', 'python']);
});

test('normalizeBrowserUrl handles workspace, localhost, domains, queries, and blocks unsafe schemes', () => {
  assert.deepEqual(normalizeBrowserUrl(''), { kind: 'workspace', url: 'workspace://preview' });
  assert.deepEqual(normalizeBrowserUrl('workspace://preview'), { kind: 'workspace', url: 'workspace://preview' });
  assert.deepEqual(normalizeBrowserUrl('localhost:3000'), { kind: 'http', url: 'http://localhost:3000' });
  assert.deepEqual(normalizeBrowserUrl('example.com'), { kind: 'http', url: 'https://example.com/' });

  const blocked = normalizeBrowserUrl('javascript:alert(1)');
  assert.equal(blocked.kind, 'invalid');

  const query = normalizeBrowserUrl('meta ads api docs');
  assert.equal(query.kind, 'http');
  if (query.kind === 'http') {
    assert.ok(query.url.includes('duckduckgo.com/?q=meta%20ads%20api%20docs'));
  }
});

test('buildWorkspacePreviewHtml escapes HTML and renders workspace metadata', () => {
  const html = buildWorkspacePreviewHtml('TestApp', {
    'src/App.tsx': { content: 'export const App = () => <div>Hello</div>;' },
  });
  assert.ok(html.includes('TestApp'));
  assert.ok(html.includes('&lt;div&gt;Hello&lt;/div&gt;'));
});
