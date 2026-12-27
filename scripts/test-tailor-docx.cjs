// Regression tests for the job-application DOCX tailoring script.
// Portable: Node built-ins only. Run: node scripts/test-tailor-docx.cjs
const assert = require('assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const zlib = require('zlib');
const { execFileSync } = require('child_process');

const SCRIPT = path.join(__dirname, '..', 'agent', '.opencode', 'skills',
  'job-application', 'scripts', 'tailor_docx.cjs');
const DUMP = path.join(__dirname, '..', 'agent', '.opencode', 'skills',
  'job-application', 'scripts', 'dump_docx.cjs');
const W = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
  + 'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"';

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
  let c = -1;
  for (let i = 0; i < buf.length; i++) c = (c >>> 8) ^ CRC_TABLE[(c ^ buf[i]) & 0xff];
  return (c ^ -1) >>> 0;
}

function writeZip(entries) {
  const chunks = [];
  const central = [];
  let offset = 0;
  for (const e of entries) {
    const name = Buffer.from(e.name, 'utf8');
    const comp = zlib.deflateRawSync(e.data);
    const crc = crc32(e.data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(8, 8);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(comp.length, 18);
    local.writeUInt32LE(e.data.length, 22);
    local.writeUInt16LE(name.length, 26);
    chunks.push(local, name, comp);
    const cd = Buffer.alloc(46);
    cd.writeUInt32LE(0x02014b50, 0);
    cd.writeUInt16LE(20, 4);
    cd.writeUInt16LE(20, 6);
    cd.writeUInt16LE(8, 10);
    cd.writeUInt32LE(crc, 16);
    cd.writeUInt32LE(comp.length, 20);
    cd.writeUInt32LE(e.data.length, 24);
    cd.writeUInt16LE(name.length, 28);
    cd.writeUInt32LE(offset, 42);
    central.push(cd, name);
    offset += local.length + name.length + comp.length;
  }
  const cdBuf = Buffer.concat(central);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(cdBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  return Buffer.concat([...chunks, cdBuf, eocd]);
}

function readZip(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= 0; i--) if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  assert(eocd >= 0, 'not a zip');
  const count = buf.readUInt16LE(eocd + 10);
  let off = buf.readUInt32LE(eocd + 16);
  const entries = {};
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
    const raw = buf.slice(localOff + 30 + lNameLen + lExtraLen,
      localOff + 30 + lNameLen + lExtraLen + compSize);
    entries[name] = method === 0 ? raw : zlib.inflateRawSync(raw);
    off += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}

const PARA = (text) => `<w:p><w:pPr><w:pStyle w:val="Body"/></w:pPr>`
  + `<w:r><w:rPr><w:b/></w:rPr><w:t>${text}</w:t></w:r></w:p>`;
const TABLE = (cells) => '<w:tbl><w:tblPr/><w:tblGrid/>'
  + `<w:tr>${cells.map((c) => `<w:tc>${PARA(c)}</w:tc>`).join('')}</w:tr></w:tbl>`;
const RELS = (rels) => '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
  + '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
  + rels.join('') + '</Relationships>';

function fixture(bodyXml, relsXml) {
  const doc = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    + `<w:document ${W}><w:body>${bodyXml}<w:sectPr><w:pgSz w:w="11906" w:h="16838"/></w:sectPr></w:body></w:document>`;
  return writeZip([
    { name: 'word/document.xml', data: Buffer.from(doc, 'utf8') },
    { name: 'word/_rels/document.xml.rels', data: Buffer.from(relsXml, 'utf8') },
  ]);
}

function tagsBalanced(xml) {
  const stack = [];
  const token = /<\?[\s\S]*?\?>|<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?\]\]>|<(\/?)([^\s>/]+)([^>]*?)(\/?)>/g;
  let m;
  while ((m = token.exec(xml))) {
    if (m[2] === undefined) continue;
    if (m[1] === '/') {
      if (stack.pop() !== m[2]) return false;
    } else if (m[4] !== '/') {
      stack.push(m[2]);
    }
  }
  return stack.length === 0;
}

function tailor(src, spec) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tailor-test-'));
  const srcPath = path.join(dir, 'master.docx');
  const outPath = path.join(dir, 'tailored.docx');
  const specPath = path.join(dir, 'spec.json');
  fs.writeFileSync(srcPath, src);
  fs.writeFileSync(specPath, JSON.stringify(spec));
  execFileSync(process.execPath, [SCRIPT, '--src', srcPath, '--out', outPath, '--spec', specPath], { stdio: 'pipe' });
  const entries = readZip(fs.readFileSync(outPath));
  const xml = entries['word/document.xml'].toString('utf8');
  assert(tagsBalanced(xml), 'output document.xml must be well-formed');
  execFileSync(process.execPath, [DUMP, outPath], { stdio: 'pipe' });
  fs.rmSync(dir, { recursive: true, force: true });
  return { xml, rels: entries['word/_rels/document.xml.rels'].toString('utf8') };
}

const baseSpec = {
  keep_until: 0,
  templates: { body: 0 },
  content: [['body', [['New tailored line', null, null]]]],
};

// 1. A trailing table must not leave stray closing tags behind.
{
  const src = fixture(PARA('Header') + TABLE(['Cell A', 'Cell B']), RELS([]));
  const { xml } = tailor(src, baseSpec);
  assert(xml.includes('Header'), 'kept header missing');
  assert(xml.includes('New tailored line'), 'new content missing');
  assert(!xml.includes('Cell A'), 'trailing table content should be dropped cleanly');
  assert(!xml.includes('</w:tbl>'), 'stray table closing tag leaked into output');
}

// 2. keep_until inside a leading table keeps the whole table, never half of it.
{
  const src = fixture(TABLE(['Table cell']) + PARA('After'), RELS([]));
  const { xml } = tailor(src, baseSpec);
  assert(xml.includes('<w:tbl>') && xml.includes('Table cell'), 'leading table should stay whole');
  assert(!xml.includes('After'), 'paragraph after cutoff should be dropped');
}

// 3. A table in the middle before the cutoff is preserved.
{
  const src = fixture(PARA('Header') + TABLE(['Skills table']) + PARA('Footer'), RELS([]));
  const spec = { ...baseSpec, keep_until: 1 };
  const { xml } = tailor(src, spec);
  assert(xml.includes('Skills table'), 'middle table should be carried over');
  assert(!xml.includes('Footer'), 'paragraph after cutoff should be dropped');
}

// 4. Kept hyperlinks and new hyperlink segments survive with their relationships.
{
  const linkPara = '<w:p><w:r><w:t>GitHub: </w:t></w:r>'
    + '<w:hyperlink r:id="rId1" w:history="1"><w:r><w:rPr/><w:t>github.com/example</w:t></w:r></w:hyperlink></w:p>';
  const rels = RELS(['<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://github.com/example" TargetMode="External"/>']);
  const src = fixture(linkPara + PARA('Body'), rels);
  const spec = {
    keep_until: 0,
    templates: { body: 1 },
    content: [['body', [['Portfolio: ', null, null], ['example.com/portfolio', null, null, 'https://example.com/portfolio']]]],
  };
  const { xml, rels: outRels } = tailor(src, spec);
  assert(xml.includes('w:hyperlink r:id="rId1"'), 'kept hyperlink was stripped');
  assert(xml.includes('w:hyperlink r:id="rId2"'), 'new hyperlink segment was not linked');
  assert(outRels.includes('Target="https://github.com/example"'), 'existing relationship lost');
  assert(outRels.includes('Target="https://example.com/portfolio"'), 'new relationship missing');
}

console.log('tailor_docx tests passed');
