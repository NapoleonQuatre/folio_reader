/* Folio PWA — Lecteur EPUB & PDF 100 % local (IndexedDB + ZIP/DecompressionStream) */
(() => {
  'use strict';

  const DB_NAME = 'FolioLocalDB';
  const DB_VERSION = 1;
  const COVER_GRADIENTS = [
    ['#4f3629', '#8a6148'], ['#283845', '#516f87'], ['#3d4a3a', '#6f8769'],
    ['#542e3b', '#8d5164'], ['#3a3554', '#6d6496'], ['#5b4728', '#997a49']
  ];
  const FONT_STACKS = {
    serif: 'Georgia, "Iowan Old Style", "Palatino Linotype", Palatino, serif',
    sans: 'system-ui, -apple-system, "Segoe UI", Roboto, sans-serif',
    mono: 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace',
    readable: '"Verdana", "Atkinson Hyperlegible", "Trebuchet MS", sans-serif'
  };
  const BG_PALETTES = {
    white: { bg: '#FFFFFF', text: '#1C1B1A', muted: '#69625B' },
    amoled: { bg: '#000000', text: '#E8E3DC', muted: '#999289' },
    paper: { bg: '#F2E5CF', text: '#2A2016', muted: '#756350' }
  };
  const HL_COLORS = ['yellow', 'green', 'blue', 'pink', 'orange'];

  const DEFAULT_SETTINGS = {
    font: 'serif',
    fontSize: 19,
    mode: 'paginated',
    background: 'paper',
    paperIntensity: 0.48,
    blueLight: 0.12,
    rsvpWpm: 320,
    brightness: 1.0
  };

  const state = {
    db: null,
    books: [],
    bookmarks: [],
    annotations: [],
    sessions: [],
    settings: { ...DEFAULT_SETTINGS },
    statusFilter: 'ALL',
    tagFilter: null,
    sortBy: 'RECENT',
    activeBook: null,
    activePdfUrl: null,
    barsVisible: true,
    chapterIndex: 0,
    pages: [],
    pageIndex: 0,
    pendingSelection: null,
    sessionStart: null,
    sessionWordsStart: 0,
    rsvpWords: [],
    rsvpIdx: 0,
    rsvpTimer: null,
    rsvpPlaying: false,
    deferredInstall: null,
    paperTextureUrl: null
  };

  const $ = (id) => document.getElementById(id);

  // ---------- Toast ----------
  let toastTimer = null;
  function toast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add('hidden'), 2800);
  }

  // ---------- IndexedDB ----------
  function openDB() {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = (e) => {
        const db = e.target.result;
        if (!db.objectStoreNames.contains('books')) db.createObjectStore('books', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('bookmarks')) db.createObjectStore('bookmarks', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('annotations')) db.createObjectStore('annotations', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('sessions')) db.createObjectStore('sessions', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('kv')) db.createObjectStore('kv', { keyPath: 'key' });
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }

  function idbGetAll(store) {
    return new Promise((resolve, reject) => {
      const req = state.db.transaction(store, 'readonly').objectStore(store).getAll();
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(req.error);
    });
  }
  function idbPut(store, value) {
    return new Promise((resolve, reject) => {
      const req = state.db.transaction(store, 'readwrite').objectStore(store).put(value);
      req.onsuccess = () => resolve(value);
      req.onerror = () => reject(req.error);
    });
  }
  function idbDelete(store, key) {
    return new Promise((resolve, reject) => {
      const req = state.db.transaction(store, 'readwrite').objectStore(store).delete(key);
      req.onsuccess = () => resolve();
      req.onerror = () => reject(req.error);
    });
  }

  // ---------- Procedural Cotton Paper Texture ----------
  function generatePaperTexture() {
    const size = 256;
    const canvas = document.createElement('canvas');
    canvas.width = size;
    canvas.height = size;
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = '#f4e7cf';
    ctx.fillRect(0, 0, size, size);
    const img = ctx.getImageData(0, 0, size, size);
    const data = img.data;
    let seed = 42;
    const rand = () => { seed = (seed * 16807) % 2147483647; return (seed - 1) / 2147483646; };
    for (let y = 0; y < size; y++) {
      const laid = (y % 6 === 0) ? -9 : (y % 3 === 0 ? 4 : 0);
      for (let x = 0; x < size; x++) {
        const i = (y * size + x) * 4;
        const grain = (rand() - 0.5) * 24 + laid + ((x % 32 === 0) ? -5 : 0);
        data[i] = Math.min(255, Math.max(0, 240 + grain));
        data[i + 1] = Math.min(255, Math.max(0, 224 + grain));
        data[i + 2] = Math.min(255, Math.max(0, 198 + grain * 1.1));
        data[i + 3] = 255;
      }
    }
    ctx.putImageData(img, 0, 0);
    ctx.strokeStyle = 'rgba(130, 98, 62, 0.08)';
    ctx.lineWidth = 0.7;
    for (let f = 0; f < 90; f++) {
      const x = rand() * size;
      const y = rand() * size;
      const len = 4 + rand() * 14;
      const ang = rand() * Math.PI * 2;
      ctx.beginPath();
      ctx.moveTo(x, y);
      ctx.lineTo(x + Math.cos(ang) * len, y + Math.sin(ang) * len);
      ctx.stroke();
    }
    return canvas.toDataURL('image/png');
  }

  // ---------- Helpers ----------
  const uid = () => (crypto.randomUUID ? crypto.randomUUID() : `id-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`);
  const countWords = (text) => (text.trim() ? text.trim().split(/\s+/).length : 0);
  const escapeHtml = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const formatDuration = (sec) => {
    const s = Math.max(0, Math.round(sec));
    if (s < 60) return `${s} s`;
    const m = Math.floor(s / 60);
    if (m < 60) return `${m} min`;
    const h = Math.floor(m / 60);
    return `${h} h ${String(m % 60).padStart(2, '0')}`;
  };
  const hashString = (str) => {
    let h = 0;
    for (let i = 0; i < str.length; i++) h = ((h << 5) - h) + str.charCodeAt(i);
    return Math.abs(h);
  };
  const normPath = (base, rel) => {
    const cleanRel = rel.split('#')[0].split('?')[0];
    if (cleanRel.startsWith('/')) return decodeURIComponent(cleanRel.slice(1));
    const parts = (base ? base.split('/').slice(0, -1) : []).concat(cleanRel.split('/'));
    const out = [];
    for (const p of parts) {
      if (!p || p === '.') continue;
      if (p === '..') out.pop();
      else out.push(p);
    }
    return decodeURIComponent(out.join('/'));
  };

  // ---------- Minimal Zero-Dependency ZIP Reader (Stored + Deflate via DecompressionStream) ----------
  async function readZipEntries(arrayBuffer) {
    const bytes = new Uint8Array(arrayBuffer);
    const view = new DataView(arrayBuffer);
    let eocdOffset = -1;
    const minOff = Math.max(0, bytes.length - 65557);
    for (let i = bytes.length - 22; i >= minOff; i--) {
      if (view.getUint32(i, true) === 0x06054b50) { eocdOffset = i; break; }
    }
    if (eocdOffset === -1) throw new Error('Archive ZIP/EPUB invalide.');

    const totalEntries = view.getUint16(eocdOffset + 10, true);
    let cdOffset = view.getUint32(eocdOffset + 16, true);
    const decoder = new TextDecoder('utf-8');
    const entries = new Map();

    for (let i = 0; i < totalEntries; i++) {
      if (view.getUint32(cdOffset, true) !== 0x02014b50) break;
      const method = view.getUint16(cdOffset + 10, true);
      const compSize = view.getUint32(cdOffset + 20, true);
      const nameLen = view.getUint16(cdOffset + 28, true);
      const extraLen = view.getUint16(cdOffset + 30, true);
      const commentLen = view.getUint16(cdOffset + 32, true);
      const localOffset = view.getUint32(cdOffset + 42, true);
      const name = decoder.decode(bytes.subarray(cdOffset + 46, cdOffset + 46 + nameLen));
      entries.set(name, { name, method, compSize, localOffset });
      cdOffset += 46 + nameLen + extraLen + commentLen;
    }

    async function extractBytes(entryName) {
      const entry = entries.get(entryName) || entries.get(decodeURIComponent(entryName));
      if (!entry) return null;
      const lOff = entry.localOffset;
      const lNameLen = view.getUint16(lOff + 26, true);
      const lExtraLen = view.getUint16(lOff + 28, true);
      const start = lOff + 30 + lNameLen + lExtraLen;
      const compressed = bytes.subarray(start, start + entry.compSize);
      if (entry.method === 0) return compressed;
      if (entry.method === 8) {
        if (typeof DecompressionStream === 'undefined') {
          throw new Error('Votre navigateur ne prend pas en charge DecompressionStream.');
        }
        const ds = new DecompressionStream('deflate-raw');
        const writer = ds.writable.getWriter();
        writer.write(compressed);
        writer.close();
        const buf = await new Response(ds.readable).arrayBuffer();
        return new Uint8Array(buf);
      }
      throw new Error(`Méthode ZIP non supportée (${entry.method}).`);
    }

    async function extractText(entryName) {
      const b = await extractBytes(entryName);
      return b ? new TextDecoder('utf-8').decode(b) : null;
    }

    return { entries, extractBytes, extractText };
  }

  function bytesToDataUrl(bytes, mime) {
    let bin = '';
    const chunk = 0x8000;
    for (let i = 0; i < bytes.length; i += chunk) {
      bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
    }
    return `data:${mime};base64,${btoa(bin)}`;
  }

  function guessMime(path) {
    const ext = path.toLowerCase().split('.').pop();
    if (ext === 'jpg' || ext === 'jpeg') return 'image/jpeg';
    if (ext === 'png') return 'image/png';
    if (ext === 'webp') return 'image/webp';
    if (ext === 'gif') return 'image/gif';
    if (ext === 'svg') return 'image/svg+xml';
    return 'application/octet-stream';
  }

  // ---------- EPUB Parser ----------
  async function parseEpub(file) {
    const buffer = await file.arrayBuffer();
    const zip = await readZipEntries(buffer);
    const parser = new DOMParser();

    const containerXml = await zip.extractText('META-INF/container.xml');
    if (!containerXml) throw new Error('container.xml manquant dans l’EPUB.');
    const cDoc = parser.parseFromString(containerXml, 'application/xml');
    const opfPath = cDoc.querySelector('rootfile')?.getAttribute('full-path');
    if (!opfPath) throw new Error('Fichier OPF introuvable.');

    const opfXml = await zip.extractText(opfPath);
    const opfDoc = parser.parseFromString(opfXml, 'application/xml');
    const getMeta = (sel) => opfDoc.getElementsByTagNameNS('*', sel)[0]?.textContent?.trim() || '';
    const title = getMeta('title') || file.name.replace(/\.epub$/i, '');
    const author = getMeta('creator') || 'Auteur inconnu';

    const manifest = new Map();
    let coverHref = null;
    let coverId = null;
    opfDoc.querySelectorAll('metadata meta[name="cover"]').forEach((m) => { coverId = m.getAttribute('content'); });
    opfDoc.querySelectorAll('manifest item').forEach((item) => {
      const id = item.getAttribute('id');
      const href = item.getAttribute('href');
      const props = item.getAttribute('properties') || '';
      const mediaType = item.getAttribute('media-type') || '';
      manifest.set(id, { id, href, props, mediaType });
      if (props.includes('cover-image') || (coverId && id === coverId)) coverHref = href;
    });

    let coverDataUrl = null;
    if (coverHref) {
      const fullCover = normPath(opfPath, coverHref);
      const imgBytes = await zip.extractBytes(fullCover);
      if (imgBytes && imgBytes.length > 0 && imgBytes.length < 3_500_000) {
        coverDataUrl = bytesToDataUrl(imgBytes, guessMime(fullCover));
      }
    }

    const spineIds = [...opfDoc.querySelectorAll('spine itemref')].map((r) => r.getAttribute('idref'));
    const chapters = [];
    const footnotes = {};

    for (const idref of spineIds) {
      const item = manifest.get(idref);
      if (!item || !/xhtml|html/i.test(item.mediaType + item.href)) continue;
      const chapPath = normPath(opfPath, item.href);
      const html = await zip.extractText(chapPath);
      if (!html) continue;
      const doc = parser.parseFromString(html, 'text/html');
      const body = doc.body;
      if (!body) continue;

      // Collect footnote definitions
      body.querySelectorAll('aside, [epub\\:type="footnote"], [class*="footnote"], [class*="endnote"], [id^="fn"], [id^="note"], [id^="ftn"]').forEach((el) => {
        const fid = el.getAttribute('id');
        const txt = el.textContent?.replace(/\s+/g, ' ').trim();
        if (fid && txt && txt.length > 2 && txt.length < 2400) footnotes[fid] = txt;
      });

      const headingEl = body.querySelector('h1, h2, h3');
      const chapTitle = headingEl?.textContent?.replace(/\s+/g, ' ').trim() || doc.title?.trim() || `Chapitre ${chapters.length + 1}`;
      const blocks = [];

      async function walk(node) {
        if (node.nodeType !== 1) return;
        const tag = node.tagName.toLowerCase();
        if (tag === 'script' || tag === 'style' || tag === 'nav') return;
        if (tag === 'aside' && /footnote|endnote|note/i.test((node.getAttribute('epub:type') || '') + (node.className || ''))) return;

        if (/^h[1-4]$/.test(tag)) {
          const text = node.textContent.replace(/\s+/g, ' ').trim();
          if (text) blocks.push({ type: 'heading', text, level: Number(tag[1]), fns: [] });
          return;
        }
        if (tag === 'img' || tag === 'image') {
          const srcAttr = node.getAttribute('src') || node.getAttribute('xlink:href') || node.getAttribute('href');
          if (srcAttr) {
            const imgPath = normPath(chapPath, srcAttr);
            const imgBytes = await zip.extractBytes(imgPath);
            if (imgBytes && imgBytes.length > 0 && imgBytes.length < 2_500_000) {
              blocks.push({ type: 'image', src: bytesToDataUrl(imgBytes, guessMime(imgPath)), alt: node.getAttribute('alt') || 'Illustration' });
            }
          }
          return;
        }
        if (tag === 'p' || tag === 'blockquote' || tag === 'li') {
          const fns = [];
          let text = '';
          node.childNodes.forEach((ch) => {
            if (ch.nodeType === 3) {
              text += ch.textContent;
            } else if (ch.nodeType === 1) {
              const ct = ch.tagName.toLowerCase();
              const href = ch.getAttribute('href') || ch.querySelector?.('a')?.getAttribute('href') || '';
              if ((ct === 'a' || ct === 'sup') && href.includes('#')) {
                const targetId = href.split('#').pop();
                const label = ch.textContent.trim() || '*';
                fns.push({ offset: text.length, label, targetId });
                text += '';
              } else {
                text += ch.textContent;
              }
            }
          });
          const cleaned = text.replace(/\s+/g, ' ').trim();
          if (cleaned) {
            blocks.push({ type: tag === 'blockquote' ? 'quote' : 'paragraph', text: cleaned, fns });
          }
          // Check embedded images inside paragraph
          const innerImgs = node.querySelectorAll('img');
          for (const im of innerImgs) await walk(im);
          return;
        }
        for (const child of node.children) await walk(child);
      }

      await walk(body);
      if (blocks.length > 0) {
        const wordCount = blocks.reduce((acc, b) => acc + (b.text ? countWords(b.text) : 0), 0);
        chapters.push({ title: chapTitle, blocks, wordCount });
      }
    }

    if (chapters.length === 0) throw new Error('Aucun contenu texte détecté dans cet EPUB.');
    const totalWords = chapters.reduce((acc, c) => acc + c.wordCount, 0);
    return { title, author, format: 'EPUB', coverDataUrl, chapters, footnotes, totalWords };
  }

  // ---------- Import Books ----------
  async function importFiles(fileList) {
    let added = 0;
    for (const file of fileList) {
      const lower = file.name.toLowerCase();
      const fingerprint = `${file.name}|${file.size}`;
      if (state.books.some((b) => b.fingerprint === fingerprint)) {
        toast(`Déjà présent : ${file.name}`);
        continue;
      }
      try {
        if (lower.endsWith('.epub')) {
          toast(`Analyse de ${file.name}…`);
          const parsed = await parseEpub(file);
          const book = {
            id: uid(),
            fingerprint,
            title: parsed.title,
            author: parsed.author,
            format: 'EPUB',
            coverDataUrl: parsed.coverDataUrl,
            chapters: parsed.chapters,
            footnotes: parsed.footnotes,
            totalWords: parsed.totalWords,
            status: 'TO_READ',
            genre: '',
            tags: [],
            chapterIndex: 0,
            pageRatio: 0,
            progress: 0,
            readingTimeSeconds: 0,
            wordsRead: 0,
            addedAt: Date.now(),
            lastOpenedAt: Date.now()
          };
          await idbPut('books', book);
          state.books.push(book);
          added++;
        } else if (lower.endsWith('.pdf')) {
          const buf = await file.arrayBuffer();
          const hdr = new TextDecoder().decode(new Uint8Array(buf.slice(0, 8)));
          if (!hdr.startsWith('%PDF-')) throw new Error('Fichier PDF invalide.');
          const book = {
            id: uid(),
            fingerprint,
            title: file.name.replace(/\.pdf$/i, ''),
            author: 'Document PDF',
            format: 'PDF',
            coverDataUrl: null,
            pdfData: buf,
            chapters: [{ title: 'Document PDF', blocks: [], wordCount: 0 }],
            footnotes: {},
            totalWords: 0,
            status: 'TO_READ',
            genre: '',
            tags: [],
            chapterIndex: 0,
            pageRatio: 0,
            progress: 0,
            readingTimeSeconds: 0,
            wordsRead: 0,
            addedAt: Date.now(),
            lastOpenedAt: Date.now()
          };
          await idbPut('books', book);
          state.books.push(book);
          added++;
        } else {
          toast(`Format non pris en charge : ${file.name}`);
        }
      } catch (err) {
        console.error(err);
        toast(`Erreur : ${err.message || file.name}`);
      }
    }
    if (added > 0) {
      renderLibrary();
      toast(`${added} livre${added > 1 ? 's' : ''} ajouté${added > 1 ? 's' : ''} localement.`);
    }
  }

  async function scanWatchedFolder() {
    if (!window.showDirectoryPicker) {
      toast('Votre navigateur ne supporte pas l’accès direct aux dossiers. Utilisez l’importation manuelle.');
      return;
    }
    try {
      const dirHandle = await window.showDirectoryPicker({ mode: 'read' });
      const found = [];
      async function walkDir(handle, depth = 0) {
        if (depth > 2) return;
        for await (const entry of handle.values()) {
          if (entry.kind === 'file' && /\.(epub|pdf)$/i.test(entry.name)) {
            found.push(await entry.getFile());
          } else if (entry.kind === 'directory') {
            await walkDir(entry, depth + 1);
          }
        }
      }
      await walkDir(dirHandle);
      if (found.length === 0) toast('Aucun EPUB ou PDF trouvé dans ce dossier.');
      else await importFiles(found);
    } catch (e) {
      if (e.name !== 'AbortError') toast('Analyse du dossier annulée.');
    }
  }

  // ---------- Library Rendering ----------
  function renderCoverHtml(book, extraClass = '') {
    if (book.coverDataUrl) {
      return `<div class="book-cover ${extraClass}"><img src="${book.coverDataUrl}" alt="Couverture de ${escapeHtml(book.title)}"><span class="cover-badge">${book.format}</span></div>`;
    }
    const [c1, c2] = COVER_GRADIENTS[hashString(book.title) % COVER_GRADIENTS.length];
    return `<div class="book-cover ${extraClass}" style="background:linear-gradient(155deg,${c1},${c2})">
      <span class="cover-badge">${book.format}</span>
      <span class="cover-fallback-title">${escapeHtml(book.title)}</span>
    </div>`;
  }

  function renderLibrary() {
    const continueSec = $('continueSection');
    const grid = $('bookGrid');
    const empty = $('emptyState');
    const tagRow = $('tagChips');

    const allTags = [...new Set(state.books.flatMap((b) => [b.genre, ...(b.tags || [])].filter(Boolean)))];
    if (allTags.length > 0) {
      tagRow.classList.remove('hidden');
      tagRow.innerHTML = `<button class="chip ${!state.tagFilter ? 'active' : ''}" data-tag="">Toutes les étiquettes</button>` +
        allTags.map((t) => `<button class="chip ${state.tagFilter === t ? 'active' : ''}" data-tag="${escapeHtml(t)}">${escapeHtml(t)}</button>`).join('');
      tagRow.querySelectorAll('.chip').forEach((btn) => {
        btn.onclick = () => { state.tagFilter = btn.dataset.tag || null; renderLibrary(); };
      });
    } else {
      tagRow.classList.add('hidden');
    }

    let list = [...state.books];
    if (state.statusFilter !== 'ALL') list = list.filter((b) => b.status === state.statusFilter);
    if (state.tagFilter) list = list.filter((b) => b.genre === state.tagFilter || (b.tags || []).includes(state.tagFilter));
    list.sort((a, b) => {
      if (state.sortBy === 'TITLE') return a.title.localeCompare(b.title, 'fr');
      if (state.sortBy === 'AUTHOR') return a.author.localeCompare(b.author, 'fr');
      if (state.sortBy === 'PROGRESS') return b.progress - a.progress;
      return (b.lastOpenedAt || 0) - (a.lastOpenedAt || 0);
    });

    const latest = [...state.books].sort((a, b) => (b.lastOpenedAt || 0) - (a.lastOpenedAt || 0))[0];
    if (latest && state.statusFilter === 'ALL' && !state.tagFilter) {
      continueSec.classList.remove('hidden');
      continueSec.innerHTML = `<div class="continue-card" id="continueCard">
        ${renderCoverHtml(latest)}
        <div class="continue-meta">
          <span class="eyebrow">Reprendre la lecture</span>
          <h3 class="continue-title">${escapeHtml(latest.title)}</h3>
          <p class="continue-author">${escapeHtml(latest.author)}</p>
          <div class="progress-track"><div class="progress-fill" style="width:${Math.round(latest.progress * 100)}%"></div></div>
          <span style="font-size:0.8rem;color:var(--text-muted)">${Math.round(latest.progress * 100)} % lu • ${formatDuration(latest.readingTimeSeconds || 0)}</span>
        </div>
      </div>`;
      $('continueCard').onclick = () => openBook(latest.id);
    } else {
      continueSec.classList.add('hidden');
    }

    if (state.books.length === 0) {
      empty.classList.remove('hidden');
      grid.innerHTML = '';
      return;
    }
    empty.classList.add('hidden');

    grid.innerHTML = list.map((b) => {
      const pct = Math.round((b.progress || 0) * 100);
      const badgeLabel = b.genre || (b.status === 'FINISHED' ? 'Terminé' : b.status === 'READING' ? 'En cours' : 'À lire');
      return `<article class="book-card">
        <div class="open-book" data-id="${b.id}">${renderCoverHtml(b)}</div>
        <div class="book-info open-book" data-id="${b.id}">
          <div class="book-title">${escapeHtml(b.title)}</div>
          <div class="book-author">${escapeHtml(b.author)}</div>
        </div>
        <div class="progress-track"><div class="progress-fill" style="width:${pct}%"></div></div>
        <div class="book-footer">
          <span class="tag-pill">${escapeHtml(badgeLabel)}</span>
          <span class="book-pct">${pct}%</span>
          <button class="icon-btn book-menu-btn" data-org="${b.id}" title="Organiser ou supprimer" aria-label="Options du livre">⋮</button>
        </div>
      </article>`;
    }).join('');

    grid.querySelectorAll('.open-book').forEach((el) => el.onclick = () => openBook(el.dataset.id));
    grid.querySelectorAll('[data-org]').forEach((el) => el.onclick = () => openBookOrganizationModal(el.dataset.org));
  }

  // ---------- Reader Appearance ----------
  function applyReaderAppearance() {
    const r = document.documentElement.style;
    const pal = BG_PALETTES[state.settings.background] || BG_PALETTES.paper;
    r.setProperty('--reader-bg', pal.bg);
    r.setProperty('--reader-text', pal.text);
    r.setProperty('--reader-muted', pal.muted);
    r.setProperty('--reader-font', FONT_STACKS[state.settings.font] || FONT_STACKS.serif);
    r.setProperty('--reader-size', `${state.settings.fontSize}px`);
    r.setProperty('--paper-opacity', state.settings.background === 'paper' ? String(state.settings.paperIntensity) : '0');
    r.setProperty('--blue-light', String(state.settings.blueLight));
    r.setProperty('--dim-veil', String(Math.max(0, 1 - state.settings.brightness) * 0.85));

    const paper = $('paperOverlay');
    if (state.paperTextureUrl && !paper.style.backgroundImage) {
      paper.style.backgroundImage = `url(${state.paperTextureUrl})`;
    }
  }

  function saveSettings() {
    idbPut('kv', { key: 'settings', value: state.settings });
    applyReaderAppearance();
  }

  // ---------- Open / Close Book ----------
  async function openBook(bookId) {
    const book = state.books.find((b) => b.id === bookId);
    if (!book) return;
    state.activeBook = book;
    book.lastOpenedAt = Date.now();
    if (book.status === 'TO_READ') book.status = 'READING';
    await idbPut('books', book);

    state.sessionStart = Date.now();
    state.sessionWordsStart = book.wordsRead || 0;
    state.barsVisible = true;
    state.chapterIndex = book.chapterIndex || 0;

    $('libraryView').classList.add('hidden');
    $('readerView').classList.remove('hidden');
    $('readerBookTitle').textContent = book.title;
    applyReaderAppearance();
    updateBarsVisibility();

    if (book.format === 'PDF') {
      if (state.activePdfUrl) URL.revokeObjectURL(state.activePdfUrl);
      state.activePdfUrl = URL.createObjectURL(new Blob([book.pdfData], { type: 'application/pdf' }));
      $('pdfFrame').src = state.activePdfUrl;
      $('pdfFrame').classList.remove('hidden');
      $('readerSurface').classList.add('hidden');
      $('readerBottomBar').classList.add('hidden');
      $('btnRsvp').classList.add('hidden');
      $('btnSearch').classList.add('hidden');
      $('readerChapterSub').textContent = 'Document PDF local';
    } else {
      $('pdfFrame').classList.add('hidden');
      $('readerSurface').classList.remove('hidden');
      $('readerBottomBar').classList.remove('hidden');
      $('btnRsvp').classList.remove('hidden');
      $('btnSearch').classList.remove('hidden');
      renderActiveChapter();
    }
  }

  async function closeReader() {
    if (state.activeBook && state.sessionStart) {
      const elapsed = Math.floor((Date.now() - state.sessionStart) / 1000);
      if (elapsed >= 5) {
        state.activeBook.readingTimeSeconds = (state.activeBook.readingTimeSeconds || 0) + elapsed;
        const wordsDelta = Math.max(0, Math.round((state.activeBook.wordsRead || 0) - state.sessionWordsStart));
        const session = { id: uid(), bookId: state.activeBook.id, bookTitle: state.activeBook.title, durationSeconds: elapsed, wordsRead: wordsDelta, endedAt: Date.now() };
        state.sessions.push(session);
        await idbPut('sessions', session);
        await idbPut('books', state.activeBook);
      }
    }
    state.sessionStart = null;
    stopRsvp();
    if (state.activePdfUrl) { URL.revokeObjectURL(state.activePdfUrl); state.activePdfUrl = null; }
    $('selectionBar').classList.add('hidden');
    $('readerView').classList.add('hidden');
    $('libraryView').classList.remove('hidden');
    state.activeBook = null;
    renderLibrary();
  }

  function updateBarsVisibility() {
    $('readerTopBar').classList.toggle('bars-hidden', !state.barsVisible);
    $('readerBottomBar').classList.toggle('bars-hidden', !state.barsVisible);
  }

  // ---------- Render Chapter (Paginated & Scroll) ----------
  function renderBlockInnerHtml(block, chapterIdx, blockIdx) {
    if (block.type === 'image') {
      return `<img class="epub-img" src="${block.src}" alt="${escapeHtml(block.alt || 'Illustration')}" data-zoom="1">`;
    }
    const text = block.text || '';
    const blockAnns = state.annotations.filter((a) => a.bookId === state.activeBook.id && a.chapterIndex === chapterIdx && a.blockIndex === blockIdx);
    const fns = block.fns || [];
    const points = new Set([0, text.length]);
    blockAnns.forEach((a) => {
      points.add(Math.max(0, Math.min(text.length, a.startOffset)));
      points.add(Math.max(0, Math.min(text.length, a.endOffset)));
    });
    fns.forEach((f) => points.add(Math.max(0, Math.min(text.length, f.offset))));
    const sorted = [...points].sort((a, b) => a - b);

    let out = '';
    for (let i = 0; i < sorted.length - 1; i++) {
      const s = sorted[i];
      const e = sorted[i + 1];
      fns.filter((f) => f.offset === s).forEach((f) => {
        out += `<span class="fn-ref" data-fn="${escapeHtml(f.targetId)}" title="Voir la note de bas de page">${escapeHtml(f.label)}</span>`;
      });
      if (s === e) continue;
      const chunk = escapeHtml(text.slice(s, e));
      const ann = blockAnns.find((a) => a.startOffset <= s && a.endOffset >= e);
      if (ann) out += `<mark class="hl hl-${ann.color}" data-ann="${ann.id}">${chunk}</mark>`;
      else out += chunk;
    }
    fns.filter((f) => f.offset === text.length).forEach((f) => {
      out += `<span class="fn-ref" data-fn="${escapeHtml(f.targetId)}" title="Voir la note de bas de page">${escapeHtml(f.label)}</span>`;
    });

    const cls = block.type === 'heading' ? 'epub-h' : block.type === 'quote' ? 'epub-quote' : 'epub-p';
    const tag = block.type === 'heading' ? `h${Math.min(4, block.level || 2)}` : block.type === 'quote' ? 'blockquote' : 'p';
    return `<${tag} class="${cls}" data-bi="${blockIdx}">${out}</${tag}>`;
  }

  function paginateBlocks(blocks) {
    const surface = $('readerSurface');
    const availH = Math.max(240, surface.clientHeight - 134);
    const width = Math.min(680, Math.max(240, surface.clientWidth - 48));
    const probe = document.createElement('div');
    probe.style.cssText = `position:fixed;left:-9999px;top:0;width:${width}px;font-family:${FONT_STACKS[state.settings.font]};font-size:${state.settings.fontSize}px;line-height:1.68;visibility:hidden`;
    document.body.appendChild(probe);

    const pages = [];
    let current = [];
    let usedH = 0;

    blocks.forEach((block, bi) => {
      const html = renderBlockInnerHtml(block, state.chapterIndex, bi);
      probe.innerHTML = html;
      const h = probe.getBoundingClientRect().height + (block.type === 'heading' ? 18 : 10);
      const isHeading = block.type === 'heading';
      const remaining = availH - usedH;

      // Avoid separating heading from following paragraph
      if (isHeading && current.length > 0 && remaining < h + state.settings.fontSize * 4.5) {
        pages.push(current);
        current = [];
        usedH = 0;
      }

      if (h > availH && block.text) {
        // Split very long paragraph cleanly on word boundaries
        const words = block.text.split(/\s+/);
        let chunk = '';
        words.forEach((w) => {
          const cand = chunk ? `${chunk} ${w}` : w;
          probe.innerHTML = `<p class="epub-p">${escapeHtml(cand)}</p>`;
          const chH = probe.getBoundingClientRect().height + 10;
          if (chH > availH - usedH && chunk) {
            pages.push(current.concat([{ block: { ...block, text: chunk, fns: [] }, bi }]));
            current = [];
            usedH = 0;
            chunk = w;
          } else {
            chunk = cand;
          }
        });
        if (chunk) {
          probe.innerHTML = `<p class="epub-p">${escapeHtml(chunk)}</p>`;
          const chH = probe.getBoundingClientRect().height + 10;
          current.push({ block: { ...block, text: chunk, fns: [] }, bi });
          usedH += chH;
        }
        return;
      }

      if (usedH + h > availH && current.length > 0) {
        pages.push(current);
        current = [{ block, bi }];
        usedH = h;
      } else {
        current.push({ block, bi });
        usedH += h;
      }
    });

    if (current.length > 0) pages.push(current);
    document.body.removeChild(probe);
    return pages.length ? pages : [[]];
  }

  function renderActiveChapter(preserveRatio = false) {
    const book = state.activeBook;
    if (!book || book.format !== 'EPUB') return;
    const chap = book.chapters[state.chapterIndex] || book.chapters[0];
    const surface = $('readerSurface');
    const content = $('readerContent');
    const footer = $('readerPageFooter');
    const paginated = state.settings.mode === 'paginated';

    surface.classList.toggle('paginated', paginated);
    $('pageNavBtns').classList.toggle('hidden', !paginated);
    footer.classList.toggle('hidden', !paginated);

    if (paginated) {
      state.pages = paginateBlocks(chap.blocks);
      if (preserveRatio) {
        state.pageIndex = Math.min(state.pages.length - 1, Math.round((book.pageRatio || 0) * (state.pages.length - 1)));
      }
      state.pageIndex = Math.max(0, Math.min(state.pages.length - 1, state.pageIndex));
      const slice = state.pages[state.pageIndex] || [];
      content.innerHTML = slice.map((item) => renderBlockInnerHtml(item.block, state.chapterIndex, item.bi)).join('');
      $('footerChapterLabel').textContent = chap.title;
      $('footerPageLabel').textContent = `Page ${state.pageIndex + 1} / ${state.pages.length}`;
    } else {
      content.innerHTML = chap.blocks.map((b, bi) => renderBlockInnerHtml(b, state.chapterIndex, bi)).join('');
      surface.scrollTop = 0;
    }

    wireContentInteractions(content);
    updateProgressUI();
  }

  function wireContentInteractions(content) {
    content.querySelectorAll('.fn-ref').forEach((el) => {
      el.onclick = (e) => {
        e.stopPropagation();
        const def = state.activeBook.footnotes?.[el.dataset.fn] || 'Note introuvable dans cet EPUB.';
        openFootnotePopup(el.textContent, def);
      };
    });
    content.querySelectorAll('mark.hl').forEach((el) => {
      el.onclick = (e) => {
        e.stopPropagation();
        const ann = state.annotations.find((a) => a.id === el.dataset.ann);
        if (ann) openAnnotationEditor(ann);
      };
    });
    content.querySelectorAll('.epub-img').forEach((img) => {
      let lastTap = 0;
      img.onclick = (e) => {
        e.stopPropagation();
        const now = Date.now();
        if (now - lastTap < 360) openImageZoom(img.src, img.alt);
        lastTap = now;
      };
    });
  }

  function computeAverageWpm() {
    const totalSec = state.books.reduce((a, b) => a + (b.readingTimeSeconds || 0), 0);
    const totalWords = state.books.reduce((a, b) => a + (b.wordsRead || 0), 0);
    if (totalSec > 30 && totalWords > 40) return Math.round(Math.min(600, Math.max(120, (totalWords / totalSec) * 60)));
    return 240;
  }

  function updateProgressUI() {
    const book = state.activeBook;
    if (!book || book.format !== 'EPUB') return;
    const chapters = book.chapters;
    const chap = chapters[state.chapterIndex] || chapters[0];
    const chapPages = state.settings.mode === 'paginated' ? Math.max(1, state.pages.length) : Math.max(1, Math.ceil(chap.wordCount / 260));
    const chapPageIdx = state.settings.mode === 'paginated' ? state.pageIndex : 0;
    const chapPagesLeft = Math.max(0, chapPages - (chapPageIdx + 1));
    const chapRatio = chapPages > 1 ? chapPageIdx / (chapPages - 1) : 1;

    const wordsBefore = chapters.slice(0, state.chapterIndex).reduce((a, c) => a + c.wordCount, 0);
    const wordsInChapRead = Math.round(chap.wordCount * chapRatio);
    const totalWords = Math.max(1, book.totalWords);
    const overall = Math.min(1, (wordsBefore + wordsInChapRead) / totalWords);
    const wordsLeftBook = Math.max(0, totalWords - (wordsBefore + wordsInChapRead));
    const wordsLeftChap = Math.max(0, chap.wordCount - wordsInChapRead);
    const bookPagesLeft = Math.ceil(wordsLeftBook / 260);
    const wpm = computeAverageWpm();

    book.chapterIndex = state.chapterIndex;
    book.pageRatio = chapRatio;
    book.progress = overall;
    book.wordsRead = Math.max(book.wordsRead || 0, wordsBefore + wordsInChapRead);
    if (overall >= 0.99) book.status = 'FINISHED';
    idbPut('books', book);

    $('readerChapterSub').textContent = chap.title;
    $('bottomChapterTitle').textContent = chap.title;
    $('bottomProgressPct').textContent = `${Math.round(overall * 100)} % du livre`;
    $('progressSlider').value = String(Math.round(overall * 1000));
    $('chapterRemaining').textContent = `Chapitre : ${chapPagesLeft} p. rest. (~${Math.max(1, Math.ceil(wordsLeftChap / wpm))} min)`;
    $('bookRemaining').textContent = `Livre : ${bookPagesLeft} p. rest. (~${Math.max(1, Math.ceil(wordsLeftBook / wpm))} min)`;

    // Chapter ticks
    let acc = 0;
    $('chapterTicks').innerHTML = chapters.slice(0, -1).map((c) => {
      acc += c.wordCount;
      return `<span class="chapter-tick" style="left:${(acc / totalWords) * 100}%"></span>`;
    }).join('');
  }

  function nextPage() {
    if (!state.activeBook || state.activeBook.format !== 'EPUB') return;
    if (state.pageIndex < state.pages.length - 1) { state.pageIndex++; renderActiveChapter(); }
    else if (state.chapterIndex < state.activeBook.chapters.length - 1) { state.chapterIndex++; state.pageIndex = 0; renderActiveChapter(); }
  }
  function prevPage() {
    if (!state.activeBook || state.activeBook.format !== 'EPUB') return;
    if (state.pageIndex > 0) { state.pageIndex--; renderActiveChapter(); }
    else if (state.chapterIndex > 0) {
      state.chapterIndex--;
      renderActiveChapter();
      state.pageIndex = Math.max(0, state.pages.length - 1);
      renderActiveChapter();
    }
  }

  // ---------- Modals ----------
  function openModal(html, centered = false) {
    $('modalBackdrop').classList.toggle('center', centered);
    $('modalSheet').innerHTML = html;
    $('modalBackdrop').classList.remove('hidden');
  }
  function closeModal() {
    $('modalBackdrop').classList.add('hidden');
  }

  function openAppearanceSheet() {
    const s = state.settings;
    openModal(`
      <div class="sheet-header"><h3>Apparence et lecture</h3><button class="icon-btn" id="mClose">✕</button></div>
      <div class="live-preview">La lecture est une porte ouverte sur un monde enchanté. Ajustez le papier et le filtre de chaleur selon votre confort.</div>
      <div class="control-group">
        <div class="control-label"><span>Mode</span></div>
        <div class="seg-row">
          <button class="seg-btn ${s.mode === 'paginated' ? 'active' : ''}" data-mode="paginated">Paginé</button>
          <button class="seg-btn ${s.mode === 'scroll' ? 'active' : ''}" data-mode="scroll">Défilement</button>
        </div>
      </div>
      <div class="control-group">
        <div class="control-label"><span>Police</span></div>
        <div class="seg-row">
          <button class="seg-btn ${s.font === 'serif' ? 'active' : ''}" data-font="serif">Serif</button>
          <button class="seg-btn ${s.font === 'sans' ? 'active' : ''}" data-font="sans">Sans</button>
          <button class="seg-btn ${s.font === 'mono' ? 'active' : ''}" data-font="mono">Mono</button>
          <button class="seg-btn ${s.font === 'readable' ? 'active' : ''}" data-font="readable">Lisible</button>
        </div>
      </div>
      <div class="control-group">
        <div class="control-label"><span>Taille du texte</span><strong id="lblSize">${s.fontSize} px</strong></div>
        <input id="rngSize" type="range" min="14" max="30" value="${s.fontSize}">
      </div>
      <div class="control-group">
        <div class="control-label"><span>Arrière-plan</span></div>
        <div class="seg-row">
          <button class="seg-btn ${s.background === 'white' ? 'active' : ''}" data-bg="white">Blanc</button>
          <button class="seg-btn ${s.background === 'paper' ? 'active' : ''}" data-bg="paper">Papier</button>
          <button class="seg-btn ${s.background === 'amoled' ? 'active' : ''}" data-bg="amoled">Noir AMOLED</button>
        </div>
      </div>
      <div class="control-group">
        <div class="control-label"><span>Intensité texture papier</span><strong id="lblPaper">${Math.round(s.paperIntensity * 100)} %</strong></div>
        <input id="rngPaper" type="range" min="0" max="100" value="${Math.round(s.paperIntensity * 100)}">
      </div>
      <div class="control-group">
        <div class="control-label"><span>Filtre anti-lumière bleue</span><strong id="lblBlue">${Math.round(s.blueLight * 100)} %</strong></div>
        <input id="rngBlue" type="range" min="0" max="100" value="${Math.round(s.blueLight * 100)}">
      </div>
    `);
    $('mClose').onclick = closeModal;
    document.querySelectorAll('[data-mode]').forEach((b) => b.onclick = () => {
      state.settings.mode = b.dataset.mode; saveSettings(); renderActiveChapter(); openAppearanceSheet();
    });
    document.querySelectorAll('[data-font]').forEach((b) => b.onclick = () => {
      state.settings.font = b.dataset.font; saveSettings(); renderActiveChapter(); openAppearanceSheet();
    });
    document.querySelectorAll('[data-bg]').forEach((b) => b.onclick = () => {
      state.settings.background = b.dataset.bg; saveSettings(); openAppearanceSheet();
    });
    $('rngSize').oninput = (e) => {
      state.settings.fontSize = Number(e.target.value);
      $('lblSize').textContent = `${state.settings.fontSize} px`;
      saveSettings();
      if (state.settings.mode === 'paginated') renderActiveChapter(true);
    };
    $('rngPaper').oninput = (e) => {
      state.settings.paperIntensity = Number(e.target.value) / 100;
      $('lblPaper').textContent = `${e.target.value} %`;
      saveSettings();
    };
    $('rngBlue').oninput = (e) => {
      state.settings.blueLight = Number(e.target.value) / 100;
      $('lblBlue').textContent = `${e.target.value} %`;
      saveSettings();
    };
  }

  function openNavigationSheet(activeTab = 'toc') {
    const book = state.activeBook;
    if (!book) return;
    const bms = state.bookmarks.filter((b) => b.bookId === book.id);
    const anns = state.annotations.filter((a) => a.bookId === book.id);
    let bodyHtml = '';
    if (activeTab === 'toc') {
      bodyHtml = book.chapters.map((c, idx) => `<button class="list-item" data-chap="${idx}">
        <div class="list-item-col"><strong>${escapeHtml(c.title)}</strong><small>~${Math.max(1, Math.ceil(c.wordCount / 260))} pages</small></div>
        <span>${idx === state.chapterIndex ? 'En cours' : '→'}</span>
      </button>`).join('');
    } else if (activeTab === 'bm') {
      bodyHtml = bms.length ? bms.map((bm) => `<div class="list-item">
        <div class="list-item-col" style="cursor:pointer" data-bm="${bm.chapterIndex}" data-ratio="${bm.pageRatio}">
          <strong>${escapeHtml(bm.label)}</strong><small>${Math.round(bm.progress * 100)} % du livre</small>
        </div>
        <button class="icon-btn" data-delbm="${bm.id}" aria-label="Supprimer">🗑</button>
      </div>`).join('') : '<p style="color:var(--text-muted);text-align:center">Aucun marque-page enregistré.</p>';
    } else {
      bodyHtml = anns.length ? anns.map((a) => `<div class="list-item">
        <div class="list-item-col" style="cursor:pointer" data-editann="${a.id}">
          <strong>“${escapeHtml(a.text.slice(0, 90))}${a.text.length > 90 ? '…' : ''}”</strong>
          <small>${a.note ? escapeHtml(a.note) : 'Sans note'} • ${escapeHtml(a.color)}</small>
        </div>
        <button class="icon-btn" data-delann="${a.id}" aria-label="Supprimer">🗑</button>
      </div>`).join('') : '<p style="color:var(--text-muted);text-align:center">Sélectionnez du texte dans le livre pour surligner.</p>';
    }

    openModal(`
      <div class="sheet-header"><h3>Navigation</h3><button class="icon-btn" id="mClose">✕</button></div>
      <div class="tabs">
        <button class="tab-btn ${activeTab === 'toc' ? 'active' : ''}" data-tab="toc">Chapitres</button>
        <button class="tab-btn ${activeTab === 'bm' ? 'active' : ''}" data-tab="bm">Marque-pages (${bms.length})</button>
        <button class="tab-btn ${activeTab === 'ann' ? 'active' : ''}" data-tab="ann">Annotations (${anns.length})</button>
      </div>
      <div style="display:flex;flex-direction:column;gap:8px">${bodyHtml}</div>
    `);
    $('mClose').onclick = closeModal;
    document.querySelectorAll('[data-tab]').forEach((b) => b.onclick = () => openNavigationSheet(b.dataset.tab));
    document.querySelectorAll('[data-chap]').forEach((b) => b.onclick = () => {
      state.chapterIndex = Number(b.dataset.chap); state.pageIndex = 0; renderActiveChapter(); closeModal();
    });
    document.querySelectorAll('[data-bm]').forEach((b) => b.onclick = () => {
      state.chapterIndex = Number(b.dataset.bm); state.activeBook.pageRatio = Number(b.dataset.ratio);
      renderActiveChapter(true); closeModal();
    });
    document.querySelectorAll('[data-delbm]').forEach((b) => b.onclick = async () => {
      await idbDelete('bookmarks', b.dataset.delbm);
      state.bookmarks = state.bookmarks.filter((x) => x.id !== b.dataset.delbm);
      openNavigationSheet('bm');
    });
    document.querySelectorAll('[data-editann]').forEach((b) => b.onclick = () => {
      const ann = state.annotations.find((x) => x.id === b.dataset.editann);
      if (ann) openAnnotationEditor(ann);
    });
    document.querySelectorAll('[data-delann]').forEach((b) => b.onclick = async () => {
      await idbDelete('annotations', b.dataset.delann);
      state.annotations = state.annotations.filter((x) => x.id !== b.dataset.delann);
      renderActiveChapter(true);
      openNavigationSheet('ann');
    });
  }

  function openSearchSheet() {
    const book = state.activeBook;
    if (!book || book.format !== 'EPUB') return;
    openModal(`
      <div class="sheet-header"><h3>Rechercher dans le livre</h3><button class="icon-btn" id="mClose">✕</button></div>
      <input id="searchInput" class="input-field" placeholder="Mot ou expression…" autofocus>
      <div id="searchResults" style="display:flex;flex-direction:column;gap:8px"></div>
    `);
    $('mClose').onclick = closeModal;
    $('searchInput').oninput = (e) => {
      const q = e.target.value.trim().toLowerCase();
      if (q.length < 2) { $('searchResults').innerHTML = ''; return; }
      const hits = [];
      book.chapters.forEach((c, ci) => {
        c.blocks.forEach((b) => {
          if (!b.text) return;
          const idx = b.text.toLowerCase().indexOf(q);
          if (idx !== -1 && hits.length < 40) {
            const snippet = b.text.slice(Math.max(0, idx - 35), Math.min(b.text.length, idx + q.length + 55));
            hits.push({ ci, title: c.title, snippet });
          }
        });
      });
      $('searchResults').innerHTML = hits.length ? hits.map((h) => `<button class="list-item" data-hit="${h.ci}">
        <div class="list-item-col"><strong>${escapeHtml(h.title)}</strong><small>…${escapeHtml(h.snippet)}…</small></div>
      </button>`).join('') : '<p style="color:var(--text-muted)">Aucun résultat.</p>';
      document.querySelectorAll('[data-hit]').forEach((b) => b.onclick = () => {
        state.chapterIndex = Number(b.dataset.hit); state.pageIndex = 0; renderActiveChapter(); closeModal();
      });
    };
  }

  function openAnnotationEditor(ann) {
    const block = state.activeBook?.chapters[ann.chapterIndex]?.blocks[ann.blockIndex];
    const fullText = block?.text || ann.text;
    let start = ann.startOffset;
    let end = ann.endOffset;
    let color = ann.color || 'yellow';

    const draw = () => {
      const snippet = fullText.slice(start, end);
      openModal(`
        <div class="sheet-header"><h3>Annotation précise</h3><button class="icon-btn" id="mClose">✕</button></div>
        <div class="live-preview" style="font-size:0.95rem"><mark class="hl hl-${color}">${escapeHtml(snippet)}</mark></div>
        <div style="display:flex;flex-wrap:wrap;gap:6px;justify-content:center">
          <button class="btn-tonal" id="sMinus" style="min-height:38px;padding:0 12px">Début −1</button>
          <button class="btn-tonal" id="sPlus" style="min-height:38px;padding:0 12px">Début +1</button>
          <button class="btn-tonal" id="eMinus" style="min-height:38px;padding:0 12px">Fin −1</button>
          <button class="btn-tonal" id="ePlus" style="min-height:38px;padding:0 12px">Fin +1</button>
        </div>
        <div style="display:flex;gap:10px;justify-content:center">
          ${HL_COLORS.map((c) => `<button class="swatch ${c}" data-c="${c}" style="${c === color ? 'outline:3px solid var(--primary)' : ''}"></button>`).join('')}
        </div>
        <textarea id="annNote" class="textarea-field" placeholder="Ajouter une note personnelle…">${escapeHtml(ann.note || '')}</textarea>
        <div style="display:flex;gap:8px;justify-content:flex-end">
          <button class="btn-danger" id="annDel">Supprimer</button>
          <button class="btn-primary" id="annSave">Enregistrer</button>
        </div>
      `, true);
      $('mClose').onclick = closeModal;
      $('sMinus').onclick = () => { start = Math.max(0, start - 1); draw(); };
      $('sPlus').onclick = () => { start = Math.min(end - 1, start + 1); draw(); };
      $('eMinus').onclick = () => { end = Math.max(start + 1, end - 1); draw(); };
      $('ePlus').onclick = () => { end = Math.min(fullText.length, end + 1); draw(); };
      document.querySelectorAll('[data-c]').forEach((b) => b.onclick = () => { color = b.dataset.c; draw(); });
      $('annSave').onclick = async () => {
        const updated = { ...ann, startOffset: start, endOffset: end, color, text: fullText.slice(start, end), note: $('annNote').value.trim() };
        await idbPut('annotations', updated);
        const idx = state.annotations.findIndex((a) => a.id === updated.id);
        if (idx >= 0) state.annotations[idx] = updated; else state.annotations.push(updated);
        renderActiveChapter(true);
        closeModal();
        toast('Annotation enregistrée.');
      };
      $('annDel').onclick = async () => {
        await idbDelete('annotations', ann.id);
        state.annotations = state.annotations.filter((a) => a.id !== ann.id);
        renderActiveChapter(true);
        closeModal();
      };
    };
    draw();
  }

  function openFootnotePopup(label, text) {
    openModal(`
      <div class="sheet-header"><h3>Note [${escapeHtml(label)}]</h3><button class="icon-btn" id="mClose">✕</button></div>
      <p style="margin:0;line-height:1.6">${escapeHtml(text)}</p>
    `, true);
    $('mClose').onclick = closeModal;
  }

  function openBookOrganizationModal(bookId) {
    const book = state.books.find((b) => b.id === bookId);
    if (!book) return;
    openModal(`
      <div class="sheet-header"><h3>Organiser « ${escapeHtml(book.title)} »</h3><button class="icon-btn" id="mClose">✕</button></div>
      <div class="control-group">
        <div class="control-label"><span>Statut</span></div>
        <select id="orgStatus" class="input-field">
          <option value="TO_READ" ${book.status === 'TO_READ' ? 'selected' : ''}>À lire</option>
          <option value="READING" ${book.status === 'READING' ? 'selected' : ''}>En cours</option>
          <option value="FINISHED" ${book.status === 'FINISHED' ? 'selected' : ''}>Terminé</option>
        </select>
      </div>
      <div class="control-group">
        <div class="control-label"><span>Genre</span></div>
        <input id="orgGenre" class="input-field" value="${escapeHtml(book.genre || '')}" placeholder="Roman, Essai, Science-fiction…">
      </div>
      <div class="control-group">
        <div class="control-label"><span>Étiquettes (séparées par des virgules)</span></div>
        <input id="orgTags" class="input-field" value="${escapeHtml((book.tags || []).join(', '))}" placeholder="favoris, été, philosophie">
      </div>
      <div style="display:flex;justify-content:space-between;gap:8px">
        <button id="orgDel" class="btn-danger">Supprimer le livre</button>
        <button id="orgSave" class="btn-primary">Enregistrer</button>
      </div>
    `, true);
    $('mClose').onclick = closeModal;
    $('orgSave').onclick = async () => {
      book.status = $('orgStatus').value;
      book.genre = $('orgGenre').value.trim();
      book.tags = $('orgTags').value.split(',').map((t) => t.trim()).filter(Boolean);
      await idbPut('books', book);
      renderLibrary();
      closeModal();
      toast('Étagère mise à jour.');
    };
    $('orgDel').onclick = async () => {
      await idbDelete('books', book.id);
      state.books = state.books.filter((b) => b.id !== book.id);
      renderLibrary();
      closeModal();
      toast('Livre supprimé de l’appareil.');
    };
  }

  function openStatsSheet() {
    const totalSec = state.books.reduce((a, b) => a + (b.readingTimeSeconds || 0), 0);
    const finished = state.books.filter((b) => b.status === 'FINISHED').length;
    const wpm = computeAverageWpm();
    openModal(`
      <div class="sheet-header"><h3>Statistiques locales</h3><button class="icon-btn" id="mClose">✕</button></div>
      <div class="stats-grid">
        <div class="stat-box"><span class="stat-val">${formatDuration(totalSec)}</span><span class="stat-lbl">Temps total de lecture</span></div>
        <div class="stat-box"><span class="stat-val">${wpm} m/min</span><span class="stat-lbl">Vitesse moyenne estimée</span></div>
        <div class="stat-box"><span class="stat-val">${state.books.length}</span><span class="stat-lbl">Livres en bibliothèque</span></div>
        <div class="stat-box"><span class="stat-val">${finished}</span><span class="stat-lbl">Livres terminés</span></div>
      </div>
      <p style="margin:0;font-size:0.82rem;color:var(--text-muted)">Toutes vos statistiques restent stockées uniquement sur cet appareil.</p>
    `, true);
    $('mClose').onclick = closeModal;
  }

  // ---------- RSVP Speed Reader ----------
  function showRsvpWord(word) {
    const idx = word.length <= 1 ? 0 : word.length <= 5 ? 1 : word.length <= 9 ? 2 : 3;
    $('rsvpBefore').textContent = word.slice(0, idx);
    $('rsvpOrp').textContent = word[idx] || '';
    $('rsvpAfter').textContent = word.slice(idx + 1);
    $('rsvpCounter').textContent = `Mot ${Math.min(state.rsvpWords.length, state.rsvpIdx + 1)} / ${state.rsvpWords.length}`;
  }
  function stepRsvp() {
    if (!state.rsvpPlaying || state.rsvpIdx >= state.rsvpWords.length) {
      stopRsvp();
      return;
    }
    const word = state.rsvpWords[state.rsvpIdx++];
    showRsvpWord(word);
    let delay = 60000 / state.settings.rsvpWpm;
    if (/[.!?…]$/.test(word)) delay *= 1.8;
    else if (/[,;:]$/.test(word)) delay *= 1.3;
    state.rsvpTimer = setTimeout(stepRsvp, delay);
  }
  function stopRsvp() {
    state.rsvpPlaying = false;
    clearTimeout(state.rsvpTimer);
    $('btnRsvpPlay').textContent = 'Lecture';
  }
  function openRsvp() {
    const chap = state.activeBook?.chapters[state.chapterIndex];
    if (!chap) return;
    state.rsvpWords = chap.blocks.filter((b) => b.text).flatMap((b) => b.text.split(/\s+/)).filter(Boolean);
    state.rsvpIdx = 0;
    $('rsvpWpmSlider').value = String(state.settings.rsvpWpm);
    $('rsvpWpmLabel').textContent = `${state.settings.rsvpWpm} mots/min`;
    if (state.rsvpWords.length) showRsvpWord(state.rsvpWords[0]);
    $('rsvpOverlay').classList.remove('hidden');
  }

  // ---------- Image Zoom ----------
  function openImageZoom(src, alt) {
    $('zoomImg').src = src;
    $('zoomImg').alt = alt || 'Illustration';
    $('zoomCaption').textContent = alt || 'Illustration';
    $('zoomSlider').value = '100';
    $('zoomImg').style.transform = 'scale(1)';
    $('zoomBackdrop').classList.remove('hidden');
  }

  // ---------- Selection Handling ----------
  function handleTextSelection() {
    if (!state.activeBook || state.activeBook.format !== 'EPUB') return;
    const sel = window.getSelection();
    if (!sel || sel.isCollapsed || !sel.toString().trim()) {
      $('selectionBar').classList.add('hidden');
      state.pendingSelection = null;
      return;
    }
    const node = sel.anchorNode;
    const blockEl = node?.nodeType === 1 ? node.closest('[data-bi]') : node?.parentElement?.closest('[data-bi]');
    if (!blockEl) return;
    const bi = Number(blockEl.dataset.bi);
    const fullText = state.activeBook.chapters[state.chapterIndex]?.blocks[bi]?.text || '';
    const picked = sel.toString().trim();
    const startOffset = Math.max(0, fullText.indexOf(picked));
    const endOffset = Math.min(fullText.length, startOffset + picked.length);
    state.pendingSelection = { bookId: state.activeBook.id, chapterIndex: state.chapterIndex, blockIndex: bi, startOffset, endOffset, text: fullText.slice(startOffset, endOffset) };
    $('selectionBar').classList.remove('hidden');
  }

  // ---------- Events & Init ----------
  function wireEvents() {
    $('btnImportDrive').onclick = () => $('fileInput').click();
    $('btnEmptyImport').onclick = () => $('fileInput').click();
    $('fabImport').onclick = () => $('fileInput').click();
    $('fileInput').onchange = (e) => { if (e.target.files?.length) importFiles(e.target.files); e.target.value = ''; };
    $('btnWatchFolder').onclick = scanWatchedFolder;
    $('btnFolders').onclick = scanWatchedFolder;
    $('btnStats').onclick = openStatsSheet;

    $('statusChips').querySelectorAll('.chip').forEach((c) => {
      c.onclick = () => {
        $('statusChips').querySelectorAll('.chip').forEach((x) => x.classList.remove('active'));
        c.classList.add('active');
        state.statusFilter = c.dataset.status;
        renderLibrary();
      };
    });
    $('sortSelect').onchange = (e) => { state.sortBy = e.target.value; renderLibrary(); };

    // Drag & Drop
    window.addEventListener('dragover', (e) => { e.preventDefault(); document.body.classList.add('drag-over'); });
    window.addEventListener('dragleave', () => document.body.classList.remove('drag-over'));
    window.addEventListener('drop', (e) => {
      e.preventDefault();
      document.body.classList.remove('drag-over');
      if (e.dataTransfer?.files?.length) importFiles(e.dataTransfer.files);
    });

    // Reader controls
    $('btnBack').onclick = closeReader;
    $('btnAppearance').onclick = openAppearanceSheet;
    $('btnToc').onclick = () => openNavigationSheet('toc');
    $('btnSearch').onclick = openSearchSheet;
    $('btnRsvp').onclick = openRsvp;
    $('btnPrevPage').onclick = prevPage;
    $('btnNextPage').onclick = nextPage;

    $('btnBookmark').onclick = async () => {
      const book = state.activeBook;
      if (!book) return;
      const chap = book.chapters[state.chapterIndex] || { title: 'Document PDF' };
      const bm = { id: uid(), bookId: book.id, chapterIndex: state.chapterIndex, pageRatio: book.pageRatio || 0, progress: book.progress || 0, label: `${chap.title} — p. ${state.pageIndex + 1}` };
      await idbPut('bookmarks', bm);
      state.bookmarks.push(bm);
      toast('Page marquée.');
    };

    $('progressSlider').oninput = (e) => {
      const book = state.activeBook;
      if (!book || book.format !== 'EPUB') return;
      const targetWords = (Number(e.target.value) / 1000) * book.totalWords;
      let acc = 0;
      let ci = 0;
      let ratio = 0;
      for (let i = 0; i < book.chapters.length; i++) {
        const wc = book.chapters[i].wordCount;
        if (acc + wc >= targetWords) { ci = i; ratio = wc ? (targetWords - acc) / wc : 0; break; }
        acc += wc;
        ci = i;
      }
      state.chapterIndex = ci;
      book.pageRatio = ratio;
      renderActiveChapter(true);
    };

    // Tap zones (left/right page turn, center toggle toolbars)
    $('readerSurface').onclick = (e) => {
      if (window.getSelection()?.toString().trim()) return;
      if (e.target.closest('.fn-ref, mark.hl, .epub-img')) return;
      const rect = $('readerSurface').getBoundingClientRect();
      const x = (e.clientX - rect.left) / rect.width;
      if (state.settings.mode === 'paginated' && x < 0.24) prevPage();
      else if (state.settings.mode === 'paginated' && x > 0.76) nextPage();
      else { state.barsVisible = !state.barsVisible; updateBarsVisibility(); }
    };

    document.addEventListener('selectionchange', () => setTimeout(handleTextSelection, 60));
    $('selectionBar').querySelectorAll('.swatch').forEach((sw) => {
      sw.onclick = async () => {
        if (!state.pendingSelection) return;
        const ann = { id: uid(), ...state.pendingSelection, color: sw.dataset.color, note: '' };
        await idbPut('annotations', ann);
        state.annotations.push(ann);
        window.getSelection()?.removeAllRanges();
        $('selectionBar').classList.add('hidden');
        state.pendingSelection = null;
        renderActiveChapter(true);
        toast('Passage surligné.');
      };
    });
    $('btnSelectionNote').onclick = () => {
      if (!state.pendingSelection) return;
      const ann = { id: uid(), ...state.pendingSelection, color: 'yellow', note: '' };
      window.getSelection()?.removeAllRanges();
      $('selectionBar').classList.add('hidden');
      openAnnotationEditor(ann);
    };
    $('btnSelectionClose').onclick = () => { $('selectionBar').classList.add('hidden'); window.getSelection()?.removeAllRanges(); };

    // Left-edge brightness gesture (allows ultra-dim veil below system minimum)
    let dragStartY = null;
    let startBright = 1;
    const edge = $('brightnessEdge');
    edge.addEventListener('pointerdown', (e) => {
      dragStartY = e.clientY;
      startBright = state.settings.brightness;
      edge.setPointerCapture(e.pointerId);
      $('brightnessHud').classList.remove('hidden');
    });
    edge.addEventListener('pointermove', (e) => {
      if (dragStartY === null) return;
      const delta = (dragStartY - e.clientY) / 240;
      const next = Math.max(0.15, Math.min(1, startBright + delta));
      state.settings.brightness = next;
      $('brightnessBarFill').style.height = `${Math.round(next * 100)}%`;
      $('brightnessPct').textContent = `${Math.round(next * 100)}%`;
      applyReaderAppearance();
    });
    const endBright = () => {
      if (dragStartY === null) return;
      dragStartY = null;
      saveSettings();
      setTimeout(() => $('brightnessHud').classList.add('hidden'), 600);
    };
    edge.addEventListener('pointerup', endBright);
    edge.addEventListener('pointercancel', endBright);

    // Modal backdrop close
    $('modalBackdrop').onclick = (e) => { if (e.target === $('modalBackdrop')) closeModal(); };

    // RSVP
    $('btnRsvpClose').onclick = () => { stopRsvp(); $('rsvpOverlay').classList.add('hidden'); };
    $('btnRsvpPlay').onclick = () => {
      if (state.rsvpPlaying) stopRsvp();
      else { state.rsvpPlaying = true; $('btnRsvpPlay').textContent = 'Pause'; stepRsvp(); }
    };
    $('btnRsvpBack').onclick = () => { state.rsvpIdx = Math.max(0, state.rsvpIdx - 10); if (state.rsvpWords[state.rsvpIdx]) showRsvpWord(state.rsvpWords[state.rsvpIdx]); };
    $('btnRsvpFwd').onclick = () => { state.rsvpIdx = Math.min(state.rsvpWords.length - 1, state.rsvpIdx + 10); if (state.rsvpWords[state.rsvpIdx]) showRsvpWord(state.rsvpWords[state.rsvpIdx]); };
    $('btnRsvpRestart').onclick = () => { state.rsvpIdx = 0; if (state.rsvpWords[0]) showRsvpWord(state.rsvpWords[0]); };
    $('rsvpWpmSlider').oninput = (e) => {
      state.settings.rsvpWpm = Number(e.target.value);
      $('rsvpWpmLabel').textContent = `${state.settings.rsvpWpm} mots/min`;
      saveSettings();
    };

    // Image Zoom
    $('btnZoomClose').onclick = () => $('zoomBackdrop').classList.add('hidden');
    $('zoomSlider').oninput = (e) => { $('zoomImg').style.transform = `scale(${Number(e.target.value) / 100})`; };
    $('zoomImg').ondblclick = () => {
      const next = Number($('zoomSlider').value) > 120 ? 100 : 240;
      $('zoomSlider').value = String(next);
      $('zoomImg').style.transform = `scale(${next / 100})`;
    };

    // Keyboard navigation
    window.addEventListener('keydown', (e) => {
      if (!$('readerView').classList.contains('hidden') && state.activeBook?.format === 'EPUB') {
        if (e.key === 'ArrowRight') nextPage();
        if (e.key === 'ArrowLeft') prevPage();
      }
      if (e.key === 'Escape') { closeModal(); $('zoomBackdrop').classList.add('hidden'); }
    });
    window.addEventListener('resize', () => {
      if (state.activeBook?.format === 'EPUB' && state.settings.mode === 'paginated') renderActiveChapter(true);
    });

    // Install prompt
    window.addEventListener('beforeinstallprompt', (e) => {
      e.preventDefault();
      state.deferredInstall = e;
      $('btnInstall').classList.remove('hidden');
    });
    $('btnInstall').onclick = async () => {
      if (!state.deferredInstall) return;
      state.deferredInstall.prompt();
      state.deferredInstall = null;
      $('btnInstall').classList.add('hidden');
    };
  }

  async function init() {
    state.db = await openDB();
    state.books = await idbGetAll('books');
    state.bookmarks = await idbGetAll('bookmarks');
    state.annotations = await idbGetAll('annotations');
    state.sessions = await idbGetAll('sessions');
    const kv = await idbGetAll('kv');
    const saved = kv.find((x) => x.key === 'settings')?.value;
    if (saved) state.settings = { ...DEFAULT_SETTINGS, ...saved };
    state.paperTextureUrl = generatePaperTexture();

    applyReaderAppearance();
    wireEvents();
    renderLibrary();

    if ('serviceWorker' in navigator) {
      navigator.serviceWorker.register('./sw.js').catch((err) => console.warn('SW non enregistré:', err));
    }
  }

  document.addEventListener('DOMContentLoaded', init);
})();
