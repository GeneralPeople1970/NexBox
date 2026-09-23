#!/usr/bin/env node
// The editable SVG is the sole geometry/color source for every brand resource.
const fs = require('node:fs/promises');
const path = require('node:path');
const assert = require('node:assert/strict');
const sharp = require('sharp');
const { xml2js } = require('xml-js');

const root = path.resolve(__dirname, '..');
const check = process.argv.includes('--check');
const assetsOnly = process.argv.includes('--assets-only');
const androidNs = 'http://schemas.android.com/apk/res/android';
const aaptNs = 'http://schemas.android.com/aapt';
const generated = '<!-- Generated from branding/icon.svg. Run node branding/export-icons.cjs. -->';
const xmlHeader = '<?xml version="1.0" encoding="utf-8"?>\n';

function elements(node, name) {
  return (node?.elements || []).filter((item) => item.type === 'element' && item.name === name);
}

function argb(color) {
  assert.match(color, /^#[0-9a-f]{6}$/i, 'Use opaque six-digit SVG colors.');
  return '#FF' + color.slice(1).toUpperCase();
}

async function emit(relativePath, content) {
  const destination = path.join(root, relativePath);
  const bytes = Buffer.isBuffer(content) ? content : Buffer.from(content);
  if (relativePath.endsWith('.xml')) xml2js(bytes.toString('utf8'));
  if (check) {
    const current = await fs.readFile(destination);
    assert.ok(current.equals(bytes), `${relativePath} is stale; run the branding exporter.`);
  } else {
    await fs.mkdir(path.dirname(destination), { recursive: true });
    await fs.writeFile(destination, bytes);
  }
  console.log(`${check ? 'OK' : 'Wrote'} ${relativePath}`);
}

function vector(body, gradients = false) {
  return `${xmlHeader}${generated}\n<vector xmlns:android="${androidNs}"${gradients ? `\n    xmlns:aapt="${aaptNs}"` : ''}\n    android:width="108dp"\n    android:height="108dp"\n    android:viewportWidth="108"\n    android:viewportHeight="108">\n${body}\n</vector>\n`;
}

async function main() {
  const source = await fs.readFile(path.join(__dirname, 'icon.svg'), 'utf8');
  const svg = elements(xml2js(source), 'svg')[0];
  assert.equal(svg.attributes.viewBox, '18 18 72 72');
  assert.equal(elements(svg, 'text').length, 0, 'The mark must not contain text.');
  const background = elements(svg, 'rect').find((item) => item.attributes.id === 'background');
  const core = elements(svg, 'g').find((item) => item.attributes.id === 'core');
  const paths = elements(core, 'path');
  assert.equal(paths.length, 1, 'The lynx mask must be one compound silhouette with eye cutouts.');
  const gradients = new Map(elements(elements(svg, 'defs')[0], 'linearGradient')
    .map((item) => [item.attributes.id, item]));

  const foreground = paths.map((item) => {
    const { d, fill } = item.attributes;
    assert.match(d, /^[MmCcZz\d.,\s-]+$/, 'Keep the core to closed cubic Bezier paths.');
    const fillType = item.attributes['fill-rule'] === 'evenodd' ? 'evenOdd' : 'nonZero';
    if (!fill.startsWith('url(')) {
      return `    <path android:fillColor="${argb(fill)}" android:fillType="${fillType}"\n        android:pathData="${d}" />`;
    }
    const id = /^url\(#([^)]*)\)$/.exec(fill)?.[1];
    const gradient = gradients.get(id);
    assert.ok(gradient, `Missing gradient ${id}.`);
    const { x1, y1, x2, y2, gradientUnits } = gradient.attributes;
    assert.equal(gradientUnits, 'userSpaceOnUse');
    const stops = elements(gradient, 'stop').map((stop) =>
      `                <item android:offset="${stop.attributes.offset}" android:color="${argb(stop.attributes['stop-color'])}" />`
    ).join('\n');
    return `    <path android:fillType="${fillType}" android:pathData="${d}">\n        <aapt:attr name="android:fillColor">\n            <gradient android:type="linear"\n                android:startX="${x1}" android:startY="${y1}"\n                android:endX="${x2}" android:endY="${y2}">\n${stops}\n            </gradient>\n        </aapt:attr>\n    </path>`;
  }).join('\n');
  const monochrome = paths.map((item) =>
    `    <path android:fillColor="#FFFFFFFF" android:fillType="${item.attributes['fill-rule'] === 'evenodd' ? 'evenOdd' : 'nonZero'}"\n        android:pathData="${item.attributes.d}" />`
  ).join('\n');

  await emit('branding/res/drawable/ic_launcher_foreground.xml', vector(foreground, gradients.size > 0));
  await emit('branding/res/drawable/ic_launcher_monochrome.xml', vector(monochrome));
  await emit('branding/res/drawable/ic_launcher_background.xml', vector(
    `    <path android:fillColor="${argb(background.attributes.fill)}"\n        android:pathData="M0,0h108v108h-108z" />`
  ));
  const adaptive = `${xmlHeader}${generated}\n<adaptive-icon xmlns:android="${androidNs}">\n    <background android:drawable="@drawable/ic_launcher_background" />\n    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n</adaptive-icon>\n`;
  await emit('branding/res/mipmap-anydpi/ic_launcher.xml', adaptive);
  await emit('branding/res/mipmap-anydpi/ic_launcher_round.xml', adaptive);

  // Match the launcher's 72/108 visible viewport, not the padded adaptive layer.
  const raster = (input, size) => sharp(Buffer.from(input), { density: 384 })
    .resize(size, size).png({ compressionLevel: 9 }).toBuffer();
  // Local documentation is not versioned, so source checks must not require its preview.
  if (!check) await emit('docs/images/icon.png', await raster(source, 1024));
  // Store artwork must be full bleed: Google Play applies its own corner mask.
  await emit('branding/icon-512.png', await raster(source.replace('rx="16"', 'rx="0"'), 512));

  // Resource edits only: no review sheet or legacy-resource checks in this mode.
  if (assetsOnly && !check) return;

  // A review sheet checks actual tiny raster exports alongside different masks.
  // Keep QA artifacts in build/, never in the production resource directories.
  const plain = source.replace(/<rect id="background"[^>]*\/>/, '');
  const mono = plain.replace(/(<path\b[^>]*\bfill=")[^"]*(")/g, '$1#DCD4FF$2');
  const tile = (content, mask, color) => {
    const body = content.replace(/<svg[^>]*>/, '').replace('</svg>', '');
    return `<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="18 18 72 72"><defs><clipPath id="mask">${mask}</clipPath></defs><g clip-path="url(#mask)"><rect x="18" y="18" width="72" height="72" fill="${color}"/>${body}</g></svg>`;
  };
  const masks = [
    ['Rounded square', source],
    ['Circle', tile(plain, '<circle cx="54" cy="54" r="36"/>', background.attributes.fill)],
    ['Squircle', tile(plain, '<path d="M54 18C84 18 90 24 90 54S84 90 54 90 18 84 18 54 24 18 54 18Z"/>', background.attributes.fill)],
    ['Themed', tile(mono, '<circle cx="54" cy="54" r="36"/>', '#292334')],
  ];
  const layers = [];
  const labels = [];
  for (let column = 0; column < masks.length; column++) {
    const [label, content] = masks[column];
    const center = 126 + column * 240;
    layers.push({ input: await raster(content, 176), left: center - 88, top: 64 });
    labels.push(`<text x="${center}" y="280">${label}</text>`);
    for (const [row, size] of [48, 32, 24].entries()) {
      layers.push({ input: await raster(content, size), left: center - size / 2, top: 316 + row * 72 });
    }
  }
  labels.push('<text x="480" y="36">NexBox / Lynx mask</text>');
  labels.push('<text x="480" y="558">Actual raster sizes below: 48 / 32 / 24 px</text>');
  layers.push({ input: Buffer.from(`<svg width="972" height="584"><g font-family="Arial,sans-serif" font-size="16" fill="#D8DBE6" text-anchor="middle">${labels.join('')}</g></svg>`), left: 0, top: 0 });
  if (!check) {
    await emit('build/branding/icon-preview.png', await sharp({ create: { width: 972, height: 584, channels: 4, background: '#181B25' } }).composite(layers).png().toBuffer());
  }

  // Removing a source duplicate matters: Android can otherwise package it even
  // when no source-level R reference is left.
  for (const legacy of [
    'Bcore/src/main/res/drawable/ic_launcher.png',
    'app/src/main/res/drawable/ic_launcher_foreground.xml',
    'app/src/main/res/drawable/ic_launcher_background.xml',
    'app/src/main/res/drawable/ic_launcher_monochrome.xml',
    'app/src/main/res/mipmap-anydpi/ic_launcher.xml',
    'app/src/main/res/mipmap-anydpi/ic_launcher_round.xml',
  ]) {
    try {
      await fs.access(path.join(root, legacy));
      throw new Error(`Legacy/duplicate icon still exists: ${legacy}`);
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
    }
  }
}

main().catch((error) => { console.error(error.message); process.exitCode = 1; });
