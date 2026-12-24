#!/bin/sh
LOG=/vol1/1000/car-nas-workbench/logs/cardesk-update.log
PIDFILE=/tmp/cardesk_update_server.pid
if [ -f "$PIDFILE" ]; then
  PID=$(cat "$PIDFILE" 2>/dev/null)
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    exit 0
  fi
fi
nohup /usr/bin/python3 /vol1/1000/car-nas-workbench/tools/cardesk_update_server.py \
  --bind 10.0.0.1 --port 9443 \
  --root /vol1/1000/car-nas-workbench/releases/cardesk \
  --cert /vol1/1000/car-nas-workbench/config/tls/server.crt \
  --key /vol1/1000/car-nas-workbench/config/tls/server.key \
  >> "$LOG" 2>&1 < /dev/null &
echo $! > "$PIDFILE"
