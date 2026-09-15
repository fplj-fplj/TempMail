#!/usr/bin/env node
/**
 * Prints every block-comment delimiter in a Kotlin file with the resulting
 * nesting depth, then reports the final depth.
 *
 * Used to locate an imbalance whose reported line is the END of the file — the
 * real cause is always upstream, and finding it by eye in a file full of paths
 * such as `/admin/*` is unreliable.
 *
 * Usage:  node .tools/trace-comments.js <path>
 */
'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const target = process.argv[2];
if (!target) {
  console.error('usage: node .tools/trace-comments.js <path>');
  process.exit(2);
}
const file = path.isAbsolute(target) ? target : path.join(ROOT, target);
const text = fs.readFileSync(file, 'utf8');

const log = [];
let i = 0;
let line = 1;
let depth = 0;
let state = 'code';

const snippet = (at) => {
  const end = text.indexOf('\n', at);
  return text.slice(at, end < 0 ? at + 40 : Math.min(end, at + 64)).trim();
};

while (i < text.length) {
  const c = text[i];
  const n1 = text[i + 1] || '';
  const n2 = text[i + 2] || '';

  if (c === '\n') { line++; i++; continue; }

  if (state === 'code') {
    if (c === '/' && n1 === '/') { while (i < text.length && text[i] !== '\n') i++; continue; }
    if (c === '/' && n1 === '*') {
      depth = 1;
      state = 'comment';
      log.push([line, 'OPEN', depth, snippet(i)]);
      i += 2;
      continue;
    }
    if (c === '"' && n1 === '"' && n2 === '"') {
      i += 3;
      while (i < text.length && !(text[i] === '"' && text[i + 1] === '"' && text[i + 2] === '"')) {
        if (text[i] === '\n') line++;
        i++;
      }
      i += 3;
      continue;
    }
    if (c === '"') {
      i++;
      while (i < text.length) {
        if (text[i] === '\\') { i += 2; continue; }
        if (text[i] === '"') { i++; break; }
        if (text[i] === '\n') line++;
        i++;
      }
      continue;
    }
    if (c === "'") {
      const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
      if (m) { i += m[0].length; continue; }
    }
    i++;
    continue;
  }

  // state === 'comment'
  if (c === '/' && n1 === '*') {
    depth++;
    log.push([line, 'OPEN', depth, snippet(i)]);
    i += 2;
    continue;
  }
  if (c === '*' && n1 === '/') {
    depth--;
    log.push([line, 'close', depth, snippet(i)]);
    i += 2;
    if (depth === 0) state = 'code';
    continue;
  }
  i++;
}

console.log(`${path.relative(ROOT, file)}`);
for (const [ln, kind, d, txt] of log) {
  console.log(`  L${String(ln).padStart(4)}  ${kind.padEnd(5)} depth=${d}  ${txt}`);
}
console.log(`\nfinal depth: ${depth}   final state: ${state}`);
process.exit(depth === 0 && state === 'code' ? 0 : 1);
