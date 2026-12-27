#!/bin/sh
# 只停止当前项目目录里的本机网关，Java 子进程由网关负责关闭。
set -eu
cd "$(dirname "$0")"
pid=$(cat .runtime/gateway.pid 2>/dev/null || true)
case "$pid" in
  ""|0|1|*[!0-9]*) echo '未找到本项目的运行记录。'; exit 0 ;;
esac
if ! kill -0 "$pid" 2>/dev/null; then
  echo '本机服务已停止。'
  exit 0
fi
if ! ps -p "$pid" -o command= | grep -Eq '(^| )server/atlas\.py( |$)' ||
   ! lsof -a -p "$pid" -d cwd -Fn | grep -Fqx "n$(pwd -P)"; then
  echo '无法核对目录或进程，已取消操作。请在启动终端按 Ctrl+C。' >&2
  exit 1
fi
kill -TERM "$pid"
echo '正在关闭本机网关和采集进程。'
