"""Offline tests: synthetic values and temporary files only; never fetch channel streams."""
import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from channel_health import health_id
import run_pc
import scan_broken_channels as scanner

class LocalHealthTests(unittest.TestCase):
    def test_scanner_uses_current_catalog(self):
        sources = dict(scanner.extract_source_urls())
        self.assertIn('IPTV-org International', sources)
        self.assertIn('FreeCastHub Public Broadcasters', sources)
        self.assertTrue(all(url.startswith('https://') for url in sources.values()))

    def test_scanner_distinguishes_media_missing_and_inconclusive_responses(self):
        cases = [
            (200, 'application/vnd.apple.mpegurl', b'#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:4,\nsegment.ts\n', True),
            (200, 'text/html', b'<html>Access denied</html>', None),
            (403, 'text/html', b'', None),
            (404, 'text/html', b'', False),
        ]
        for status, content_type, body, expected in cases:
            response = MagicMock()
            response.__enter__.return_value = response
            response.status_code = status
            response.headers = {'Content-Type': content_type}
            response.iter_content.return_value = iter([body])
            with patch.object(scanner.session, 'get', return_value=response):
                self.assertIs(scanner.check_stream('https://example.invalid/live', 1), expected)
            response.__exit__.assert_called_once()

    def test_recheck_recovers_previously_broken_channels(self):
        with tempfile.TemporaryDirectory() as d, patch.object(scanner, 'BROKEN_DB', str(Path(d) / 'b.json')), patch.object(scanner, 'WORKING_DB', str(Path(d) / 'w.json')):
            recovered = 'https://example.invalid/recovered'
            uncertain = 'https://example.invalid/uncertain'
            scanner.save_broken_db({recovered})
            scanner.save_working_db({uncertain})
            with patch.object(scanner, 'extract_source_urls', return_value=[('fixture', 'https://fixture.invalid/list')]), patch.object(scanner, 'fetch_playlist', return_value=[('R', recovered), ('U', uncertain)]), patch.object(scanner, 'check_stream', side_effect=lambda url, timeout: True if url == recovered else None):
                scanner.run_scan(1, 1, False, recheck=True)
            self.assertEqual(scanner.load_broken_db(), set())
            self.assertEqual(scanner.load_working_db(), {health_id(recovered), health_id(uncertain)})

    def test_digest_default_and_legacy_idempotence(self):
        val = "HTTPS://EXAMPLE.INVALID/Demo/Stream.TS/"
        expected = "ch1_" + hashlib.sha256(b"example.invalid/demo/stream.ts").hexdigest()
        self.assertEqual(health_id(val),expected)
        self.assertEqual(health_id(expected),expected)
        self.assertIsNone(health_id(None))

    def test_server_returns_ids_and_preserves_legacy_status_when_adding(self):
        with tempfile.TemporaryDirectory() as d:
            f=Path(d)/"broken.json"
            f.write_text(json.dumps(["example.invalid/a"]),encoding="utf-8")
            store=run_pc.BrokenChannelsStore(f,max_items=2)
            self.assertEqual(json.loads(store.read_raw()),[health_id("example.invalid/a")])
            self.assertEqual(store.append_url("https://example.invalid/b"),(2,False))
            self.assertEqual(store.append_url("http://example.invalid/b/"),(2,False))
            self.assertEqual(store.append_url("http://example.invalid/c"),(2,True))
            self.assertTrue(all(v.startswith("ch1_") and len(v)==68 for v in json.loads(f.read_text())))

    def test_scanner_writes_opaque_data_and_skips_known_urls_offline(self):
        with tempfile.TemporaryDirectory() as d, patch.object(scanner,"BROKEN_DB",str(Path(d)/"b.json")),patch.object(scanner,"WORKING_DB",str(Path(d)/"w.json")):
            scanner.save_broken_db({"https://example.invalid/b"})
            scanner.save_working_db({"http://example.invalid/w"})
            with patch.object(scanner,"extract_source_urls",return_value=[("fixture","https://fixture.invalid/list")]),patch.object(scanner,"fetch_playlist",return_value=[("B","http://example.invalid/b/"),("W","https://example.invalid/w"),("New","https://example.invalid/n")]),patch.object(scanner,"check_stream",return_value=True) as fake:
                scanner.run_scan(1,1,False)
            self.assertEqual(fake.call_count,1)
            self.assertEqual(scanner.load_broken_db(),{health_id("example.invalid/b")})
            self.assertEqual(scanner.load_working_db(),{health_id("example.invalid/n"),health_id("example.invalid/w")})

class WebEntrypointTests(unittest.TestCase):
    def test_local_web_entry_gives_the_browser_its_session_and_serves_new_module(self):
        import http.client
        import threading
        server=run_pc.QuietThreadingHTTPServer(("127.0.0.1",0),run_pc.IVIDSHTTPRequestHandler)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        connection=http.client.HTTPConnection("127.0.0.1",server.server_port,timeout=3)
        try:
            connection.request("GET","/")
            response=connection.getresponse();self.assertEqual(response.status,301)
            self.assertEqual(response.getheader("Location"),"/index.html");response.read()
            connection.request("GET","/index.html")
            response=connection.getresponse();self.assertEqual(response.status,200)
            self.assertIn("HttpOnly",response.getheader("Set-Cookie",""))
            self.assertIn(b'js/app.js?v=', response.read())
            connection.request("GET","/logic/livetv/guide-work.js")
            response=connection.getresponse();self.assertEqual(response.status,200)
            self.assertIn(b"GuideDownloadBudget",response.read())
        finally:
            connection.close();server.shutdown();server.server_close();thread.join(timeout=3)

    def test_upstream_closed_when_viewer_leaves(self):
        from unittest.mock import MagicMock
        from io import BytesIO
        handler=object.__new__(run_pc.IVIDSHTTPRequestHandler)
        handler.path="/proxy?url=https%3A%2F%2Ffixture.invalid%2Fsample.ts"
        handler.headers={}
        handler._client_disconnected=MagicMock(side_effect=[False,True])
        upstream=BytesIO(b"local fixture")
        with patch.object(run_pc.URL_GUARD,"classify_url",return_value="ok"),patch.object(run_pc._PROXY_OPENER,"open",return_value=upstream) as fetch:
            handler._handle_proxy()
        self.assertEqual(fetch.call_count,1)
        self.assertTrue(upstream.closed)

if __name__=="__main__":
    unittest.main()

