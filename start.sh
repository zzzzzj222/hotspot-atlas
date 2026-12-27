#!/bin/sh
set -eu
cd "$(dirname "$0")"
umask 077

jar=backend/service/target/hotspots.jar
if [ ! -f "$jar" ] || [ -n "$(find backend/service/src/main backend/service/pom.xml -type f -newer "$jar" -print -quit)" ]; then
    mvn -B -ntp -f backend/service/pom.xml package
fi
if [ ! -f dist/index.html ]; then
    npm ci
    npm run build
fi
exec python3 -B server/atlas.py "$@"
