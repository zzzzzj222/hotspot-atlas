"""在临时目录启动真实 JAR，模拟其他宿主。默认不联网，不继承业务环境。"""
import argparse
from contextlib import contextmanager
from http.client import HTTPConnection
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "service/target/hotspots.jar"
sys.path.insert(0, str(ROOT / "clients/python"))
from hotspots import Hotspots, HotspotError

PROJECT = "publisher-portal"
BASE_ENV = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "SYSTEMROOT") if k in os.environ}
RULE = dict(keyword="能源", source="gdelt-baidu", trigger="new", enabled=True)


def check(ok, reason):
    if not ok:
        raise RuntimeError(reason)


@contextmanager
def service(directory, project=PROJECT, live=False, log=subprocess.DEVNULL):
    directory.mkdir(exist_ok=True)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    secret = secrets.token_hex(32)
    env = dict(BASE_ENV, HOTSPOTS_PROJECT=project, HOTSPOTS_SECRET=secret,
               HOTSPOTS_PORT=str(port), HOTSPOTS_COLLECT=str(live).lower())
    with subprocess.Popen(["java", "-jar", str(JAR)], cwd=directory, env=env,
                          stdout=log, stderr=log) as server:
        try:
            for _ in range(160):
                check(server.poll() is None, "独立服务启动失败，请检查 JDK 21 和 JAR")
                conn = HTTPConnection("127.0.0.1", port, timeout=1)
                try:
                    conn.request("GET", "/health")
                    if conn.getresponse().status == 200:
                        break
                except OSError:
                    pass
                finally:
                    conn.close()
                time.sleep(0.25)
            else:
                raise RuntimeError("独立服务启动超时")

            def connect(tenant="edition-a", user="author", app=project, subscribe=True):
                return Hotspots(url=f"http://127.0.0.1:{port}", project=app, secret=secret,
                                tenant=tenant, user=user, can_view=True, can_subscribe=subscribe)
            yield connect
        finally:
            server.terminate()
            try:
                server.wait(timeout=15)
            except subprocess.TimeoutExpired:
                server.kill()
                server.wait()


def copy_data(source, target):
    env = dict(BASE_ENV, HOTSPOTS_COPY_PROJECT=PROJECT)
    for prefix, directory in (("HOTSPOTS_FROM_", source), ("HOTSPOTS_TO_", target)):
        for suffix, name in (("JDBC","catalog"), ("TENANT_JDBC","tenant_{tenant}")):
            env[prefix + suffix] = f"jdbc:h2:file:{directory.resolve()}/runtime/{name};MODE=MySQL;DATABASE_TO_LOWER=TRUE"
        env[prefix+"DB_USER"] = "sa"
        env[prefix+"DB_PASSWORD"] = ""
    subprocess.run(["java", "-jar", str(JAR), "--copy-data"], cwd=source, env=env, check=True, timeout=120)


def verify(path, live):
    source, moved = path / "editorial", path / "restored"
    with service(source, live=live) as connect:
        api = connect()
        check(api.sources(), "来源列表为空")
        check(set(api.briefing()) == {"rising","latest"}, "摘要结构异常")
        api.stories(keyword="能源 + A&B", source="gdelt-baidu")
        api.locations(keyword="能源")
        api.preview(RULE)
        rule = api.save(RULE)
        check(api.subscriptions() == [rule], "新项目订阅读写异常")
        check(not connect(user="reader").subscriptions(), "同租户账号隔离失败")
        check(not connect(tenant="edition-b").subscriptions(), "租户隔离失败")
        try:
            connect(app="another-project").sources()
            raise RuntimeError("跨项目请求被错误接受")
        except HotspotError as e:
            check(e.status == 401, "跨项目状态码错误")
        try:
            connect(subscribe=False).subscriptions()
            raise RuntimeError("只读账号越权")
        except PermissionError:
            pass
        if live:
            for _ in range(100):
                feeds = api.sources()
                if all(s["checkedAt"] and not s["collecting"] for s in feeds):
                    break
                time.sleep(1)
            print("网络采集", [(s["id"],s["status"],s["batchCount"]) for s in feeds])
        stories = api.stories()
        if live:
            check(stories["total"] > 0, "没有获取到真实数据")
        first = stories["records"][0]["id"] if stories["total"] else None
        history = api.history(first) if first else []
        print("独立宿主签名、榜单、地点、摘要、订阅和权限隔离通过")
    copy_data(source, moved)
    with service(moved) as connect:
        api = connect()
        check(api.subscriptions() == [rule] and not connect(tenant="edition-b").subscriptions(), "迁移后身份错配")
        if first:
            check(api.history(first) == history, "迁移后历史不一致")
        check(api.alerts()["unread"] == 0, "迁移后产生旧提醒")
        api.mark_all_read()
        api.save({**RULE, "enabled":False}, rule["id"])
        api.remove(rule["id"])
        check(not api.subscriptions(), "恢复后订阅不可管理")
        print("同项目换库、轮换密钥、读写验证通过")
    with service(path / "other", project="unrelated-product") as connect:
        check(not connect().subscriptions() and not connect().stories()["total"], "跨项目数据污染")
        print("完全不同项目空库复用通过")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--live", action="store_true", help="额外采集真实公开来源")
    with tempfile.TemporaryDirectory(prefix="portable-hotspots-") as directory:
        verify(Path(directory), parser.parse_args().live)
