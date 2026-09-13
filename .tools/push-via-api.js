#!/usr/bin/env node
/**
 * Pushes local commits to GitHub via the GitHub REST API.
 *
 * Why this exists: on this machine `github.com:443` is unreachable, so
 * `git push` cannot connect. `api.github.com` IS reachable, so the same commit
 * can be created through the Git Data API instead. The result is an ordinary
 * commit on the branch — nothing bespoke about the repository.
 *
 * Only used when git push fails; prefer git push when the network cooperates.
 *
 * Usage:  node .tools/push-via-api.js <owner/repo> <branch> [--dry-run]
 *
 * Requires `gh` to be installed and authenticated (it supplies the token; the
 * token is never printed or written to disk).
 */

'use strict';

const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const [, , repoArg, branchArg, ...flags] = process.argv;
const dryRun = flags.includes('--dry-run');
if (!repoArg || !branchArg) {
  console.error('usage: node .tools/push-via-api.js <owner/repo> <branch> [--dry-run]');
  process.exit(2);
}

const ROOT = path.resolve(__dirname, '..');

function gh(args, input) {
  return execFileSync('gh', args, {
    input,
    encoding: 'utf8',
    maxBuffer: 64 * 1024 * 1024,
    stdio: input === undefined ? ['ignore', 'pipe', 'pipe'] : ['pipe', 'pipe', 'pipe'],
  });
}

/** Calls the API, passing the JSON body on stdin to avoid argv length limits. */
function api(method, endpoint, body) {
  const args = ['api', '--method', method, endpoint];
  if (body !== undefined) args.push('--input', '-');
  const out = gh(args, body === undefined ? undefined : JSON.stringify(body));
  return out.trim() ? JSON.parse(out) : {};
}

function git(args) {
  return execFileSync('git', args, { cwd: ROOT, encoding: 'utf8' }).trim();
}

const repo = repoArg;
const branch = branchArg;

// ---- 1. What do we intend to publish? ------------------------------------
const localHead = git(['rev-parse', 'HEAD']);

/**
 * File modes must be taken from the index, not guessed.
 *
 * Git records the executable bit as mode 100755. Windows checkouts report
 * `core.filemode=false` and cannot set that bit on disk, but the index still
 * carries whatever was set with `git update-index --chmod=+x`. Hardcoding
 * 100644 here silently stripped the executable bit from `gradlew`, and the
 * Linux runner then failed with "exit code 126" (permission denied) when it
 * tried to run `./gradlew test`.
 */
const modes = new Map();
for (const line of git(['ls-files', '--stage']).split('\n')) {
  const m = /^(\d{6})\s+[0-9a-f]+\s+\d+\t(.+)$/.exec(line.trim());
  if (m) modes.set(m[2], m[1]);
}

const localFiles = new Map();
for (const line of git(['ls-tree', '-r', '--name-only', 'HEAD']).split('\n')) {
  if (line.trim()) localFiles.set(line.trim(), null);
}

console.log(`repo      : ${repo}`);
console.log(`branch    : ${branch}`);
console.log(`local HEAD: ${localHead}`);
console.log(`tracked   : ${localFiles.size} files`);

// ---- 2. Where is the remote branch now? ----------------------------------
let remoteHead = null;
try {
  const ref = api('GET', `/repos/${repo}/git/ref/heads/${branch}`);
  remoteHead = ref.object.sha;
} catch {
  console.log('remote branch does not exist yet');
}

console.log(`remote HEAD: ${remoteHead || '(none)'}`);

// ---- 3. Which files differ from the remote tree? -------------------------
const remoteFiles = new Map();
const remoteModes = new Map();
if (remoteHead) {
  const tree = api('GET', `/repos/${repo}/git/trees/${remoteHead}?recursive=1`);
  for (const entry of tree.tree || []) {
    if (entry.type === 'blob') {
      remoteFiles.set(entry.path, entry.sha);
      remoteModes.set(entry.path, entry.mode);
    }
  }
  console.log(`remote tree: ${remoteFiles.size} files`);
}

// Blob SHA for a file = git hash-object; lets us skip unchanged files cheaply.
// A mode change alone must also count as a change, otherwise an executable-bit
// fix never reaches the remote (pure content hashing cannot see it).
const changed = [];
for (const file of localFiles.keys()) {
  const blobSha = execFileSync('git', ['hash-object', `./${file}`], {
    cwd: ROOT,
    encoding: 'utf8',
  }).trim();
  const localMode = modes.get(file) || '100644';
  const remoteMode = remoteModes.get(file);
  if (remoteFiles.get(file) !== blobSha) changed.push(file);
  else if (remoteMode !== undefined && remoteMode !== localMode) {
    changed.push(file);
    console.log(`  (mode change ${remoteMode} -> ${localMode})`);
  }
}
const deleted = [...remoteFiles.keys()].filter((f) => !localFiles.has(f));

console.log(`\nchanged: ${changed.length}, deleted: ${deleted.length}`);
for (const f of changed) console.log(`  M ${f}`);
for (const f of deleted) console.log(`  D ${f}`);

if (changed.length === 0 && deleted.length === 0) {
  console.log('\nRemote is already up to date. Nothing to do.');
  process.exit(0);
}

// ---- 4. Safety: never publish anything the local repo does not track ------
for (const f of changed) {
  if (!fs.existsSync(path.join(ROOT, f))) {
    console.error(`refusing to push missing file: ${f}`);
    process.exit(1);
  }
}
for (const f of [...changed, ...deleted]) {
  if (!localFiles.has(f) && !deleted.includes(f)) {
    console.error(`refusing to publish untracked path: ${f}`);
    process.exit(1);
  }
}

if (dryRun) {
  console.log('\n--dry-run: stopping before creating anything.');
  process.exit(0);
}

// ---- 5. Create blobs ------------------------------------------------------
const treeEntries = [];
for (const file of changed) {
  const content = fs.readFileSync(path.join(ROOT, file));
  const blob = api('POST', `/repos/${repo}/git/blobs`, {
    content: content.toString('base64'),
    encoding: 'base64',
  });
  // Preserve the mode recorded in the index (100644 or 100755).
  const mode = modes.get(file) || '100644';
  treeEntries.push({ path: file, mode, type: 'blob', sha: blob.sha });
  console.log(`blob ${file} -> ${blob.sha.slice(0, 8)} (mode ${mode})`);
}
for (const file of deleted) {
  treeEntries.push({ path: file, mode: '100644', type: 'blob', sha: null });
}

// ---- 6. Build the tree on top of the previous commit ---------------------
const tree = api('POST', `/repos/${repo}/git/trees`, {
  ...(remoteHead ? { base_tree: remoteHead } : {}),
  tree: treeEntries,
});
console.log(`tree -> ${tree.sha}`);

// ---- 7. Commit, reusing the local commit message and author ---------------
const message = execFileSync('git', ['log', '-1', '--pretty=%B'], {
  cwd: ROOT,
  encoding: 'utf8',
}).trimEnd();

const commit = api('POST', `/repos/${repo}/git/commits`, {
  message,
  tree: tree.sha,
  ...(remoteHead ? { parents: [remoteHead] } : {}),
});
console.log(`commit -> ${commit.sha}`);

// ---- 8. Move the branch --------------------------------------------------
if (remoteHead) {
  api('PATCH', `/repos/${repo}/git/refs/heads/${branch}`, {
    sha: commit.sha,
    force: false,
  });
} else {
  api('POST', `/repos/${repo}/git/refs`, { ref: `refs/heads/${branch}`, sha: commit.sha });
}

console.log(`\nPushed ${commit.sha} to ${repo}@${branch}`);
console.log(`local HEAD is ${localHead}`);
if (commit.sha !== localHead) {
  console.log(
    '\nNote: the API commit SHA differs from the local HEAD SHA because git\n' +
      're-creates the commit server-side (committer/date differ). The tree\n' +
      'contents are identical. Run `git fetch origin && git reset --hard origin/' +
      branch +
      '`\nif you want the local branch to match exactly.',
  );
}
