// Build a tailored .docx from a master .docx WITHOUT changing its styling.
//
// Usage:
//   node skills/job-application/scripts/tailor_docx.cjs --src master.docx --out tailored.docx --spec spec.json
//
// spec.json shape (all keys except templates/content are optional):
// {
//   "keep_until": 6,
//   "subtitle": {"index": 2, "text": "New subtitle text"},
//   "templates": {"h2": 8, "h3": 9, "li": 10, "body": 28, "sum": 7},
//   "keep_with_next": ["h2", "h3"],
//   "content": [
//     ["h2", [["SECTION TITLE", null, null]]],
//     ["h3", [["Role ", null, null], ["Company, 2024 - 2026", null, true]]],
//     ["li", [["portfolio", null, null, "https://example.com/portfolio"]]]
//   ]
// }
//
// - "templates" maps a logical kind -> paragraph index in the MASTER to clone.
// - Each content segment is [text, bold, italic, url?]; null = inherit. When url
//   is given the segment becomes a real Word hyperlink (relationship added).
// - "keep_with_next" kinds get <w:keepNext/> so headings are not orphaned.
// - "keep_until" keeps whole top-level body elements (paragraphs, tables) through
//   the element that contains that paragraph index, so a table is never cut open.
//   Body-level tables before the cutoff keep their layout; the trailing w:sectPr
//   is always preserved.
// Portable: Node built-ins only (fs, zlib, path). No Python or npm install needed.
const fs = require('fs');
const zlib = require('zlib');
const path = require('path');

function readZip(file) {
  const buf = fs.readFileSync(file);
  let eocd = -1;
  for (let i = buf.length - 22; i >= 0; i--) if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) throw new Error('not a zip: ' + file);
  const count = buf.readUInt16LE(eocd + 10);
  let off = buf.readUInt32LE(eocd + 16);
  const entries = [];
  for (let i = 0; i < count; i++) {
    const method = buf.readUInt16LE(off + 10);
    const compSize = buf.readUInt32LE(off + 20);
    const nameLen = buf.readUInt16LE(off + 28);
    const extraLen = buf.readUInt16LE(off + 30);
    const commentLen = buf.readUInt16LE(off + 32);
    const localOff = buf.readUInt32LE(off + 42);
    const name = buf.slice(off + 46, off + 46 + nameLen).toString('utf8');
    const lNameLen = buf.readUInt16LE(localOff + 26);
    const lExtraLen = buf.readUInt16LE(localOff + 28);
    const dataStart = localOff + 30 + lNameLen + lExtraLen;
    const raw = buf.slice(dataStart, dataStart + compSize);
    const data = method === 0 ? raw : zlib.inflateRawSync(raw);
    entries.push({ name, data });
    off += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}

const CRC_TABLE = (() => {
  const t = new Int32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c;
  }
  return t;
})();
function crc32(buf) {
  let c = 0 ^ -1;
  for (let i = 0; i < buf.length; i++) c = (c >>> 8) ^ CRC_TABLE[(c ^ buf[i]) & 0xff];
  return (c ^ -1) >>> 0;
}

function writeZip(file, entries) {
  const chunks = [];
  const central = [];
  let offset = 0;
  for (const e of entries) {
    const nameBuf = Buffer.from(e.name, 'utf8');
    const comp = zlib.deflateRawSync(e.data);
    const crc = crc32(e.data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6);
    local.writeUInt16LE(8, 8);
    local.writeUInt16LE(0, 10);
    local.writeUInt16LE(0, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(comp.length, 18);
    local.writeUInt32LE(e.data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);
    chunks.push(local, nameBuf, comp);
    const cd = Buffer.alloc(46);
    cd.writeUInt32LE(0x02014b50, 0);
    cd.writeUInt16LE(20, 4);
    cd.writeUInt16LE(20, 6);
    cd.writeUInt16LE(0x0800, 8);
    cd.writeUInt16LE(8, 10);
    cd.writeUInt16LE(0, 12);
    cd.writeUInt16LE(0, 14);
    cd.writeUInt32LE(crc, 16);
    cd.writeUInt32LE(comp.length, 20);
    cd.writeUInt32LE(e.data.length, 24);
    cd.writeUInt16LE(nameBuf.length, 28);
    cd.writeUInt16LE(0, 30);
    cd.writeUInt16LE(0, 32);
    cd.writeUInt16LE(0, 34);
    cd.writeUInt16LE(0, 36);
    cd.writeUInt32LE(0, 38);
    cd.writeUInt32LE(offset, 42);
    central.push(cd, nameBuf);
    offset += local.length + nameBuf.length + comp.length;
  }
  const cdBuf = Buffer.concat(central);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(cdBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  fs.writeFileSync(file, Buffer.concat([...chunks, cdBuf, eocd]));
}

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
const escAttr = (s) => esc(s).replace(/"/g, '&quot;');
const decodeXml = (s) => s
  .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"')
  .replace(/&apos;/g, "'").replace(/&amp;/g, '&');

function paraList(xml) {
  const re = /<w:p\b[^>]*\/>|<w:p\b[^>]*>[\s\S]*?<\/w:p>/g;
  const out = [];
  let m;
  while ((m = re.exec(xml))) out.push({ text: m[0], start: m.index, end: m.index + m[0].length });
  return out;
}

function firstRun(p) {
  const m = p.match(/<w:r(?:\s[^>]*)?>[\s\S]*?<\/w:r>/);
  return m ? m[0] : null;
}

function runPr(run) {
  if (!run) return '';
  const m = run.match(/<w:rPr>[\s\S]*?<\/w:rPr>/);
  return m ? m[0] : '';
}

function setFlag(rpr, tag, value) {
  if (value === null || value === undefined) return rpr;
  const re = new RegExp('<' + tag + '(?:\\s+w:val="[^"]*")?\\s*/>');
  let out = rpr.replace(re, '');
  if (value === true) {
    if (out) {
      // insert right after the opening <w:rPr>
      out = out.replace('<w:rPr>', '<w:rPr><' + tag + '/>');
    } else {
      out = '<w:rPr><' + tag + '/></w:rPr>';
    }
  }
  return out;
}

function buildRun(baseRun, text, bold, italic) {
  let rpr = runPr(baseRun);
  if (rpr) {
    rpr = setFlag(rpr, 'w:b', bold);
    rpr = setFlag(rpr, 'w:i', italic);
  } else {
    rpr = '<w:rPr>' + (bold ? '<w:b/>' : '') + (italic ? '<w:i/>' : '') + '</w:rPr>';
  }
  return '<w:r>' + rpr + '<w:t xml:space="preserve">' + esc(text) + '</w:t></w:r>';
}

function makeRelProvider(entries) {
  const REL_TYPE = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink';
  let rels = entries.find((e) => e.name === 'word/_rels/document.xml.rels');
  if (!rels) {
    rels = {
      name: 'word/_rels/document.xml.rels',
      data: Buffer.from('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        + '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"></Relationships>'),
    };
    entries.push(rels);
  }
  let xmlText = rels.data.toString('utf8');
  const byUrl = new Map();
  for (const m of xmlText.matchAll(/<Relationship\b[^>]*>/g)) {
    const id = (m[0].match(/\bId="([^"]+)"/) || [])[1];
    const target = (m[0].match(/\bTarget="([^"]+)"/) || [])[1];
    const type = (m[0].match(/\bType="([^"]+)"/) || [])[1];
    if (id && target && type === REL_TYPE) byUrl.set(decodeXml(target), id);
  }
  let next = 1;
  for (const m of xmlText.matchAll(/\bId="rId(\d+)"/g)) next = Math.max(next, Number(m[1]) + 1);
  return (url) => {
    if (byUrl.has(url)) return byUrl.get(url);
    const id = 'rId' + next++;
    byUrl.set(url, id);
    const rel = '<Relationship Id="' + id + '" Type="' + REL_TYPE + '" Target="'
      + escAttr(url) + '" TargetMode="External"/>';
    xmlText = xmlText.replace('</Relationships>', rel + '</Relationships>');
    rels.data = Buffer.from(xmlText, 'utf8');
    return id;
  };
}

function buildSegment(baseRun, seg, relFor) {
  const run = buildRun(baseRun, seg[0], seg[1] === undefined ? null : seg[1],
    seg[2] === undefined ? null : seg[2]);
  const url = seg[3];
  if (!url) return run;
  return '<w:hyperlink r:id="' + relFor(url) + '" w:history="1">' + run + '</w:hyperlink>';
}

function makePara(template, baseRun, segments, keepWithNext, relFor) {
  let p = template;
  // Replace the template's content runs; new segments rebuild any links they need.
  p = p.replace(/<w:hyperlink\b[\s\S]*?<\/w:hyperlink>/g, '');
  p = p.replace(/<w:r(?:\s[^>]*)?>[\s\S]*?<\/w:r>/g, '');
  p = p.replace(/<w:bookmarkStart\b[^>]*\/>/g, '').replace(/<w:bookmarkEnd\b[^>]*\/>/g, '');
  if (keepWithNext && /<w:pPr>/.test(p)) {
    p = p.replace('<w:pPr>', '<w:pPr><w:keepNext/>');
  } else if (keepWithNext) {
    p = p.replace(/(<w:p\b[^>]*>)/, '$1<w:pPr><w:keepNext/></w:pPr>');
  }
  const runs = segments.map((s) => buildSegment(baseRun, s, relFor)).join('');
  return p.replace(/<\/w:p>$/, runs + '</w:p>');
}

function subtitlePara(p0, text) {
  const pPr = (p0.match(/<w:pPr>[\s\S]*?<\/w:pPr>/) || [''])[0];
  const body = buildRun(firstRun(p0), text, null, null);
  const open = (p0.match(/^<w:p\b[^>]*>/) || ['<w:p>'])[0];
  return open + pPr + body + '</w:p>';
}

function splitBody(xml) {
  const m = /<w:body\b[^>]*>/.exec(xml);
  if (!m) throw new Error('w:body not found');
  const start = m.index + m[0].length;
  const close = xml.indexOf('</w:body>', start);
  if (close < 0) throw new Error('w:body end not found');
  return { prefix: xml.slice(0, start), body: xml.slice(start, close), suffix: xml.slice(close) };
}

function topLevelNodes(body) {
  const nodes = [];
  const token = /<!--[\s\S]*?-->|<\?[\s\S]*?\?>|<!\[CDATA\[[\s\S]*?\]\]>|<(\/?)([^\s>/]+)([^>]*?)(\/?)>/g;
  let depth = 0;
  let start = -1;
  let m;
  while ((m = token.exec(body))) {
    if (m[2] === undefined) continue; // comment, PI or CDATA
    const closing = m[1] === '/';
    const selfClosing = m[4] === '/';
    if (!closing && depth === 0) start = m.index;
    if (closing) depth -= 1;
    else if (!selfClosing) depth += 1;
    if (depth === 0 && start >= 0) {
      nodes.push({ start, end: token.lastIndex, xml: body.slice(start, token.lastIndex) });
      start = -1;
    }
  }
  return nodes;
}

function numberParagraphs(nodes) {
  let next = 0;
  for (const node of nodes) {
    node.paras = paraList(node.xml).map((p) => ({ ...p, index: next++ }));
  }
  return next;
}

function rebuildBody(xml, spec, contentXml) {
  const { prefix, body, suffix } = splitBody(xml);
  const nodes = topLevelNodes(body);
  const totalParas = numberParagraphs(nodes);
  if (totalParas === 0) throw new Error('master has no paragraphs');
  const keepUntil = Math.max(0, spec.keep_until || 0);
  let cutoff = nodes.length - 1;
  let seen = 0;
  for (let i = 0; i < nodes.length; i++) {
    const count = nodes[i].paras.length;
    if (seen + count > keepUntil) { cutoff = i; break; }
    seen += count;
  }
  const kept = [];
  const sectPr = [];
  for (let i = 0; i < nodes.length; i++) {
    if (/^<w:sectPr[\s>]/.test(nodes[i].xml)) sectPr.push(nodes[i].xml);
  }
  for (let i = 0; i <= cutoff && i < nodes.length; i++) {
    const node = nodes[i];
    if (/^<w:sectPr[\s>]/.test(node.xml)) continue;
    kept.push(subtitleIn(node, spec.subtitle));
  }
  return prefix + kept.join('') + contentXml + sectPr.join('') + suffix;
}

function subtitleIn(node, subtitle) {
  if (!subtitle) return node.xml;
  const target = node.paras.find((p) => p.index === subtitle.index);
  if (!target) return node.xml;
  const p0 = node.xml.slice(target.start, target.end);
  return node.xml.slice(0, target.start) + subtitlePara(p0, subtitle.text) + node.xml.slice(target.end);
}

function main() {
  const args = process.argv.slice(2);
  const get = (k) => args[args.indexOf(k) + 1];
  const src = get('--src'), out = get('--out'), specPath = get('--spec');
  const spec = JSON.parse(fs.readFileSync(specPath, 'utf8').replace(/^\uFEFF/, ''));

  const entries = readZip(src);
  const docIdx = entries.findIndex((e) => e.name === 'word/document.xml');
  if (docIdx < 0) throw new Error('word/document.xml not found in ' + src);
  const xml = entries[docIdx].data.toString('utf8');
  const paras = paraList(xml);
  console.log('master paragraphs:', paras.length);

  const templates = {};
  const baseRuns = {};
  for (const [kind, idx] of Object.entries(spec.templates)) {
    if (!paras[idx]) throw new Error('template paragraph index out of range: ' + idx);
    templates[kind] = paras[idx].text;
    baseRuns[kind] = firstRun(paras[idx].text);
  }

  const relFor = makeRelProvider(entries);
  const kwn = new Set(spec.keep_with_next || []);
  const contentXml = spec.content
    .map(([kind, segs]) => makePara(templates[kind], baseRuns[kind], segs, kwn.has(kind), relFor))
    .join('');

  const newXml = rebuildBody(xml, spec, contentXml);
  entries[docIdx] = { name: 'word/document.xml', data: Buffer.from(newXml, 'utf8') };
  fs.mkdirSync(path.dirname(path.resolve(out)), { recursive: true });
  writeZip(out, entries);
  console.log('SAVED:', out);
}

main();
