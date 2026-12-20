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

