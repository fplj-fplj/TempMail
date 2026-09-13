#!/usr/bin/env node
/**
 * Rewrites block comments that sit inside a parenthesised list into `//` line
 * comments, which Kotlin accepts between parameters.
 *
 *   data class Auth(
 *       val a: String = "",
 *       /** doc *\/                       ->   // doc
 *       val b: String = "",
 *   )
 *
 * A block comment there is a hard parse error ("Expecting comma or ')'") and the
 * resulting cascade of unresolved references makes it look like a hundred
 * unrelated bugs, so this is worth normalising mechanically rather than by hand.
 *
 * Multi-line block comments are collapsed to a single `//` line, keeping only
 * the text, because a `//` cannot span lines without repeating the marker.
 *
 * Usage:  node .tools/fix-block-comments-in-parens.js [--dry-run]
 */

'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const SRC = path.join(ROOT, 'app', 'src');
const dryRun = process.argv.includes('--dry-run');

function collectKt(dir, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) collectKt(p, acc);
    else if (e.name.endsWith('.kt')) acc.push(p);
  }
  return acc;
}

function sanitizeLine(text) {
  const out = [];
  let i = 0;
  let state = 'code';
  while (i < text.length) {
    const c = text[i];
    if (state === 'code') {
      if (c === '/' && text[i + 1] === '/') break;
      if (c === '"') { state = 'string'; out.push(' '); i++; continue; }
      if (c === "'") {
        const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
        if (m) { out.push(' ', ' '.repeat(m[0].length - 1)); i += m[0].length; continue; }
        out.push(' '); i++; continue;
      }
      out.push(c); i++; continue;
    }
    if (state === 'string') {
      if (c === '\\') { out.push(' ', ' '); i += 2; continue; }
      if (c === '"') { state = 'code'; out.push(' '); i++; continue; }
      out.push(' '); i++; continue;
    }
    i++;
  }
  return out.join('');
}

/** Strips the comment markers and collapses a block comment body to one line. */
function toLineComment(body, indent) {
  const text = body
    .replace(/^\s*\/\*+/, '')
    .replace(/\*\/\s*$/, '')
    .split('\n')
    .map((l) => l.replace(/^\s*\*?\s?/, '').trim())
    .filter((l) => l.length > 0)
    .join(' ')
    .trim();
  return text.length ? `${indent}// ${text}` : null;
}

let filesFixed = 0;
let rewrites = 0;

for (const file of collectKt(SRC).sort()) {
  const original = fs.readFileSync(file, 'utf8');
  const lines = original.split('\n');
  const out = [];
  let parenDepth = 0;
  let touched = 0;

  for (let idx = 0; idx < lines.length; idx++) {
    const raw = lines[idx];
    const line = sanitizeLine(raw);

    // Does a block comment OPEN on this line while we are inside parentheses?
    const openHere =
      parenDepth > 0 && /\/\*/.test(line) && !inStringOrLineComment(raw);
    if (openHere) {
      // Gather the whole comment; it may span several lines.
      let body = '';
      let j = idx;
      let done = false;
      while (j < lines.length && !done) {
        body += (j === idx ? '' : '\n') + lines[j];
        if (/\*\//.test(sanitizeLine(lines[j])) || /\*\//.test(lines[j])) done = true;
        else j++;
      }
      const indent = (raw.match(/^\s*/) || [''])[0];
      const replacement = toLineComment(body, indent);
      if (replacement) {
        out.push(replacement);
        touched++;
      } else {
        out.push(raw);
      }
      idx = j;
      continue;
    }

    // Track paren depth for the NEXT line using the sanitized text.
    for (let i = 0; i < line.length; i++) {
      if (line[i] === '(') parenDepth++;
      else if (line[i] === ')') parenDepth--;
    }
    out.push(raw);
  }

  if (touched > 0) {
    filesFixed++;
    rewrites += touched;
    console.log(
      `${dryRun ? 'would rewrite' : 'rewrote'} ${path.relative(ROOT, file).replace(/\\/g, '/')} (${touched})`,
    );
    if (!dryRun) fs.writeFileSync(file, out.join('\n'), 'utf8');
  }
}

function inStringOrLineComment(text) {
  // Conservative: treat a `/*` after `//` as not a block comment opener.
  const idx = text.indexOf('//');
  const block = text.indexOf('/*');
  return idx >= 0 && block > idx;
}

console.log(`\n${dryRun ? 'DRY RUN: ' : ''}files ${dryRun ? 'to rewrite' : 'rewritten'}: ${filesFixed}, comments: ${rewrites}`);
