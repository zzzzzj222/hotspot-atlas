"""本地网关测试，不依赖 JDK 或外部网络。"""
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection
import json
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch

from atlas import Handler, ReadAPI, ThreadingHTTPServer


class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.client = Mock()
        self.client.snapshot.side_effect = lambda hours: {
            "items": [{"id": "test"}], "total": 1,
            "hours": hours, "sources": [{"collecting": False}],
        }
        self.api = ReadAPI(self.client)

    def test_windows(self):
        for h in (6, 24, 72, 120):
            data = self.api.get("/api/snapshot", f"hours={h}")
            self.assertEqual(json.loads(data)["hours"], h)
        self.assertEqual(json.loads(self.api.get("/api/snapshot", ""))["hours"], 24)
        self.assertEqual(self.client.snapshot.call_count, 4)

    def test_refreshes_after_cold_start(self):
        self.client.snapshot.side_effect = [
            {"items": [], "sources": []},
            {"items": [1], "sources": [{"collecting": True}]},
            {"items": [1, 2], "sources": [{"collecting": False}]},
        ]
        with patch("atlas.time.monotonic") as clock:
            for now, count in [(0, 0), (1, 0), (2, 1), (4, 2), (33, 2)]:
                clock.return_value = now
                self.assertEqual(len(json.loads(self.api.snapshot(24))["items"]), count)

    def test_concurrent_requests_share_one_result(self):
        with ThreadPoolExecutor(6) as pool:
            results = list(pool.map(self.api.snapshot, [24] * 30))
        self.assertEqual(len(set(results)), 1)
        self.client.snapshot.assert_called_once_with(24)

    def test_history_and_map(self):
        self.client.locations.return_value = []
        self.client.stories.return_value = {"total": 0, "records": []}
        self.client.history.return_value = []
        self.api.get("/api/locations", "keyword=%E7%A7%91%E6%8A%80&hours=6")
        self.client.locations.assert_called_once_with(keyword="科技", hours="6")
        self.api.get("/api/hotspots", "location=cn&size=20")
        self.client.stories.assert_called_once_with(location="cn", size="20")
        self.api.get("/api/hotspots/" + "a" * 64 + "/history", "")
        self.client.history.assert_called_once_with("a" * 64)

    def test_http_boundary(self):
        with tempfile.TemporaryDirectory() as tmp, ThreadingHTTPServer(("127.0.0.1", 0), Handler) as gateway:
            gateway.api = self.api
            gateway.dist = Path(tmp).resolve()
            (gateway.dist / "index.html").write_text("<title>Atlas</title>")
            (gateway.dist / "geo-license.txt").write_text("MIT")
            (gateway.dist / "THIRD_PARTY.md").write_text("Third-party licenses")
            thread = threading.Thread(target=gateway.serve_forever, args=(0.05,), daemon=True)
            thread.start()

            def status(path, **headers):
                connection = HTTPConnection("127.0.0.1", gateway.server_port, timeout=3)
                try:
                    connection.request("GET", path, headers=headers)
                    return connection.getresponse().status
                finally:
                    connection.close()

            try:
                self.assertEqual(status("/"), 200)
                self.assertEqual(status("/geo-license.txt"), 200)
                self.assertEqual(status("/THIRD_PARTY.md"), 200)
                self.assertEqual(status("/api/snapshot"), 200)
                self.assertEqual(status("/api/snapshot", Host="example.org"), 403)
                self.assertEqual(status("/api/snapshot", Origin="https://example.org"), 403)
                self.assertEqual(status("/api/snapshot", **{"Sec-Fetch-Site": "cross-site"}), 403)
                for path in ("/api/subscriptions", "/api/alerts", "/api/snapshot/other",
                             "/api/hotspots/incorrect/history", "/.runtime/service.log", "/../start.sh"):
                    self.assertEqual(status(path), 404)
                for path in ("/api/locations?unknown=1", "/api/snapshot?hours=24&hours=6",
                             "/api/hotspots?tenant=other", "/api/snapshot?hours=999"):
                    self.assertEqual(status(path), 400)
                self.client.snapshot.assert_called_once_with(24)
            finally:
                gateway.shutdown()
                thread.join()


if __name__ == "__main__":
    unittest.main()
