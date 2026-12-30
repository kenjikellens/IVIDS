/** Keep requests from retired channel selections out of the active decoder/network budget. */
export class GuideDownloadBudget {
    constructor() { this.active = 0; this.waiting = []; }
    run(signal, limit, start) {
        if (signal.aborted) return Promise.resolve('');
        return new Promise((resolve, reject) => {
            const job = { signal, limit, start, resolve, reject, abort: null };
            job.abort = () => {
                const at = this.waiting.indexOf(job);
                if (at >= 0) { this.waiting.splice(at, 1); resolve(''); }
            };
            this.waiting.push(job);
            signal.addEventListener('abort', job.abort, { once: true });
            this.drain();
        });
    }
    drain() {
        while (this.waiting.length && this.active < this.waiting[0].limit) {
            const job = this.waiting.shift();
            job.signal.removeEventListener('abort', job.abort);
            this.active++;
            Promise.resolve().then(() => job.signal.aborted ? '' : job.start())
                .then(job.resolve, job.reject).finally(() => { this.active--; this.drain(); });
        }
    }
}

/** Compact index of consecutive XMLTV programme blocks. No new DOM, title copies or Date objects. */
export async function indexGuide(xml, channelOf, signal, maxRuns = 80000, maxChannels = 12000) {
    const ranges = new Map();
    let pos = 0, prior = null, runs = 0, steps = 0, since = performance.now();
    while (pos < xml.length) {
        if (signal?.aborted) return null;
        if (++steps % 96 === 0 && performance.now() - since >= 5) {
            await new Promise(resolve => setTimeout(resolve, 0));
            if (signal?.aborted) return null;
            since = performance.now();
        }
        const start = xml.indexOf('<programme', pos);
        if (start < 0) break;
        if (!/\s/.test(xml[start + 10] || '')) { pos = start + 10; continue; }
        const tagEnd = xml.indexOf('>', start + 10);
        if (tagEnd < 0) break;
        const close = xml.indexOf('</programme>', tagEnd + 1);
        if (close < 0) break;
        pos = close + 12;
        const channel = channelOf(xml.slice(start, tagEnd + 1));
        if (channel) {
            let intervals = ranges.get(channel);
            if (!intervals) {
                if (ranges.size >= maxChannels) return null;
                intervals = []; ranges.set(channel, intervals);
            }
            if (prior === channel) intervals[intervals.length - 1] = pos;
            else {
                if (++runs > maxRuns) return null;
                intervals.push(start, pos);
            }
        }
        prior = channel;
    }
    return ranges;
}

/** Certifies channel presence only after a bounded, well-nested XMLTV scan has reached EOF.
 * Does not build a DOM or change the permissive legacy programme parser. DTDs and ambiguous
 * malformed input fail closed; an invalid/partial scan can never certify an empty schedule.
 */
export async function certifyGuideChannels(xml, normalizeId, validDates, signal, maxChannels = 16000) {
    if (typeof xml !== 'string' || !xml || signal?.aborted) return null;
    const ids = new Set(), stack = [];
    const name = /^[A-Za-z_][\w.:-]*/;
    const attr = /\s+([A-Za-z_][\w.:-]*)\s*=\s*(?:"([^"<]*)"|'([^'<]*)')/y;
    const initial = xml.charCodeAt(0) === 0xfeff ? 1 : 0;
    let pos = initial, root = false, ended = false, steps = 0, since = performance.now();
    // Unicode mode treats a valid surrogate pair as one supplementary XML character,
    // but rejects isolated UTF-16 halves and the two forbidden BMP noncharacters.
    const validCharacters = value => !/[\u0000-\u0008\u000B\u000C\u000E-\u001F\uD800-\uDFFF\uFFFE\uFFFF]/u.test(value);
    const declaration = /^<\?xml[ \t\r\n]+version[ \t\r\n]*=[ \t\r\n]*(?:"1\.0"|'1\.0')(?:[ \t\r\n]+encoding[ \t\r\n]*=[ \t\r\n]*(?:"[A-Za-z][A-Za-z0-9._-]*"|'[A-Za-z][A-Za-z0-9._-]*'))?(?:[ \t\r\n]+standalone[ \t\r\n]*=[ \t\r\n]*(?:"(?:yes|no)"|'(?:yes|no)'))?[ \t\r\n]*\?>$/;
    function validText(value) {
        if (!validCharacters(value)) return false;
        const refs = /&(?:amp|lt|gt|apos|quot|#(?:\d+|x[0-9a-fA-F]+));/y;
        for (let at = value.indexOf('&'); at >= 0; at = value.indexOf('&', refs.lastIndex)) {
            refs.lastIndex = at;
            const ref = refs.exec(value);
            if (!ref) return false;
            if (ref[0][1] === '#') {
                const hex = ref[0][2] === 'x';
                const n = Number.parseInt(ref[0].slice(hex ? 3 : 2, -1), hex ? 16 : 10);
                if (!(n === 9 || n === 10 || n === 13 || n >= 32 && n <= 0xd7ff || n >= 0xe000 && n <= 0xfffd || n >= 0x10000 && n <= 0x10ffff)) return false;
            }
        }
        return true;
    }
    const remember = id => {
        if (id && id.length <= 256) ids.add(id);
        return ids.size <= maxChannels;
    };
    function finish(frame) {
        if (frame.tag === 'title' && stack.at(-1)?.programme && frame.nonblank) stack.at(-1).title = true;
        if (frame.channel && (!frame.programme || frame.title) && !remember(frame.channel)) return false;
        if (stack.length === 0) ended = true;
        return true;
    }
    while (pos < xml.length) {
        if (signal?.aborted) return null;
        if (++steps % 128 === 0 && performance.now() - since >= 5) {
            await new Promise(resolve => setTimeout(resolve, 0));
            if (signal?.aborted) return null;
            since = performance.now();
        }
        const start = xml.indexOf('<', pos);
        const text = start < 0 ? xml.slice(pos) : xml.slice(pos, start);
        if ((!stack.length && /[^ \t\r\n]/.test(text)) || !validText(text) || text.includes(']]>')) return null;
        if (stack.at(-1)?.tag === 'title' && text.trim()) stack.at(-1).nonblank = true;
        if (start < 0) break;
        if (xml.startsWith('<!--', start)) {
            const end = xml.indexOf('-->', start + 4);
            if (end < 0 || xml.indexOf('--', start + 4) !== end || !validCharacters(xml.slice(start + 4, end))) return null;
            pos = end + 3; continue;
        }
        if (xml.startsWith('<![CDATA[', start)) {
            if (!stack.length) return null;
            const end = xml.indexOf(']]>', start + 9);
            if (end < 0) return null;
            const content = xml.slice(start + 9, end);
            if (!validCharacters(content)) return null;
            if (stack.at(-1)?.tag === 'title' && content.trim()) stack.at(-1).nonblank = true;
            pos = end + 3; continue;
        }
        if (xml.startsWith('<?', start)) {
            const end = xml.indexOf('?>', start + 2);
            if (end < 0 || start !== initial || end - start > 16384 || !declaration.test(xml.slice(start, end + 2))) return null;
            pos = end + 2; continue;
        }
        if (xml.startsWith('<!', start)) return null;
        let end = start + 1, quote = '';
        for (; end < xml.length; end++) {
            const ch = xml[end];
            if (quote) { if (ch === quote) quote = ''; }
            else if (ch === '"' || ch === "'") quote = ch;
            else if (ch === '>') break;
            else if (ch === '<') return null;
            if (end - start > 16384) return null;
        }
        if (end >= xml.length || quote) return null;
        const body = xml.slice(start + 1, end);
        pos = end + 1;
        if (body.startsWith('/')) {
            const closing = body.slice(1).trimEnd();
            const frame = stack.pop();
            if (!frame || frame.tag !== closing || !finish(frame)) return null;
            continue;
        }
        const match = name.exec(body);
        if (!match || ended || stack.length >= 64) return null;
        const tag = match[0], attrs = new Map();
        const selfClosing = body.endsWith('/');
        const limit = selfClosing ? body.length - 1 : body.length;
        let offset = tag.length;
        while (offset < limit) {
            if (!body.slice(offset, limit).trim()) break;
            attr.lastIndex = offset;
            const value = attr.exec(body);
            if (!value || attr.lastIndex > limit || attrs.has(value[1])) return null;
            const raw = value[2] ?? value[3];
            if (!validText(raw)) return null;
            attrs.set(value[1], raw);
            offset = attr.lastIndex;
        }
        if (!stack.length) {
            if (tag !== 'tv' || root) return null;
            root = true;
        }
        const frame = { tag, channel: '', programme: false, title: false, nonblank: false };
        if (stack.length === 1 && tag === 'channel') frame.channel = normalizeId(attrs.get('id') || '');
        if (stack.length === 1 && tag === 'programme' && validDates(attrs.get('start') || '', attrs.get('stop') || '')) {
            frame.programme = true;
            frame.channel = normalizeId(attrs.get('channel') || '');
        }
        if (selfClosing) { if (!finish(frame)) return null; }
        else stack.push(frame);
    }
    return root && ended && !stack.length && !signal?.aborted ? ids : null;
}

