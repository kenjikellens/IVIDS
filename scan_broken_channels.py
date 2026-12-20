"""
IVIDS Broken Channel Scanner
=============================
Standalone CLI tool that fetches the application's regional source catalog,
checks unique stream URLs with a bounded ranged GET, and writes opaque status IDs.

Usage:
    python scan_broken_channels.py              # Full scan (all sources)
    python scan_broken_channels.py --workers 20 # Full scan with 20 concurrent workers
    python scan_broken_channels.py --timeout 6  # Custom per-stream timeout in seconds
    python scan_broken_channels.py --clear      # Clear the broken list before scanning
"""

import os
import sys
import re
import json
import time
import argparse
from channel_health import health_id, health_ids
import requests
from requests.adapters import HTTPAdapter
import concurrent.futures
from collections import OrderedDict

def console_text(value):
    """Keep translated console output readable on legacy Windows code pages."""
    text = str(value)
    encoding = getattr(sys.stdout, "encoding", None)
    if not encoding:
        return text
    return text.encode(encoding, errors="replace").decode(encoding)


def console_print(*values):
    print(*(console_text(value) for value in values))


def console_write(text):
    sys.stdout.write(console_text(text))

# Create a shared requests Session with connection pooling
session = requests.Session()
# Setup adapter to allow connection pooling for worker threads
adapter = HTTPAdapter(pool_connections=100, pool_maxsize=100)
session.mount('http://', adapter)
session.mount('https://', adapter)


# ── Paths ────────────────────────────────────────────────────────────────────

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
ASSETS_DIR = os.path.join(SCRIPT_DIR, 'app', 'src', 'main', 'assets', 'main')
SOURCES_JS = os.path.join(ASSETS_DIR, 'logic', 'livetv', 'catalogs', 'regional-sources.js')
BROKEN_DB  = os.path.join(ASSETS_DIR, 'logic', 'livetv', 'broken-channels.json')
WORKING_DB = os.path.join(ASSETS_DIR, 'logic', 'livetv', 'working-channels.json')


# ── Source Extraction ────────────────────────────────────────────────────────

def extract_source_urls():
    """
    Parses the application's regional source catalog to extract its M3U playlist URLs.
    Returns a list of (name, url) tuples by scanning the source file content.
    """
    with open(SOURCES_JS, 'r', encoding='utf-8') as f:
        content = f.read()

    sources = []
    # The catalog uses single-quoted strings; accept double quotes as well.
    pattern = re.compile(
        r"name:\s*(['\"])(.*?)\1.*?url:\s*(['\"])(.*?)\3",
        re.DOTALL
    )
    for match in pattern.finditer(content):
        sources.append((match.group(2), match.group(4)))

    return sources


# ── M3U Parsing ──────────────────────────────────────────────────────────────

def parse_m3u(text):
    """
    Parses raw M3U text content and extracts stream URLs and their associated display names.
    Returns a list of (name, url) tuples from the parsed playlist.
    """
    lines = text.split('\n')
    channels = []
    current_name = None

    for line in lines:
        line = line.strip()
        if not line:
            continue

        if line.startswith('#EXTINF:'):
            comma_idx = line.rfind(',')
            current_name = line[comma_idx + 1:].strip() if comma_idx != -1 else 'Unknown'
        elif line.startswith('#'):
            continue
        else:
            # This is a URL line
            channels.append((current_name or 'Unknown', line))
            current_name = None

    return channels


def fetch_playlist(url):
    """
    Downloads an M3U playlist from a remote URL and parses its channels.
    Returns a list of (name, url) tuples, returning an empty list on failure.
    """
    try:
        headers = {'User-Agent': 'Mozilla/5.0 (IVIDS Scanner)'}
        resp = session.get(url, headers=headers, timeout=20)
        if resp.status_code < 400:
            content = resp.content.decode('utf-8', errors='replace')
            return parse_m3u(content)
    except Exception as e:
        console_print(f"  ⚠ Failed to fetch playlist ({type(e).__name__})")
    return []


# ── Stream Verification ──────────────────────────────────────────────────────

def check_stream(url, timeout):
    """
    Tests a small portion of the stream with a ranged GET.
    Returns True for a recognizable media response, False for a missing resource,
    and None for an inconclusive result (timeouts, access restrictions, or unexpected content).
    """
    headers = {
        'User-Agent': 'Mozilla/5.0 (IVIDS Scanner)',
        'Accept': '*/*',
        'Range': 'bytes=0-4095'
    }

    try:
        with session.get(url, headers=headers, timeout=timeout, stream=True) as response:
            if response.status_code in (404, 410):
                return False
            if response.status_code not in (200, 206):
                return None
            sample = next(response.iter_content(chunk_size=4096), b'')
            if not sample:
                return None
            if sample.lstrip(b'\xef\xbb\xbf \r\n\t').startswith(b'#EXTM3U'):
                return True if b'#EXT-X-' in sample or b'#EXTINF:' in sample else None
            content_type = response.headers.get('Content-Type', '').lower()
            if content_type.startswith(('video/', 'audio/')) and not sample.lstrip().startswith((b'<', b'{')):
                return True
    except Exception:
        pass

    return None


# ── Database I/O ─────────────────────────────────────────────────────────────

def load_broken_db():
    """
    Loads the persistent broken channels database from the local JSON file.
    This reads broken-channels.json to determine which stream URLs are known to be offline.
    """
    try:
        with open(BROKEN_DB, 'r', encoding='utf-8') as f:
            data = json.load(f)
            return health_ids(data) if isinstance(data, list) else set()
    except (FileNotFoundError, json.JSONDecodeError):
        return set()


def save_broken_db(broken_set):
    """
    Writes the updated set of broken stream IDs back to the broken-channels.json file.
    The IDs are saved as a sorted JSON array to keep version control diffs clean.
    """
    sorted_list = sorted(health_ids(broken_set))
    with open(BROKEN_DB, 'w', encoding='utf-8') as f:
        json.dump(sorted_list, f, indent=2)


def load_working_db():
    """
    Loads the persistent working channels database from the local JSON file.
    This reads working-channels.json to determine which stream URLs are verified as online.
    """
    try:
        with open(WORKING_DB, 'r', encoding='utf-8') as f:
            data = json.load(f)
            return health_ids(data) if isinstance(data, list) else set()
    except (FileNotFoundError, json.JSONDecodeError):
        return set()


def save_working_db(working_set):
    """
    Writes the updated set of working stream IDs back to the working-channels.json file.
    The IDs are saved as a sorted JSON array to keep version control diffs clean.
    """
    sorted_list = sorted(health_ids(working_set))
    with open(WORKING_DB, 'w', encoding='utf-8') as f:
        json.dump(sorted_list, f, indent=2)


# ── Main Scanner ─────────────────────────────────────────────────────────────

def run_scan(workers, timeout, clear, recheck=False):
    """
    Orchestrates the full scan: fetches playlists, checks streams, and saves results.
    It updates the broken/working databases and skips already scanned URLs unless rechecking.
    """
    console_print("=" * 60)
    console_print("        IVIDS Broken Channel Scanner")
    console_print("=" * 60)
    console_print()

    # Load or clear existing databases
    if clear:
        broken_urls = set()
        working_urls = set()
        console_print("🗑  Cleared existing broken and working channels databases.")
    else:
        broken_urls = load_broken_db()
        working_urls = load_working_db()
        console_print(f"📂 Loaded {len(broken_urls)} broken and {len(working_urls)} working channels.")

    # Extract sources
    sources = extract_source_urls()
    console_print(f"📡 Found {len(sources)} playlist sources in regional-sources.js")
    console_print()

    # Fetch all playlists and deduplicate
    all_channels = OrderedDict()  # url -> name (preserves first-seen name)

    for i, (name, url) in enumerate(sources, 1):
        console_print(f"  [{i}/{len(sources)}] Fetching: {name}...")
        channels = fetch_playlist(url)
        new_count = 0
        for ch_name, ch_url in channels:
            if ch_url not in all_channels:
                all_channels[ch_url] = ch_name
                new_count += 1
        console_print(f"           → {len(channels)} channels ({new_count} new unique)")

    total_unique = len(all_channels)
    console_print()
    console_print(f"📊 Total unique streams to scan: {total_unique}")
    if not total_unique:
        console_print("No playlists could be loaded; existing status databases were preserved.")
        return

    # Determine which URLs to check
    if recheck:
        # Also recheck previously broken streams so a recovered channel can return.
        urls_to_check = list(all_channels)
    else:
        # Skip both broken and working
        already_checked = broken_urls | working_urls
        urls_to_check = [u for u in all_channels if health_id(u) not in already_checked]
        skipped = total_unique - len(urls_to_check)
        if skipped > 0:
            console_print(f"⏭  Skipping {skipped} already scanned (broken or working) channels.")

    console_print(f"🔍 Scanning {len(urls_to_check)} streams with {workers} workers (timeout: {timeout}s)...")
    console_print()

    # Progress tracking
    checked = 0
    new_broken = 0
    online = 0
    inconclusive = 0
    start_time = time.time()

    def process_url(url):
        """Checks a single URL and returns (url, is_alive)."""
        alive = check_stream(url, timeout)
        return (url, alive)

    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as executor:
        futures = {executor.submit(process_url, url): url for url in urls_to_check}

        for future in concurrent.futures.as_completed(futures):
            url = futures[future]
            key = health_id(url)
            checked += 1
            try:
                _, alive = future.result()
                if alive is True:
                    online += 1
                    working_urls.add(key)
                    broken_urls.discard(key)
                    status_icon = "✅"
                elif alive is False:
                    new_broken += 1
                    broken_urls.add(key)
                    working_urls.discard(key)
                    status_icon = "❌"
                else:
                    inconclusive += 1
                    status_icon = "?"
            except Exception:
                inconclusive += 1
                status_icon = "?"

            # Progress line (overwrite in place)
            name = key[:16] # display names can contain provider URLs as well
            elapsed = time.time() - start_time
            rate = checked / elapsed if elapsed > 0 else 0
            remaining = (len(urls_to_check) - checked) / rate if rate > 0 else 0

            console_write(
                f"\r  {status_icon} [{checked}/{len(urls_to_check)}] "
                f"✅{online} ❌{new_broken} "
                f"({rate:.1f}/s, ~{remaining:.0f}s left) "
                f"{name:<40}"
            )
            sys.stdout.flush()

            # Periodically save progress (every 50 checks)
            if checked % 50 == 0:
                save_broken_db(broken_urls)
                save_working_db(working_urls)

    console_print()
    console_print()

    # Final save
    save_broken_db(broken_urls)
    save_working_db(working_urls)

    elapsed = time.time() - start_time
    console_print("=" * 60)
    console_print("  Scan Complete!")
    console_print("=" * 60)
    console_print(f"  ⏱  Duration:       {elapsed:.1f}s")
    console_print(f"  📊 Total checked:  {checked}")
    console_print(f"  ✅ Online:         {online}")
    console_print(f"  ❌ Newly broken:   {new_broken}")
    console_print(f"  ? Inconclusive:   {inconclusive}")
    console_print(f"  📂 Total broken:   {len(broken_urls)}")
    console_print(f"  📂 Total working:  {len(working_urls)}")
    console_print(f"  💾 Saved to database files.")
    console_print("=" * 60)


# ── CLI Entry Point ──────────────────────────────────────────────────────────

if __name__ == '__main__':
    # Force stdout and stderr to use UTF-8 on Windows to avoid UnicodeEncodeError with emojis
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    if hasattr(sys.stderr, 'reconfigure'):
        sys.stderr.reconfigure(encoding='utf-8')

    parser = argparse.ArgumentParser(
        description='IVIDS Broken Channel Scanner - scans IPTV streams and persists broken/working status.'
    )
    parser.add_argument(
        '--workers', type=int, default=10,
        help='Number of concurrent scanner threads (default: 10)'
    )
    parser.add_argument(
        '--timeout', type=int, default=5,
        help='Timeout per stream check in seconds (default: 5)'
    )
    parser.add_argument(
        '--clear', action='store_true',
        help='Clear both the broken and working channels databases before scanning'
    )
    parser.add_argument(
        '--recheck', action='store_true',
        help='Recheck both previously working and broken channels'
    )
    args = parser.parse_args()

    try:
        run_scan(workers=args.workers, timeout=args.timeout, clear=args.clear, recheck=args.recheck)
    except KeyboardInterrupt:
        console_print("\n\n⚠ Scan interrupted. Progress has been saved.")
        sys.exit(1)

