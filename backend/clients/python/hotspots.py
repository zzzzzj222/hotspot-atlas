"""热点服务 v1 服务端客户端，Python 3.10+ 标准库。每个请求从宿主会话重新构造。"""
import hmac
import http.client
import json
import re
import secrets
import time
from urllib.parse import urlencode, urlsplit


class HotspotError(RuntimeError):
    def __init__(self, status):
        super().__init__(f"热点服务返回 HTTP {status}")
        self.status = status


def _identifier(value, pattern):
    if not isinstance(value, str) or not re.fullmatch(pattern, value):
        raise ValueError("热点身份或对象 ID 格式错误")
    return value


class Hotspots:
    """url、project、secret 属于后端配置。tenant、user 及授权必须由宿主认证后提供。"""
    def __init__(self, *, url, project, secret, tenant, user, can_view, can_subscribe=False, timeout=12):
        if can_view is not True:
            raise PermissionError("无权查看热点")
        base = urlsplit(url)
        if (base.scheme not in ("http", "https") or not base.hostname or base.username is not None
                or base.path not in ("", "/") or base.query or base.fragment):
            raise ValueError("请配置固定的热点服务地址")
        self._connection = http.client.HTTPSConnection if base.scheme == "https" else http.client.HTTPConnection
        self._host, self._port, self._timeout = base.hostname, base.port, timeout
        self._project = _identifier(project, r"[A-Za-z0-9_-]{1,64}")
        self._tenant = _identifier(tenant, r"[a-z0-9][a-z0-9_-]{0,47}")
        self._user = _identifier(user, r"[a-z0-9][a-z0-9_-]{0,63}")
        self._personal = can_subscribe is True
        self._secret = secret.encode("utf-8")
        if not secret.strip() or len(self._secret) < 32:
            raise ValueError("热点服务密钥过短")

    def _request(self, path, *, method="GET", query=None, data=None, personal=False):
        if personal and not self._personal:
            raise PermissionError("无权使用个人订阅及提醒")
        body = b"" if data is None else json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode()
        if len(body) > 8192:
            raise ValueError("请求体过大")
        target = "/v1/" + path + ("?" + urlencode(query) if query else "")
        now, nonce = str(int(time.time())), secrets.token_hex(16)
        prefix = "\n".join((method, target, self._project, self._tenant, self._user, now, nonce, ""))
        headers = {"Content-Type": "application/json", "X-Hot-Project": self._project,
                   "X-Hot-Tenant": self._tenant, "X-Hot-User": self._user, "X-Hot-Time": now,
                   "X-Hot-Nonce": nonce,
                   "X-Hot-Signature": hmac.new(self._secret, prefix.encode() + body, "sha256").hexdigest()}
        conn = self._connection(self._host, self._port, timeout=self._timeout)
        try:
            # 不跟随重定向，不对可能已经成功的写操作重试。
            conn.request(method, target, body=body or None, headers=headers)
            response = conn.getresponse()
            if response.status != 200:
                raise HotspotError(response.status)
            raw = response.read(8 * 1024 * 1024 + 1)
            if len(raw) > 8 * 1024 * 1024:
                raise ValueError("热点响应过大")
            return json.loads(raw)
        finally:
            conn.close()

    def sources(self):
        return self._request("sources")

    def briefing(self):
        return self._request("briefing")

    def snapshot(self, hours=24):
        return self._request("snapshot", query={"hours": hours})

    def stories(self, **filters):
        return self._request("hotspots", query=filters)

    def locations(self, **filters):
        return self._request("locations", query=filters)

    def history(self, story_id):
        story_id = _identifier(story_id, r"[0-9a-f]{64}")
        return self._request(f"hotspots/{story_id}/history")

    def subscriptions(self):
        return self._request("subscriptions", personal=True)

    def preview(self, rule):
        return self._request("subscriptions/preview", method="POST", data=rule, personal=True)

    def save(self, rule, subscription_id=None):
        path = "subscriptions"
        if subscription_id is not None:
            path += "/" + _identifier(subscription_id, r"[0-9a-f-]{36}")
        return self._request(path, method="POST", data=rule, personal=True)

    def remove(self, subscription_id):
        key = _identifier(subscription_id, r"[0-9a-f-]{36}")
        return self._request("subscriptions/" + key, method="DELETE", personal=True)

    def alerts(self, **filters):
        return self._request("alerts", query=filters, personal=True)

    def mark_read(self, alert_id):
        key = _identifier(alert_id, r"[0-9a-f-]{36}")
        return self._request(f"alerts/{key}/read", method="POST", personal=True)

    def mark_all_read(self):
        return self._request("alerts/read-all", method="POST", personal=True)
